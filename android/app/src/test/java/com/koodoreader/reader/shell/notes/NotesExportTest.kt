package com.koodoreader.reader.shell.notes

import com.koodoreader.engine.annotate.AnnotationKind
import com.koodoreader.engine.annotate.JsonValue
import com.koodoreader.engine.annotate.asArrayItems
import com.koodoreader.engine.annotate.asLong
import com.koodoreader.engine.annotate.asObject
import com.koodoreader.engine.annotate.asString
import com.koodoreader.engine.annotate.parseJson
import com.koodoreader.reader.shell.NoteListItem
import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotesExportTest {

    private fun sampleItems(): List<NoteListItem> = listOf(
        NoteListItem(
            key = "1700000000001",
            bookKey = "b1",
            kind = AnnotationKind.HIGHLIGHT,
            selectedText = "纯划线，带\"引号\"\n第二行",
            noteText = "",
            chapter = "第一章",
            percentage = "0.1",
            cfi = "epubcfi(/6/4)",
            date = "2026-12-23 10:15:00",
            tags = listOf("哲,学", "金句\""),
            color = 2L,
            chapterIndex = 1L,
        ),
        NoteListItem(
            key = "1700000000002",
            bookKey = "b1",
            kind = AnnotationKind.NOTE,
            selectedText = "带想法的划线原文",
            noteText = "我的想法：\n\"重点\"\\路径",
            chapter = "第二章",
            percentage = "0.25",
            cfi = "epubcfi(/6/8)",
            date = "2026-12-23 11:20:30",
            tags = listOf("想法", "心得"),
            color = 3L,
            chapterIndex = 2L,
        ),
        NoteListItem(
            key = "1700000000003",
            bookKey = "b1",
            kind = AnnotationKind.BOOKMARK,
            selectedText = "",
            noteText = "",
            label = "重要章节,别错过",
            chapter = "第三章",
            percentage = "0.5",
            cfi = null,
            chapterIndex = null,
        ),
        NoteListItem(
            key = "1700000000004",
            bookKey = "b2",
            kind = AnnotationKind.NOTE,
            selectedText = "",
            noteText = "纯想法无摘录\t控制\u0001符😀",
            chapter = "序",
            percentage = "0.02",
            cfi = null,
            date = "2026-12-22 09:00:00",
            chapterIndex = null,
        ),
    )

    private val titles = mapOf("b1" to "三体,全集", "b2" to "苏菲\"的世界\"")
    private val authors = mapOf("b1" to "刘慈欣", "b2" to "乔斯坦·贾德")

    /** Minimal RFC-4180 reader so CSV round-trip is asserted field-by-field, not by substring luck. */
    private fun parseCsv(text: String): List<List<String>> {
        val body = if (text.startsWith("\uFEFF")) text.substring(1) else text
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < body.length && body[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(c)
                    }
                }
                c == '"' -> inQuotes = true
                c == ',' -> {
                    row.add(cell.toString())
                    cell.setLength(0)
                }
                c == '\n' -> {
                    row.add(cell.toString().removeSuffix("\r"))
                    rows.add(row)
                    row = mutableListOf()
                    cell.setLength(0)
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows
    }

    @Test
    fun `CSV starts with BOM includes bookmarks and escapes quotes commas newlines losslessly`() {
        val items = sampleItems()
        val csv = NotesExport.toCsv(items, titles, authors)
        assertTrue(csv.startsWith("\uFEFF"), "CSV must start with UTF-8 BOM")

        val rows = parseCsv(csv)
        assertEquals(5, rows.size) // 1 header + 4 items (bookmark not swallowed)
        assertEquals(NotesExport.CSV_HEADER.split(","), rows[0])
        assertTrue(rows.all { it.size == rows[0].size })

        val pureHighlight = rows[1]
        assertEquals("highlight", pureHighlight[0])
        assertEquals("三体,全集", pureHighlight[1])
        assertEquals("刘慈欣", pureHighlight[2])
        assertEquals("纯划线，带\"引号\"\n第二行", pureHighlight[7])
        assertEquals("哲,学; 金句\"", pureHighlight[6])
        assertEquals("2", pureHighlight[5])
        assertEquals("epubcfi(/6/4)", pureHighlight[10])

        val withThought = rows[2]
        assertEquals("note", withThought[0])
        assertEquals("带想法的划线原文", withThought[7])
        assertEquals("我的想法：\n\"重点\"\\路径", withThought[8])

        val bookmark = rows[3]
        assertEquals("bookmark", bookmark[0])
        assertEquals("重要章节,别错过", bookmark[9])
        assertTrue(bookmark[4].matches(Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}$")))

        // Literal check for doubled quotes inside quoted cells.
        assertTrue(csv.contains("\"纯划线，带\"\"引号\"\"\n第二行\""))
    }

    @Test
    fun `CSV empty list yields header only and csvCell quotes only when needed`() {
        val csv = NotesExport.toCsv(emptyList(), titles)
        assertTrue(csv.startsWith("\uFEFF" + NotesExport.CSV_HEADER))
        assertEquals(1, parseCsv(csv).size)
        assertEquals("plain", NotesExport.csvCell("plain"))
        assertEquals("\"a,b\"", NotesExport.csvCell("a,b"))
        assertEquals("\"a\"\"b\"", NotesExport.csvCell("a\"b"))
        assertEquals("\"a\nb\"", NotesExport.csvCell("a\nb"))
    }

    @Test
    fun `JSON is valid, escapes control chars, keeps bookmarks and round-trips every field`() {
        val items = sampleItems()
        val json = NotesExport.toJson(items, titles, authors)
        assertFalse(json.contains("org.json"))
        val parsed = parseJson(json) as JsonValue.JsonArray
        assertEquals(items.size, parsed.items.size)

        val first = parsed.items[0].asObject()!!
        assertEquals("highlight", first["type"]?.asString())
        assertEquals("HIGHLIGHT", first["kind"]?.asString())
        assertEquals("b1", first["bookKey"]?.asString())
        assertEquals("三体,全集", first["bookTitle"]?.asString())
        assertEquals("纯划线，带\"引号\"\n第二行", first["selectedText"]?.asString())
        assertEquals("", first["noteText"]?.asString())
        assertEquals(listOf("哲,学", "金句\""), first["tags"]?.asArrayItems()?.mapNotNull { it.asString() })
        assertEquals(1700000000001L, first["timestamp"]?.asLong())

        val bookmark = parsed.items[2].asObject()!!
        assertEquals("bookmark", bookmark["type"]?.asString())
        assertEquals("重要章节,别错过", bookmark["label"]?.asString())
        assertEquals(JsonValue.JsonNull, bookmark["cfi"])

        val tricky = parsed.items[3].asObject()!!
        assertEquals("纯想法无摘录\t控制\u0001符😀", tricky["noteText"]?.asString())
        assertEquals("苏菲\"的世界\"", tricky["bookTitle"]?.asString())
        // Raw control char must be escaped in serialized text, not emitted literally.
        assertFalse(json.contains("\u0001"))
        assertTrue(json.contains("\\u0001"))
        assertTrue(json.contains("\\t"))
        assertTrue(json.contains("\\n"))
        assertTrue(json.contains("\\\""))
        assertTrue(json.contains("\\\\路径"))
    }

    @Test
    fun `escapeJson handles backslash quote newline carriage return tab and low controls`() {
        val raw = "\\\"\n\r\t\b\u000C\u0000\u001F end"
        val escaped = NotesExport.escapeJson(raw)
        assertEquals("\\\\\\\"\\n\\r\\t\\b\\f\\u0000\\u001F end", escaped)
        val wrapped = parseJson("\"$escaped\"") as JsonValue.JsonStr
        assertEquals(raw, wrapped.value)
    }

    @Test
    fun `JSON empty list is empty array`() {
        assertEquals("[]", NotesExport.toJson(emptyList(), emptyMap()))
        assertEquals(0, (parseJson(NotesExport.toJson(emptyList(), emptyMap())) as JsonValue.JsonArray).items.size)
    }

    @Test
    fun `Markdown groups by book with headings bookmark markers quotes thoughts and meta`() {
        val md = NotesExport.toMarkdown(sampleItems(), titles)
        assertTrue(md.contains("# 三体,全集"))
        assertTrue(md.contains("# 苏菲\"的世界\""))
        assertFalse(md.contains("## "))
        assertTrue(md.contains("> [书签] 重要章节,别错过"))
        assertTrue(md.contains("> 带想法的划线原文"))
        assertTrue(md.contains("我的想法：\n\"重点\"\\路径"))
        assertTrue(md.contains("<sub>"))
        assertTrue(md.contains("哲,学, 金句\""))

        val lines = md.lines()
        assertTrue(lines.any { it.startsWith("> ") && it.contains("纯划线，带") })
        assertTrue(lines.contains("> 第二行"), "multi-line quote lines each get '> '")
        // Plain thought paragraph must NOT be a blockquote.
        assertTrue(lines.contains("我的想法："))
        assertFalse(NotesExport.toMarkdown(emptyList(), titles).isNotEmpty())
        assertEquals("", NotesExport.toMarkdown(emptyList(), titles))
    }

    @Test
    fun `buildFileName embeds timestamp sanitizes illegal path chars and avoids overwriting`() {
        val t1 = 1700000000000L
        val name1 = NotesExport.buildFileName("csv", "书/名:非法*字符?\"<>|", t1)
        assertTrue(name1.startsWith("书_名_非法_字符") && name1.endsWith(".csv"), "unexpected name: $name1")
        assertFalse(name1.dropLast(4).contains(Regex("[\\\\/:*?\"<>|]")))
        assertFalse(name1.contains(".."))

        val generic = NotesExport.buildFileName("MD", null, t1)
        assertTrue(generic.matches(Regex("notes-\\d{8}-\\d{6}\\.md")))
        val genericLater = NotesExport.buildFileName("md", null, t1 + 61_000L)
        assertNotEquals(generic, genericLater)

        val dir = Files.createTempDirectory("notes-export-test").toFile()
        try {
            val f1 = NotesExport.uniqueFileIn(dir, generic)
            f1.writeText("one", Charsets.UTF_8)
            val f2 = NotesExport.uniqueFileIn(dir, generic)
            f2.writeText("two", Charsets.UTF_8)
            assertNotEquals(f1.name, f2.name)
            assertEquals("one", f1.readText(Charsets.UTF_8))
            assertEquals("two", f2.readText(Charsets.UTF_8))
            assertTrue(NotesExport.uniqueFileIn(dir, "plain.json").name == "plain.json")
            assertEquals(1, dir.listFiles { f: File -> f.name == generic }?.size)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun `CSV formula injection cells are neutralized with leading apostrophe`() {
        assertEquals("'=cmd", NotesExport.csvCell("=cmd"))
        assertEquals("'+cmd", NotesExport.csvCell("+cmd"))
        assertEquals("'-2+3", NotesExport.csvCell("-2+3"))
        assertEquals("'@x", NotesExport.csvCell("@x"))
        assertEquals("' =SUM(1)", NotesExport.csvCell(" =SUM(1)"))
        assertEquals("'\t=", NotesExport.csvCell("\t="))
        assertEquals("\"'\r=cmd\"", NotesExport.csvCell("\r=cmd"))
        assertEquals("\"'=HYPERLINK(\"\"http://evil\"\")\"", NotesExport.csvCell("=HYPERLINK(\"http://evil\")"))
        // Pure numbers (negative / decimal) must stay untouched.
        assertEquals("-5", NotesExport.csvCell("-5"))
        assertEquals("3.14", NotesExport.csvCell("3.14"))
        assertEquals("+5", NotesExport.csvCell("+5"))
        assertEquals("-3.14", NotesExport.csvCell("-3.14"))
    }

    @Test
    fun `CSV export neutralizes formula in selectedText note and book title`() {
        val hostile = sampleItems()[0].copy(selectedText = "=1+1", noteText = "@SUM(A1)")
        val csv = NotesExport.toCsv(listOf(hostile), mapOf("b1" to "=cmd"), authors)
        val rows = parseCsv(csv)
        assertEquals("'=cmd", rows[1][1])
        assertEquals("'=1+1", rows[1][7])
        assertEquals("'@SUM(A1)", rows[1][8])
    }

    @Test
    fun `Markdown bookmark label defaults to Chinese and supports custom localized label`() {
        val mdCustom = NotesExport.toMarkdown(sampleItems(), titles, bookmarkLabel = "Bookmark")
        assertTrue(mdCustom.contains("> [Bookmark] 重要章节,别错过"))
        assertFalse(mdCustom.contains("[书签]"))
        assertEquals(NotesExport.toMarkdown(sampleItems(), titles), NotesExport.toMarkdown(sampleItems(), titles, bookmarkLabel = "书签"))
    }

    @Test
    fun `NotesExportFormat has exactly three distinct formats with expected MIME types`() {
        assertEquals(
            listOf("csv", "json", "md"),
            NotesExportFormat.entries.map { it.extension },
        )
        assertEquals(
            listOf("text/csv", "application/json", "text/markdown"),
            NotesExportFormat.entries.map { it.mimeType },
        )
        assertEquals(
            listOf("Export CSV", "Export JSON", "Export Markdown"),
            NotesExportFormat.entries.map { it.labelKey },
        )
    }
}
