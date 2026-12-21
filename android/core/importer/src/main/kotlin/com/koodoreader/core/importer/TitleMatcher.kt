package com.koodoreader.core.importer

import java.text.Normalizer
import java.util.Locale

/**
 * 同名判断（对照 Reeden 的匹配语义）：导入的书与书库已有书是否算“同一本”。
 *
 * 规则（与 Reeden 文档一致）：
 *  - 首尾括号里的内容默认忽略（(上) 这类卷册标记除外）；
 *  - 作者模式忽略：`书名 - 作者`、`书名 作者：某某`；
 *  - 空格、标点、全半角、大小写永远忽略；
 *  - 卷册标记（(上)/(下)/第 2 卷/卷 3）永远视为不同的书；
 *  - 自定义忽略规则（每行一个正则）在卷册检测之前应用；
 *  - 书名中间的括号不忽略。
 */
object TitleMatcher {

    /** 卷册标记：括号内命中则视为“不同卷”，不剥除。 */
    private val VOLUME_MARKER = Regex(
        "^(上|中|下|前|后|续|终|全集|完本|" +
            "第?\\s*[0-9一二三四五六七八九十百千]+\\s*[卷册部集篇]|卷\\s*[0-9一二三四五六七八九十百千]+)$",
    )

    /** `作者：某某` / `作者:某某` 尾缀。 */
    private val AUTHOR_LABEL_SUFFIX = Regex("\\s*作者\\s*[:：]\\s*[^\\s].*$")

    /** 尾部的括号组（可重复），逐组判断是否卷册标记。 */
    private val TRAILING_BRACKET = Regex("[\\[【（(]([^\\[\\]【】（）()]*)[\\]】）)]\\s*$")
    private val LEADING_BRACKET = Regex("^\\s*[\\[【（(][^\\[\\]【】（）()]*[\\]】）)]")

    /** 分隔符 + 短作者名（无数字、非卷册标记时按作者处理）。 */
    private val DASH_AUTHOR_SUFFIX = Regex("\\s+[-–—]\\s+(\\S.*)$")

    /**
     * 把原始书名归一到“用于比较”的形式。两边都用同一函数，
     * 相等即视为同一本书。
     *
     * @param customRules 用户自定义忽略正则（已编译；非法行由
     *   [parseCustomRules] 过滤，不会传进来）
     */
    fun normalize(raw: String, customRules: List<Regex> = emptyList()): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        for (rule in customRules) {
            text = rule.replace(text, "").trim()
        }
        // 首部括号：总是忽略。
        while (true) {
            val match = LEADING_BRACKET.find(text) ?: break
            text = text.removeRange(match.range).trim()
        }
        // 尾部括号：卷册标记保留，其余剥除。
        while (true) {
            val match = TRAILING_BRACKET.find(text) ?: break
            val inner = match.groupValues[1].trim()
            if (VOLUME_MARKER.matches(inner)) break
            text = text.removeRange(match.range).trim()
        }
        text = AUTHOR_LABEL_SUFFIX.replace(text, "").trim()
        DASH_AUTHOR_SUFFIX.find(text)?.let { match ->
            val suffix = match.groupValues[1].trim()
            val looksLikeAuthor =
                suffix.length in 1..12 &&
                    suffix.none { it.isDigit() } &&
                    !VOLUME_MARKER.matches(suffix)
            if (looksLikeAuthor) text = text.substring(0, match.range.first).trim()
        }
        // 全半角统一（NFKC）→ 小写 → 只留字母数字（去空格标点）。
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
        return normalized.filter { it.isLetterOrDigit() }
    }

    /**
     * 解析设置里的自定义忽略规则（每行一个正则）。
     * 非法行被忽略（与 Reeden 一样不阻塞导入），空行跳过。
     */
    fun parseCustomRules(text: String): List<Regex> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> runCatching { Regex(line) }.getOrNull() }
            .toList()
}
