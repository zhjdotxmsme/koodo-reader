package com.koodoreader.core.importer

import com.koodoreader.engine.chm.ChmDocument
import com.koodoreader.engine.chm.ChmFormatException
import java.io.File

/**
 * CHM（Compiled HTML Help）解析器，P0-2 补强卡。
 *
 * CHM 是一棵由 `.hhc` sitemap 组织起来的 HTML topic 树。`:engine:chm`
 * 负责容器（ITSF/ITSP 目录 + LZX 压缩段，纯 Kotlin，无 7-Zip-JBinding）
 * 和 topic → `TextBlock` 的扁平化；这里把它的产出装进统一的
 * [ParsedBook]：
 *
 *  - **章** = 一个 topic（`.hhc` 顺序优先，与阅读器侧
 *    `ChmChapterLoader` 的章节划分严格一致）；
 *  - **目录** = `.hhc` 的层级条目（字符偏移跨章拼接文本计算，与
 *    FB2/DOCX/HTML 的目录寻址一致）；`.hhc` 缺失时回退为「一章一节」；
 *  - **书名** = `.hhc` 首条 → 首章 `<title>` → 文件名。
 *
 * 桌面端没有 CHM 解析器，所以本格式是 Android 原生轨独有——桌面导入
 * 白名单（`src/utils/common.ts`）刻意不含 `.chm`，
 * `scripts/check-import-rules.js` 的 NATIVE_ONLY 记录了这个不对称。
 */
object ChmBookParser : BookParser {

    override fun supports(format: BookFormat): Boolean = format == BookFormat.CHM

    override fun parse(file: File): ParseResult {
        if (!file.isFile) return ParseResult.Failure(ParseError.CORRUPTED)
        val result = try {
            ChmDocument.fromFile(file)
        } catch (e: ChmFormatException) {
            return ParseResult.Failure(ParseError.CORRUPTED)
        } catch (e: Exception) {
            return ParseResult.Failure(ParseError.UNKNOWN)
        }

        if (result.chapters.isEmpty() ||
            result.chapters.all { it.blocks.isEmpty() }
        ) {
            return ParseResult.Failure(ParseError.EMPTY)
        }

        // 跨章拼接文本的章起始偏移（目录寻址与 FB2/DOCX 一致）。
        val chapterStart = IntArray(result.chapters.size + 1)
        for ((i, ch) in result.chapters.withIndex()) {
            chapterStart[i + 1] = chapterStart[i] + ch.blocks.sumOf { it.text.length }
        }

        val toc: List<TocItem> = if (result.toc.isNotEmpty()) {
            result.toc.map { entry ->
                val start = chapterStart[entry.chapterIndex]
                val end = chapterStart[entry.chapterIndex + 1]
                TocItem(
                    id = result.chapters[entry.chapterIndex].id,
                    title = entry.title,
                    level = entry.level,
                    startOffset = start,
                    endOffset = end,
                )
            }
        } else {
            result.chapters.mapIndexed { i, ch ->
                TocItem(
                    id = ch.id,
                    title = ch.title?.ifBlank { null } ?: "第 ${i + 1} 节",
                    level = 1,
                    startOffset = chapterStart[i],
                    endOffset = chapterStart[i + 1],
                )
            }
        }

        return ParseResult.Success(
            ParsedBook(
                metadata = BookMetadata(
                    name = result.title ?: BookRules.bookNameFromFile(file.name),
                    author = null,
                    description = null,
                    publisher = null,
                ),
                spine = result.chapters.map { it.id },
                toc = toc,
                resources = emptyMap(),
                format = BookFormat.CHM,
                chapterCount = result.chapters.size,
            ),
        )
    }
}
