package com.koodoreader.engine.chm

import com.koodoreader.engine.htmlbook.HtmlDocument
import com.koodoreader.engine.layout.TextBlock
import java.io.File

/**
 * CHM 电子书 → 统一块模型的转换器（P0-2 补强卡）。
 *
 * CHM 是一棵 HTML topic 文件（由 `.hhc` sitemap 组织成目录的编译帮助
 * 文档）。本对象做三件事：
 *
 *  1. **topic 展开**：目录里的 `.htm`/`.html` 条目（跳过 `::DataSpace`、
 *     `/#`、`/$` 内部控制文件）逐个读出（自动处理 LZX 压缩段），按
 *     `:engine:htmlbook` 的 `HtmlDocument` 转成 `TextBlock` —— 与 EPUB
 *     的 XHTML 章节走同一条 D0 扁平化管线；
 *  2. **目录解析**：`.hhc`（HTML Help 的 sitemap：嵌套 `<ul>/<li>` +
 *     `<param name="Name"/"Local">`）解析成 [TocEntry] 列表（含层级）。
 *     `.hhc` 缺失或为空时返回空列表，由调用方（导入器）用标题回退合成；
 *  3. **排序**：有 `.hhc` 时按目录首次出现顺序排 topic（更符合作者意图），
 *     其余 topic 追加在后；无 `.hhc` 时按目录枚举顺序。
 *
 * 图片等资源不进块流：`<img>` 由扁平化器保留为 `TextBlock.imageSrc`，
 * 渲染侧按需处理（与 FB2/DOCX 单文件转换的现有行为一致）。
 */
object ChmDocument {

    /** 一个 topic（一章）。 [blocks] 是该 topic 扁平化后的块。 */
    data class Chapter(
        /** 稳定 id：`chapter-<index>`。 */
        val id: String,
        /** 章标题：`.hhc` 的 Name 优先，回退 `<title>`，再回退文件名。 */
        val title: String?,
        val blocks: List<TextBlock>,
    )

    /** 目录条目；[chapterIndex] 指向 [Result.chapters] 的下标。 */
    data class TocEntry(
        val title: String,
        /** 嵌套层级，1 = 顶层。 */
        val level: Int,
        val chapterIndex: Int,
    )

    data class Result(
        /** 书名：`.hhc` 首条 / 首章 `<title>` / null（调用方回退文件名）。 */
        val title: String?,
        val chapters: List<Chapter>,
        /** 可能为空（无 `.hhc`）。同一章可被多条目录指向。 */
        val toc: List<TocEntry>,
    )

    private val topicExtensions = setOf("htm", "html")
    private val hhcSuffix = ".hhc"

    /**
     * 解析 [file] 为块模型。
     *
     * @throws ChmFormatException 容器损坏或解压失败。
     */
    fun fromFile(file: File): Result {
        ChmArchive.open(file).use { archive ->
            // 1) .hhc 目录。
            val hhc = archive.entries.values.firstOrNull {
                !it.isInternal && it.path.endsWith(hhcSuffix, ignoreCase = true) &&
                    it.length > 0 && !it.path.endsWith("/")
            }
            val tocItems: List<HhcItem> = hhc?.let { parseHhc(archive.read(it)) } ?: emptyList()

            // 2) topic 清单与排序。
            val topics = archive.entries.values.filter {
                !it.isInternal && !it.path.endsWith("/") &&
                    topicExtensions.contains(extensionOf(it.path))
            }
            val byNorm = topics.associateBy { alignLocal(it.path) }
            val ordered = LinkedHashSet<ChmArchive.Entry>()
            for (item in tocItems) {
                byNorm[alignLocal(item.local)]?.let { ordered.add(it) }
            }
            ordered.addAll(topics)

            // 3) 逐 topic 扁平化。
            val chapterOf = HashMap<String, Int>()
            val chapters = ArrayList<Chapter>(ordered.size)
            for ((index, entry) in ordered.withIndex()) {
                val html = archive.read(entry)
                val doc = HtmlDocument.fromBytes(html, spineIndex = index + 1)
                val fromToc = tocItems.firstOrNull {
                    alignLocal(it.local) == alignLocal(entry.path)
                }
                val title = fromToc?.name?.ifBlank { null }
                    ?: doc.title?.ifBlank { null }
                    ?: fileNameOf(entry.path)
                chapterOf[ChmArchive.normalize(entry.path)] = index
                chapters.add(Chapter(id = "chapter-$index", title = title, blocks = doc.blocks))
            }

            // 4) 目录映射到章下标（找不到 topic 的条目丢弃）。
            val toc = tocItems.mapNotNull { item ->
                val idx = chapterOf[alignLocal(stripAnchor(item.local))]
                if (idx == null) null else TocEntry(item.name.ifBlank { chapters[idx].title ?: "第 ${idx + 1} 节" }, item.level, idx)
            }

            val title = toc.firstOrNull()?.title?.ifBlank { null }
                ?: chapters.firstOrNull()?.title?.ifBlank { null }
            return Result(title = title, chapters = chapters, toc = toc)
        }
    }

    /** `.hhc` sitemap 条目（解析中间形态）。 */
    internal data class HhcItem(val name: String, val local: String, val level: Int)

    /**
     * 解析 `.hhc` 的嵌套 `<ul>/<li>` sitemap。
     *
     * 容错策略：大小写不敏感；只认 `<param name=... value=...>`（单双引号
     * 都接受，值可含实体）；`</ul>` 回退层级；`<li>` 未闭合也按出现计；
     * `local` 去掉 `#anchor` 与 `@window` 后缀并做 %XX 解码。
     */
    internal fun parseHhc(bytes: ByteArray): List<HhcItem> {
        val guess = com.koodoreader.engine.text.CharsetDetector.detect(bytes)
        val html = com.koodoreader.engine.text.TextDecoder.decode(bytes, guess)
        val items = ArrayList<HhcItem>()
        val ulOpen = Regex("""<ul\b""", RegexOption.IGNORE_CASE)
        val ulClose = Regex("""</ul>""", RegexOption.IGNORE_CASE)
        val liOpen = Regex("""<li\b""", RegexOption.IGNORE_CASE)
        val param = Regex(
            """<param\b[^>]*name\s*=\s*["']?\s*([A-Za-z]+)\s*["']?[^>]*value\s*=\s*["']([^"']*)["'][^>]*>|<param\b[^>]*value\s*=\s*["']([^"']*)["'][^>]*name\s*=\s*["']?\s*([A-Za-z]+)\s*["']?[^>]*>""",
            RegexOption.IGNORE_CASE,
        )

        var level = 0
        var liDepth = 0
        var pendingName: String? = null
        var pendingLocal: String? = null
        var seenParamInLi = false

        fun flush() {
            val local = pendingLocal
            if (local != null && local.isNotBlank()) {
                items.add(
                    HhcItem(
                        name = decodeEntities(pendingName?.trim().orEmpty()),
                        local = normalizeLocal(local.trim()),
                        // 条目层级 = 它所在 <li> 出现时的 <ul> 深度。
                        level = liDepth.coerceAtLeast(1),
                    ),
                )
            }
            pendingName = null
            pendingLocal = null
            seenParamInLi = false
        }

        // 顺序扫描关键标签。
        val tags = Regex("""<ul\b|</ul>|<li\b|<param\b[^>]*>""", RegexOption.IGNORE_CASE)
        for (m in tags.findAll(html)) {
            val token = m.value
            when {
                ulOpen.matches(token) -> level++
                ulClose.matches(token) -> {
                    flush()
                    if (level > 0) level--
                }
                liOpen.matches(token) -> {
                    flush() // 上一个 <li> 未闭合也收。
                    liDepth = level
                    seenParamInLi = true
                }
                token.startsWith("<param", ignoreCase = true) && seenParamInLi -> {
                    val pm = param.find(token) ?: continue
                    val name = pm.groups[1]?.value ?: pm.groups[4]?.value ?: continue
                    val value = pm.groups[2]?.value ?: pm.groups[3]?.value ?: continue
                    when (name.lowercase()) {
                        "name" -> pendingName = value
                        "local" -> pendingLocal = value
                    }
                }
            }
        }
        flush()
        return items
    }

    /**
     * `.hhc` 的 Local 与目录路径的对齐：hh.exe 写出的 Local 常不带前导
     * `/`（`intro.htm`），而 PMGL 名字总是带（`/intro.htm`）。归一化时
     * 两边都补齐前导斜杠再比较。
     */
    private fun alignLocal(local: String): String {
        val n = ChmArchive.normalize(local)
        return if (n.startsWith("/")) n else "/$n"
    }

    /** `dir/page.htm#anchor` → `dir/page.htm`；`@` 后缀同理剥离。 */
    internal fun stripAnchor(path: String): String {
        val noAnchor = path.substringBefore('#')
        return noAnchor.substringBefore('@')
    }

    /** `.hhc` Local 的规范化：`%20` 等解转义、反斜杠转正斜杠。 */
    internal fun normalizeLocal(local: String): String {
        val noAnchor = stripAnchor(local.trim())
        val out = StringBuilder(noAnchor.length)
        var i = 0
        while (i < noAnchor.length) {
            val c = noAnchor[i]
            if (c == '%' && i + 2 < noAnchor.length + 1 && i + 2 <= noAnchor.lastIndex) {
                val hex = noAnchor.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            out.append(if (c == '\\') '/' else c)
            i++
        }
        return out.toString()
    }

    private fun decodeEntities(text: String): String =
        com.koodoreader.engine.layout.HtmlEntities.decode(text)

    private fun extensionOf(path: String): String =
        path.substringAfterLast('.', "").lowercase()

    private fun fileNameOf(path: String): String =
        path.substringAfterLast('/').substringBeforeLast('.')
}
