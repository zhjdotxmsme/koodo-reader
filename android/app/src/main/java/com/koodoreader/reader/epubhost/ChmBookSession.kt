package com.koodoreader.reader.epubhost

import com.koodoreader.engine.chm.ChmDocument
import com.koodoreader.engine.layout.LayoutLine
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.TextMeasurer
import java.io.File

/**
 * CHM（Compiled HTML Help）→ 分页结果的会话（P0-2 补强卡）。
 *
 * `:engine:chm` 解析 ITSF/ITSP 目录并解压 LZX 段，把 topic 扁平化为
 * [com.koodoreader.engine.layout.TextBlock]；这里与 FB2/DOCX 一样，直接
 * 委托 [PagedDocumentSession.create] 完成分页/CFI 统一管线。
 */
class ChmBookSession private constructor(
    private val paged: PagedDocumentSession,
) : ReaderSession {

    override val pageCount: Int get() = paged.pageCount
    override val chapterCount: Int get() = paged.chapterCount

    override fun pageLines(page: Int): List<LayoutLine> = paged.pageLines(page)
    override fun cfiForPage(page: Int): String? = paged.cfiForPage(page)
    override fun pageForCfi(cfi: String): Int? = paged.pageForCfi(cfi)
    override fun pageOfChapter(chapterOrder: Int): Int = paged.pageOfChapter(chapterOrder)
    override fun chapterLabel(chapterOrder: Int): String = paged.chapterLabel(chapterOrder)
    override fun chapterText(chapterOrder: Int): String = paged.chapterText(chapterOrder)
    override fun layoutResult() = paged.layoutResult()
    override fun close() {}

    companion object {

        fun supportsExtension(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() == "chm"

        fun open(
            file: File,
            viewportWidthPx: Float,
            viewportHeightPx: Float,
            measurer: TextMeasurer,
            options: PaginatorOptions = PaginatorOptions(),
        ): ChmBookSession {
            val result = ChmDocument.fromFile(file)
            val chapters = result.chapters.mapIndexed { index, chapter ->
                PagedDocumentSession.Chapter(
                    index = index,
                    label = chapter.title?.takeIf { it.isNotBlank() }
                        ?: file.name.substringBeforeLast('.'),
                    blocks = chapter.blocks,
                )
            }
            val paged = PagedDocumentSession.create(
                chapters = chapters,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx,
                measurer = measurer,
                options = options,
            )
            return ChmBookSession(paged)
        }
    }
}
