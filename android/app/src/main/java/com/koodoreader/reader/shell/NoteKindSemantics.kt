package com.koodoreader.reader.shell

import com.koodoreader.engine.annotate.AnnotationKind

/**
 * 统一「划线 / 想法 / 书签」口径。
 *
 * 底层编码事实（见 `AnnotationCodec`）：Room `notes` 表同时存纯划线
 * （`notes` 列为空 → `kind = HIGHLIGHT`）和带想法的划线（`notes` 列非空 →
 * `kind = NOTE`），书签在独立的 `bookmarks` 表（`kind = BOOKMARK`）。
 * 因此「划线」筛选必须是整个 notes 表（排除书签），否则用户给划线写一句
 * 想法后这条划线就会从「划线」列表里凭空消失。
 */
object NoteKindSemantics {
    /** 划线口径 = notes 表所有行（含带想法的划线），排除书签。 */
    fun isHighlight(item: NoteListItem): Boolean = item.kind != AnnotationKind.BOOKMARK

    /** 想法口径 = 写了非空想法正文的非书签条目。 */
    fun isThought(item: NoteListItem): Boolean =
        item.kind != AnnotationKind.BOOKMARK && item.noteText.isNotBlank()

    /** 无划线原文的纯想法/书评。 */
    fun isStandaloneThought(item: NoteListItem): Boolean =
        isThought(item) && item.selectedText.isBlank()
}
