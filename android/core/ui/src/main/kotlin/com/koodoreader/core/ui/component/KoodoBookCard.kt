package com.koodoreader.core.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.ColorTokens
import com.koodoreader.core.designsystem.MotionTokens
import com.koodoreader.core.designsystem.SpaceTokens
import com.koodoreader.core.ui.theme.KoodoCoverShape

/**
 * UI model for a book tile.
 *
 * Deliberately NOT `BookEntity`: `:core:ui` must not depend on `:core:data`, so
 * the design system stays reusable by `:app` and `:feature:*` alike and Compose
 * Preview needs no database. The caller maps its own row into this.
 *
 * ### Interface inversion
 * The library's previous `BookCard` took a `BookEntity` directly and decoded its
 * own cover, which coupled a UI component to the data layer, to `Context`, to
 * bitmap IO and to the app's i18n. This model plus the `cover: Painter?`
 * parameter is what breaks that: **cover resolution stays with the caller**.
 */
@Immutable
data class BookCardModel(
    val title: String,
    val author: String? = null,
    /** Already localised/uppercased by the caller (e.g. "EPUB"). */
    val formatLabel: String? = null,
    /** Stable identity used to pick a placeholder colour. */
    val coverSeed: String,
    val isFavorite: Boolean = false,
    /**
     * Reading progress as a 0..1 fraction, or null when the book has not been
     * opened yet.
     *
     * The card shows this as a percentage badge in the cover's bottom-right
     * corner, so the user can see at a glance which books are half-read. The
     * value is passed in rather than looked up, because `:core:ui` must not
     * depend on the data layer.
     */
    val progressFraction: Float? = null,
) {
    /**
     * The author alone, or null when the book has none.
     *
     * The author and the format are rendered on separate lines: the author
     * is content, the format is a tag, and one muted "author · format" line
     * read as a single grey smear.
     */
    val authorLine: String?
        get() = author?.takeIf { it.isNotBlank() }
}

/**
 * Grid tile for the library.
 *
 * @param cover decoded cover, or null to draw the deterministic placeholder.
 * @param favoriteContentDescription screen-reader label for the star. Null hides
 *   the star from accessibility — pass a localised string, never a literal.
 * @param menu long-press sheet. Supplied by the caller so its wording goes
 *   through the app's i18n instead of being hardcoded in the design system.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KoodoBookCard(
    model: BookCardModel,
    cover: Painter?,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    favoriteContentDescription: String? = null,
    menu: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
    /** True while the caller is still resolving the cover → shimmer placeholder. */
    coverLoading: Boolean = false,
    /** Multi-select mode is on; exposes checkbox semantics for TalkBack. */
    selectionActive: Boolean = false,
    /** Selection state of this tile, read by screen readers in multi-select. */
    selected: Boolean = false,
    /**
     * Hide the title/author lines and show the artwork alone.
     *
     * The grid becomes a "cover wall": more books per screen once the reader
     * knows the library by sight. The title still reaches TalkBack through the
     * cover's contentDescription, so the mode stays accessible.
     */
    coverOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clickableModifier = if (selectionActive) {
        Modifier.semantics {
            role = Role.Checkbox
            this.selected = selected
        }
    } else {
        Modifier
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    BoxWithConstraints(modifier = modifier) {
        // P1-14: what fits on a tile depends on its width, which the grid
        // decides from the window — so the tier is measured, not configured.
        val tier = BookCardTier.forWidthDp(maxWidth.value)
        val titleStyle = if (tier == BookCardTier.REGULAR) {
            MaterialTheme.typography.titleSmall
        } else {
            MaterialTheme.typography.bodyMedium
        }
        Column(
            modifier = clickableModifier
                .koodoPressScale()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            Box(
                // The cover is a physical object on a shelf: a 12dp radius and
                // a soft contact shadow make it read as a book rather than as
                // a coloured rectangle. The shadow is clipped to the same
                // shape as the artwork, so the two edges are one line.
                modifier = Modifier.bookCardShadow(KoodoBookCardShape, dark),
            ) {
                KoodoBookCover(
                    model = model,
                    cover = cover,
                    coverLoading = coverLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(COVER_ASPECT)
                        .clip(KoodoBookCardShape),
                )
                // Format label, top-left: what kind of file this is, at a
                // glance, without spending a line of text below the cover.
                model.formatLabel?.takeIf { it.isNotBlank() }?.let { label ->
                    CoverBadge(
                        text = label,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(SpaceTokens.BADGE_EDGE_INSET.dp),
                    )
                }
                // Reading progress, bottom-right: which books are half-read.
                // A percentage badge needs room, and at ~104dp it covered a
                // third of the artwork — so the progress is a slim bar along
                // the bottom edge of the cover instead, which reads at any
                // tile size and never hides the picture.
                model.progressFraction
                    ?.takeIf { it > 0f }
                    ?.let { fraction ->
                        CoverProgressBar(
                            fraction = fraction,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(),
                        )
                    }
                if (model.isFavorite) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = favoriteContentDescription,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                }
            }
            if (!coverOnly) {
                Text(
                    text = model.title,
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = SpaceTokens.COVER_TO_TEXT.dp),
                )
                // The author and the format are different kinds of information:
                // the author is content, the format is a tag. Rendering them on
                // one muted line made the tile read as a single grey smear, so
                // the author keeps the line and the format becomes a small
                // uppercase tag beside the progress badge.
                model.authorLine?.let { author ->
                    Text(
                        text = author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = SpaceTokens.TEXT_LINE_GAP.dp),
                    )
                }
                model.formatLabel?.takeIf { it.isNotBlank() }?.let { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(top = SpaceTokens.TEXT_LINE_GAP.dp),
                    )
                }
            }
        }
        menu(this)
    }
}

/**
 * Compact list-view row (view mode = list).
 *
 * Long-press + menu slot mirror [KoodoBookCard] so grid and list expose the
 * same per-book actions — the menu wording comes from the caller's i18n.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KoodoBookRow(
    model: BookCardModel,
    cover: Painter?,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    favoriteContentDescription: String? = null,
    menu: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
    /** True while the caller is still resolving the cover → shimmer placeholder. */
    coverLoading: Boolean = false,
    /** Multi-select mode is on; exposes checkbox semantics for TalkBack. */
    selectionActive: Boolean = false,
    /** Selection state of this row, read by screen readers in multi-select. */
    selected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clickableModifier = if (selectionActive) {
        Modifier.semantics {
            role = Role.Checkbox
            this.selected = selected
        }
    } else {
        Modifier
    }
    Box(modifier = modifier) {
        Row(
            modifier = clickableModifier
                .fillMaxWidth()
                .koodoPressScale()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KoodoBookCover(
                model = model,
                cover = cover,
                coverLoading = coverLoading,
                modifier = Modifier
                    .width(48.dp)
                    .aspectRatio(COVER_ASPECT)
                    .clip(KoodoBookCardShape),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Author and format get their own lines for the same reason
                // as on the tile: one muted line of "author · format" read as
                // a grey smear.
                model.authorLine?.let { author ->
                    Text(
                        text = author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = SpaceTokens.TEXT_LINE_GAP.dp),
                    )
                }
                model.formatLabel?.takeIf { it.isNotBlank() }?.let { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(top = SpaceTokens.TEXT_LINE_GAP.dp),
                    )
                }
            }
            if (model.isFavorite) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = favoriteContentDescription,
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        menu(this)
    }
}

/** Cover phases: shimmer while decoding, art when decoded, else placeholder. */
private enum class CoverPhase { LOADING, READY, FAILED }

/**
 * Reading progress as a slim bar along the bottom edge of the cover.
 *
 * A percentage badge needed a corner of its own and, on a phone-sized tile,
 * covered a third of the artwork. A bar reads at any size, never hides the
 * picture, and still answers "how far did I get?" at a glance.
 */
@Composable
private fun CoverProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(PROGRESS_BAR_HEIGHT)
            .background(Color.Black.copy(alpha = 0.28f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/** Height of the cover progress bar, in dp. */
private val PROGRESS_BAR_HEIGHT = 3.dp

/** Cover art, shimmer while loading, or the deterministic placeholder when
 *  nothing decoded (resolution failed / no cover at all). */
@Composable
private fun KoodoBookCover(
    model: BookCardModel,
    cover: Painter?,
    coverLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    val phase = when {
        cover != null -> CoverPhase.READY
        coverLoading -> CoverPhase.LOADING
        else -> CoverPhase.FAILED
    }
    Crossfade(
        targetState = phase,
        animationSpec = tween(MotionTokens.NORMAL),
        label = "bookCover",
    ) { current ->
        when (current) {
            CoverPhase.READY -> Image(
                painter = cover!!,
                contentDescription = model.title,
                modifier = modifier,
                contentScale = ContentScale.Crop,
            )
            CoverPhase.LOADING -> Box(modifier = modifier.shimmer())
            CoverPhase.FAILED -> Box(
                modifier = modifier.background(
                    Color(ColorTokens.coverPlaceholderFor(model.coverSeed)),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = model.title.firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                )
            }
        }
    }
}

/**
 * Standard book-cover aspect ratio (width / height). ~1:1.39, matching the
 * 0.72 the library grid used, kept as one constant so the grid and the list row
 * cannot drift apart.
 */
private const val COVER_ASPECT = 0.72f
