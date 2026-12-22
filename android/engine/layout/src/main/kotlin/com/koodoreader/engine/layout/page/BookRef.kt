package com.koodoreader.engine.layout.page

/**
 * 分页引擎需要的轻量书籍引用。
 *
 * 不依赖解析模块的具体 [ParsedBook]，以便 engine:layout 保持纯 JVM。
 */
interface BookRef {
    /** 书籍唯一标识，用于进度/缓存键。 */
    val identifier: String
    /** spine 章节总数。 */
    val chapterCount: Int
}

/**
 * 轻量章节引用，用于 [PageEngine.layout] 指定待分页章节。
 */
data class ChapterRef(
    val id: String,
    val href: String,
    val title: String? = null,
    val sectionIndex: Int = 0,
) : BookRef {
    override val identifier: String get() = href
    override val chapterCount: Int get() = 1
}

/** 简单 [BookRef] 实现。 */
data class SimpleBookRef(
    override val identifier: String,
    override val chapterCount: Int,
) : BookRef
