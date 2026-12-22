package com.koodoreader.reader.epubhost

import android.graphics.Paint
import com.koodoreader.engine.layout.TextMeasurer

/**
 * 设备端 [TextMeasurer]：`TextPaint.measureText` 驱动，与分页引擎的契约
 * 一致（宽度像素、letter-spacing 逐字符叠加、行盒 ascent/descent）。
 *
 * 这是「真机渲染 = 分页测量」的关键一环：JVM 测试用确定性 measurer 跑
 * 分页算法，设备用这套 TextPaint 口径跑同一算法，产出的行几何（x/y/
 * baseline）与 Canvas 绘制完全对应——CFI 行级定位因此与所见图文一致。
 *
 * @param density 屏幕密度（sp→px 换算，LayoutTokens.fontSizePx 是 sp 值 ×
 *   density 得物理 px，与 Canvas 的 onSizeChanged px 一致）
 * @param fontFamily 默认字体（null = 系统默认；字体切换后续卡从
 *   FontManager/TypefaceCache 注入）
 */
class AndroidTextMeasurer(
    private val density: Float,
    fontFamily: android.graphics.Typeface? = null,
    private val fallback: com.koodoreader.reader.shell.FontFallbackResolver =
        com.koodoreader.reader.shell.SystemFallbackResolver(),
) : TextMeasurer {

    private val family: android.graphics.Typeface? = fontFamily

    /**
     * Paint cache keyed by textSize + typeface. Measurement only ever READS
     * the paint, so a shared instance stays deterministic while dropping the
     * per-call Java + native allocation from the pagination hot path.
     */
    private val paints = HashMap<Pair<Float, android.graphics.Typeface?>, Paint>()

    override fun width(text: String, fontSizePx: Float, letterSpacingPx: Float): Float =
        runWidth(text, fontSizePx, letterSpacingPx)

    override fun prefixWidth(text: String, endExclusive: Int, fontSizePx: Float, letterSpacingPx: Float): Float =
        runWidth(text.substring(0, endExclusive.coerceIn(0, text.length)), fontSizePx, letterSpacingPx)

    override fun lineHeightPx(fontSizePx: Float): Float {
        val fm = paint(fontSizePx).fontMetrics
        return fm.descent - fm.ascent
    }

    override fun ascentPx(fontSizePx: Float): Float = -paint(fontSizePx).fontMetrics.ascent

    /**
     * letter-spacing 是「字符间」叠加（引擎契约）；Android 的
     * TextPaint.letterSpacing 是 em 单位且作用于整段——逐字符测量求和才能
     * 满足 prefixWidth 的切片一致性（monotonic 二分前提，见接口 KDoc）。
     *
     * 单字符调用（MemoizingTextMeasurer 的增量路径）走快路径：一次
     * measureText，无循环。
     */
    private fun runWidth(text: String, fontSizePx: Float, letterSpacingPx: Float): Float {
        if (text.isEmpty()) return 0f
        var width = 0f
        for (i in text.indices) {
            // Same fallback decision the renderer makes per character.
            val typeface = fallback.resolveChar(text[i], family)
            width += paint(fontSizePx, typeface).measureText(text, i, i + 1)
            if (i > 0) width += letterSpacingPx
        }
        return width
    }

    /** 缓存的 Paint（textSize + typeface 键）。测量期间只读共享实例，行为确定。 */
    private fun paint(
        fontSizePx: Float,
        typeface: android.graphics.Typeface? = family,
    ): Paint = paints.getOrPut(fontSizePx to typeface) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = fontSizePx * density
            letterSpacing = 0f
        }
    }
}
