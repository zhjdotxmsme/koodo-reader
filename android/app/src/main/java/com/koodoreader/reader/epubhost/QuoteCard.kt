package com.koodoreader.reader.epubhost

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File

/**
 * 引用卡片：把选区摘录渲染成可分享的图片（借鉴 Vayana 的 quote card）。
 *
 * 布局文本的规则是纯逻辑（[build]），可单测；[render] 只负责 Android 绘制，
 * [share] 写缓存文件并交给系统分享面板。
 */
object QuoteCardText {

    /** 卡片正文上限：再长就不是“引用卡片”而是整页了。 */
    const val MAX_QUOTE_CHARS = 600

    data class Content(val quote: String, val attribution: String)

    /**
     * 规范化摘录：折叠空白、超长截断（带省略号）；空摘录返回 null。
     * 署名 = 书名 · 作者（缺省项省略）。
     */
    fun build(rawQuote: String, bookTitle: String?, author: String?): Content? {
        val quote = rawQuote.trim().replace(Regex("\\s+"), " ")
        if (quote.isEmpty()) return null
        val clipped = if (quote.length > MAX_QUOTE_CHARS) {
            com.koodoreader.core.common.Utf16Clusters.takeSafe(quote, MAX_QUOTE_CHARS - 1).trimEnd() + "…"
        } else {
            quote
        }
        val attribution = listOfNotNull(
            bookTitle?.trim()?.takeIf { it.isNotEmpty() },
            author?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" · ")
        return Content(clipped, attribution)
    }
}

object QuoteCardRenderer {

    private const val WIDTH = 1080
    private const val PADDING = 96f
    private const val QUOTE_SIZE = 52f
    private const val ATTR_SIZE = 34f

    /** 渲染卡片位图（白底黑字，适合分享到任意应用）。 */
    fun render(content: QuoteCardText.Content): Bitmap {
        val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = QUOTE_SIZE
            color = Color.rgb(32, 32, 32)
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val attrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = ATTR_SIZE
            color = Color.rgb(120, 120, 120)
        }
        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 160f
            color = Color.rgb(210, 210, 210)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val maxWidth = WIDTH - PADDING * 2
        val lines = wrap(content.quote, quotePaint, maxWidth)
        val lineHeight = QUOTE_SIZE * 1.5f
        val attributionHeight = if (content.attribution.isNotEmpty()) ATTR_SIZE * 2.2f else 0f
        val height = (
            PADDING * 2 + 150f + lines.size * lineHeight + attributionHeight
            ).toInt().coerceAtLeast(400)

        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawText("“", PADDING, PADDING + 130f, markPaint)
        var y = PADDING + 170f + QUOTE_SIZE
        for (line in lines) {
            canvas.drawText(line, PADDING, y, quotePaint)
            y += lineHeight
        }
        if (content.attribution.isNotEmpty()) {
            y += ATTR_SIZE
            canvas.drawText("— ${content.attribution}", PADDING, y, attrPaint)
        }
        return bitmap
    }

    /** 按像素宽度折行（中文逐字、西文按词由 Paint.breakText 决定）。 */
    internal fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        val out = ArrayList<String>()
        var rest = text
        while (rest.isNotEmpty()) {
            val rawCount = paint.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
            var count = com.koodoreader.core.common.Utf16Clusters.snapToClusterStart(rest, minOf(rawCount, rest.length))
            if (count <= 0) count = com.koodoreader.core.common.Utf16Clusters.nextClusterEnd(rest, 0)
            out += rest.substring(0, count).trimEnd()
            rest = rest.substring(count).trimStart()
        }
        return out.ifEmpty { listOf(text) }
    }

    /**
     * 写出缓存图片并打开系统分享面板。
     *
     * @return false 当分享意图无法构建（没有可用的 FileProvider）
     */
    fun share(context: Context, content: QuoteCardText.Content): Boolean {
        val bitmap = render(content)
        val dir = File(context.cacheDir, "quote-card").apply { mkdirs() }
        val file = File(dir, "quote-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
        return true
    }
}
