package com.koodoreader.reader.reader

import com.koodoreader.core.importer.EpubChapterLoader
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.engine.mobi.MobiParser
import com.koodoreader.engine.text.CharsetDetector
import com.koodoreader.engine.text.FileTextSource
import com.koodoreader.engine.text.StreamingTextIndex
import com.koodoreader.engine.text.TextChapterLoader
import java.io.File

object FormatChapterLoaders {

    /**
     * Opens a [ChapterLoader]. [onIndexingProgress] (0f..1f) receives coarse
     * progress of the TXT/MD streaming index build — the only open path long
     * enough to warrant a progress display.
     */
    fun open(
        format: String,
        file: File,
        onIndexingProgress: ((Float) -> Unit)? = null,
        context: android.content.Context? = null,
    ): ChapterLoader =
        when (format.lowercase()) {
            "epub" -> EpubChapterLoader.open(file)
            "txt", "md", "markdown" -> {
                val source = FileTextSource(file)
                val guess = CharsetDetector.detect(source)
                // D-EDIT-01: the user's custom title regex, if configured;
                // blank falls back to the built-in rules inside the engine.
                val options = StreamingTextIndex.Options(
                    parserRegex = context?.let {
                        com.koodoreader.reader.shell.TxtChapterRules(it).parserRegex
                    }.orEmpty(),
                )
                val index = StreamingTextIndex(source, guess, options)
                    .buildIndex(onProgress = onIndexingProgress)
                TextChapterLoader.open(source, index)
            }
            "mobi", "azw", "azw3" -> {
                val book = MobiParser.parse(file)
                    ?: throw IllegalArgumentException("Cannot parse MOBI: ${file.path}")
                MobiChapterLoader(book)
            }
            "fb2" -> Fb2ChapterLoader.open(file)
            "docx" -> DocxChapterLoader.open(file)
            "chm" -> ChmChapterLoader.open(file)
            "html", "htm", "xhtml", "xml", "mhtml", "mht" -> WebChapterLoader.open(file)
            else -> throw IllegalArgumentException("Unsupported text format: $format")
        }
}
