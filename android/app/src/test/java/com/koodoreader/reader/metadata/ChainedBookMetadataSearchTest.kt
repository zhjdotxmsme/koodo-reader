package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpResponse
import com.koodoreader.feature.translate.HttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 链式检索（国内源）语义：豆瓣失败 = 空结果（国外源已按用户要求移除）；
 * ISBN 查询走豆瓣联想；去重键以 ISBN 优先。
 */
class ChainedBookMetadataSearchTest {

    private val doubanSuggestJson = """
        [
            {"type":"b","title":"三体","author_name":["刘慈欣"],"pic":"https://img.example/s.jpg"},
            {"type":"p","title":"不是书"},
            {"type":"b","title":"三体 II","author_name":["刘慈欣"],"pic":""}
        ]
    """.trimIndent()

    private fun doubanOnlyTransport(): HttpTransport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse = when {
            request.url.contains("subject_suggest") -> HttpResponse(200, doubanSuggestJson)
            else -> HttpResponse(404, "")
        }
    }

    @Test
    fun `douban suggest results are returned and filtered to books`() = runBlocking {
        val items = ChainedBookMetadataSearch.search(
            doubanOnlyTransport(),
            MetadataSearchRequest("三体", "", ""),
        )
        assertEquals(2, items.size)
        assertEquals("三体", items[0].name)
        assertTrue(items.all { it.source == "douban" })
    }

    @Test
    fun `douban failure yields empty result, not an exception`() = runBlocking {
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse =
                HttpResponse(503, "")
        }
        val items = ChainedBookMetadataSearch.search(
            transport,
            MetadataSearchRequest("Hobbit", "", ""),
        )
        assertTrue(items.isEmpty())
    }

    @Test
    fun `isbn query reaches the douban suggest endpoint`() {
        var requestedUrl = ""
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requestedUrl = request.url
                return HttpResponse(200, "[]")
            }
        }
        runBlocking {
            ChainedBookMetadataSearch.search(
                transport,
                MetadataSearchRequest("", "", "9780451524935"),
            )
        }
        assertTrue(requestedUrl.contains("9780451524935"))
    }

    @Test
    fun dedupeKey_uses_isbn_when_present() {
        val key = ChainedBookMetadataSearch.dedupeKey(
            FetchedBookMetadata("A", "B", "", "", isbn = "9780451524935", source = "x"),
        )
        assertTrue(key.startsWith("isbn:"))
    }
}
