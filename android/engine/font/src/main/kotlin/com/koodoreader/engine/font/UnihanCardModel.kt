package com.koodoreader.engine.font

import java.text.Normalizer

/** UI-ready model for the offline Unihan pronunciation / recognition card. */
data class UnihanCardInfo(
    val codePoint: Int,
    val charText: String,
    val hexLabel: String,
    val pinyinDisplay: String,
    val readingNote: String,
    val strokesText: String,
    val radicalText: String,
    val radicalNumber: Int,
    val radicalGlyph: String,
    val nfcStandardChar: String?,
    val isPua: Boolean,
    val isCompatibility: Boolean,
)

/**
 * Builds [UnihanCardInfo] from an [UnihanIndex] entry, applying:
 *  - NFC compatibility folding note (`F900..FAD9` compatibility glyphs → unified standard code point);
 *  - PUA notice (private-use characters whose glyph depends on a specific font mapping);
 *  - reading provenance labels (explicit `kMandarin` vs other/参考音);
 *  - Kangxi radical glyph (U+2F00 + radical - 1) and residual stroke count.
 */
object UnihanCardModelBuilder {

    fun isPuaCodePoint(cp: Int): Boolean =
        (cp in 0xe000..0xf8ff) || (cp in 0xf0000..0xffffd) || (cp in 0x100000..0x10fffd)

    fun isCompatibilityCodePoint(cp: Int): Boolean =
        (cp in 0xf900..0xfaff) || (cp in 0x2f800..0x2fa1f)

    fun build(entry: UnihanEntry): UnihanCardInfo {
        val cp = entry.codePoint
        val charText = String(Character.toChars(cp))

        val nfcFolded = runCatching { Normalizer.normalize(charText, Normalizer.Form.NFC) }.getOrDefault(charText)
        val nfcSingleCp: String? = run {
            if (nfcFolded != charText) {
                var count = 0
                var i = 0
                while (i < nfcFolded.length) { i += Character.charCount(nfcFolded.codePointAt(i)); count++ }
                if (count == 1) nfcFolded else null
            } else null
        }

        val pinyinDisplay: String
        val readingNote: String
        when {
            entry.pinyin.isNotBlank() && entry.hasMandarin -> {
                pinyinDisplay = entry.pinyin
                readingNote = ""
            }
            entry.pinyin.isNotBlank() -> {
                pinyinDisplay = entry.pinyin
                readingNote = "参考读音（多音字或非现代汉语标准单音字收录）"
            }
            else -> {
                pinyinDisplay = "未收录普通话读音"
                readingNote = "字形卡可正常显示，读音字段在 Unihan 中为空"
            }
        }

        val strokesText = if (entry.strokes > 0) "${entry.strokes} 画" else "笔画未收录"
        val radicalText = if (entry.radical in 1..214) {
            buildString {
                append("部首 ").append(radicalGlyphOrEmpty(entry.radical))
                append("（第 ").append(entry.radical).append(" 部）")
                if (entry.residualStrokes > 0) append(" · 部外 ").append(entry.residualStrokes).append(" 画")
            }
        } else "部首未收录"

        val pua = isPuaCodePoint(cp)
        val compat = isCompatibilityCodePoint(cp)

        return UnihanCardInfo(
            codePoint = cp,
            charText = charText,
            hexLabel = "U+" + cp.toString(16).uppercase(),
            pinyinDisplay = pinyinDisplay,
            readingNote = when {
                nfcSingleCp != null -> "兼容字形折叠为标准字 " + hexLabelOf(nfcSingleCp.codePointAt(0)) + (if (readingNote.isNotEmpty()) " · $readingNote" else "")
                pua -> "私用区（PUA）字符 · 字形依赖特定字体映射"
                else -> readingNote
            },
            strokesText = strokesText,
            radicalText = radicalText,
            radicalNumber = entry.radical,
            radicalGlyph = entry.radicalGlyph,
            nfcStandardChar = nfcSingleCp,
            isPua = pua,
            isCompatibility = compat,
        )
    }

    /** Compose a card model with optional lookup index to enrich standard-folded char pinyin when own pinyin missing. */
    fun buildWithFallback(entry: UnihanEntry, index: UnihanIndex? = null): UnihanCardInfo {
        val base = build(entry)
        if (entry.pinyin.isNotBlank() || index == null) return base
        val fold = base.nfcStandardChar ?: return base
        val fCp = fold.codePointAt(0)
        val target = index.lookup(fCp) ?: return base
        if (target.pinyin.isBlank()) return base
        return base.copy(
            pinyinDisplay = target.pinyin,
            readingNote = "兼容字形（折叠为标准字 ${base.hexLabelOfChar(fold)} 后取参考读音）",
        )
    }

    private fun hexLabelOf(cp: Int) = "U+" + cp.toString(16).uppercase()
    private fun UnihanCardInfo.hexLabelOfChar(s: String) = hexLabelOf(s.codePointAt(0))
    private fun radicalGlyphOrEmpty(radical: Int) =
        if (radical in 1..214) String(Character.toChars(0x2f00 + radical - 1)) else ""
}
