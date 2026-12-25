package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.reader.shell.filterRulesForBook

/**
 * Wraps a [ChapterLoader] so every loaded chapter passes through the reader's
 * text rules. Rules with `scope == "book"` only apply when [bookKey] matches
 * their `rule.bookKey`; a null [bookKey] disables per-book rules rather than
 * risking cross-book pollution.
 */
class TextRulesChapterLoader(
    private val inner: ChapterLoader,
    private val rulesJson: String,
    private val bookKey: String? = null,
) : ChapterLoader by inner {

    private val engine = com.koodoreader.engine.feature.TextRuleEngine()
    private val rules = if (rulesJson.isBlank()) {
        emptyList()
    } else {
        runCatching {
            filterRulesForBook(
                com.koodoreader.engine.feature.TextRuleJson.importRules(rulesJson).rules,
                bookKey,
            )
        }.getOrDefault(emptyList())
    }

    override fun load(id: String, disableAuthorCss: Boolean): SpineItem {
        val item = inner.load(id, disableAuthorCss)
        if (rules.isEmpty()) return item
        val blocks = item.blocks.map { block ->
            if (block.text.isEmpty()) {
                block
            } else {
                block.copy(text = engine.applyToText(block.text, rules))
            }
        }
        return item.copy(blocks = blocks)
    }
}
