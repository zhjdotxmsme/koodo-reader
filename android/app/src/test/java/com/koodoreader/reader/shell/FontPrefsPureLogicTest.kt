package com.koodoreader.reader.shell

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Pure-JVM tests for font preference id removal and font file selection helpers.
 * Avoids org.json / android.content runtime calls (Android stubs in unit tests).
 */
class FontPrefsPureLogicTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `removeFontIdFromList removes dead id and keeps others in order`() {
        val ids = listOf("A", "B", "A", "C")
        assertEquals(listOf("B", "C"), removeFontIdFromList(ids, "A"))
        assertEquals(listOf("A", "B", "A", "C"), removeFontIdFromList(ids, "Missing"))
        assertEquals(emptyList<String>(), removeFontIdFromList(listOf("A"), "A"))
        assertEquals(emptyList<String>(), removeFontIdFromList(emptyList(), "A"))
    }

    @Test
    fun `staleFontFilesForKey selects same-key files except the newly imported name`() {
        val ttf = File(tempDir, "Foo.ttf").apply { writeText("old") }
        val otf = File(tempDir, "Foo.otf").apply { writeText("new") }
        File(tempDir, "Foo.dir").mkdirs()
        File(tempDir, "FooBar.ttf").writeText("other key")
        File(tempDir, "Bar.ttf").writeText("other")

        val all = tempDir.listFiles()
        val staleForOtf = FontManager.staleFontFilesForKey(all, "Foo", otf.name)
        assertEquals(listOf("Foo.ttf"), staleForOtf.map { it.name })

        val staleForTtf = FontManager.staleFontFilesForKey(all, "Foo", ttf.name)
        assertEquals(listOf("Foo.otf"), staleForTtf.map { it.name })

        assertTrue(FontManager.staleFontFilesForKey(null, "Foo", ttf.name).isEmpty())
    }

    @Test
    fun `pickCustomFontFile prefers recorded extension then falls back to newest file`() {
        val ttf = File(tempDir, "Foo.ttf").apply { writeText("ttf") }
        val otf = File(tempDir, "Foo.otf").apply { writeText("otf") }
        assertTrue(ttf.setLastModified(1_700_000_000_000L))
        assertTrue(otf.setLastModified(1_700_000_100_000L))

        val candidates = listOf(otf, ttf)
        assertEquals("Foo.ttf", FontManager.pickCustomFontFile(candidates, "ttf")?.name)
        assertEquals("Foo.otf", FontManager.pickCustomFontFile(candidates, "OTF")?.name)
        assertEquals("Foo.otf", FontManager.pickCustomFontFile(candidates, "otf")?.name)

        // Preferred extension absent (e.g. desktop "custom" type) -> newest mtime fallback.
        assertEquals("Foo.otf", FontManager.pickCustomFontFile(candidates, "custom")?.name)
        assertEquals("Foo.otf", FontManager.pickCustomFontFile(candidates, null)?.name)
        assertEquals("Foo.otf", FontManager.pickCustomFontFile(candidates, "  ")?.name)

        assertTrue(ttf.setLastModified(1_700_000_200_000L))
        assertEquals("Foo.ttf", FontManager.pickCustomFontFile(candidates, null)?.name)

        // Non-files / nonexistent paths are ignored.
        assertNull(FontManager.pickCustomFontFile(listOf(File(tempDir, "missing.ttf")), "ttf"))
        assertNull(FontManager.pickCustomFontFile(emptyList(), "ttf"))
    }
}
