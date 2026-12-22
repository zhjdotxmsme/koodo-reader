package com.koodoreader.engine.layout.page

/**
 * 分页引擎输出的一页抽象。
 *
 * 注意：策略 A（WebView）下分页由浏览器异步完成，[PageEngine.layout]
 * 返回空列表；策略 B（原生）下返回真实的单章页列表。
 */
data class Page(
    /** 本章内的 0-based 页序号。 */
    val index: Int,
    /** 本章 href，用于持久化进度时防止跨章漂移。 */
    val chapterHref: String,
    /** spine 中的 0-based 章节索引。 */
    val sectionIndex: Int,
    /** 本章起始 CFI（如果引擎可提供）。 */
    val startCfi: String?,
    /** 本章内进度 fraction（0..1）。 */
    val fraction: Float,
)
