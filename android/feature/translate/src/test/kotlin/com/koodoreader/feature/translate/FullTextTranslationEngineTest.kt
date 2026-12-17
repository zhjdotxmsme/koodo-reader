package com.koodoreader.feature.translate

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-2 acceptance:
 *  #2 按段并发（限流）+ 缓存命中
 *  #3 失败段降级为原文
 *  #4 中断后可续，已译段落不重复请求
 * plus the no-key and empty-chapter edge cases.
 */
class FullTextTranslationEngineTest {

    // ---------------------------------------------------------------- fakes

    /** In-memory [TranslationSegmentCacheDao] with the same lookup semantics. */
    private class FakeSegmentCacheDao : TranslationSegmentCacheDao {
        private val rows = LinkedHashMap<String, TranslationSegmentCacheEntity>()

        var upserts: Int = 0
            private set

        override suspend fun upsert(entry: TranslationSegmentCacheEntity) {
            upserts++
            rows[entry.key] = entry
        }

        override suspend fun findByKey(key: String): TranslationSegmentCacheEntity? = rows[key]

        override suspend fun forBook(bookKey: String, limit: Int): List<TranslationSegmentCacheEntity> =
            rows.values.filter { it.bookKey == bookKey }.sortedByDescending { it.createdAt }.take(limit)

        override suspend fun allForBook(bookKey: String): List<TranslationSegmentCacheEntity> =
            rows.values.filter { it.bookKey == bookKey }

        override suspend fun clearBook(bookKey: String) {
            rows.values.filter { it.bookKey == bookKey }.forEach { rows.remove(it.key) }
        }

        override suspend fun count(): Long = rows.size.toLong()
    }

    /**
     * Provider that never touches the network: success text is deterministic;
     * [failOn] segments fail with HTTP 500; tracks the max concurrency it sees.
     */
    private class StubProvider(
        private val failOn: (String) -> Boolean = { false },
        private val workMs: Long = 0,
    ) : TranslationProvider {

        override val id: TranslationSourceId = TranslationSourceId.GOOGLE
        override val credentialFields: List<CredentialField> = emptyList()
        override val defaultEndpoint: String = "stub"

        val calls: List<String>
            get() = synchronized(callsList) { callsList.toList() }

        private val callsList = mutableListOf<String>()
        private var active = 0
        private var observedMaxActive = 0

        fun observedMaxConcurrency(): Int = synchronized(this) { observedMaxActive }

        override fun buildRequest(
            text: String,
            from: String,
            to: String,
            credentials: ProviderCredentials,
        ): HttpRequest = error("StubProvider is test-only; translate() is overridden")

        override fun parseResponse(response: HttpResponse): TranslationOutcome =
            error("StubProvider is test-only; translate() is overridden")

        override suspend fun translate(
            text: String,
            from: String,
            to: String,
            credentials: ProviderCredentials,
            transport: HttpTransport,
        ): TranslationOutcome {
            synchronized(this) {
                active++
                if (active > observedMaxActive) observedMaxActive = active
            }
            if (workMs > 0) {
                delay(workMs)
            }
            synchronized(callsList) { callsList += text }
            synchronized(this) { active-- }
            return if (failOn(text)) {
                TranslationOutcome.Failure(id, FailureReason.HTTP_STATUS, "stub 500")
            } else {
                TranslationOutcome.Success("translated:${text}", id, "en")
            }
        }
    }

    private fun credentialsWithKey(): CredentialsStore =
        CredentialsStore(InMemorySecretStore()).apply {
            save(TranslationSourceId.GOOGLE, ProviderCredentials(apiKey = TestTokens.GOOGLE))
        }

    private fun engine(
        provider: TranslationProvider,
        cache: TranslationSegmentCacheDao,
        maxConcurrent: Int = FullTextTranslationEngine.DEFAULT_MAX_CONCURRENT,
        credentials: CredentialsStore = credentialsWithKey(),
    ) = FullTextTranslationEngine(
        selector = ProviderSelector(listOf(provider)),
        credentialsStore = credentials,
        transport = FakeHttpTransport.returning("{}"),
        cacheDao = cache,
        logger = RecordingLogger(),
        maxConcurrent = maxConcurrent,
    )

    private val CHAPTER = "第一段。" +
        "\n\n" +
        "第二段：这是中间的内容。" +
        "\n\n" +
        "Third paragraph."

    // ---------------------------------------------------------------- tests

    @Test
    fun `translates every paragraph and reports progress`() = runBlocking {
        val provider = StubProvider()
        val engine = engine(provider, FakeSegmentCacheDao())

        val state = engine.translateChapter(
            bookKey = "book-1",
            chapterIndex = 0,
            chapterLabel = "第一章",
            text = CHAPTER,
            mode = FullTextTranslationMode.INLINE,
            targetLang = "zh-CN",
        )

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertEquals(3, state.total)
        assertEquals(3, state.done)
        assertEquals(0, state.failed)
        assertEquals(3, provider.calls.size)
        state.segments.forEach { segment ->
            assertEquals(SegmentStatus.DONE, segment.status)
            assertEquals("translated:${segment.text}", segment.translatedText)
        }
    }

    @Test
    fun `second run over the same text is fully served from cache - no re-request`() = runBlocking {
        val cache = FakeSegmentCacheDao()
        val first = StubProvider()
        val firstEngine = engine(first, cache)
        firstEngine.translateChapter("book-1", 0, "第一章", CHAPTER, targetLang = "zh-CN")
        assertEquals(3, first.calls.size)

        // A fresh engine = app restart; the cache survives (same DAO backing).
        val second = StubProvider()
        val resumed = engine(second, cache)

        val state = resumed.translateChapter("book-1", 0, "第一章", CHAPTER, targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertTrue("已翻译段落不重复请求 (P1-2 验收 #4)", second.calls.size == 0)
        assertEquals(3, state.cacheHits)
        assertEquals(3, state.done)
        state.segments.forEach { assertEquals("translated:${it.text}", it.translatedText) }
    }

    @Test
    fun `a partially cached chapter only requests the missing paragraphs`() = runBlocking {
        val cache = FakeSegmentCacheDao()
        val warm = StubProvider()
        engine(warm, cache).translateChapter("book-1", 0, "第一章", CHAPTER, targetLang = "zh-CN")

        val text = "第一段。" + "\n\n" + "Brand new paragraph."
        val cold = StubProvider()
        val engine = engine(cold, cache)

        val state = engine.translateChapter("book-1", 2, "第三章", text, targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertEquals(2, state.total)
        assertEquals(1, state.cacheHits)
        assertEquals("Brand new paragraph.", cold.calls.single())
    }

    @Test
    fun `a failed paragraph degrades to the original text`() = runBlocking {
        val provider = StubProvider(failOn = { it.startsWith("第二段") })
        val engine = engine(provider, FakeSegmentCacheDao())

        val state = engine.translateChapter("book-1", 0, "第一章", CHAPTER, targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertEquals(1, state.failed)
        assertEquals(2, state.done)
        val failed = state.segments.first { it.text.startsWith("第二段") }
        assertEquals(SegmentStatus.FAILED, failed.status)
        assertNull(failed.translatedText)
        assertTrue("单段失败降级为原文 (P1-2 验收 #3)", failed.displayText == failed.text)
        state.segments.filter { it.status == SegmentStatus.DONE }.forEach {
            assertEquals("translated:${it.text}", it.displayText)
        }
    }

    @Test
    fun `concurrency never exceeds the cap`() = runBlocking {
        val provider = StubProvider(workMs = 12)
        val engine = engine(provider, FakeSegmentCacheDao(), maxConcurrent = 2)

        val text = (1..8).joinToString("\n\n") { "para$it" }
        val state = engine.translateChapter("book-1", 0, "第一章", text, targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertEquals(8, state.done)
        val maxActive = provider.observedMaxConcurrency()
        assertTrue(
            "at most 2 in flight, saw $maxActive (P1-2 验收 #2 限流)",
            maxActive in 1..2,
        )
        assertEquals(8, provider.calls.size)
    }

    @Test
    fun `missing API key short-circuits before any request`() = runBlocking {
        val provider = StubProvider()
        val store = CredentialsStore(InMemorySecretStore()) // nothing saved
        val engine = FullTextTranslationEngine(
            selector = ProviderSelector(listOf(provider)),
            credentialsStore = store,
            transport = FakeHttpTransport.returning("{}"),
            cacheDao = FakeSegmentCacheDao(),
            logger = RecordingLogger(),
        )

        val state = engine.translateChapter("book-1", 0, "第一章", CHAPTER, targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.NEEDS_CREDENTIALS, state.status)
        assertEquals(0, provider.calls.size)
        assertNotNull(state.detail)
    }

    @Test
    fun `blank chapter text finishes with zero segments`() = runBlocking {
        val provider = StubProvider()
        val engine = engine(provider, FakeSegmentCacheDao())

        val state = engine.translateChapter("book-1", 0, "第一章", "   \n  ", targetLang = "zh-CN")

        assertEquals(TranslationJobStatus.FINISHED, state.status)
        assertEquals(0, state.total)
        assertEquals(0, provider.calls.size)
    }

    @Test
    fun `segment keys are stable across runs and case-insensitive`() {
        val a = SegmentCacheKeys.key(TranslationSourceId.GOOGLE, "zh-CN", " Hello  ")
        val b = SegmentCacheKeys.key(TranslationSourceId.GOOGLE, "ZH-CN", "hello")
        val c = SegmentCacheKeys.key(TranslationSourceId.DEEPL, "zh-CN", "Hello")
        assertEquals(a, b)
        assertEquals(a.length, b.length)
        assertTrue(a != c)
        // pluginKey "google-translate-plugin".take(12) = "google-trans"
        assertTrue(a.startsWith("google-trans"))
    }
}
