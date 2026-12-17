package com.koodoreader.engine.annotate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * P0-6 item 4: a long press must start a selection at a WORD, which for CJK
 * (no spaces) needs a segmentation rule; and a selection can be extended to
 * the sentence / paragraph.
 */
class WordSegmentationTest {

    // ── script classification ─────────────────────────────────────────────

    @Test
    fun `scripts are classified correctly`() {
        assertEquals(WordSegmentation.Script.CJK, WordSegmentation.scriptOf('书'))
        assertEquals(WordSegmentation.Script.CJK, WordSegmentation.scriptOf('一'))
        assertEquals(WordSegmentation.Script.KANA, WordSegmentation.scriptOf('あ'))
        assertEquals(WordSegmentation.Script.KANA, WordSegmentation.scriptOf('カ'))
        assertEquals(WordSegmentation.Script.HANGUL, WordSegmentation.scriptOf('한'))
        assertEquals(WordSegmentation.Script.LATIN, WordSegmentation.scriptOf('a'))
        assertEquals(WordSegmentation.Script.DIGIT, WordSegmentation.scriptOf('7'))
        assertEquals(WordSegmentation.Script.SPACE, WordSegmentation.scriptOf(' '))
        assertEquals(WordSegmentation.Script.SPACE, WordSegmentation.scriptOf('\n'))
    }

    @Test
    fun `punctuation is its own script`() {
        assertEquals(WordSegmentation.Script.PUNCTUATION, WordSegmentation.scriptOf(','))
        assertEquals(WordSegmentation.Script.PUNCTUATION, WordSegmentation.scriptOf('。'))
        assertEquals(WordSegmentation.Script.PUNCTUATION, WordSegmentation.scriptOf('！'))
        assertEquals(WordSegmentation.Script.PUNCTUATION, WordSegmentation.scriptOf('（'))
    }

    // ── segmentation ──────────────────────────────────────────────────────

    @Test
    fun `a latin sentence splits on spaces`() {
        val words = WordSegmentation.segment("hello world")
        assertEquals(
            listOf("hello", " ", "world"),
            words.map { "hello world".substring(it.start, it.end) },
        )
    }

    @Test
    fun `a cjk run is one word`() {
        // No spaces: the run is contiguous, and without a dictionary we must
        // not invent sub-word splits.
        val words = WordSegmentation.segment("春眠不觉晓")
        assertEquals(1, words.size)
        assertEquals(0, words[0].start)
        assertEquals(5, words[0].end)
        assertEquals(WordSegmentation.Script.CJK, words[0].script)
    }

    @Test
    fun `mixed cjk and latin splits at the script boundary`() {
        val text = "使用Kotlin开发"
        val words = WordSegmentation.segment(text)
        assertEquals(
            listOf("使用", "Kotlin", "开发"),
            words.map { text.substring(it.start, it.end) },
        )
    }

    @Test
    fun `a number inside cjk is its own run`() {
        val text = "第3章"
        val words = WordSegmentation.segment(text)
        assertEquals(listOf("第", "3", "章"), words.map { text.substring(it.start, it.end) })
    }

    @Test
    fun `punctuation always breaks a run`() {
        val text = "你好，世界"
        val words = WordSegmentation.segment(text)
        assertEquals(listOf("你好", "，", "世界"), words.map { text.substring(it.start, it.end) })
    }

    @Test
    fun `segmentation covers every character exactly once`() {
        val text = "Hello, 世界! 这是2024年。\nSecond line."
        val words = WordSegmentation.segment(text)
        var cursor = 0
        words.forEach { w ->
            assertEquals(cursor, w.start, "runs must be contiguous with no gaps")
            assertTrue(w.end > w.start, "a run must not be empty")
            cursor = w.end
        }
        assertEquals(text.length, cursor, "segmentation must cover the whole string")
        assertEquals(text.length, words.sumOf { it.length })
    }

    @Test
    fun `empty text yields no runs`() {
        assertTrue(WordSegmentation.segment("").isEmpty())
    }

    // ── wordAt: what a long press selects ─────────────────────────────────

    @Test
    fun `a press inside a latin word selects that word`() {
        val text = "hello world"
        val word = WordSegmentation.wordAt(text, 2)!!
        assertEquals("hello", text.substring(word.start, word.end))
    }

    @Test
    fun `a press inside a cjk run selects the whole run`() {
        val text = "春眠不觉晓"
        val word = WordSegmentation.wordAt(text, 2)!!
        assertEquals(text, text.substring(word.start, word.end))
    }

    @Test
    fun `a press on a latin word inside cjk selects only the latin word`() {
        val text = "使用Kotlin开发"
        val word = WordSegmentation.wordAt(text, 3)!!
        assertEquals("Kotlin", text.substring(word.start, word.end))
    }

    @Test
    fun `a press on whitespace falls through to a neighbouring word`() {
        val text = "hello world"
        // Offset 5 is the space; it must never be selected on its own.
        val word = WordSegmentation.wordAt(text, 5)!!
        assertFalse(word.script == WordSegmentation.Script.SPACE)
        assertTrue(text.substring(word.start, word.end).isNotBlank())
    }

    @Test
    fun `a press on punctuation selects just the mark`() {
        val text = "你好，世界"
        val word = WordSegmentation.wordAt(text, 2)!!
        assertEquals("，", text.substring(word.start, word.end))
    }

    @Test
    fun `wordAt is null outside the text`() {
        assertNull(WordSegmentation.wordAt("abc", -1))
        assertNull(WordSegmentation.wordAt("abc", 3))
        assertNull(WordSegmentation.wordAt("", 0))
    }

    @Test
    fun `wordAt is stable across every offset of a word`() {
        val text = "hello world"
        val first = WordSegmentation.wordAt(text, 0)!!
        (1..4).forEach { offset ->
            val word = WordSegmentation.wordAt(text, offset)!!
            assertEquals(first.start, word.start)
            assertEquals(first.end, word.end)
        }
    }

    // ── sentenceRange ─────────────────────────────────────────────────────

    @Test
    fun `extending to a sentence captures the whole sentence`() {
        val text = "First one. Second one. Third."
        val (start, end) = WordSegmentation.sentenceRange(text, 13, 18)
        assertEquals("Second one.", text.substring(start, end))
    }

    @Test
    fun `extending to a sentence includes the terminator`() {
        val text = "Hello world. Bye."
        val (start, end) = WordSegmentation.sentenceRange(text, 0, 5)
        assertEquals("Hello world.", text.substring(start, end))
    }

    @Test
    fun `cjk sentence terminators end a sentence`() {
        val text = "第一句。第二句。第三句。"
        val (start, end) = WordSegmentation.sentenceRange(text, 4, 6)
        assertEquals("第二句。", text.substring(start, end))
    }

    @Test
    fun `sentence range never inverts`() {
        val text = "Some text here"
        val (start, end) = WordSegmentation.sentenceRange(text, 8, 2)
        assertTrue(start <= end, "range must not invert (got $start..$end)")
    }

    @Test
    fun `sentence range handles the text edges`() {
        val text = "Only one sentence"
        val (start, end) = WordSegmentation.sentenceRange(text, 0, 4)
        assertEquals(0, start)
        assertEquals(text.length, end)
    }

    @Test
    fun `sentence range of empty text is empty`() {
        assertEquals(0 to 0, WordSegmentation.sentenceRange("", 0, 0))
    }

    @Test
    fun `sentence range clamps out-of-bounds input`() {
        val text = "Short."
        val (start, end) = WordSegmentation.sentenceRange(text, -5, 999)
        assertTrue(start >= 0)
        assertTrue(end <= text.length)
        assertTrue(start <= end)
    }

    // ── paragraphRange ────────────────────────────────────────────────────

    @Test
    fun `extending to a paragraph captures the whole paragraph`() {
        val text = "Para one.\n\nPara two here.\n\nPara three."
        val (start, end) = WordSegmentation.paragraphRange(text, 13, 17)
        assertEquals("Para two here.", text.substring(start, end))
    }

    @Test
    fun `paragraph range of a single paragraph is the whole text`() {
        val text = "Just one paragraph"
        val (start, end) = WordSegmentation.paragraphRange(text, 5, 8)
        assertEquals(0, start)
        assertEquals(text.length, end)
    }

    @Test
    fun `paragraph range never inverts`() {
        val text = "a\n\nb"
        val (start, end) = WordSegmentation.paragraphRange(text, 4, 1)
        assertTrue(start <= end)
    }

    @Test
    fun `paragraph range of empty text is empty`() {
        assertEquals(0 to 0, WordSegmentation.paragraphRange("", 0, 0))
    }

    // ── the selection never becomes empty when growing ────────────────────

    @Test
    fun `growing a selection never shrinks it`() {
        val text = "First sentence. Second sentence. Third."
        val from = 3
        val to = 9
        val (sStart, sEnd) = WordSegmentation.sentenceRange(text, from, to)
        assertTrue(sStart <= from, "sentence start must not move right of the selection")
        assertTrue(sEnd >= to, "sentence end must not move left of the selection")
        val (pStart, pEnd) = WordSegmentation.paragraphRange(text, from, to)
        assertTrue(pStart <= from)
        assertTrue(pEnd >= to)
    }

    @Test
    fun `a word from wordAt is always non-blank`() {
        val text = "hello, 世界! 2024年"
        (0 until text.length).forEach { offset ->
            val word = WordSegmentation.wordAt(text, offset)
            assertNotNull(word, "every offset must resolve to a run")
            assertTrue(
                text.substring(word!!.start, word.end).isNotBlank(),
                "offset $offset resolved to a blank run",
            )
        }
    }
}
