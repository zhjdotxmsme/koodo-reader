package com.koodoreader.reader.metadata

/**
 * 豆瓣详情页（book.douban.com/subject/{id}/）HTML 解析。
 *
 * meta 标签（book:publisher 等）实测不全；按 calibre-web 的思路解析
 * `#info` 区与内容简介。正则针对真实页面结构验证过：
 *  - 出版社/丛书的值包在 `<a>` 里（`<span class="pl">出版社:</span> <a ...>xx</a>`），
 *    ISBN 为纯文本 tail；
 *  - 出版年标签有"出版年/出版时间"两种写法；
 *  - 页面上第一个 `class="intro"` 块是内容简介，其后是作者简介——
 *    因此先定位 `id="link-report"`，只在其窗口内取第一个 intro 块。
 */
object DoubanDetailParser {

    data class Detail(
        val publisher: String = "",
        val pubDate: String = "",
        val isbn: String = "",
        val description: String = "",
    )

    private val INFO_REGEX = Regex("""<div id="info">([\s\S]*?)</div>""")
    private val LABEL_VALUE_REGEX = { label: String ->
        Regex("""$label:</span>\s*(?:<a[^>]*>)?([^<\r\n]+)""")
    }
    private val INTRO_REGEX = Regex("""<div class="intro">([\s\S]*?)</div>""")
    private val P_REGEX = Regex("""<p>([\s\S]*?)</p>""")
    private const val LINK_REPORT_WINDOW = 6000

    fun parse(html: String): Detail {
        val info = INFO_REGEX.find(html)?.groupValues?.get(1).orEmpty()
        val publisher = infoValue(info, "出版社")
        val pubDate = infoValue(info, "出版年")
            .ifBlank { infoValue(info, "出版时间") }
        val isbn = infoValue(info, "ISBN")
        val description = description(html)
        return Detail(publisher, pubDate, isbn, description.take(800))
    }

    /** #info 区形如 `<span class="pl">出版社:</span> 值…`；值可为纯文本或 `<a>` 内文本。 */
    private fun infoValue(infoHtml: String, label: String): String =
        LABEL_VALUE_REGEX(label).find(infoHtml)
            ?.groupValues?.get(1)?.trim().orEmpty()

    /** 内容简介：link-report 窗口内第一个 intro 块的全部 `<p>` 段落。 */
    private fun description(html: String): String {
        val start = html.indexOf("id=\"link-report\"")
        // 无 link-report 无法区分内容简介与作者简介，保守返回空（宁缺勿错）
        if (start < 0) return ""
        val window = html.substring(start, minOf(start + LINK_REPORT_WINDOW, html.length))
        val block = INTRO_REGEX.find(window)?.groupValues?.get(1) ?: return ""
        return P_REGEX.findAll(block)
            .map { it.groupValues[1].replace(Regex("<[^>]*>"), "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }
}
