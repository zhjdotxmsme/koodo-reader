package com.koodoreader.engine.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.charset.Charset

class Gb18030CharsetTest {

    private val gb18030: Charset = Charset.forName("GB18030")

    private fun cp(v: Int): String = String(Character.toChars(v))

    private val rareChars: String = cp(0x20000) + cp(0x20BB7) + cp(0x30EDE) + cp(0x2A6A5) + "䶮"

    private fun sampleText(): String {
        val sb = StringBuilder()
        sb.append("第一章 开篇\n")
        for (i in 0 until 160) {
            sb.append("这是普通的简体中文正文句子，用来凑足统计样本长度并跨过四千字节探针边界。")
            sb.append(rareChars)
            sb.append("甲乙丙丁，EBCDEFG123456。\n")
        }
        sb.append("第二章 再会\n生僻字收尾：").append(rareChars).append("\n")
        return sb.toString()
    }

    @Test
    fun `Charset forName GB18030 round-trips Ext B and Ext G code points on JDK`() {
        val bytes = rareChars.toByteArray(gb18030)
        val decoded = String(bytes, gb18030)
        assertEquals(rareChars, decoded, "GB18030 round trip must preserve all supplementary rare code points")
        assertEquals(4, cp(0x20000).toByteArray(gb18030).size, "U+20000 must encode to 4 bytes in GB18030")
    }

    @Test
    fun `detector identifies GB18030 four-byte TXT before GBK scoring`() {
        val text = sampleText()
        val bytes = text.toByteArray(gb18030)
        val guess = CharsetDetector.detect(bytes)
        assertEquals(Charsets.GB18030, guess.charset, "guess reasons: ${guess.reasons}")
        val decoded = TextDecoder.decode(bytes, guess)
        assertTrue(decoded.contains(rareChars), "decoded text must preserve rare Ext B / Ext G chars")
        assertFalse(decoded.contains('�'), "decoded text must not contain U+FFFD replacement chars")
    }

    @Test
    fun `detector recognises GB18030 even when sample shorter than legacy minimum`() {
        // Few Chinese chars (<24 bytes legacy bar) plus one 4-byte sequence.
        val text = "姓名" + cp(0x20000)
        val bytes = text.toByteArray(gb18030)
        val st = CharsetDetector.analyzeGb18030Structure(bytes)
        assertTrue(st.fourByteCount >= 1, "structure analyser must see the 4-byte sequence")
        assertEquals(0, st.invalidCount, "structure analyser must report zero invalid steps")
        val guess = CharsetDetector.detect(bytes)
        assertEquals(Charsets.GB18030, guess.charset)
        assertEquals(text, TextDecoder.decode(bytes, guess))
    }

    @Test
    fun `plain GBK text is still detected as GBK not GB18030`() {
        val text = "第二章 普通简体中文字符，没有扩充区四字节生僻字。中国文学常见内容测试。".repeat(30)
        val bytes = text.toByteArray(Charset.forName("GBK"))
        val guess = CharsetDetector.detect(bytes)
        assertEquals("GBK", guess.charset.uppercase(), "plain GBK must not be misclassified as GB18030; reasons=${guess.reasons}")
    }

    @Test
    fun `UTF-8 text containing Ext B is still detected as UTF-8 first`() {
        val text = sampleText()
        val bytes = text.toByteArray(Charsets.UTF_8.let { java.nio.charset.StandardCharsets.UTF_8 })
        assertEquals(Charsets.UTF_8, CharsetDetector.detect(bytes).charset)
    }

    @Test
    fun `StreamingTextIndex with non-multiple-of-4 window preserves GB18030 text across windows`() {
        val text = sampleText()
        val bytes = text.toByteArray(gb18030)
        val source = ByteArrayTextSource(bytes)
        val guess = CharsetDetector.detect(bytes)
        assertEquals(Charsets.GB18030, guess.charset)
        val options = StreamingTextIndex.Options.Default.copy(windowBytes = 4099)
        val index = StreamingTextIndex(source, guess, options).buildIndex()
        val loader = TextChapterLoader.open(source, index)
        val chapters = loader.descriptors()
        assertTrue(chapters.isNotEmpty(), "index must produce chapters")
        val joined = chapters.joinToString("\n") { desc ->
            val item = loader.load(desc.id, disableAuthorCss = true)
            item.blocks.joinToString("\n") { b -> b.text }
        }
        assertFalse(joined.contains('�'), "indexed chapter text must not contain U+FFFD at window boundaries")
        assertTrue(joined.contains(cp(0x20000)), "chapter text must contain U+20000")
        assertTrue(joined.contains(cp(0x30EDE)), "chapter text must contain U+30EDE")
    }
}
