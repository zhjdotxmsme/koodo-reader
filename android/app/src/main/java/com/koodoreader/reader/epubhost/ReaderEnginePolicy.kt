package com.koodoreader.reader.epubhost

/**
 * Which reflow path NativeEpubScreen takes.
 *
 * Default is the visible foliate-js WebView. `-Preader=canvas` (see
 * [com.koodoreader.reader.BuildConfig.READER_ENGINE]) uses
 * [com.koodoreader.reader.reader.NativeTextReaderScreen] + [ChapterLoader]
 * (legacy [ReaderSessionFactory] Canvas remains for non–chapter-loader rollback builds).
 */
object ReaderEnginePolicy {

    const val FOLIATE = "foliate"
    const val CANVAS = "canvas"

    /**
     * Formats that are native-only (Android Kotlin reads them; foliate-js / the
     * desktop kookit engine does not). They must always route to the native
     * [ChapterLoader] path regardless of the `-Preader` switch.
     */
    private val NATIVE_ONLY: Set<String> = setOf("chm")

    fun useFoliate(format: String?, engine: String = FOLIATE): Boolean =
        engine != CANVAS &&
            (format == null || (format.lowercase() !in NATIVE_ONLY && FoliateFormats.usesHost(format)))

    /** Canvas path: [ChapterLoader] + [com.koodoreader.reader.reader.NativeTextReaderScreen]. */
    fun useChapterLoaderCanvas(format: String?, engine: String = FOLIATE): Boolean {
        val ext = format?.trim()?.lowercase() ?: return false
        if (ext in NATIVE_ONLY) return true
        if (useFoliate(format, engine)) return false
        if (engine != CANVAS) return false
        return ext in ReaderSessionFactory.formats
    }
}
