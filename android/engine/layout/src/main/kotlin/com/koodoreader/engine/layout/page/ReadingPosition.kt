package com.koodoreader.engine.layout.page

/**
 * 当前阅读位置。
 *
 * 所有持久化字段必须包含 [chapterHref]，防止章节重排或重打包后
 * sectionIndex 漂移导致定位错误。
 */
data class ReadingPosition(
    val chapterHref: String,
    val sectionIndex: Int,
    val fraction: Float,
    val cfi: String?,
)
