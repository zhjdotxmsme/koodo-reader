package com.koodoreader.reader.epubhost

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderEnginePolicyTest {

    @Test
    fun `default engine hosts reflowable formats`() {
        assertTrue(ReaderEnginePolicy.useFoliate("epub"))
        assertTrue(ReaderEnginePolicy.useFoliate("txt"))
        assertTrue(ReaderEnginePolicy.useFoliate("azw3"))
        assertFalse(ReaderEnginePolicy.useFoliate("pdf"))
        assertFalse(ReaderEnginePolicy.useFoliate("cbz"))
        // CHM is native-only: never foliate, always chapter-loader.
        assertFalse(ReaderEnginePolicy.useFoliate("chm"))
        assertFalse(ReaderEnginePolicy.useFoliate("chm", ReaderEnginePolicy.CANVAS))
    }

    @Test
    fun `metadata loading never enters the legacy canvas branch`() {
        assertTrue(ReaderEnginePolicy.useFoliate(null))
        assertFalse(ReaderEnginePolicy.useChapterLoaderCanvas(null))
    }

    @Test
    fun `canvas engine flag rolls reflowable books back to the factory`() {
        assertFalse(ReaderEnginePolicy.useFoliate("epub", ReaderEnginePolicy.CANVAS))
        assertFalse(ReaderEnginePolicy.useFoliate("txt", ReaderEnginePolicy.CANVAS))
        assertTrue(ReaderEnginePolicy.useFoliate("epub", ReaderEnginePolicy.FOLIATE))
    }

    @Test
    fun `canvas engine uses chapter loader path for reflowable imports`() {
        assertTrue(ReaderEnginePolicy.useChapterLoaderCanvas("epub", ReaderEnginePolicy.CANVAS))
        assertFalse(ReaderEnginePolicy.useChapterLoaderCanvas("epub", ReaderEnginePolicy.FOLIATE))
        assertFalse(ReaderEnginePolicy.useChapterLoaderCanvas("pdf", ReaderEnginePolicy.CANVAS))
        // CHM routes to chapter loader even on the default foliate engine.
        assertTrue(ReaderEnginePolicy.useChapterLoaderCanvas("chm", ReaderEnginePolicy.FOLIATE))
        assertTrue(ReaderEnginePolicy.useChapterLoaderCanvas("chm", ReaderEnginePolicy.CANVAS))
    }
}
