package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpResponse
import com.koodoreader.feature.translate.HttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 查询变体与兜底：实测豆瓣 suggest 对 "书名 作者" 混合、带括号/网址/扩展名的
 * 文件名残留经常返回空，因此 provider 必须按变体逐个重试。
 */
class MetadataSearchQueryTest {

    @Test
    fun `cleanedTitle strips extension, brackets, urls and markers`() {
        assertEquals("活着", MetadataSearchQuery.cleanedTitle("活着(余华).txt"))
        assertEquals("三体", MetadataSearchQuery.cleanedTitle("三体【校对版】"))
        assertEquals("百年孤独", MetadataSearchQuery.cleanedTitle("百年孤独 by Gabriel"))
        assertEquals("高等数学 上册", MetadataSearchQuery.cleanedTitle("高等数学（第七版）上册"))
        assertEquals(
            "罪恶之城",
            MetadataSearchQuery.cleanedTitle("罪恶之城 www.biquge.com 全本下载").trim(),
        )
        assertEquals("活着", MetadataSearchQuery.cleanedTitle("活着 句子迷.com"))
    }

    @Test
    fun `stripAuthor removes a trailing author with or without separator`() {
        assertEquals("活着", MetadataSearchQuery.stripAuthor("活着 余华", "余华"))
        assertEquals("活着", MetadataSearchQuery.stripAuthor("活着_余华", "余华"))
        assertEquals("活着", MetadataSearchQuery.stripAuthor("活着-余华", "余华"))
        assertEquals("活着", MetadataSearchQuery.stripAuthor("活着作者：余华", "余华"))
        assertEquals("三体", MetadataSearchQuery.stripAuthor("三体刘慈欣", "刘慈欣"))
        // 作者不在尾部时不动
        assertEquals("余华活着", MetadataSearchQuery.stripAuthor("余华活着", "余华"))
        assertEquals("活着", MetadataSearchQuery.stripAuthor("活着", ""))
    }

    @Test
    fun `variants go from mixed query to plain to cleaned to author-stripped`() {
        assertEquals(
            listOf("活着(余华).txt 余华", "活着(余华).txt", "活着"),
            MetadataSearchQuery.variants("活着(余华).txt", "余华"),
        )
        assertEquals(
            listOf("三体 刘慈欣", "三体"),
            MetadataSearchQuery.variants("三体", "刘慈欣"),
        )
    }

    @Test
    fun `douban retries the next variant when the mixed query returns nothing`() = runBlocking {
        val requested = ArrayList<String>()
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requested += request.url
                // 混合查询（空格编码为 +）无命中；纯书名命中。
                return if (request.url.contains("+")) {
                    HttpResponse(200, "[]")
                } else {
                    HttpResponse(
                        200,
                        """[{"type":"b","title":"活着","author_name":"余华","id":"1"}]""",
                    )
                }
            }
        }
        val items = DoubanBookMetadataProvider.search(
            transport,
            MetadataSearchRequest("活着", "余华"),
        )
        assertEquals(1, items.size)
        assertEquals("活着", items[0].name)
        assertTrue(requested.size >= 2)
    }

    @Test
    fun `neodb retries the next variant when the mixed query returns nothing`() = runBlocking {
        val requested = ArrayList<String>()
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requested += request.url
                return if (request.url.contains("+")) {
                    HttpResponse(200, """{"count":0,"data":[]}""")
                } else {
                    HttpResponse(
                        200,
                        """{"count":1,"data":[{"display_title":"活着","author":["余华"]}]}""",
                    )
                }
            }
        }
        val items = NeoDbBookMetadataProvider.search(
            transport,
            MetadataSearchRequest("活着", "余华"),
        )
        assertEquals(1, items.size)
        assertTrue(requested.size >= 2)
    }
}
