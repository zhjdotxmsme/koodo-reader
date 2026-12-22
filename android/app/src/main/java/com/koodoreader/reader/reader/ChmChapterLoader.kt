package com.koodoreader.reader.reader

import com.koodoreader.engine.chm.ChmDocument
import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import java.io.File

/**
 * CHM → [ChapterLoader]；每个 HTML topic 对应一章（与 `ChmBookParser`
 * 的 spine 保持一致），目录由 `.hhc` 层级决定。
 */
class ChmChapterLoader(
    private val document: ChmDocument.Result,
) : ChapterLoader {

    override fun descriptors(): List<ChapterDescriptor> =
        document.chapters.mapIndexed { index, chapter ->
            val chars = chapter.blocks.sumOf { it.text.length }
            ChapterDescriptor(
                id = chapter.id,
                title = chapter.title?.takeIf { it.isNotBlank() } ?: "第 ${index + 1} 节",
                level = document.toc.firstOrNull { it.chapterIndex == index }?.level ?: 1,
                charCount = chars,
            )
        }

    override fun load(id: String, disableAuthorCss: Boolean): SpineItem {
        val index = document.chapters.indexOfFirst { it.id == id }
        require(index >= 0) { "unknown chapter id: $id" }
        val chapter = document.chapters[index]
        return SpineItem(index = index, href = chapter.id, blocks = chapter.blocks)
    }

    override fun close() = Unit

    companion object {
        fun open(file: File): ChmChapterLoader {
            val result = ChmDocument.fromFile(file)
            return ChmChapterLoader(result)
        }
    }
}
