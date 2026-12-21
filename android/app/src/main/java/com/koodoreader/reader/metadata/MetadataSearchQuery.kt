package com.koodoreader.reader.metadata

object MetadataSearchQuery {
    fun build(title: String, author: String): String {
        val t = title.trim()
        val a = author.trim()
        return when {
            t.isNotEmpty() && a.isNotEmpty() -> "$t $a"
            t.isNotEmpty() -> t
            else -> a
        }
    }

    fun looksLikeIsbn(query: String): Boolean {
        val compact = query.replace("-", "").replace(" ", "").trim()
        if (compact.length !in listOf(10, 13)) return false
        return compact.all { it.isDigit() || it == 'X' || it == 'x' }
    }

    /**
     * 书名清洗：去掉导入文件名的残留——扩展名、网址/站点域名、括号补充说明
     * （"(校对版)"/"（余华）"）、"by 作者" 尾缀、下载/版本标记。
     * 作为联想接口的兜底查询变体（实测豆瓣对 "书名 作者" 混合、
     * 带括号或网址的查询经常返回空）。
     */
    fun cleanedTitle(title: String): String {
        var t = title.trim()
        t = t.replace(EXTENSION_REGEX, "")
        t = t.replace(URL_REGEX, " ")
        t = t.replace(BRACKET_REGEX, " ")
        t = t.replace(BY_SUFFIX_REGEX, "")
        t = t.replace(VERSION_MARKER_REGEX, " ")
        return t.replace(WHITESPACE_REGEX, " ").trim()
    }

    /**
     * 去掉书名尾部的作者名（"活着 余华" / "活着_余华" / "活着-余华" / "活着作者：余华"），
     * 也处理无分隔符的直接拼接（"活着余华"）。作者为空或不在尾部时原样返回。
     */
    fun stripAuthor(title: String, author: String): String {
        val a = author.trim()
        if (a.isEmpty()) return title
        var t = title.trim()
        for (sep in AUTHOR_SEPARATORS) {
            val suffix = sep + a
            if (t.endsWith(suffix) && t.length > suffix.length) {
                return t.removeSuffix(suffix).trim()
            }
        }
        return if (t.endsWith(a) && t.length > a.length) t.removeSuffix(a).trim() else t
    }

    /**
     * 依次尝试的查询变体（均去重去空）：
     * "书名 作者" 混合 → 纯书名 → 清洗后书名 → 清洗后再剥作者。
     * 调用方逐个请求直到拿到非空结果。
     */
    fun variants(title: String, author: String): List<String> =
        listOf(
            build(title, author),
            title.trim(),
            cleanedTitle(title),
            cleanedTitle(stripAuthor(cleanedTitle(title), author)),
        ).filter { it.isNotEmpty() }.distinct()

    private val EXTENSION_REGEX =
        Regex("\\.(txt|epub|mobi|azw3|pdf|fb2|docx?)$", RegexOption.IGNORE_CASE)
    private val URL_REGEX = Regex(
        "(?i)(https?://\\S+|www\\.\\S+|\\S+\\.(com|net|org|cn|cc|me|io|xyz|top|vip|info|tv|co|site)\\S*)",
    )
    private val BRACKET_REGEX = Regex("[\\(\\[（【<《][^)\\]）】>》]*[)\\]）】>》]")
    private val BY_SUFFIX_REGEX = Regex("\\s+by\\s+.+$", RegexOption.IGNORE_CASE)
    private val VERSION_MARKER_REGEX = Regex(
        "(?i)(全本|完结|精校版?|校对版?|完整版|最新章?节?|免费下载|下载|电子书|珍藏版?|修订版?)",
    )
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val AUTHOR_SEPARATORS =
        listOf(" ", "_", "-", "–", "—", "·", "|", "作者：", "作者:")
}