package com.biskyt.mytvplayer.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.biskyt.mytvplayer.core.vod.TitleLink
import com.biskyt.mytvplayer.ui.phone.PhoneSheet
import com.biskyt.mytvplayer.ui.theme.BOLD
import com.biskyt.mytvplayer.ui.theme.BoardStyle
import com.biskyt.mytvplayer.ui.theme.EXTRA_BOLD
import com.biskyt.mytvplayer.ui.theme.LocalAccent
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.MEDIUM
import com.biskyt.mytvplayer.ui.theme.Palette
import com.biskyt.mytvplayer.ui.theme.SEMI_BOLD
import com.biskyt.mytvplayer.ui.theme.bd
import com.biskyt.mytvplayer.ui.vod.SourceLogo
import com.biskyt.mytvplayer.ui.vod.linkLogo

// Every side panel of both apps (the owner, 2026-11-06), as MyPlexPlayer's film page boards draw them ("PlexFilmMore",
// "PlexFilmTech"). A panel is a BoardPanel of these parts, so that its style is set here only. Sizes are the boards'
// (see Board.kt).

/**
 * A side panel as the boards draw it: [width] wide (400 on most boards), with the boards' padding, and [content] in a
 * column [gap] apart that scrolls when it is taller than the screen. With [scroll] false, the column does not scroll,
 * for content that is a lazy list of its own. [dim] dims the screen behind it (not the video in the player). Keys
 * and first focus go on the content: it is in the panel's own window.
 */
@Composable
fun BoardPanel(
    onDismiss: () -> Unit,
    width: Dp = 400.bd,
    padding: PaddingValues = PaddingValues(horizontal = 26.bd, vertical = 24.bd),
    gap: Dp = BoardPanelGap,
    dim: Boolean = true,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val column = @Composable {
        // A window of its own: the screen's return to its row (see ReturnFocus) is not this panel's. Without this, the
        // panel's options would note themselves as the screen's row, and its first focus could wait on the screen's.
        CompositionLocalProvider(LocalReturnFocus provides null) {
            Column(
                if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                verticalArrangement = Arrangement.spacedBy(gap),
                content = content
            )
        }
    }
    // A phone or an unfolded foldable (the owner, 2026-11-25): a sheet from the bottom in place of the side panel.
    if (!LocalFormFactor.current.isTv) return PhoneSheet(onDismiss, dim, column)
    SidePanel(onDismiss, width = width, dim = dim, padding = padding) { column() }
}

/** A panel's title: 20, extra bold (18 for a [small] one, such as an episode's, which is longer). */
@Composable
fun BoardPanelTitle(text: String, modifier: Modifier = Modifier, small: Boolean = false) = Text(
    text,
    style = if (small) PanelTitleSmall.current else PanelTitle.current,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier
)

/** The line under a panel's title ("2021 · Drama, Mystery", the track in use): 13, muted. */
@Composable
fun BoardPanelSubtitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = PanelSubtitle.current, color = Palette.textDim, modifier = modifier)

/** A panel's running text (a plot, a programme's description): 14, at [maxLines] at most. */
@Composable
fun BoardPanelText(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, color: Color = Palette.text) =
    Text(text, style = PanelText.current, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier)

/**
 * A board's focusable surface: transparent, and filled with the accent colour while it has focus or is pressed, with
 * no ring and no zoom (a [TvCard] with fill). Its content colour is the text's, or [content] (Delete's red), and the
 * accent's own while filled; text in a colour of its own takes it from [cardColor]. [selected] (the track in use) is
 * tinted with the accent, and keeps a ring inside the fill while it has focus, so that it still shows. [onLongClick] is
 * holding OK, the remote's Menu button, or a long press.
 */
@Composable
fun AccentFillSurface(
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    content: Color = Palette.text,
    selected: Boolean = false,
    body: @Composable BoxScope.() -> Unit
) = TvCard(
    onClick = onClick,
    modifier = modifier,
    onLongClick = onLongClick,
    selected = selected,
    shape = shape,
    color = Color.Transparent,
    fill = true,
    contentColor = content,
    content = body
)

/**
 * A panel's option: a rounded row that fills with the accent colour while it has focus. [help] is a smaller line under
 * it; [danger] (Delete) is in red; [selected] is the choice in use (see [AccentFillSurface]). Not [enabled]: greyed
 * out, and [onClick] is not called. It can still take the focus, so that the focus does not jump when it is enabled.
 */
@Composable
fun BoardOption(
    label: String,
    help: String? = null,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    selected: Boolean = false,
    /** Shown after the label, in its colour (the favourite's heart, the owner 2026-11-15). */
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    AccentFillSurface(
        if (enabled) onClick else ({}),
        OptionShape,
        // Said by a screen reader, and found by the tests.
        modifier.fillMaxWidth().touchHeight(BOARD_ROW_TOUCH).then(if (enabled) Modifier else Modifier.semantics { disabled() }),
        content = if (danger) Palette.danger else Palette.text,
        selected = selected
    ) {
        Column(
            Modifier.align(Alignment.CenterStart).then(if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA))
                .padding(horizontal = 14.bd, vertical = 8.bd),
            verticalArrangement = Arrangement.spacedBy(1.bd)
        ) {
            val text = @Composable { Text(label, style = BoardOptionText.current, color = LocalContentColor.current) }
            if (icon == null) {
                text()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.bd)) {
                    text()
                    // (Described by the label.)
                    Icon(icon, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(18.bd))
                }
            }
            if (help != null) Text(help, style = BoardHelpText.current, color = cardColor(Palette.textDim, HELP_ON_ACCENT))
        }
    }
}

/** A row of a panel's list with content of its own (a programme): [AccentFillSurface] in an option's shape. */
@Composable
fun BoardRow(onClick: () -> Unit, modifier: Modifier = Modifier, body: @Composable BoxScope.() -> Unit) =
    AccentFillSurface(onClick, OptionShape, modifier.fillMaxWidth().touchHeight(BOARD_ROW_TOUCH), body = body)

/** How visible a greyed-out option is. */
private const val DISABLED_ALPHA = 0.4f

/** A panel's row on a phone or an unfolded foldable: taller than the smallest touch target, as rows sit close together. */
private val BOARD_ROW_TOUCH = 56.dp

/** A heading over a group of a panel's options ("This episode"): 12, extra bold, upper case, in the accent colour. */
@Composable
fun BoardSection(text: String) = Text(
    text.uppercase(),
    style = SectionText.current,
    color = LocalAccent.current.color,
    modifier = Modifier.padding(start = 14.bd, end = 14.bd, top = 8.bd)
)

/**
 * "Links", then a pill for each of [links] (its site's logo, or its name), as the boards draw them: each opens its page
 * here, or, where this device can't, shows it as a QR code. [modifier] (first focus) goes on link [focusOn] (the first,
 * if there are fewer), and [onLinkFocused] tells which link takes the focus.
 */
@Composable
fun BoardLinksRow(
    label: String,
    links: List<TitleLink>,
    modifier: Modifier = Modifier,
    focusOn: Int = 0,
    onLinkFocused: (Int) -> Unit = {}
) {
    val focusAt = focusOn.takeIf { it in links.indices } ?: 0
    val open = rememberLinkOpener()
    Row(
        Modifier.padding(horizontal = 14.bd, vertical = 4.bd),
        horizontalArrangement = Arrangement.spacedBy(8.bd),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = BoardOptionText.current, modifier = Modifier.weight(1f))
        links.forEachIndexed { i, link ->
            Box(Modifier.clip(PillShape).background(Palette.surfaceHigh)) {
                val focus = Modifier.onFocusChanged { if (it.isFocused) onLinkFocused(i) }
                AccentFillSurface({ open(link) }, PillShape, focus.then(if (i == focusAt) modifier else Modifier)) {
                    val padding = Modifier.padding(horizontal = 14.bd, vertical = 8.bd)
                    linkLogo(link.name)?.let { SourceLogo(it, link.name, padding, height = LINK_LOGO) }
                        ?: Text(link.name, style = BoardOptionText.current, color = LocalContentColor.current, modifier = padding)
                }
            }
        }
    }
}

// The facts of MyPlexPlayer's Technical info: shared, so that both apps' panels stay one file.

/**
 * A heading over a group of facts ("Video"): 13, extra bold, upper case, in the accent colour, with the boards' 10 above
 * it and 2 below.
 */
@Composable
fun BoardFactsHeading(text: String) = Text(
    text.uppercase(),
    style = FactsHeading.current,
    color = LocalAccent.current.color,
    modifier = Modifier.padding(top = 10.bd, bottom = 2.bd)
)

/**
 * A fact: its [label] in a column [labelWidth] wide, muted, then its [value] in bold, 13 each. It takes the remote, so
 * that Up and Down scroll a long list, and shows it quietly: a dark rounded fill behind it, no ring.
 */
@Composable
fun BoardFact(label: String, value: String, labelWidth: Dp, modifier: Modifier = Modifier) {
    Row(
        modifier.quietFocus(FactShape),
        horizontalArrangement = Arrangement.spacedBy(10.bd)
    ) {
        Text(label, style = FactText.current, color = Palette.textDim, modifier = Modifier.width(labelWidth))
        Text(value, style = FactValue.current)
    }
}

/** The boards' gap between a panel's rows: for a panel's own list too (see [BoardPanel]'s scroll). */
val BoardPanelGap = 5.bd

private val PanelTitle = BoardStyle(20, EXTRA_BOLD)
private val PanelTitleSmall = BoardStyle(18, EXTRA_BOLD)

private val OptionShape = RoundedCornerShape(10.bd)
private val PillShape = RoundedCornerShape(50)

/** A link's logo in its pill: as tall as the board's IMDb logo there. */
private val LINK_LOGO = 18.bd
private val FactShape = RoundedCornerShape(4.bd)

/** An option's help on the accent fill: the accent's text colour, a little faded. */
private const val HELP_ON_ACCENT = 0.78f

/** A panel's options: 15, extra bold; their help 12, semi-bold. Public, for a row of a panel's own (MyPlexPlayer's cast list). */
val BoardOptionText = BoardStyle(15, EXTRA_BOLD)
val BoardHelpText = BoardStyle(12, SEMI_BOLD)

/** Under a panel's title ("2021 · Drama, Mystery"): 13, muted. */
private val PanelSubtitle = BoardStyle(13, MEDIUM)
private val PanelText = BoardStyle(14, MEDIUM, 1.4f)
private val SectionText = BoardStyle(12, EXTRA_BOLD, letterSpacing = 0.04f.em)
private val FactsHeading = BoardStyle(13, EXTRA_BOLD, letterSpacing = 0.04f.em)
private val FactText = BoardStyle(13, MEDIUM, 1.35f)
private val FactValue = BoardStyle(13, BOLD, 1.35f)
