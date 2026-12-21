package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.feature.translate.JsonValue
import com.koodoreader.feature.translate.MiniJson

/** 豆瓣读书 subject_suggest（国内，非官方开放接口）。 */
object DoubanBookMetadataProvider : BookMetadataSearchProvider {
    override val id: String = "douban"

    private const val SUGGEST = "https://book.douban.com/j/subject_suggest"
    private const val MAX = 8

    override suspend fun search(
        transport: HttpTransport,
        request: MetadataSearchRequest,
    ): List<FetchedBookMetadata> {
        val isbn = request.normalizedIsbn()
        val query = when {
            isbn != null -> isbn
            else -> MetadataSearchQuery.build(request.title, request.author)
        }
        if (query.isEmpty()) return emptyList()
        val body = httpGetText(
            transport,
            "$SUGGEST?q=${urlEncode(query)}",
            mapOf(
                "User-Agent" to METADATA_USER_AGENT,
                "Referer" to "https://book.douban.com/",
                "Accept" to "application/json",
            ),
        ) ?: return emptyList()
        val root = MiniJson.parse(body) as? JsonValue.JsonArray ?: return emptyList()
        val out = ArrayList<FetchedBookMetadata>()
        val detailCandidates = ArrayList<Pair<FetchedBookMetadata, String>>()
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
            out += FetchedBookMetadata(
                name = name,
                author = bookAuthor,
                publisher = "",
                description = "",
                coverUrl = cover,
                isbn = isbn.orEmpty(),
                source = id,
            )
            // 详情页链接：ISBN 精确命中时用于补全出版社/简介/ISBN13。
            val url = obj.stringField("url")?.trim().orEmpty()
            if (url.isNotEmpty()) detailCandidates += out.last() to url
        }
        // ISBN 精确查询时，第一条命中即详情抓取对象——补全 suggest 拿不到的
        // 出版社/简介/ISBN13（一次额外请求，仅 ISBN 查询触发）。
        if (isbn != null && detailCandidates.isNotEmpty()) {
            val (first, url) = detailCandidates.first()
            val detail = httpGetText(
                transport,
                url,
                mapOf("User-Agent" to METADATA_USER_AGENT, "Referer" to "https://book.douban.com/"),
            )
            if (detail != null) {
                val publisher = Regex(
                    """<meta property="book:publisher" content="([^"]*)"""",
                ).find(detail)?.groupValues?.get(1).orEmpty().trim()
                val isbn13 = Regex(
                    """<meta property="book:isbn" content="([^"]*)"""",
                ).find(detail)?.groupValues?.get(1).orEmpty().trim()
                val description = Regex(
                    """<div class="intro">[\s\S]*?<p>([\s\S]*?)</p>""",
                ).find(detail)?.groupValues?.get(1)
                    ?.replace(Regex("<[^>]*>"), "")
                    ?.trim()
                    .orEmpty()
                out[0] = first.copy(
                    publisher = publisher,
                    description = description.take(800),
                    isbn = isbn13.ifEmpty { first.isbn },
                )
            }
        }
        return out
    }
}