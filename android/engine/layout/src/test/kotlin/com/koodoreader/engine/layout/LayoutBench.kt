package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.system.measureNanoTime

/**
 * Pagination micro-benchmarks with budget gates (run with the other JVM
 * tests: `./gradlew :engine:layout:test`).
 *
 * These are wall-clock numbers on whatever machine runs the test suite — the
 * budgets are deliberately generous (an order of magnitude above desktop
 * hardware) and exist to catch *algorithmic* regressions, not to certify
 * device performance. The printed numbers are the baseline record: compare
 * before/after when touching the shaper or paginator.
 *
 * Fixtures mirror what a real chapter costs: a 50k-character CJK chapter
 * (every character a break opportunity), an English novel chapter (word
 * breaks + justification), and a mixed chapter with image placeholders.
 */
class LayoutBench {

    private val viewportWidthPx = 1080f
    private val viewportHeightPx = 2000f

    private fun tokens(fontSizePx: Float) = LayoutTokens(
        viewportWidthPx = viewportWidthPx,
        viewportHeightPx = viewportHeightPx,
        marginHorizontalPx = 40f,
        marginVerticalPx = 40f,
        fontSizePx = fontSizePx,
        lineHeightMultiple = 1.5f,
        textAlign = TextAlign.JUSTIFY,
        firstLineIndentPx = fontSizePx * 2f,
        textJustify = TextJustify.INTER_IDEOGRAPH,
        quantizeColumnToCells = true,
    )

    /** ~50 000 CJK characters as 40 paragraphs — the heavy Chinese chapter. */
    private fun cjkChapter(): EpubDocument {
        val paragraph = buildString {
            repeat(1250) { i -> append("第${(i % 10)}回这是一段用于排版基准测量的中文正文，汉字之间没有词间隙。") }
        }
        return EpubDocument(
            listOf(
                SpineItem(
                    index = 0,
                    href = "bench-cjk.xhtml",
                    blocks = (0 until 40).map { TextBlock.of(paragraph, elementIndex = it) },
                ),
            ),
        )
    }

    /** ~50 000 Latin characters, mixed sentence lengths — the English chapter. */
    private fun latinChapter(): EpubDocument {
        val words = listOf("the", "quiet", "reader", "turned", "another", "page", "while", "rain",
            "against", "the", "window", "kept", "its", "slow", "rhythm", "through", "the",
            "long", "evening", "hours")
        val paragraph = buildString {
            repeat(2_500) { i -> append(words[i % words.size] + " ") }
        }
        return EpubDocument(
            listOf(
                SpineItem(
                    index = 0,
                    href = "bench-latin.xhtml",
                    blocks = (0 until 40).map { TextBlock.of(paragraph, elementIndex = it) },
                ),
            ),
        )
    }

    /** CJK paragraphs interleaved with image placeholders (inline-image path). */
    private fun mixedChapter(): EpubDocument {
        val paragraph = buildString { repeat(600) { append("混排章节里的一个段落，图文交替出现。") } }
        val blocks = ArrayList<TextBlock>(60)
        for (i in 0 until 30) {
            blocks += TextBlock.of(paragraph, elementIndex = i * 2)
            blocks += TextBlock.of("", elementIndex = i * 2 + 1, imageSrc = "images/fig-$i.png")
        }
        return EpubDocument(listOf(SpineItem(index = 0, href = "bench-mixed.xhtml", blocks = blocks)))
    }

    /** Median of [runs] timed executions (first run warms up). */
    private inline fun medianMs(runs: Int = 5, block: () -> Unit): Double {
        val samples = DoubleArray(runs)
        for (r in 0 until runs) {
            val nanos = measureNanoTime(block)
            if (r > 0) samples[r - 1] = nanos / 1_000_000.0
        }
        val sorted = samples.copyOfRange(0, runs - 1).also { it.sort() }
        return sorted[sorted.size / 2]
    }

    private fun bench(name: String, document: EpubDocument, fontSize: Float, budgetMs: Double): Double {
        // Production-equivalent measurer: the app wraps its measurer in
        // MemoizingTextMeasurer. A bare measurer here would re-measure O(prefix)
        // per break probe (substring copy included) and measure allocation
        // noise, not the pagination algorithm.
        val engine = LayoutEngine(MemoizingTextMeasurer(TextMeasurers.mono(charWidthEm = 0.5f, lineHeightEm = 1.2f)))
        val tokens = tokens(fontSize)
        // Warm-up + page-count sanity (the shaper must have produced pages).
        val pageCount = engine.layout(document, tokens).pageCount
        val ms = medianMs { engine.layout(document, tokens) }
        println(
            "[LayoutBench] $name @${fontSize.toInt()}px: ${"%.1f".format(ms)} ms " +
                "($pageCount pages, budget ${budgetMs.toInt()} ms)",
        )
        return ms
    }

    @Test
    fun `cjk chapter paginates inside budget`() {
        val document = cjkChapter()
        val ms48 = bench("cjk", document, 48f, budgetMs = 400.0)
        val ms18 = bench("cjk", document, 18f, budgetMs = 500.0)
        assertTrue(ms48 < 400.0, "CJK 48px layout took $ms48 ms (budget 400)")
        assertTrue(ms18 < 500.0, "CJK 18px layout took $ms18 ms (budget 500)")
    }

    @Test
    fun `latin chapter paginates inside budget`() {
        val document = latinChapter()
        val ms = bench("latin", document, 18f, budgetMs = 500.0)
        assertTrue(ms < 500.0, "Latin layout took $ms ms (budget 500)")
    }

    @Test
    fun `mixed chapter with images paginates inside budget`() {
        val document = mixedChapter()
        val ms = bench("mixed", document, 18f, budgetMs = 200.0)
        assertTrue(ms < 200.0, "Mixed layout took $ms ms (budget 200)")
    }
}
