package com.koodoreader.reader.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.koodoreader.engine.layout.reader.TextLocation

/**
 * Imperative hooks from [NativeTextReaderScreen] for volume keys / [ReaderPageTurn],
 * plus shared selection-card state when the child view runs its own selection.
 */
class TextReaderScreenControl {
    var goPrevious: () -> Unit = {}
    var goNext: () -> Unit = {}
    var chapterLabel: () -> String = { "" }
    var jumpTo: (TextLocation) -> Unit = {}

    var selectionText by mutableStateOf("")
    var selectionLocation by mutableStateOf<TextLocation?>(null)

    /** Selection card anchor in NativeEpubScreen root-Box coordinates (px). */
    var selectionAnchorRect by mutableStateOf(Rect.Zero)
    var selectionArrowX by mutableStateOf(0f)

    /** Incremented by the host to ask the child view to clear its selection. */
    var selectionClearRequest by mutableIntStateOf(0)

    /** Host hooks for showing / hiding the floating selection card and double-tap lookup. */
    var onSelectionCardVisibilityChange: ((Boolean) -> Unit)? = null
    var onDoubleTapLookupRequest: (() -> Unit)? = null
    var overlaysOpenProvider: (() -> Boolean)? = null
    var onDismissOverlaysRequest: (() -> Unit)? = null

    var currentChapterId: () -> String = { "" }
}
