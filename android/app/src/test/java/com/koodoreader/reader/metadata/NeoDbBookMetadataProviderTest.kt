package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpResponse
import com.koodoreader.feature.translate.HttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** NeoDB 目录搜索解析：直排字段优先，credits 回退；空标题过滤；ISBN 进查询串。 */
class NeoDbBookMetadataProviderTest {

    private val searchJson = """
        {"count": 3, "data": [
            {"uuid":"u1","display_title":"三体","author":["Liu Cixin"],"translator":["独译"],
             "publisher":["重庆出版社"],"isbn":"9787536692930",
             "brief":"文化大革命如火如荼进行的同时。","cover_url":"https://n.example/c.jpg"},
            {"uuid":"u2","display_title":"","author":["无题条目"]},
            {"uuid":"u3","title":" credits 回退条目",
             "credits":[{"role":"author","name":"[哥伦比亚] 马尔克斯"},
                        {"role":"publisher","name":"南海出版公司"},
                        {"role":"translator","name":"范晔"}],
             "isbn":"9787544253994","brief":""}
        ]}
    """.trimIndent()

    private fun transport(): HttpTransport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse =
            HttpResponse(200, searchJson)
    }

    @Test
    fun `parses direct fields and falls back to credits`() = runBlocking {
        val items = NeoDbBookMetadataProvider.search(
            transport(),
            MetadataSearchRequest("三体", ""),
        )
        assertEquals(2, items.size)
        assertEquals("三体", items[0].name)
        assertEquals("Liu Cixin 独译", items[0].author)
        assertEquals("重庆出版社", items[0].publisher)
        assertEquals("9787536692930", items[0].isbn)
        assertTrue(items[0].description.contains("文化大革命"))
        assertEquals("https://n.example/c.jpg", items[0].coverUrl)
        assertEquals("credits 回退条目", items[1].name)
        assertEquals("[哥伦比亚] 马尔克斯", items[1].author)
        assertEquals("南海出版公司", items[1].publisher)
    }

    @Test
    fun `isbn query goes into the search url`() {
        var requestedUrl = ""
        val t = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requestedUrl = request.url
                return HttpResponse(200, """{"count":0,"data":[]}""")
            }
        }
        runBlocking {
            NeoDbBookMetadataProvider.search(
                t,
                MetadataSearchRequest("", "", "9787544253994"),
            )
        }
        assertTrue(requestedUrl.contains("query=9787544253994"))
        assertTrue(requestedUrl.contains("cat=book"))
    }

    @Test
    fun `failure yields empty result`() = runBlocking {
        val t = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse =
                HttpResponse(500, "")
        }
        val items = NeoDbBookMetadataProvider.search(
            t,
            MetadataSearchRequest("三体", ""),
        )
        assertTrue(items.isEmpty())
    }
}
