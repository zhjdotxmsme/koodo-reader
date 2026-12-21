package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpResponse
import com.koodoreader.feature.translate.HttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 并行检索语义：豆瓣（书名命中稳、封面可靠）+ NeoDB（ISBN 精确命中、带简介/出版社），
 * 豆瓣在前；单源失败不影响另一源；同书字段互补合并。
 */
class ChainedBookMetadataSearchTest {

    private val doubanSuggestJson = """
        [
            {"type":"b","title":"三体","author_name":["刘慈欣"],"pic":"https://img.example/s.jpg",
             "url":"https://book.douban.com/subject/2567698/"},
            {"type":"p","title":"不是书"},
            {"type":"b","title":"三体 II","author_name":["刘慈欣"],"pic":""}
        ]
    """.trimIndent()

    private val neodbSearchJson = """
        {"count": 2, "data": [
            {"display_title":"三体","author":["刘慈欣"],"publisher":["重庆出版社"],
             "isbn":"9787536692930","brief":"文化大革命如火如荼进行的同时。","cover_url":""},
            {"display_title":"不是书","author":["谁"],"publisher":[],"isbn":"","brief":""}
        ]}
    """.trimIndent()

    private fun bothSourcesTransport(): HttpTransport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse = when {
            request.url.contains("subject_suggest") -> HttpResponse(200, doubanSuggestJson)
            request.url.contains("neodb.social") -> HttpResponse(200, neodbSearchJson)
            else -> HttpResponse(404, "")
        }
    }

    @Test
    fun `merges both sources with douban first and fills missing fields`() = runBlocking {
        val items = ChainedBookMetadataSearch.search(
            bothSourcesTransport(),
            MetadataSearchRequest("三体", "", "9787536692930"),
        )
        // ISBN 查询时豆瓣两条都携带输入 ISBN，与 NeoDB 首条同键合并为一条；NeoDB 第二条单列
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("三体", first.name)
        // 豆瓣行为主（封面/详情链接来自豆瓣），空字段由 NeoDB 补齐
        assertTrue(first.coverUrl.contains("img.example"))
        assertEquals("重庆出版社", first.publisher)
        assertTrue(first.description.contains("文化大革命"))
        assertEquals("https://book.douban.com/subject/2567698/", first.detailUrl)
    }

    @Test
    fun `one source failure does not kill the other`() = runBlocking {
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse = when {
                request.url.contains("subject_suggest") -> HttpResponse(503, "")
                request.url.contains("neodb.social") -> HttpResponse(200, neodbSearchJson)
                else -> HttpResponse(404, "")
            }
        }
        val items = ChainedBookMetadataSearch.search(
            transport,
            MetadataSearchRequest("三体", "", ""),
        )
        assertTrue(items.isNotEmpty())
        assertTrue(items.all { it.source == "neodb" })
    }

    @Test
    fun `isbn query reaches the neodb endpoint`() {
        var neodbUrl = ""
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                if (request.url.contains("neodb.social")) neodbUrl = request.url
                return HttpResponse(200, """{"count":0,"data":[]}""")
            }
        }
        runBlocking {
            ChainedBookMetadataSearch.search(
                transport,
                MetadataSearchRequest("", "", "9780451524935"),
            )
        }
        assertTrue(neodbUrl.contains("9780451524935"))
    }

    @Test
    fun mergeFill_prefers_base_and_takes_extra_only_for_blanks() {
        val base = FetchedBookMetadata(
            "三体", "刘慈欣", "", "", coverUrl = "https://c/s.jpg", isbn = "9787536692930",
        )
        val extra = FetchedBookMetadata(
            "三体", "别人", "重庆出版社", "简介", isbn = "9787536692930",
        )
        val merged = ChainedBookMetadataSearch.mergeFill(base, extra)
        assertEquals("刘慈欣", merged.author)
        assertEquals("https://c/s.jpg", merged.coverUrl)
        assertEquals("重庆出版社", merged.publisher)
        assertEquals("简介", merged.description)
    }

    @Test
    fun dedupeKey_uses_isbn_when_present() {
        val key = ChainedBookMetadataSearch.dedupeKey(
            FetchedBookMetadata("A", "B", "", "", isbn = "9780451524935", source = "x"),
        )
        assertTrue(key.startsWith("isbn:"))
    }
}
