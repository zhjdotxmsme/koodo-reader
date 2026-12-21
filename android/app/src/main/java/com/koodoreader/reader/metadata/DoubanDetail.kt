package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport

/** 豆瓣详情页按需增强：选中某条搜索结果后拉一次详情页，解析补全空字段。 */
object DoubanDetail {

    private const val DETAIL_HOST = "https://book.douban.com/"

    suspend fun fetch(
        transport: HttpTransport,
        url: String,
    ): DoubanDetailParser.Detail? {
        if (!url.startsWith(DETAIL_HOST)) return null
        val html = httpGetText(
            transport,
            url,
            mapOf("User-Agent" to METADATA_USER_AGENT, "Referer" to DETAIL_HOST),
        ) ?: return null
        return DoubanDetailParser.parse(html).takeIf {
            it.publisher.isNotEmpty() || it.description.isNotEmpty() ||
                it.isbn.isNotEmpty() || it.pubDate.isNotEmpty()
        }
    }
}
