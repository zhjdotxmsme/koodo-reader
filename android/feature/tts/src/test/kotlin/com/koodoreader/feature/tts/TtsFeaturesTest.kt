package com.koodoreader.feature.tts

import org.junit.Assert.*
import org.junit.Test

class TtsChunkingTest {

    @Test
    fun `splits by paragraph count`() {
        val text = "P1\n\nP2\n\nP3\n\nP4"
        val batches = TtsChunking.split(text, maxParagraphs = 2, maxChars = 0)
        assertEquals(2, batches.size)
        assertEquals("P1\n\nP2", batches[0].text)
        assertEquals("P3\n\nP4", batches[1].text)
    }

    @Test
    fun `splits by character budget without exceeding it`() {
        val text = "A".repeat(100) + "\n\n" + "B".repeat(100)
        val batches = TtsChunking.split(text, maxParagraphs = 0, maxChars = 120)
        assertTrue(batches.size >= 2)
        assertTrue(batches.all { it.text.length <= 120 })
    }

    @Test
    fun `offsets point back into the chapter text`() {
        val text = "Hello world.\n\nSecond para."
        val batches = TtsChunking.split(text, maxParagraphs = 1, maxChars = 0)
        for (b in batches) {
            assertEquals(b.text, text.substring(b.charStart, b.charEnd))
        }
    }

    @Test
    fun `empty chapter yields no batches`() {
        assertTrue(TtsChunking.split("").isEmpty())
    }
}

class TtsMultiRoleTest {

    @Test
    fun `detects Chinese and western speakers`() {
        assertEquals("张三", TtsMultiRole.speakerOf("张三：你好"))
        assertEquals("Alice", TtsMultiRole.speakerOf("Alice: hi"))
        assertEquals("", TtsMultiRole.speakerOf("— 旁白开始"))
        assertNull(TtsMultiRole.speakerOf("这是一个普通段落。"))
    }

    @Test
    fun `the same speaker always gets the same voice`() {
        val lines = listOf("张三：你好", "旁白", "张三：再见", "李四：嗨", "张三：again")
        val assigned = TtsMultiRole.assign(lines, voicePoolSize = 3)
        val zhang = assigned.filter { it.speaker == "张三" }.map { it.voiceIndex }.distinct()
        assertEquals(1, zhang.size)
        assertNotEquals(assigned[1].voiceIndex, zhang[0]) // narration uses base
        assertNotEquals(assigned[3].voiceIndex, zhang[0]) // Li Si gets a different voice
    }

    @Test
    fun `a single-voice pool assigns everything to voice zero`() {
        val assigned = TtsMultiRole.assign(listOf("A: hi", "B: yo", "narration"), voicePoolSize = 1)
        assertTrue(assigned.all { it.voiceIndex == 0 })
    }
}

class TtsSleepTimerTest {

    @Test
    fun `arming and expiry are driven by the clock`() {
        var now = 1000L
        val timer = TtsSleepTimer { now }
        timer.armMinutes(10)
        assertEquals(600_000L, timer.remainingMs())
        assertFalse(timer.checkExpired())
        now += 600_000L
        assertTrue(timer.checkExpired())
        assertTrue(timer.checkExpired()) // latched
    }

    @Test
    fun `zero minutes cancels the timer`() {
        val timer = TtsSleepTimer { 0L }
        timer.armMinutes(5)
        timer.armMinutes(0)
        assertNull(timer.deadlineMs)
        assertEquals(-1L, timer.remainingMs())
    }

    @Test
    fun `chapter end stops or advances per configuration`() {
        val timer = TtsSleepTimer { 0L }
        assertEquals(TtsSleepTimer.Action.NEXT_CHAPTER, timer.onChapterFinished(remainingChapters = 3))
        timer.setStopAtChapterEnd(true)
        assertEquals(TtsSleepTimer.Action.STOP, timer.onChapterFinished(remainingChapters = 3))
        timer.setStopAtChapterEnd(false)
        assertEquals(TtsSleepTimer.Action.STOP, timer.onChapterFinished(remainingChapters = 0))
    }

    @Test
    fun `an expired timer stops at chapter end`() {
        var now = 0L
        val timer = TtsSleepTimer { now }
        timer.armMinutes(1)
        now += 60_000L
        assertEquals(TtsSleepTimer.Action.STOP, timer.onChapterFinished(remainingChapters = 5))
    }
}

class TtsHighlightFollowerTest {

    private fun blocks() = listOf(
        0 to "First line. ",
        1 to "Second line. ",
        2 to "Third line. ",
    )

    @Test
    fun `follows the utterance to the right block`() {
        val follower = TtsHighlightFollower.fromBlocks(blocks())
        assertEquals(0, follower.follow(TtsUtterance(0, "First line.", 0, 11)))
        assertEquals(1, follower.follow(TtsUtterance(1, "Second line.", 13, 25)))
        assertEquals(2, follower.follow(TtsUtterance(2, "Third line.", 27, 38)))
    }

    @Test
    fun `clears on idle`() {
        val follower = TtsHighlightFollower.fromBlocks(blocks())
        follower.follow(TtsUtterance(0, "First line.", 0, 11))
        assertEquals(0, follower.highlightedBlock)
        follower.clear()
        assertNull(follower.highlightedBlock)
        assertEquals(-1, follower.utteranceIndex)
    }

    @Test
    fun `an out-of-range utterance highlights nothing`() {
        val follower = TtsHighlightFollower.fromBlocks(blocks())
        assertNull(follower.follow(TtsUtterance(0, "x", 9999, 10000)))
    }
}
