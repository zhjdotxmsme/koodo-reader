package com.koodoreader.reader.shell

import com.koodoreader.engine.feature.TextRule
import com.koodoreader.engine.feature.TextRuleEngine
import com.koodoreader.engine.feature.TextRuleJson

/**
 * Filter rules for a specific book. `scope == "book"` rules apply ONLY when
 * [bookKey] is non-null and equals `rule.bookKey`. When [bookKey] is null
 * (caller does not know which book is open) all per-book rules are dropped
 * so they can never bleed across books. Global (`scope == "all"`) rules stay.
 * Pure JVM (no Android org.json).
 */
fun filterRulesForBook(rules: List<TextRule>, bookKey: String?): List<TextRule> =
    rules.filter { rule ->
        if (rule.scope == TextRule.SCOPE_BOOK) {
            bookKey != null && rule.bookKey != null && rule.bookKey == bookKey
        } else {
            true
        }
    }

/**
 * Book-filtered bare-array rule JSON for the Foliate engine / bridge. Rule
 * objects keep their original `scope` and `bookKey` fields so JS applies the
 * same scope check with the matching bookKey. Pure JVM.
 */
fun filterRulesJsonForBook(rulesJson: String, bookKey: String?): String {
    if (rulesJson.isBlank()) return rulesJson
    val parsed = runCatching { TextRuleJson.importRules(rulesJson).rules }.getOrDefault(emptyList())
    val filtered = filterRulesForBook(parsed, bookKey)
    return TextRuleJson.exportRules(filtered)
}

/** Applies desktop-compatible text rules to plain strings (TTS, translate, copy). */
object ReaderPurifiedText {

    private val engine = TextRuleEngine()

    /**
     * @param bookKey when known, only global rules plus this book's `scope=book`
     *   rules run; when null all `scope=book` rules are excluded.
     */
    @JvmOverloads
    fun plain(text: String, textRulesJson: String, bookKey: String? = null): String {
        if (text.isEmpty() || textRulesJson.isBlank()) return text
        val rules = runCatching {
            filterRulesForBook(TextRuleJson.importRules(textRulesJson).rules, bookKey)
        }.getOrDefault(emptyList())
        if (rules.isEmpty()) return text
        return engine.applyToText(text, rules)
    }
}
