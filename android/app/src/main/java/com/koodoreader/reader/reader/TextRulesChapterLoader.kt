package com.koodoreader.reader.reader

import com.koodoreader.engine.layout.SpineItem
import com.koodoreader.engine.layout.reader.ChapterDescriptor
import com.koodoreader.engine.layout.reader.ChapterLoader
import com.koodoreader.reader.shell.ReaderPurifiedText

/**
 * Wraps a [ChapterLoader] so every loaded chapter passes through the reader's
 * text rules (D-EDIT-02: the regex replace/delete rules configured in
 * Settings → Reading).
 *
 * Why a decorator: the rules live in the app's feature state, the loaders live
 * in the format layer, and the engine must not know about either. Wrapping at
 * the host applies the rules one hop before pagination — the blocks are
 * transformed before [com.koodoreader.engine.layout.LayoutEngine] sees them,
 * so pagination, TTS offsets and highlights all agree on the same text.
 *
 * The rules snapshot is taken at construction: changing a rule takes effect
 * the next time the book is opened (same as the desktop's per-book set).
 */
class TextRulesChapterLoader(
    private val inner: ChapterLoader,
    private val rulesJson: String,
) : ChapterLoader by inner {

    private val engine = com.koodoreader.engine.feature.TextRuleEngine()
    private val rules = if (rulesJson.isBlank()) {
        emptyList()
    } else {
        runCatching {
            com.koodoreader.engine.feature.TextRuleJson.importRules(rulesJson).rules
        }.getOrDefault(emptyList())
    }

    override fun load(id: String, disableAuthorCss: Boolean): SpineItem {
        val item = inner.load(id, disableAuthorCss)
        if (rules.isEmpty()) return item
        val blocks = item.blocks.map { block ->
            if (block.text.isEmpty()) {
                block
            } else {
                // The engine applies replace/delete rules (regex or plain, with
                // group references and arithmetic); it never throws for a text
                // it cannot transform. Text replacement shifts character
                // offsets by design — the same behaviour as the desktop.
                block.copy(text = engine.applyToText(block.text, rules))
            }
        }
        return item.copy(blocks = blocks)
    }
}
