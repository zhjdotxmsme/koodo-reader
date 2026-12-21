package com.koodoreader.reader.metadata

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 豆瓣详情页解析：结构取自真实页面（三体 subject/2567698）——
 * 出版社值在 `<a>` 内、出版时间标签变体、ISBN 为纯文本、
 * link-report 内第一个 intro 块是内容简介（其后是作者简介，不能取）。
 */
class DoubanDetailParserTest {

    private val detailHtml = """
        <html><body>
        <div id="info">
         <span> <span class="pl"> 作者</span>: <a href="/author/4561353">刘慈欣</a> </span><br/>
         <span class="pl">出版社:</span> <a href="https://book.douban.com/press/2162">重庆出版社</a> <br>
         <span class="pl">出品方:</span> <a href="https://book.douban.com/producers/63">科幻世界</a> <br>
         <span class="pl">出版时间:</span> 2008-1<br/>
         <span class="pl">ISBN:</span> 9787536692930<br/>
         <span class="pl">页数:</span> 302<br/>
         <span class="pl">丛书:</span>&nbsp;<a href="https://book.douban.com/series/38">科幻世界·中国科幻基石丛书</a><br>
        </div>
        <div id="link-report">
          <div class="intro">
            <p>文化大革命如火如荼进行的同时，军方探寻外星文明的绝秘计划“红岸工程”取得突破。</p>
            <p>此后，叶文洁彻底改变了人类的命运。</p>
          </div>
        </div>
        <div class="related_info"><h2>作者简介</h2>
          <div class="intro"><p>刘慈欣，祖籍河南，长于山西，高级工程师。</p></div>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun `parses publisher, pub date, isbn and content intro`() {
        val detail = DoubanDetailParser.parse(detailHtml)
        assertEquals("重庆出版社", detail.publisher)
        assertEquals("2008-1", detail.pubDate)
        assertEquals("9787536692930", detail.isbn)
        assertEquals(
            "文化大革命如火如荼进行的同时，军方探寻外星文明的绝秘计划“红岸工程”取得突破。\n" +
                "此后，叶文洁彻底改变了人类的命运。",
            detail.description,
        )
    }

    @Test
    fun `plain-text info values and publication-year variant also parse`() {
        val html = """
            <div id="info">
             <span class="pl">出版社:</span> 人民文学出版社<br/>
             <span class="pl">出版年:</span> 1996年<br/>
             <span class="pl">ISBN:</span> 9787020002207<br/>
            </div>
            <div id="link-report"><div class="intro"><p>红楼梦简介。</p></div></div>
        """.trimIndent()
        val detail = DoubanDetailParser.parse(html)
        assertEquals("人民文学出版社", detail.publisher)
        assertEquals("1996年", detail.pubDate)
        assertEquals("9787020002207", detail.isbn)
        assertEquals("红楼梦简介。", detail.description)
    }

    @Test
    fun `missing link-report falls back without author intro`() {
        val html = """
            <div class="related_info">
              <div class="intro"><p>刘慈欣，高级工程师。</p></div>
            </div>
        """.trimIndent()
        val detail = DoubanDetailParser.parse(html)
        assertEquals("", detail.publisher)
        assertEquals("", detail.isbn)
        // 无 link-report 时全窗口搜索会落到作者简介——预期为空（宁缺勿错）
        assertEquals("", detail.description)
    }
}
