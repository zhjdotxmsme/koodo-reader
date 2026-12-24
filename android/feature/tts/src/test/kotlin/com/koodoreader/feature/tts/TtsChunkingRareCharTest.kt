package com.koodoreader.feature.tts

import com.koodoreader.core.common.Utf16Clusters
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsChunkingRareCharTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `hard split on unbroken CJK paragraph never splits surrogate pairs`() {
        val text = ("甲乙" + cp(0x20000) + cp(0x30EDE) + "丙丁戊" + cp(0x20BB7)).repeat(30)
        val batches = TtsChunking.split(text, maxParagraphs = 1000, maxChars = 37)
        assertTrue("long paragraph must be split into multiple batches", batches.size > 2)
        for (b in batches) {
            assertTrue("TTS batch must not contain unpaired surrogate: ${b.text}", Utf16Clusters.hasOnlyWellFormedSurrogates(b.text))
        }
        assertFalse(batches.any { it.text.endsWith("�") || it.text.startsWith("�") })
    }
}
