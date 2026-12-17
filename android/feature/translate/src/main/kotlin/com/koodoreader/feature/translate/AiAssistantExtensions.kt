package com.koodoreader.feature.translate

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * P1-4 AI assistant extensions. All logic is pure Kotlin (no `android.*`) so it
 * is unit-tested on a plain JVM; every external capability goes through a
 * Provider interface + factory, never a hard-coded call site.
 */

// ---------------------------------------------------------------------------
// 1. Tool registry + get_current_reading_content
// ---------------------------------------------------------------------------

/** One registered tool the model can call. */
data class AiTool(
    val name: String,
    val description: String,
    /** JSON-schema fragment for the `parameters` field. */
    val parameters: String,
    val execute: (Map<String, String>) -> String,
)

/**
 * Registry of callable tools. The model is given the definitions; the host
 * executes the matching tool by name. Kept in a map with `by name` so a tool is
 * never hard-coded at a call site.
 */
class AiToolRegistry {
    private val tools = LinkedHashMap<String, AiTool>()

    fun register(tool: AiTool) { tools[tool.name] = tool }
    fun unregister(name: String) { tools.remove(name) }
    fun get(name: String): AiTool? = tools[name]
    fun names(): Set<String> = tools.keys.toSet()
    /** OpenAI tool-definition shapes, built with MiniJson to keep the wire format exact. */
    fun definitionsJson(): String {
        val defs = tools.values.map { tool ->
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to tool.name,
                    "description" to tool.description,
                    "parameters" to (MiniJson.parseObject(tool.parameters) ?: MiniJson.parseObject("{}")!!),
                ),
            )
        }
        return MiniJson.write(defs)
    }

    /** Execute a tool call by name; returns null when no such tool is registered. */
    fun call(name: String, arguments: Map<String, String>): String? = tools[name]?.execute?.invoke(arguments)

    companion object {
        const val CURRENT_READING = "get_current_reading_content"

        /**
         * The built-in tool that feeds the current chapter excerpt into the
         * model. The caller supplies the excerpt via [content]; arguments may
         * cap it with `maxChars`.
         */
        fun currentReadingTool(content: () -> String): AiTool = AiTool(
            name = CURRENT_READING,
            description = "Get the current chapter excerpt the reader is looking at.",
            parameters = """{"type":"object","properties":{"maxChars":{"type":"integer"}},"additionalProperties":false}""",
            execute = { args ->
                val limit = args["maxChars"]?.toIntOrNull() ?: Int.MAX_VALUE
                content().take(limit.coerceAtLeast(0))
            },
        )

        /** A registry preloaded with the current-reading tool. */
        fun withCurrentReading(content: () -> String): AiToolRegistry =
            AiToolRegistry().apply { register(currentReadingTool(content)) }
    }
}

// ---------------------------------------------------------------------------
// 2. Summary / explain / note-analysis presets
// ---------------------------------------------------------------------------

/** The preset capabilities exposed by the assistant. */
enum class AiPreset(val key: String) {
    SUMMARY("summary"),
    EXPLAIN("explain"),
    NOTE_ANALYSIS("note_analysis"),
    ;

    companion object {
        fun fromKey(key: String): AiPreset? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

object AiPresetPrompts {
    fun summary(text: String, language: String = "zh-CN"): String = listOf(
        "You are a reading assistant inside an ebook reader.",
        "Summarise the excerpt below in at most 5 sentences, in the language tagged \"$language\".",
        "Keep names, numbers and the author's intent. Plain text only.",
        "Excerpt:", text,
    ).joinToString("\n")

    fun explain(text: String, focus: String = ""): String = listOf(
        "You are a reading assistant inside an ebook reader.",
        "Explain the excerpt below in simple terms.",
        if (focus.isBlank()) "Explain the main ideas." else "Focus on: $focus",
        "Plain text only.", "Excerpt:", text,
    ).joinToString("\n")

    fun noteAnalysis(notes: String): String = listOf(
        "You are a reading assistant inside an ebook reader.",
        "Analyse the reader's notes below. Group recurring themes, point out contradictions, " +
            "and suggest what to revisit. Plain text only.",
        "Notes:", notes,
    ).joinToString("\n")

    fun build(preset: AiPreset, vararg args: String): String = when (preset) {
        AiPreset.SUMMARY -> summary(args.getOrNull(0).orEmpty(), args.getOrNull(1).takeIf { !it.isNullOrBlank() } ?: "zh-CN")
        AiPreset.EXPLAIN -> explain(args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
        AiPreset.NOTE_ANALYSIS -> noteAnalysis(args.getOrNull(0).orEmpty())
    }
}

// ---------------------------------------------------------------------------
// 3. Semantic search: local embedding + cosine similarity (no native lib)
// ---------------------------------------------------------------------------

/**
 * A deterministic bag-of-words embedding: each token maps to a stable 32-bit
 * hash bucket and accumulates its count. No ML dependency, no network, so it
 * is JVM-testable and works offline. Real embedding APIs can be plugged in via
 * [EmbeddingProvider] without changing the index.
 */
object LocalEmbedding {
    const val DIMENSIONS = 64

    fun embed(text: String): FloatArray {
        val vector = FloatArray(DIMENSIONS)
        val tokens = Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase())
        for (token in tokens) {
            val bucket = (token.value.hashCode().toLong() and 0x7FFFFFFF).toInt() % DIMENSIONS
            vector[bucket] += 1f
        }
        return normalize(vector)
    }

    fun normalize(vector: FloatArray): FloatArray {
        var sum = 0f
        for (v in vector) sum += v * v
        if (sum == 0f) return vector
        val norm = sqrt(sum)
        return FloatArray(vector.size) { vector[it] / norm }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot.coerceIn(-1f, 1f)
    }
}

/** Pluggable embedding source — a local default and a remote API provider both fit. */
interface EmbeddingProvider {
    fun embed(text: String): FloatArray
}

class LocalEmbeddingProvider : EmbeddingProvider {
    override fun embed(text: String): FloatArray = LocalEmbedding.embed(text)
}

/** One indexed document. */
data class VectorDocument(val id: String, val text: String, val vector: FloatArray)

/** In-memory vector index; host persists vectors in Room if needed. */
class VectorIndex(private val provider: EmbeddingProvider = LocalEmbeddingProvider()) {
    private val documents = ArrayList<VectorDocument>()

    fun add(id: String, text: String) {
        documents.removeAll { it.id == id }
        documents += VectorDocument(id, text, provider.embed(text))
    }

    fun size(): Int = documents.size

    /** Top-k documents by cosine similarity, descending. */
    fun search(query: String, topK: Int = 5): List<Pair<VectorDocument, Float>> {
        val q = provider.embed(query)
        return documents
            .map { it to LocalEmbedding.cosine(q, it.vector) }
            .sortedByDescending { it.second }
            .take(topK.coerceAtLeast(0))
    }
}

// ---------------------------------------------------------------------------
// 4. Library cleanup preview
// ---------------------------------------------------------------------------

/** One proposed cleanup action, previewable before the user applies it. */
data class CleanupSuggestion(
    val targetId: String,
    val reason: String,
    val action: String,
)

/** Deterministic cleanup suggestions: duplicates by normalized title and near-empty entries. */
object LibraryCleanupPreview {
    fun preview(entries: List<Pair<String, String>>): List<CleanupSuggestion> {
        val seen = LinkedHashMap<String, String>()
        val out = ArrayList<CleanupSuggestion>()
        for ((id, title) in entries) {
            val normalized = title.trim().lowercase().replace(Regex("\\s+"), " ")
            when {
                normalized.isBlank() -> out += CleanupSuggestion(id, "empty title", "review")
                seen.containsKey(normalized) -> out += CleanupSuggestion(id, "duplicate of ${seen[normalized]}", "merge")
                else -> seen[normalized] = id
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------------
// 5. Result dedup (same note must not be created twice)
// ---------------------------------------------------------------------------

/** Fingerprint a note so two identical requests collapse to one key. */
object NoteDeduplication {
    fun fingerprint(text: String, cfi: String = ""): String {
        val normalized = text.trim().replace(Regex("\\s+"), " ").lowercase()
        return "${cfi.trim()}|$normalized".hashCode().toLong().toString()
    }

    /** Returns only notes whose fingerprint is not already present. */
    fun newOnly(existing: Collection<String>, candidates: List<Pair<String, String>>): List<Pair<String, String>> {
        val known = existing.toSet()
        return candidates.filter { (text, cfi) -> fingerprint(text, cfi) !in known }
    }
}

// ---------------------------------------------------------------------------
// 6. Cancellable streaming generation via Provider + factory
// ---------------------------------------------------------------------------

/** One decoded SSE chunk from a streaming chat endpoint. */
data class AiStreamChunk(val text: String, val done: Boolean = false)

/**
 * Streaming transport seam. Implementations (host) open the HTTP connection
 * and emit SSE deltas; the flow is cold and cooperative-cancellation aware.
 */
interface AiStreamTransport {
    fun stream(request: HttpRequest): Flow<AiStreamChunk>
}

/** The provider contract for streaming AI generation. */
interface AiGenerationProvider {
    val id: String
    fun buildStreamRequest(prompt: String, model: AiModelConfig): HttpRequest
    fun parseChunk(raw: String): AiStreamChunk?

    /** Cold, cancellable stream: emits text deltas and stops on [done]. */
    fun generate(prompt: String, model: AiModelConfig, transport: AiStreamTransport): Flow<String> = flow {
        if (!model.isUsable()) return@flow
        val request = buildStreamRequest(prompt, model)
        // takeWhile stops the upstream collection entirely at [DONE] — a
        // `return@collect` would only skip that one chunk and keep emitting.
        transport.stream(request).takeWhile { chunk ->
            if (!coroutineContext.isActive) throw CancellationException("AI generation cancelled")
            !chunk.done
        }.collect { chunk ->
            if (!coroutineContext.isActive) throw CancellationException("AI generation cancelled")
            if (chunk.text.isNotEmpty()) emit(chunk.text)
        }
    }
}

/** OpenAI-compatible SSE provider (the wire protocol named in the spec). */
class OpenAiStreamProvider(override val id: String = "openai") : AiGenerationProvider {
    override fun buildStreamRequest(prompt: String, model: AiModelConfig): HttpRequest {
        val body = MiniJson.body(
            "model" to model.modelId,
            "stream" to true,
            "messages" to listOf(mapOf("role" to "user", "content" to prompt)),
        )
        return HttpRequest(
            method = "POST",
            url = "${model.normalizedEndpoint()}/chat/completions",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Authorization" to "Bearer ${model.apiKey}",
            ),
            body = body,
        )
    }

    override fun parseChunk(raw: String): AiStreamChunk? {
        val line = raw.trim()
        if (line.isEmpty()) return null
        if (line == "data: [DONE]") return AiStreamChunk("", done = true)
        val payload = line.removePrefix("data:").trim()
        val json = MiniJson.parse(payload) ?: return null
        val delta = json.stringAt("choices", 0, "delta", "content")
        return if (delta == null) null else AiStreamChunk(delta.replace("<think>", "").replace("</think>", ""))
    }
}

/** Factory — the single sanctioned way to obtain a generation provider. */
interface AiGenerationProviderFactory {
    fun create(id: String): AiGenerationProvider?
    fun available(): List<String>
}

class DefaultAiGenerationProviderFactory(
    private val providers: List<AiGenerationProvider>,
) : AiGenerationProviderFactory {
    override fun available(): List<String> = providers.map { it.id }
    override fun create(id: String): AiGenerationProvider? = providers.firstOrNull { it.id == id }
}
