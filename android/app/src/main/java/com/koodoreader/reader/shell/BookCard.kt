package com.koodoreader.reader.shell

import android.graphics.BitmapFactory
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import com.koodoreader.reader.R
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.ui.component.BookCardModel
import com.koodoreader.core.ui.component.KoodoBookCardShape
import com.koodoreader.core.ui.component.KoodoBookCard
import com.koodoreader.core.ui.component.KoodoBookRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Library tiles — now a thin ADAPTER over `:core:ui`'s components.
 *
 * ### What stayed here and why (interface inversion)
 * This file used to BE the component, taking a [BookEntity] and decoding its own
 * cover. That coupled a card to `:core:data`, `Context`, bitmap IO and the app's
 * i18n, so it could not live in the shared design system. Now:
 *
 *  - the model is `:core:ui`'s [BookCardModel] (mapped by [toCardModel] below);
 *  - COVER RESOLUTION STAYS HERE — base64 row + on-disk cover file needs
 *    `Context` and `BitmapFactory`, which the design system must not touch. It
 *    hands the component a finished [Painter].
 *  - the long-press menu is passed as a slot, so its wording uses `t()` here
 *    rather than being hardcoded inside the shared component.
 *
 * No business logic lives in this file; the placeholder palette it used to
 * define moved to `ColorTokens.COVER_PLACEHOLDERS`.
 */
private fun BookEntity.toCardModel(
    isFavorite: Boolean,
    progressFraction: Float? = null,
) = BookCardModel(
    title = name.orEmpty(),
    author = author,
    formatLabel = format?.uppercase(),
    coverSeed = key,
    isFavorite = isFavorite,
    progressFraction = progressFraction,
)

/** Grid tile (view mode = grid). */
@Composable
fun BookCard(
    book: BookEntity,
    onClick: () -> Unit,
    /** Bump (e.g. after an import) to re-resolve the on-disk cover file. */
    coverVersion: Int = 0,
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onMoveToTrash: () -> Unit = {},
    onAddToShelf: () -> Unit = {},
    onShowDetails: () -> Unit = {},
    /**
     * Non-null when the shelf is showing a user shelf: offers "remove from this
     * shelf". Without it a book could only leave a shelf by deleting the whole
     * shelf (ShelfLogic.removeBooks had no caller).
     */
    onRemoveFromShelf: (() -> Unit)? = null,
    /** P1-7：私密标记切换；null = 菜单不显示该项。 */
    onTogglePrivate: (() -> Unit)? = null,
    /** D-EDIT-03：章节文本编辑入口；null = 菜单不显示（非 EPUB 或宿主未启用）。 */
    onEditChapters: (() -> Unit)? = null,
    selectionActive: Boolean = false,
    selected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    /** 已进入多选时长按另一本 = 区间扩选；null 时与点选一致。 */
    onLongPressSelection: (() -> Unit)? = null,
    isPinned: Boolean = false,
    onTogglePinned: (() -> Unit)? = null,
    /** Reading progress 0..1; shown as a badge on the cover. */
    progressFraction: Float? = null,
    /** Grid shows the artwork alone, no title/author lines. */
    coverOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val coverState = rememberCoverState(book.cover, book.key, coverVersion)
    KoodoBookCard(
        model = book.toCardModel(isFavorite, progressFraction),
        cover = (coverState as? CoverState.Ready)?.painter,
        coverLoading = coverState is CoverState.Loading,
        selectionActive = selectionActive,
        selected = selected,
        coverOnly = coverOnly,
        onClick = if (selectionActive) onToggleSelection else onClick,
        // Long-press now enters multi-select directly; the per-book menu moved
        // to an explicit MoreVert button (see below).
        onLongClick = onLongPressSelection ?: onToggleSelection,
        // Was the hardcoded literal "Favorite", i.e. an untranslated string
        // exposed to TalkBack. Now routed through i18n; the key is added to
        // src/assets/locales/en.json with the rest of the W6a keys.
        favoriteContentDescription = t("Favorite"),
        menu = {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.BottomEnd),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = t("More options"),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(t("Book Detail")) },
                    onClick = { onShowDetails(); menuOpen = false },
                )
                val editRow = onEditChapters
                if (editRow != null) {
                    DropdownMenuItem(
                        text = { Text(t("Edit chapters")) },
                        onClick = { editRow(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(if (isFavorite) t("Remove from favorite") else t("Add to favorite"))
                    },
                    onClick = { onToggleFavorite(); menuOpen = false },
                )
                val pinRow = onTogglePinned
                if (pinRow != null) {
                    DropdownMenuItem(
                        text = { Text(if (isPinned) t("Unpin") else t("Pin")) },
                        onClick = { pinRow(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = { Text(t("Select")) },
                    onClick = { onToggleSelection(); menuOpen = false },
                )
                DropdownMenuItem(
                    text = { Text(t("Move to trash")) },
                    onClick = { onMoveToTrash(); menuOpen = false },
                )
                val togglePrivateRow = onTogglePrivate
                if (togglePrivateRow != null) {
                    DropdownMenuItem(
                        text = {
                            Text(if (book.isPrivate) t("Unmark as private") else t("Mark as private"))
                        },
                        onClick = { togglePrivateRow(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = { Text(t("Add to shelf")) },
                    onClick = { onAddToShelf(); menuOpen = false },
                )
                val removeFromShelfRow = onRemoveFromShelf
                if (removeFromShelfRow != null) {
                    DropdownMenuItem(
                        text = { Text(t("Remove from shelf")) },
                        onClick = { removeFromShelfRow(); menuOpen = false },
                    )
                }
            }
        },
        modifier = modifier.then(
            if (selected) {
                // The selection ring follows the CARD's 12dp radius: a ring
                // with different corners than the object it outlines reads as
                // a misalignment, not as a selection.
                Modifier.border(
                    2.dp,
                    MaterialTheme.colorScheme.primary,
                    KoodoBookCardShape,
                )
            } else {
                Modifier
            },
        ),
    )
}

/** Compact list-view row (view mode = list) — same menu actions as the grid. */
@Composable
fun BookListRow(
    book: BookEntity,
    isFavorite: Boolean,
    coverVersion: Int = 0,
    onToggleFavorite: (() -> Unit)? = null,
    onMoveToTrash: (() -> Unit)? = null,
    onAddToShelf: (() -> Unit)? = null,
    onShowDetails: (() -> Unit)? = null,
    /** Non-null while a user shelf is shown: offers "remove from this shelf". */
    onRemoveFromShelf: (() -> Unit)? = null,
    /** P1-7：私密标记切换；null = 菜单不显示该项。 */
    onTogglePrivate: (() -> Unit)? = null,
    selectionActive: Boolean = false,
    selected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    /** 已进入多选时长按另一本 = 区间扩选；null 时与点选一致。 */
    onLongPressSelection: (() -> Unit)? = null,
    isPinned: Boolean = false,
    onTogglePinned: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    /** Reading progress 0..1; shown as a badge on the cover. */
    progressFraction: Float? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val hasMenu = onToggleFavorite != null || onMoveToTrash != null || onAddToShelf != null ||
        onShowDetails != null || onRemoveFromShelf != null
    val coverState = rememberCoverState(book.cover, book.key, coverVersion)
    KoodoBookRow(
        model = book.toCardModel(isFavorite, progressFraction),
        cover = (coverState as? CoverState.Ready)?.painter,
        coverLoading = coverState is CoverState.Loading,
        selectionActive = selectionActive,
        selected = selected,
        onClick = if (selectionActive) onToggleSelection else onClick,
        // Long-press enters multi-select directly; the menu keeps its explicit
        // trigger so grid and row behave the same.
        onLongClick = onLongPressSelection ?: onToggleSelection,
        favoriteContentDescription = t("Favorite"),
        menu = if (hasMenu) ({
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.BottomEnd),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = t("More options"),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (onShowDetails != null) {
                    DropdownMenuItem(
                        text = { Text(t("Book Detail")) },
                        onClick = { onShowDetails(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(if (isFavorite) t("Remove from favorite") else t("Add to favorite"))
                    },
                    onClick = { onToggleFavorite?.invoke(); menuOpen = false },
                )
                val pinRow = onTogglePinned
                if (pinRow != null) {
                    DropdownMenuItem(
                        text = { Text(if (isPinned) t("Unpin") else t("Pin")) },
                        onClick = { pinRow(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = { Text(t("Select")) },
                    onClick = { onToggleSelection(); menuOpen = false },
                )
                DropdownMenuItem(
                    text = { Text(t("Move to trash")) },
                    onClick = { onMoveToTrash?.invoke(); menuOpen = false },
                )
                val togglePrivate = onTogglePrivate
                if (togglePrivate != null) {
                    DropdownMenuItem(
                        text = {
                            Text(if (book.isPrivate) t("Unmark as private") else t("Mark as private"))
                        },
                        onClick = { togglePrivate(); menuOpen = false },
                    )
                }
                DropdownMenuItem(
                    text = { Text(t("Add to shelf")) },
                    onClick = { onAddToShelf?.invoke(); menuOpen = false },
                )
                val removeFromShelf = onRemoveFromShelf
                if (removeFromShelf != null) {
                    DropdownMenuItem(
                        text = { Text(t("Remove from shelf")) },
                        onClick = { removeFromShelf(); menuOpen = false },
                    )
                }
            }
        }) else ({}),
        modifier = modifier.then(
            if (selected) {
                Modifier.border(
                    2.dp,
                    MaterialTheme.colorScheme.primary,
                    KoodoBookCardShape,
                )
            } else {
                Modifier
            },
        ),
    )
}

/** Tri-state cover resolution: shimmer while decoding, art once ready. */
internal sealed interface CoverState {
    data object Loading : CoverState
    data class Ready(val painter: BitmapPainter) : CoverState
    data object Failed : CoverState
}

/**
 * Resolve the cover for a book into a [CoverState].
 *
 * Row base64 first (desktop-imported rows), then the `cover/` dir file written by
 * the native import ([CoverStore]), else [CoverState.Failed] → the component
 * draws its deterministic placeholder.
 */
@Composable
internal fun rememberCoverState(
    cover: String?,
    seed: String,
    coverVersion: Int,
): CoverState {
    val context = LocalContext.current
    val coverStore = remember(context) { CoverStore(context) }
    val state by produceState<CoverState>(
        initialValue = CoverState.Loading,
        cover, seed, coverVersion,
    ) {
        // BitmapPainter rather than an `asImagePainter()` extension: the
        // extension is not available in this Compose BOM's ui-graphics artifact.
        value = decodeCover(cover, coverStore.fileFor(seed))
            ?.let { CoverState.Ready(BitmapPainter(it)) }
            ?: CoverState.Failed
    }
    return state
}

private suspend fun decodeCover(
    cover: String?,
    coverFile: java.io.File?,
): ImageBitmap? = withContext(Dispatchers.IO) {
    // Reuse the shared thumbnail cache/sampler; avoid full-size uncached decodes on scroll.
    val key = "${coverFile?.absolutePath ?: "base64"}:${cover?.hashCode() ?: 0}:${coverFile?.lastModified() ?: 0L}"
    val cached = com.koodoreader.reader.shell.CoverBitmapCache.peek(key)
        ?: run {
            val bytes: ByteArray? = when {
                !cover.isNullOrBlank() -> runCatching {
                    android.util.Base64.decode(cover.substringAfter("base64,", ""), android.util.Base64.DEFAULT)
                }.getOrNull()
                coverFile != null && coverFile.isFile && coverFile.length() > 0L -> coverFile.readBytes()
                else -> null
            }
            if (bytes == null) null else {
                // Sample to ~480 px long edge
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 480) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    ?.also { bmp ->
                        com.koodoreader.reader.shell.CoverBitmapCache.put(key, 0L, bmp)
                    }
            }
        }
    cached?.asImageBitmap()
}
