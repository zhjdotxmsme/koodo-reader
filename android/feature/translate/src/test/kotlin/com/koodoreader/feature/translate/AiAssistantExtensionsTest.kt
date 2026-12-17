package com.koodoreader.feature.translate

import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiToolRegistryTest {

    @Test
    fun `current reading tool returns the chapter excerpt with a cap`() {
        val registry = AiToolRegistry.withCurrentReading { "第一章正文".repeat(10) }
        assertTrue(registry.names().contains(AiToolRegistry.CURRENT_READING))
        assertEquals("第一章正文第一章", registry.call(AiToolRegistry.CURRENT_READING, mapOf("maxChars" to "8")))
        assertEquals("第一章正文第一章正文第一章正文第一章正文第一章正文第一章正文第一章正文第一章正文第一章正文第一章正文", registry.call(AiToolRegistry.CURRENT_READING, emptyMap()))
        assertNull(registry.call("unknown_tool", emptyMap()))
    }

    @Test
    fun `definitions serialize as OpenAI tools`() {
        val registry = AiToolRegistry.withCurrentReading { "hi" }
        val json = registry.definitionsJson()
        assertTrue(json.contains("get_current_reading_content"))
        assertTrue(json.contains("\"type\":\"function\""))
        assertTrue(json.contains("maxChars"))
    }

    @Test
    fun `unregister removes a tool`() {
        val registry = AiToolRegistry.withCurrentReading { "hi" }
        registry.unregister(AiToolRegistry.CURRENT_READING)
        assertTrue(registry.names().isEmpty())
        assertNull(registry.call(AiToolRegistry.CURRENT_READING, emptyMap()))
    }
}

class AiPresetTest {

    @Test
    fun `presets produce non-empty prompts carrying the content`() {
        for (preset in AiPreset.entries) {
            val prompt = AiPresetPrompts.build(preset, "示例内容", "focus")
            assertTrue("$preset prompt must carry content", prompt.contains("示例内容"))
        }
    }

    @Test
    fun `preset keys round-trip`() {
        for (preset in AiPreset.entries) assertEquals(preset, AiPreset.fromKey(preset.key))
        assertNull(AiPreset.fromKey("unknown"))
    }
}

class SemanticSearchTest {

    @Test
    fun `local embedding is normalized and cosine is one for identical text`() {
        val v = LocalEmbedding.embed("hello world")
        assertEquals(1f, LocalEmbedding.cosine(v, v), 0.0001f)
        // A bag-of-buckets embedding is deterministic: identical text must
        // always produce the same vector (and thus cosine 1).
        val again = LocalEmbedding.embed("hello world")
        assertEquals(1f, LocalEmbedding.cosine(v, again), 0.0001f)
    }

    @Test
    fun `vector index ranks documents containing the query token highest`() {
        val index = VectorIndex()
        index.add("a", "fox")
        index.add("b", "a recipe for apple pie")
        val results = index.search("fox", topK = 2)
        assertEquals(2, results.size)
        // With only 64 hash buckets, unrelated short texts can collide; the
        // contract is that an exact token match scores 1.0.
        assertEquals("a", results[0].first.id)
        assertEquals(1f, results[0].second, 0.0001f)
    }

    @Test
    fun `re-adding an id replaces its vector`() {
        val index = VectorIndex()
        index.add("a", "fox")
        index.add("a", "apple")
        assertEquals(1, index.size())
        assertTrue(index.search("apple").first().first.id == "a")
    }
}

class LibraryCleanupPreviewTest {

    @Test
    fun `preview finds empty and duplicate titles`() {
        val suggestions = LibraryCleanupPreview.preview(
            listOf("1" to "  ", "2" to "Book A", "3" to "book  a", "4" to "Book B"),
        )
        assertEquals(2, suggestions.size)
        assertEquals("empty title", suggestions[0].reason)
        assertEquals("duplicate of 2", suggestions[1].reason)
        assertEquals("merge", suggestions[1].action)
    }
}

class NoteDedupTest {

    @Test
    fun `identical text and cfi collapse to the same fingerprint`() {
        val a = NoteDeduplication.fingerprint("  Hello   World ", "cfi/1")
        val b = NoteDeduplication.fingerprint("hello world", "cfi/1")
        assertEquals(a, b)
        assertNotEquals(a, NoteDeduplication.fingerprint("hello world", "cfi/2"))
    }

    @Test
    fun `newOnly filters out already-known notes`() {
        val candidate = "note text" to "cfi/1"
        val known = setOf(NoteDeduplication.fingerprint(candidate.first, candidate.second))
        assertTrue(NoteDeduplication.newOnly(known, listOf(candidate, "other" to "cfi/2")).size == 1)
    }
}

class AiStreamingTest {

    private class FakeStreamTransport(private val chunks: List<AiStreamChunk>) : AiStreamTransport {
        override fun stream(request: HttpRequest): Flow<AiStreamChunk> = flow {
            for (c in chunks) emit(c)
        }
    }

    private val model = AiModelConfig(endpoint = "https://api.openai.com/v1", apiKey = "KEY", modelId = "gpt-4")

    @Test
    fun `openai provider builds a streaming request`() {
        val provider = OpenAiStreamProvider()
        val req = provider.buildStreamRequest("hello", model)
        assertEquals("https://api.openai.com/v1/chat/completions", req.url)
        assertTrue(req.body!!.contains("\"stream\":true"))
        assertEquals("Bearer KEY", req.headers["Authorization"])
    }

    @Test
    fun `openai provider parses SSE deltas and done`() {
        val provider = OpenAiStreamProvider()
        assertEquals("Hi", provider.parseChunk("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}")?.text)
        assertTrue(provider.parseChunk("data: [DONE]")!!.done)
        assertNull(provider.parseChunk(""))
    }

    @Test
    fun `generation emits text deltas and stops at done`() = runBlocking {
        val provider = OpenAiStreamProvider()
        val transport = FakeStreamTransport(
            listOf(
                AiStreamChunk("Hel"),
                AiStreamChunk("lo"),
                AiStreamChunk("", done = true),
                AiStreamChunk("ignored"),
            ),
        )
        assertEquals(listOf("Hel", "lo"), provider.generate("hi", model, transport).toList())
    }

    @Test
    fun `generation can be cancelled mid-stream`() = runBlocking {
        val provider = OpenAiStreamProvider()
        val transport = object : AiStreamTransport {
            override fun stream(request: HttpRequest): Flow<AiStreamChunk> = flow {
                emit(AiStreamChunk("a"))
                kotlinx.coroutines.delay(10000)
                emit(AiStreamChunk("b"))
            }
        }
        val collected = mutableListOf<String>()
        val job = launch {
            try {
                provider.generate("hi", model, transport).toList(collected)
            } catch (_: kotlin.coroutines.cancellation.CancellationException) {
                // expected
            }
        }
        kotlinx.coroutines.delay(50)
        job.cancel()
        job.join()
        assertEquals(listOf("a"), collected)
    }

    @Test
    fun `factory is the only entry point`() {
        val factory = DefaultAiGenerationProviderFactory(listOf(OpenAiStreamProvider()))
        assertEquals(listOf("openai"), factory.available())
        assertNotNull(factory.create("openai"))
        assertNull(factory.create("unknown"))
    }
}
