package com.koodoreader.engine.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class StreamingTextIndexTest {

    private class RecordingSource(
        bytes: ByteArray,
        private val forbidReadAll: Boolean = false,
    ) : TextSource {
        private val delegate = ByteArrayTextSource(bytes)
        var bytesRead = 0L
        var readAllCalled = false

        override val length: Long get() = delegate.length

        override fun read(offset: Long, len: Int): ByteArray {
            val result = delegate.read(offset, len)
            bytesRead += result.size
            return result
        }

        override fun readAll(): ByteArray {
            readAllCalled = true
            if (forbidReadAll) throw AssertionError("readAll() must not be called")
            return delegate.readAll()
        }
    }

    private fun openIndex(
        source: RecordingSource,
        charset: String = "UTF-8",
        options: StreamingTextIndex.Options = StreamingTextIndex.Options.Default,
    ): TextChapterIndex =
        StreamingTextIndex(source, CharsetGuess(charset, 1.0), options).buildIndex()

    @Test
    fun `loading one chapter reads only its byte range`() {
        val text = "Preface\n\n第一章 开始\n正文A\n\n第二章 后续\n正文B"
        val source = RecordingSource(text.toByteArray(StandardCharsets.UTF_8), forbidReadAll = true)
        val index = openIndex(source)
        val loader = TextChapterLoader.open(source, index)
        // preface + 第一章 + 第二章（includePreface 默认开启）
        assertEquals(3, index.spans.size)

        source.bytesRead = 0
        val chapter = loader.load(loader.descriptors().last().id)

        assertTrue(source.bytesRead < source.length)
        assertFalse(source.readAllCalled)
        assertTrue(chapter.blocks.any { it.text.contains("正文B") })
    }

    @Test
    fun `gbk gb2312 and big5 chapters decode correctly`() {
        val text = "第一章\n正文甲\n\n第二章\n正文乙"
        for (name in listOf("GBK", "GB2312", "Big5")) {
            val source = RecordingSource(text.toByteArray(Charset.forName(name)))
            val index = openIndex(source, charset = name)
            assertEquals(2, index.spans.size, name)
            val loader = TextChapterLoader.open(source, index)
            val chapter = loader.load("c1")
            assertTrue(chapter.blocks.single().text.contains("正文乙"), name)
        }
    }

    @Test
    fun `utf8 sequences split across scan windows still decode`() {
        // Tiny windows force 3-byte CJK sequences to straddle scan boundaries.
        val options = StreamingTextIndex.Options(windowBytes = 7, pendingLineBytes = 64)
        val text = "第一章\n" + "汉".repeat(50) + "\n第二章\n" + "字".repeat(50)
        val source = RecordingSource(text.toByteArray(StandardCharsets.UTF_8), forbidReadAll = true)
        val index = openIndex(source, options = options)
        assertEquals(2, index.spans.size)
        val loader = TextChapterLoader.open(source, index)

        val first = loader.load("c0").blocks.single().text
        val second = loader.load("c1").blocks.single().text
        assertTrue(first.contains("汉".repeat(50)))
        assertTrue(second.contains("字".repeat(50)))
        assertFalse(first.contains(0xFFFD.toChar()))
        assertFalse(second.contains(0xFFFD.toChar()))
    }

    @Test
    fun `no title text is chunked into 5000 char spans without readAll`() {
        val text = "汉".repeat(12_000)
        val source = RecordingSource(text.toByteArray(StandardCharsets.UTF_8), forbidReadAll = true)
        val index = openIndex(source)

        assertEquals(3, index.spans.size)
        assertTrue(index.spans.all { it.synthesized })
        assertFalse(source.readAllCalled)

        val loader = TextChapterLoader.open(source, index)
        val joined = index.spans.joinToString("") { span ->
            loader.load(span.id).blocks.single().text
        }
        assertEquals(text, joined)
    }

    @Test
    fun `markdown headings become chapters with levels`() {
        val text = "# 第一章\n正文A\n\n## 第二节\n正文B"
        val source = RecordingSource(text.toByteArray(StandardCharsets.UTF_8), forbidReadAll = true)
        val index = openIndex(source)

        assertEquals(2, index.spans.size)
        assertEquals("第一章", index.spans[0].title)
        assertEquals(1, index.spans[0].level)
        assertEquals("第二节", index.spans[1].title)
        assertEquals(2, index.spans[1].level)
    }

    @Test
    fun `truncated utf8 tail does not crash`() {
        val bytes = "第一章\n正文".toByteArray(StandardCharsets.UTF_8)
        val source = RecordingSource(bytes.copyOf(bytes.size - 1))
        val index = openIndex(source)
        val loader = TextChapterLoader.open(source, index)

        val chapter = loader.load(index.spans.last().id)
        assertTrue(chapter.blocks.isNotEmpty())
    }

    @Test
    fun `single character book still indexes`() {
        val source = RecordingSource("A".toByteArray(StandardCharsets.UTF_8))
        val index = openIndex(source)
        assertEquals(1, index.spans.size)
        assertEquals(1, index.spans.single().charCount)
    }
    @Test
    fun `custom parser regex overrides the built-in title rules`() {
        // `^@` never matches any built-in title rule; the built-in Chinese title
        // line inside the text must be treated as body text, not a chapter break.
        val text = "@第一章 起点\n正文一\n第一章 内置规则本可匹配但不生效\n正文续\n@第二章 终点\n正文二"
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val source = RecordingSource(bytes)
        val index = openIndex(
            source,
            options = StreamingTextIndex.Options(parserRegex = "^@"),
        )
        assertEquals(2, index.spans.size, "expected exactly 2 custom chapters, got: ${index.spans}")
        assertEquals(listOf("@第一章 起点", "@第二章 终点"), index.spans.map { it.title })

        val loader = TextChapterLoader.open(source, index)
        assertTrue(loader.load("c0").blocks.joinToString("\n") { it.text }.contains("内置规则本可匹配但不生效"))
        assertTrue(loader.load("c1").blocks.joinToString("\n") { it.text }.contains("正文二"))

        // Sanity check: built-in rules on the same file DO match the 第一章 line.
        val builtinIndex = openIndex(RecordingSource(bytes))
        assertTrue(builtinIndex.spans.map { it.title }.any { it.contains("内置规则本可匹配") })
    }

    @Test
    fun `an invalid custom regex falls back to the built-in rules`() {
        val text = "Preface\n\n第一章 开始\n正文A\n\n第二章 后续\n正文B"
        val source = RecordingSource(text.toByteArray(StandardCharsets.UTF_8))
        val index = openIndex(source, options = StreamingTextIndex.Options(parserRegex = "["))
        assertEquals(3, index.spans.size, "invalid regex must fall back, not crash")
    }

    @Test
    fun `utf8 with and without BOM via real CharsetDetector never duplicates BOM offset`() {
        val text = "第一章 开始\n正文甲\n\n第二章 后续\n正文乙"

        // With UTF-8 BOM (EF BB BF): CharsetDetector returns bomLength = 3.
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(StandardCharsets.UTF_8)
        val bomSource = RecordingSource(bomBytes)
        val bomGuess = CharsetDetector.detect(bomBytes)
        assertEquals(3, bomGuess.bomLength)
        val bomIndex = StreamingTextIndex(bomSource, bomGuess).buildIndex()
        assertEquals(2, bomIndex.spans.size, "title on very first line must not emit a preface span")
        assertEquals(3L, bomIndex.spans[0].byteStart)
        assertEquals("第一章 开始", bomIndex.spans[0].title)
        assertEquals("第二章 后续", bomIndex.spans[1].title)
        val bomLoader = TextChapterLoader.open(bomSource, bomIndex)
        val ch0 = bomLoader.load("c0").blocks.joinToString("\n") { it.text }
        val ch1 = bomLoader.load("c1").blocks.joinToString("\n") { it.text }
        assertFalse(ch0.contains('\uFEFF'), "chapter 0 must not contain BOM character: $ch0")
        assertFalse(ch1.contains('\uFEFF'), "chapter 1 must not contain BOM character: $ch1")
        assertTrue(ch0.startsWith("第一章 开始"))
        assertTrue(ch1.startsWith("第二章 后续"), "chapter 1 must start with 第, got: $ch1")

        // Without BOM: CharsetDetector returns bomLength = 0, offsets from 0.
        val plainBytes = text.toByteArray(StandardCharsets.UTF_8)
        val plainSource = RecordingSource(plainBytes)
        val plainGuess = CharsetDetector.detect(plainBytes)
        assertEquals(0, plainGuess.bomLength)
        val plainIndex = StreamingTextIndex(plainSource, plainGuess).buildIndex()
        assertEquals(0L, plainIndex.spans[0].byteStart)
        val plainLoader = TextChapterLoader.open(plainSource, plainIndex)
        assertTrue(plainLoader.load("c1").blocks.joinToString("\n") { it.text }.startsWith("第二章 后续"))
    }

    @Test
    fun `utf16le and utf16be with BOM split on 2 byte aligned newlines only`() {
        // 「上」 is U+4E0A: LE bytes [0A, 4E], BE bytes [4E, 0A]. A raw 0x0A byte scan
        // splits right through this character. Odd windowBytes (5) also forces
        // window boundaries onto odd byte offsets unless alignment is enforced.
        val text = "第一章 标题\r\n上面有 上 字混排 English A\n第二章 后续\r\n正文乙 上"
        for ((charsetName, bom) in listOf(
            Pair("UTF-16LE", byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
            Pair("UTF-16BE", byteArrayOf(0xFE.toByte(), 0xFF.toByte())),
        )) {
            val bodyBytes = text.toByteArray(Charset.forName(charsetName))
            val bytes = bom + bodyBytes
            val source = RecordingSource(bytes)
            val guess = CharsetDetector.detect(bytes)
            assertEquals(charsetName, guess.charset)
            assertEquals(2, guess.bomLength)
            val options = StreamingTextIndex.Options(windowBytes = 5)
            val index = StreamingTextIndex(source, guess, options).buildIndex()

            assertEquals(2, index.spans.size, "$charsetName chapter count, spans=${index.spans}")
            assertEquals(2L, index.spans[0].byteStart)
            assertEquals("第一章 标题", index.spans[0].title)
            assertEquals("第二章 后续", index.spans[1].title)
            for (span in index.spans) {
                assertEquals(0L, (span.byteStart - 2L) % 2L, "$charsetName byteStart must be code-unit aligned")
                assertEquals(0L, (span.byteEnd - 2L) % 2L, "$charsetName byteEnd must be code-unit aligned")
            }

            val loader = TextChapterLoader.open(source, index)
            val ch0 = loader.load("c0").blocks.joinToString("\n") { it.text }
            val ch1 = loader.load("c1").blocks.joinToString("\n") { it.text }
            assertFalse(ch0.contains('\uFEFF'))
            assertFalse(ch1.contains('\uFEFF'))
            assertTrue(ch0.contains("上"), "$charsetName chapter 0 lost 上: $ch0")
            assertTrue(ch0.contains("English"), "$charsetName chapter 0 lost English: $ch0")
            assertTrue(ch1.startsWith("第二章 后续"), "$charsetName chapter 1 lost 第: $ch1")
            assertTrue(ch1.contains("正文乙 上"), "$charsetName chapter 1 lost tail 上: $ch1")
        }
    }
}
