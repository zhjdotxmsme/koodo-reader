package com.koodoreader.reader.shell

import com.koodoreader.engine.feature.TextRule
import com.koodoreader.engine.feature.TextRuleEngine
import com.koodoreader.engine.feature.TextRuleJson
import com.koodoreader.reader.epubhost.PagedDocumentSession
import com.koodoreader.reader.zhconvert.ZhConvertBridge

/**
 * Single [PagedDocumentSession.textTransform] owner.
 *
 * Composes zh-convert with replacement rules and scopes book-specific rules to
 * [pipelineBookKey] so rules for book A never rewrite book B. Pure filtering is
 * delegated to [filterRulesForBook] (JVM-testable).
 */
object ReaderTextPipeline {

    @Volatile
    var rules: List<TextRule> = emptyList()
        private set

    @Volatile
    private var pipelineBookKey: String? = null

    private val engine = TextRuleEngine()

    @JvmOverloads
    fun setRulesJson(json: String, bookKey: String? = null) {
        pipelineBookKey = bookKey
        rules = if (json.isBlank()) {
            emptyList()
        } else {
            runCatching { TextRuleJson.importRules(json).rules }.getOrDefault(emptyList())
        }
        rewire()
    }

    fun rewire() {
        val before = PagedDocumentSession.textTransform
        ZhConvertBridge.applyTransform()
        // Zh-convert no-ops until KoodoReaderApp installs the repo; still
        // hook replacement rules so settings take effect on the next paginate.
        if (PagedDocumentSession.textTransform === before) {
            PagedDocumentSession.textTransform = { afterConvert(it, pipelineBookKey) }
        }
    }

    /** Apply book-scoped replacement rules after [converted] (already zh-converted). */
    @JvmOverloads
    fun afterConvert(converted: String, bookKey: String? = null): String {
        if (rules.isEmpty() || converted.isEmpty()) return converted
        val effectiveBookKey = bookKey ?: pipelineBookKey
        val active = filterRulesForBook(rules, effectiveBookKey)
        if (active.isEmpty()) return converted
        return engine.applyToText(converted, active)
    }
}

/** Hook used by [ZhConvertBridge] so convert + rules share one transform. */
fun installReaderTextTransform(convert: (String) -> String) {
    PagedDocumentSession.textTransform = { text ->
        ReaderTextPipeline.afterConvert(convert(text))
    }
}
