package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.feature.translate.JsonValue
import com.koodoreader.feature.translate.MiniJson

/**
 * NeoDB 目录搜索（开源书目库，聚合豆瓣等站点数据，匿名 API）。
 *
 * 国内网络可达（实测 200）；ISBN 精确查询可直接命中——豆瓣 suggest 对 ISBN
 * 实测返回空，此死路由本源绕过；条目自带简介/出版社/ISBN，封面常缺失
 * （由豆瓣 suggest 的 pic 互补）。
 */
object NeoDbBookMetadataProvider : BookMetadataSearchProvider {
    override val id: String = "neodb"

    private const val SEARCH = "https://neodb.social/api/catalog/search"
    private const val MAX = 8

    override suspend fun search(
        transport: HttpTransport,
        request: MetadataSearchRequest,
    ): List<FetchedBookMetadata> {
        val isbn = request.normalizedIsbn()
        val queries = buildList {
            if (isbn != null) add(isbn)
            addAll(MetadataSearchQuery.variants(request.title, request.author))
        }.distinct()
        if (queries.isEmpty()) return emptyList()
        for (query in queries) {
            val body = httpGetText(
                transport,
                "$SEARCH?query=${urlEncode(query)}&cat=book&page=1",
                mapOf(
                    "User-Agent" to METADATA_USER_AGENT,
                    "Accept" to "application/json",
                ),
            ) ?: continue
            val items = parseCatalog(body)
            if (items.isNotEmpty()) return items
        }
        return emptyList()
    }

    private fun parseCatalog(body: String): List<FetchedBookMetadata> {
        val root = MiniJson.parse(body) as? JsonValue.JsonObject ?: return emptyList()
        val data = root.fields["data"] as? JsonValue.JsonArray ?: return emptyList()
        val out = ArrayList<FetchedBookMetadata>()
        for (item in data.items.take(MAX)) {
            val obj = item as? JsonValue.JsonObject ?: continue
            val name = (obj.stringField("display_title") ?: obj.stringField("title"))
                ?.trim().orEmpty()
            if (name.isEmpty()) continue
            val authors = obj.stringListField("author")
                .ifEmpty { creditedNames(obj, "author") }
                .joinToString(", ") { it.trim() }
                .trim()
            val translator = obj.stringListField("translator")
                .joinToString(", ") { it.trim() }
                .trim()
            val author = listOf(authors, translator).filter { it.isNotEmpty() }
                .joinToString(" ")
            val publisher = obj.stringListField("publisher")
                .ifEmpty { creditedNames(obj, "publisher") }
                .joinToString(", ") { it.trim() }
                .trim()
            out += FetchedBookMetadata(
                name = name,
                author = author,
                publisher = publisher,
                description = obj.stringField("brief").orEmpty().trim().take(800),
                coverUrl = obj.stringField("cover_url").orEmpty().trim(),
                isbn = obj.stringField("isbn").orEmpty().trim(),
                source = id,
            )
        }
        return out
    }

    /** 目录项缺直排字段时回退到 credits[{role,name}]。 */
    private fun creditedNames(obj: JsonValue.JsonObject, role: String): List<String> {
        val credits = obj.fields["credits"] as? JsonValue.JsonArray ?: return emptyList()
        return credits.items.mapNotNull { it as? JsonValue.JsonObject }
            .filter { it.stringField("role") == role }
            .mapNotNull { it.stringField("name")?.trim() }
            .filter { it.isNotEmpty() }
    }
}
