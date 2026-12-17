package com.koodoreader.feature.translate

import com.koodoreader.engine.feature.ParagraphMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore

/**
 * Full-text (per-chapter) translation, P1-2.
 *
 * Spec: 按段切分 → 并发请求（限流）→ 缓存命中直接返回 → 单段失败降级为
 * 原文；中断后可续，已翻译段落不重复请求。
 *
 * Display modes are a presentation concern (reader layer) — the engine only
 * produces per-paragraph results plus progress:
 *  * [FullTextTranslationMode.INLINE]  — 对照·段后插译 (translation after each paragraph);
 *  * [FullTextTranslationMode.SPLIT]   — 对照·双栏 (original | translation);
 *  * [FullTextTranslationMode.REPLACE] — 替换·整章换文 (translation only).
 *
 * Deliberately free of Android/Compose types: the transport and the cache DAO
 * are injected, so the whole flow is unit-tested on the JVM with fakes
 * (same contract as [TranslationPopupController]).
 */
enum class FullTextTranslationMode {
    INLINE,
    SPLIT,
    REPLACE;

    companion object {
        const val INLINE_NAME = "inline"
        const val SPLIT_NAME = "split"
        const val REPLACE_NAME = "replace"

        fun fromName(name: String?): FullTextTranslationMode? = when (name?.trim()?.lowercase()) {
            INLINE_NAME -> INLINE
            SPLIT_NAME -> SPLIT
            REPLACE_NAME -> REPLACE
            "" -> null
            else -> null
        }

        /** The persistence string; `""` = feature off. */
        fun nameOf(mode: FullTextTranslationMode?): String = when (mode) {
            null -> ""
            INLINE -> INLINE_NAME
            SPLIT -> SPLIT_NAME
            REPLACE -> REPLACE_NAME
        }
    }
}

enum class SegmentStatus {
    PENDING,
    TRANSLATING,
    DONE,
    FAILED,
}

enum class TranslationJobStatus {
    IDLE,
    RUNNING,
    FINISHED,
    CANCELED,

    /** No source has an API key — the UI links to 设置 → 翻译与 AI. */
    NEEDS_CREDENTIALS,
}

data class TranslationSegment(
    val index: Int,
    val text: String,
    val status: SegmentStatus = SegmentStatus.PENDING,
    val translatedText: String? = null,
    val failureDetail: String? = null,
) {
    /**
     * The paragraph as it should render in every mode: the translation once
     * [DONE], otherwise the original text (「单段失败降级为原文」).
     */
    val displayText: String get() = translatedText ?: text
}

data class FullTextTranslationState(
    val bookKey: String? = null,
    val chapterIndex: Int = 0,
    val chapterLabel: String? = null,
    val mode: FullTextTranslationMode = FullTextTranslationMode.INLINE,
    val sourceLang: String = LanguageCodes.AUTO,
    val targetLang: String = GoogleTranslateProvider.DEFAULT_TARGET,
    val provider: TranslationSourceId = TranslationSourceId.GOOGLE,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    /** Segments that were served from the cache without a network call. */
    val cacheHits: Int = 0,
    val status: TranslationJobStatus = TranslationJobStatus.IDLE,
    /** Human-readable problem (missing key, …) when [status] is not a success. */
    val detail: String? = null,
    val segments: List<TranslationSegment> = emptyList(),
) {
    val isInFlight: Boolean get() = status == TranslationJobStatus.RUNNING
    val finished: Boolean get() = status == TranslationJobStatus.FINISHED
    val allFailed: Boolean get() = total > 0 && done == 0 && failed == total
    val progress: Float get() = if (total == 0) 0f else (done + failed).toFloat() / total
}

/**
 * Orchestrates one chapter's per-paragraph translation.
 *
 * Re-running [translateChapter] over the same text is the resume path: every
 * paragraph is looked up in [cacheDao] first, so already-translated paragraphs
 * never re-issue a request — an interrupted job simply continues where the
 * cache left off.
 *
 * Concurrency: at most [maxConcurrent] provider calls in flight (a
 * [kotlinx.coroutines.sync.Semaphore] caps the async fan-out), which keeps the
 * provider's rate limits / quota sane for 100+ paragraph chapters.
 */
class FullTextTranslationEngine(
    private val selector: ProviderSelector,
    private val credentialsStore: CredentialsStore,
    private val transport: HttpTransport,
    private val cacheDao: TranslationSegmentCacheDao? = null,
    private val logger: Logger = NoopLogger,
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    /** Paragraph splitter — [ParagraphMode.split] keeps the segmentation
     * identical to the reader's own paragraph mode (验收: 分段方式一致). */
    private val split: (String) -> List<String> = { ParagraphMode.split(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) {

    init {
        require(maxConcurrent >= 1) { "maxConcurrent must be >= 1" }
    }

    private val updateLock = Any()
    private val _state = MutableStateFlow(FullTextTranslationState())

    val state: StateFlow<FullTextTranslationState> = _state.asStateFlow()

    private inline fun mutState(block: (FullTextTranslationState) -> FullTextTranslationState) {
        synchronized(updateLock) {
            _state.value = block(_state.value)
        }
    }

    fun getAndResetState(): FullTextTranslationState {
        val current = _state.value
        _state.value = FullTextTranslationState()
        return current
    }

    /**
     * Translates [text] paragraph by paragraph.
     *
     * @param mode the display mode the reader will render — persisted with the
     *   state so the UI can rebuild the correct layout after a re-run.
     * @param providerId pin a source; null → the selector's configured resolution.
     */
    suspend fun translateChapter(
        bookKey: String,
        chapterIndex: Int,
        chapterLabel: String?,
        text: String,
        mode: FullTextTranslationMode = FullTextTranslationMode.INLINE,
        sourceLang: String = LanguageCodes.AUTO,
        targetLang: String = GoogleTranslateProvider.DEFAULT_TARGET,
        providerId: TranslationSourceId? = null,
    ): FullTextTranslationState {
        val paragraphs = split(text)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { i, p -> TranslationSegment(index = i, text = p) }

        if (paragraphs.isEmpty()) {
            mutState {
                it.copy(
                    bookKey = bookKey,
                    chapterIndex = chapterIndex,
                    chapterLabel = chapterLabel,
                    mode = mode,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    status = TranslationJobStatus.FINISHED,
                    detail = "no text",
                )
            }
            return _state.value
        }

        val configured = credentialsStore.configuredSources()
        val resolvedSource = (providerId?.takeIf(selector::isRegistered)
            ?: if (configured.isNotEmpty()) selector.resolve(configured) else selector.active)
        selector.select(resolvedSource)
        val credentials = credentialsStore.require(resolvedSource)
        if (!credentials.hasApiKey()) {
            mutState {
                it.copy(
                    bookKey = bookKey,
                    chapterIndex = chapterIndex,
                    chapterLabel = chapterLabel,
                    mode = mode,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    provider = resolvedSource,
                    total = paragraphs.size,
                    status = TranslationJobStatus.NEEDS_CREDENTIALS,
                    detail = "Add an API key for ${resolvedSource.displayName} to translate.",
                    segments = paragraphs,
                )
            }
            return _state.value
        }

        val provider = selector.provider(resolvedSource)
        mutState {
            it.copy(
                bookKey = bookKey,
                chapterIndex = chapterIndex,
                chapterLabel = chapterLabel,
                mode = mode,
                sourceLang = sourceLang,
                targetLang = targetLang,
                provider = resolvedSource,
                total = paragraphs.size,
                done = 0,
                failed = 0,
                cacheHits = 0,
                status = TranslationJobStatus.RUNNING,
                detail = null,
                segments = paragraphs,
            )
        }

        // Cache pass first (also the resume mechanism, P1-2 验收 #4): a hit is
        // instant and costs no quota; only misses fan out to the provider.
        val pending = mutableListOf<TranslationSegment>()
        var cacheHits = 0
        for (segment in paragraphs) {
            val key = SegmentCacheKeys.key(resolvedSource, targetLang, segment.text)
            val hit = cacheDao?.findByKey(key)
            if (hit != null) {
                cacheHits++
                applySegment(segment.index, SegmentStatus.DONE, hit.translatedText, null)
            } else {
                pending += segment
            }
        }
        if (cacheHits > 0) {
            mutState { it.copy(cacheHits = cacheHits, done = cacheHits) }
        }

        if (pending.isNotEmpty()) {
            val gateway = Semaphore(maxConcurrent)
            try {
                coroutineScope {
                    pending.map { segment ->
                        async {
                            gateway.acquire()
                            try {
                                translateOne(provider, credentials, segment, sourceLang, targetLang, bookKey)
                            } finally {
                                gateway.release()
                            }
                        }
                    }
                }
            } finally {
                // Normal finish vs. caller cancellation: mark the terminal state
                // here so the UI never lingers in RUNNING.
                mutState { current ->
                    if (current.status == TranslationJobStatus.RUNNING) {
                        current.copy(status = TranslationJobStatus.CANCELED)
                    } else {
                        current
                    }
                }
            }
        }

        mutState { it.copy(status = TranslationJobStatus.FINISHED) }
        logger.info(
            "full-text translation finished: bookKey=${bookKey} chapter=$chapterIndex " +
                "provider=${resolvedSource.pluginKey} target=$targetLang " +
                "segments=${paragraphs.size} cacheHits=${cacheHits} " +
                "failed=${_state.value.failed}",
        )
        return _state.value
    }

    private suspend fun translateOne(
        provider: TranslationProvider,
        credentials: ProviderCredentials,
        segment: TranslationSegment,
        sourceLang: String,
        targetLang: String,
        bookKey: String,
    ) {
        applySegment(segment.index, SegmentStatus.TRANSLATING, null, null)
        val outcome = try {
            provider.translate(segment.text, sourceLang, targetLang, credentials, transport)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("full-text translation segment threw: ${e.javaClass.simpleName}")
            TranslationOutcome.Failure(provider.id, FailureReason.NETWORK, e.message ?: "unexpected error")
        }
        when (outcome) {
            is TranslationOutcome.Success -> {
                val key = SegmentCacheKeys.key(outcome.provider, targetLang, segment.text)
                val entity = TranslationSegmentCacheEntity(
                    key = key,
                    sourceText = segment.text,
                    translatedText = outcome.text,
                    sourceLang = outcome.detectedSourceLanguage ?: sourceLang,
                    targetLang = targetLang,
                    provider = outcome.provider.pluginKey,
                    bookKey = bookKey,
                    createdAt = clock(),
                )
                runCatching { cacheDao?.upsert(entity) }
                    .onFailure { logger.warn("segment cache write failed: ${it.javaClass.simpleName}") }
                applySegment(segment.index, SegmentStatus.DONE, outcome.text, null)
            }

            is TranslationOutcome.Failure -> {
                // 「单段失败降级为原文」: the segment keeps its text and the UI
                // renders [TranslationSegment.displayText] (the original).
                applySegment(segment.index, SegmentStatus.FAILED, null, outcome.reason.name)
                logger.warn(
                    "full-text translation segment failed: index=${segment.index} " +
                        "reason=${outcome.reason}",
                )
            }
        }
    }

    private fun applySegment(
        index: Int,
        status: SegmentStatus,
        translatedText: String?,
        failureDetail: String?,
    ) {
        mutState { current ->
            val segments = current.segments.toMutableList()
            while (segments.size <= index) {
                segments += TranslationSegment(index = segments.size, text = "")
            }
            val old = segments[index]
            segments[index] = old.copy(
                status = status,
                translatedText = translatedText,
                failureDetail = failureDetail,
            )
            val done = segments.count { it.status == SegmentStatus.DONE }
            val failed = segments.count { it.status == SegmentStatus.FAILED }
            current.copy(segments = segments, done = done, failed = failed)
        }
    }

    companion object {
        /** 3 in-flight requests: gentle on provider quotas, fast on Wi-Fi. */
        const val DEFAULT_MAX_CONCURRENT = 3
    }
}
