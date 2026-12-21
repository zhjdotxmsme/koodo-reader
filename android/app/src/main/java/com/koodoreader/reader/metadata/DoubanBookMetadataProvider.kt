package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.feature.translate.JsonValue
import com.koodoreader.feature.translate.MiniJson

/**
 * 豆瓣读书 subject_suggest（国内，非官方开放接口）。
 * 联想接口对书名（含"书名 作者"混合）命中稳定；对 ISBN 实测返回空，
 * ISBN 精确查询由 [NeoDbBookMetadataProvider] 兜底。
 * 出版社/简介等 suggest 拿不到的字段由用户选中结果后
 * [DoubanDetail.fetch] 按需补全（一次详情页请求）。
 */
object DoubanBookMetadataProvider : BookMetadataSearchProvider {
    override val id: String = "douban"

    private const val SUGGEST = "https://book.douban.com/j/subject_suggest"
    private const val MAX = 8

    override suspend fun search(
        transport: HttpTransport,
        request: MetadataSearchRequest,
    ): List<FetchedBookMetadata> {
        val isbn = request.normalizedIsbn()
        // 实测 suggest 对 "书名 作者" 混合查询经常返回空（书名越短越明显），
        // 对带文件名残留（括号/by 尾缀）的查询同样无命中——按变体逐个重试。
        val queries = buildList {
            if (isbn != null) add(isbn)
            addAll(MetadataSearchQuery.variants(request.title, request.author))
        }.distinct()
        if (queries.isEmpty()) return emptyList()
        for (query in queries) {
            val body = httpGetText(
                transport,
                "$SUGGEST?q=${urlEncode(query)}",
                REQUEST_HEADERS,
            ) ?: continue
            val items = parseSuggest(body, isbn.orEmpty())
            if (items.isNotEmpty()) return items
        }
        return emptyList()
    }

    private val REQUEST_HEADERS = mapOf(
        "User-Agent" to METADATA_USER_AGENT,
        "Referer" to "https://book.douban.com/",
        "Accept" to "application/json",
    )

    private fun parseSuggest(body: String, isbn: String): List<FetchedBookMetadata> {
        val root = MiniJson.parse(body) as? JsonValue.JsonArray ?: return emptyList()
        val out = ArrayList<FetchedBookMetadata>()
        for (item in root.items.take(MAX)) {
            val obj = item as? JsonValue.JsonObject ?: continue
            val type = obj.stringField("type")
            if (type != null && type != "b") continue
            val name = obj.stringField("title")?.trim().orEmpty()
            if (name.isEmpty()) continue
            val bookAuthor = obj.stringField("author_name").orEmpty().trim()
            val cover = obj.stringField("pic")
                ?.trim()
                ?.replace("\\", "")
                .orEmpty()
            val url = obj.stringField("url")?.trim().orEmpty()
            out += FetchedBookMetadata(
                name = name,
                author = bookAuthor,
                publisher = "",
                description = "",
                coverUrl = cover,
                isbn = isbn,
                source = id,
                detailUrl = url,
            )
        }
        return out
    }
}
