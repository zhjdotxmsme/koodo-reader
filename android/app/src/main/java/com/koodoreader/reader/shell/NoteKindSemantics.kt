package com.koodoreader.reader.shell

import com.koodoreader.engine.annotate.AnnotationKind

/**
 * 统一「划线 / 想法 / 书签」口径。
 *
 * 底层编码事实（见 `AnnotationCodec`）：Room `notes` 表同时存纯划线
 * （`notes` 列为空 → `kind = HIGHLIGHT`）和带想法的划线（`notes` 列非空 →
 * `kind = NOTE`），书签在独立的 `bookmarks` 表（`kind = BOOKMARK`）。
 * 「划线」包含纯划线与**带原文**的批注（`NOTE` 且 `selectedText` 非空），
 * 但排除无原文的纯想法与书评——它们不是划线。
 */
object NoteKindSemantics {
    /** 划线口径 = 纯划线，或带原文摘录的笔记（排除书签、无原文纯想法与书评）。 */
    fun isHighlight(item: NoteListItem): Boolean =
        item.kind == AnnotationKind.HIGHLIGHT ||
            (item.kind == AnnotationKind.NOTE && item.selectedText.isNotBlank())

    /** 想法口径 = 写了非空想法正文的非书签条目。 */
    fun isThought(item: NoteListItem): Boolean =
        item.kind != AnnotationKind.BOOKMARK && item.noteText.isNotBlank()

    /** 无划线原文的纯想法/书评。 */
    fun isStandaloneThought(item: NoteListItem): Boolean =
        isThought(item) && item.selectedText.isBlank()
}
