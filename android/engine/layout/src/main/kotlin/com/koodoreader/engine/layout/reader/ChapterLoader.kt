package com.koodoreader.engine.layout.reader

import com.koodoreader.engine.layout.SpineItem

data class ChapterDescriptor(
    val id: String,
    val title: String?,
    val level: Int,
    val charCount: Int,
)

interface ChapterLoader : AutoCloseable {
    fun descriptors(): List<ChapterDescriptor>

    /**
     * Load one chapter as a [SpineItem].
     *
     * @param id chapter id from [descriptors].
     * @param disableAuthorCss if true, the loader should strip author CSS
     *   and return plain-structure text. Loaders that do not parse CSS
     *   can ignore this flag.
     */
    fun load(id: String, disableAuthorCss: Boolean = false): SpineItem

    override fun close()
}
