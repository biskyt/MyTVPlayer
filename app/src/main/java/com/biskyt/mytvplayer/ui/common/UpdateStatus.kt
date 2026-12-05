package com.biskyt.mytvplayer.ui.common

import androidx.annotation.StringRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.data.GuideStep
import com.biskyt.mytvplayer.data.ListCount
import com.biskyt.mytvplayer.data.ListStep
import com.biskyt.mytvplayer.data.SyncState
import com.biskyt.mytvplayer.player.PlaybackEngine
import com.biskyt.mytvplayer.ui.Navigator
import com.biskyt.mytvplayer.ui.isPlayback
import com.biskyt.mytvplayer.ui.phone.PhoneSheet
import com.biskyt.mytvplayer.ui.theme.LocalAccent
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.Palette
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What a background update is doing, in words: what it is, and each step that it is on (several when guides download together). */
data class SyncText(val title: String, val steps: List<SyncStep>) {
    constructor(title: String, detail: String?) : this(title, listOfNotNull(detail?.let { SyncStep(it) }))

    /** The steps in words, one on each line (null: none). */
    val detail: String? get() = steps.joinToString("\n") { it.text }.ifEmpty { null }
}

/** A step in words, and how far along it is (when known). */
data class SyncStep(val text: String, val fraction: Float? = null)

/** [state] in words: one for each update that runs now (several run at the same time), none when idle. */
fun syncTexts(state: SyncState): List<SyncText> = when (state) {
    is SyncState.Together -> state.parts.mapNotNull(::syncText)
    else -> listOfNotNull(syncText(state))
}

/** [state] in words, null when idle. Several at the same time: see [syncTexts]. */
internal fun syncText(state: SyncState): SyncText? = when (state) {
    // A failure is shown on its own (see UpdateDetails, StatusPanel).
    SyncState.Idle, is SyncState.Together, is SyncState.Failed -> null
    is SyncState.Channels ->
        SyncText(appString(R.string.common_sync_channels_start), channelsLoaded(state))
    is SyncState.Vod -> SyncText(appString(R.string.common_sync_vod_start), vodSteps(state))
    is SyncState.Guide -> SyncText(appString(R.string.common_sync_guide), state.step.steps())
}

/** The playlist being updated: that its channels download, or how many have loaded. */
private fun channelsLoaded(state: SyncState.Channels) = when {
    state.downloading -> appString(R.string.common_sync_channels_downloading, state.playlist)
    state.loaded > 0 -> appString(R.string.common_sync_channels_loaded, state.playlist, formatCount(state.loaded))
    else -> state.playlist.ifBlank { null }
}

/**
 * The movies and the series, each on its own line (they update at the same time): that the list downloads, or how many
 * have loaded. A list that waits for its server, is read with none counted yet, or ended with none, has no line. With
 * no line: that the playlist is read, while a list is, else the playlist.
 */
private fun vodSteps(state: SyncState.Vod): List<SyncStep> {
    val (movies, series) = state.loaded
    val lines = listOfNotNull(
        movies.text(R.string.common_sync_movies_downloading, R.string.common_sync_movies_loaded),
        series.text(R.string.common_sync_series_downloading, R.string.common_sync_series_loaded)
    ).ifEmpty {
        val playlist = state.playlist.ifBlank { null }
        val reading = movies.step == ListStep.READING || series.step == ListStep.READING
        listOfNotNull(if (reading && playlist != null) appString(R.string.data_reading, playlist) else playlist)
    }
    return lines.map(::SyncStep)
}

private fun ListCount.text(@StringRes downloading: Int, @StringRes loaded: Int): String? = when (step) {
    ListStep.WAITING -> null
    ListStep.DOWNLOADING -> appString(downloading)
    ListStep.READING, ListStep.DONE -> count?.takeIf { it > 0 }?.let { appString(loaded, formatCount(it)) }
}

private fun GuideStep.steps(): List<SyncStep> = when (this) {
    is GuideStep.Together -> steps.flatMap { it.steps() }
    else -> listOf(SyncStep(text(), fraction))
}

private fun GuideStep.text(): String = when (this) {
    is GuideStep.Together -> steps.joinToString("\n") { it.text() }
    is GuideStep.Downloading -> appString(R.string.data_downloading, guide)
    is GuideStep.Reading -> appString(R.string.data_reading, guide)
    is GuideStep.Matching -> when (total) {
        0 -> appString(R.string.data_matching)
        else -> appString(R.string.data_matching_progress, formatCount(done), formatCount(total))
    }
    is GuideStep.Loading -> when (guide) {
        null -> appString(R.string.data_loading_programmes_guide)
        else -> appString(R.string.data_loading_programmes, guide)
    }
}

/** The parts of an update, as the update's card names them. */
enum class UpdatePart(@param:StringRes val label: Int) {
    CHANNELS(R.string.common_channels),
    VOD(R.string.settings_last_update_vod_title),
    GUIDE(R.string.settings_last_update_guide)
}

/** Where a run of the updates is: none to show, running, done (for a moment), or failed. */
enum class UpdatePhase { NONE, RUNNING, DONE, FAILED }

/** A [part] of the run: what it showed last ([state]), and whether it runs now. */
data class PartStatus(val part: UpdatePart, val state: SyncState, val running: Boolean)

/** The part of an update that [state] is; null for one that is not a part. */
private fun partOf(state: SyncState): UpdatePart? = when (state) {
    is SyncState.Channels -> UpdatePart.CHANNELS
    is SyncState.Vod -> UpdatePart.VOD
    is SyncState.Guide -> UpdatePart.GUIDE
    else -> null
}

/**
 * What the background updates show (the owner, 2026-12-04), in place of a message in the corner since 1.53.0. On a TV
 * an outline goes round the whole playlist switcher in the top bar, and a card under it shows each task while the
 * switcher has focus. On a phone, a line at the bottom of the screen opens the same details. None of this takes focus,
 * moves the screen or shows over playback.
 *
 * It keeps each part seen in the run: a part is done when it no longer runs. A run ends [SETTLE_MS] after the updates
 * stop (a refresh's guides start just after its channels: one run), with [UpdatePhase.DONE] (a tick for
 * [DONE_SHOWN_MS]); or at once with [UpdatePhase.FAILED] (in red until the details are seen). A run that starts while
 * nothing plays ([playing]) shows "Updating" for [FLASH_MS] ([flash]). The app keeps one for as long as it runs (see
 * AppContainer), so a failure seen does not show again when the screen is made again.
 */
@Stable
class UpdateStatus(private val playing: () -> Boolean = { PlaybackEngine.openCount > 0 }) {
    var phase by mutableStateOf(UpdatePhase.NONE)
        private set

    /** The parts seen in this run, in the order of [UpdatePart]. */
    var parts by mutableStateOf(emptyList<PartStatus>())
        private set

    /** The failure, while [phase] is [UpdatePhase.FAILED]. */
    var failure by mutableStateOf<SyncState.Failed?>(null)
        private set

    /** The last failure seen: it does not show again. */
    private var seenFailure: SyncState.Failed? = null

    /** True for the first seconds of a run: the switcher says "Updating". */
    var flash by mutableStateOf(false)
        private set

    /** True while the TV's playlist switcher has focus: its card shows. */
    var focused by mutableStateOf(false)

    /** True while the phone's sheet with the details is open. */
    var sheetOpen by mutableStateOf(false)

    /** Follows [updates] (see SyncManager.state) for as long as it is called. */
    suspend fun follow(updates: Flow<SyncState>): Unit = coroutineScope {
        var flashing: Job? = null
        var ending: Job? = null
        updates.collect { state ->
            val before = phase
            if (state != SyncState.Idle) ending?.cancel()
            show(state)
            when {
                phase == UpdatePhase.RUNNING && before != UpdatePhase.RUNNING && !playing() -> {
                    flashing?.cancel()
                    flashing = launch { flash() }
                }
                phase == UpdatePhase.FAILED -> flashing?.cancel()
                state == SyncState.Idle && (phase == UpdatePhase.RUNNING || phase == UpdatePhase.DONE) -> {
                    ending?.cancel()
                    ending = launch { end() }
                }
            }
        }
    }

    private suspend fun flash() {
        flash = true
        try {
            delay(FLASH_MS)
        } finally {
            flash = false
        }
    }

    /** After the updates stop: done once no other starts for a moment, then nothing to show. */
    private suspend fun end() {
        if (phase == UpdatePhase.RUNNING) {
            delay(SETTLE_MS)
            phase = UpdatePhase.DONE
        }
        delay(DONE_SHOWN_MS)
        phase = UpdatePhase.NONE
    }

    /** Takes in [state]. Idle only marks every part done: the run ends a moment later (see [follow]). */
    internal fun show(state: SyncState) {
        when (state) {
            SyncState.Idle -> if (phase == UpdatePhase.RUNNING) parts = parts.map { it.copy(running = false) }
            is SyncState.Failed -> if (state !== seenFailure) {
                failure = state
                phase = UpdatePhase.FAILED
            }
            else -> {
                if (phase != UpdatePhase.RUNNING) parts = emptyList()
                phase = UpdatePhase.RUNNING
                val now = (state as? SyncState.Together)?.parts ?: listOf(state)
                val running = now.mapNotNull { part -> partOf(part)?.let { it to part } }.toMap()
                val seen = parts.associateBy { it.part }
                parts = UpdatePart.entries.mapNotNull { part ->
                    running[part]?.let { PartStatus(part, it, running = true) } ?: seen[part]?.copy(running = false)
                }
            }
        }
    }

    /** The details were seen: a failure no longer shows. */
    fun seen() {
        if (phase != UpdatePhase.FAILED) return
        seenFailure = failure
        phase = UpdatePhase.NONE
    }

    companion object {
        /** How long "Updating" shows when a run starts. */
        const val FLASH_MS = 3_000L

        /** How long the tick shows when a run ends well. */
        const val DONE_SHOWN_MS = 2_000L

        /** How long after the updates stop the run ends, unless another starts. */
        const val SETTLE_MS = 2_000L
    }
}

/** The app's [UpdateStatus] (see AppRoot); null where none is given (tests of a single screen). */
val LocalUpdateStatus = staticCompositionLocalOf<UpdateStatus?> { null }

/**
 * How far along a running part is: only the guide says it. Each of a guide's steps has its own share of the arc, so
 * the arc does not go back as a step starts. Several guides at the same time: their mean.
 */
private fun PartStatus.fraction(): Float? = (state as? SyncState.Guide)?.step?.share()

/** How far along a guide is at this step: downloading to 40 %, reading, matching to 60 %, then its programmes. */
private fun GuideStep.share(): Float = when (this) {
    is GuideStep.Downloading -> DOWNLOADED * (fraction ?: 0f)
    is GuideStep.Reading -> DOWNLOADED
    is GuideStep.Matching -> DOWNLOADED + (MATCHED - DOWNLOADED) * (fraction ?: 0f)
    is GuideStep.Loading -> MATCHED + (1 - MATCHED) * (fraction ?: 0f)
    is GuideStep.Together -> steps.map { it.share() }.average().toFloat()
}

private const val DOWNLOADED = 0.4f
private const val MATCHED = 0.6f

/**
 * A pill outline (a circle when square) around [content], drawn [outset] outside its edge: one arc for each part of the
 * run, filled when the part is done (or as far as it has got); all of it while the run flashes and when it is done, in
 * [colour]; in red after a failure. It starts at the top middle and goes clockwise. It never changes the layout.
 */
@Composable
fun UpdateOutline(
    status: UpdateStatus?,
    colour: Color,
    stroke: Dp,
    modifier: Modifier = Modifier,
    outset: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val phase = status?.phase ?: UpdatePhase.NONE
    val danger = Palette.danger
    // Read only when drawn: the outline is not composed again on each frame of the pulse.
    val pulse = if (status?.flash == true) {
        rememberInfiniteTransition(label = "flash").animateFloat(
            1f,
            0.3f,
            infiniteRepeatable(tween(PULSE_MS), RepeatMode.Reverse),
            label = "pulse"
        )
    } else {
        null
    }
    Box(
        modifier.drawWithCache {
            val width = stroke.toPx()
            val outline = Outline(pill(outset.toPx() - width / 2), Stroke(width))
            onDrawBehind {
                val whole = when {
                    phase == UpdatePhase.DONE -> colour
                    phase == UpdatePhase.FAILED -> danger
                    pulse != null -> colour.copy(alpha = pulse.value)
                    else -> null
                }
                when {
                    whole != null -> drawPath(outline.path, whole, style = outline.stroke)
                    phase == UpdatePhase.RUNNING && status != null -> outline.arcs(this, status.parts, colour)
                }
            }
        },
        contentAlignment = Alignment.Center
    ) { content() }
}

/** A ring of [size] around [content] (see [UpdateOutline]), just outside it. */
@Composable
fun UpdateRing(status: UpdateStatus?, size: Dp, colour: Color, content: @Composable () -> Unit) =
    UpdateOutline(status, colour, RING_STROKE, Modifier.size(size), outset = RING_GAP + RING_STROKE, content = content)

/**
 * The tick that shows for a moment when a run ends well (see [UpdatePhase.DONE]): in the initial's circle on a TV, in
 * the ring's middle on a phone.
 */
@Composable
fun UpdateTick(colour: Color, size: Dp, modifier: Modifier = Modifier) =
    Icon(AppIcons.Tick, contentDescription = null, tint = colour, modifier = modifier.size(size))

/** An outline's [path] and its [stroke], made once for its size, with what drawing its arcs needs. */
private class Outline(val path: Path, val stroke: Stroke) {
    private val measure = PathMeasure().apply { setPath(path, forceClosed = true) }
    private val arc = Path()

    /** One arc for each of [parts]: a faint track, filled as far as the part has got. */
    fun arcs(scope: DrawScope, parts: List<PartStatus>, colour: Color) {
        val n = parts.size.coerceAtLeast(1)
        val gap = if (n > 1) ARC_GAP else 0f
        val share = 1f / n - gap
        parts.forEachIndexed { i, part ->
            val start = i.toFloat() / n
            scope.segment(colour.copy(alpha = TRACK_ALPHA), start, share)
            val done = if (part.running) part.fraction() ?: 0f else 1f
            if (done > 0f) scope.segment(colour, start, share * done)
        }
    }

    /** The part of the outline from [from] to [from] + [share], as fractions of its length. */
    private fun DrawScope.segment(colour: Color, from: Float, share: Float) {
        // The whole outline: drawn closed, with no seam where its ends would meet.
        if (share >= 1f) return drawPath(path, colour, style = stroke)
        arc.rewind()
        measure.getSegment(from * measure.length, (from + share) * measure.length, arc, startWithMoveTo = true)
        drawPath(arc, colour, style = stroke)
    }
}

/** A pill [outset] outside this box (inside when less than 0), from its top middle, clockwise. */
private fun CacheDrawScope.pill(outset: Float): Path {
    val box = Rect(Offset.Zero, size).inflate(outset)
    val r = minOf(box.width, box.height) / 2
    return Path().apply {
        moveTo(box.center.x, box.top)
        lineTo(box.right - r, box.top)
        arcTo(Rect(box.right - 2 * r, box.top, box.right, box.bottom), -QUARTER, 2 * QUARTER, forceMoveTo = false)
        lineTo(box.left + r, box.bottom)
        arcTo(Rect(box.left, box.top, box.left + 2 * r, box.bottom), QUARTER, 2 * QUARTER, forceMoveTo = false)
        close()
    }
}

/**
 * [name], or "Updating" while the run flashes: both take their room, so the width is that of the longer one and does
 * not change.
 */
@Composable
fun UpdateName(status: UpdateStatus?, name: String, style: TextStyle, colour: Color) {
    val flash = status?.flash == true
    Box {
        Text(name, Modifier.shownIf(!flash), style = style, color = colour, maxLines = 1)
        Text(stringResource(R.string.common_updating), Modifier.shownIf(flash), style = style, color = colour, maxLines = 1)
    }
}

/** Takes its room either way; seen and read out only when [shown]. */
private fun Modifier.shownIf(shown: Boolean): Modifier = if (shown) this else alpha(0f).clearAndSetSemantics {}

/**
 * Each part of the run, with each of its tasks (several guides download at the same time) and how far along it is;
 * or the failure.
 */
@Composable
fun UpdateDetails(status: UpdateStatus, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current.color
    Column(modifier) {
        val failure = status.failure.takeIf { status.phase == UpdatePhase.FAILED }
        if (failure != null) {
            Text(stringResource(R.string.common_last_update_failed), style = MaterialTheme.typography.titleSmall, color = Palette.danger)
            Muted(failure.message, Modifier.padding(top = 8.dp), maxLines = 3)
            return@Column
        }
        status.parts.forEachIndexed { i, part ->
            Row(Modifier.fillMaxWidth().padding(top = if (i > 0) 14.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(part.part.label),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!part.running) {
                    UpdateTick(accent, 16.dp, Modifier.padding(start = 8.dp))
                    Muted(stringResource(R.string.common_update_done), Modifier.padding(start = 4.dp))
                }
            }
            // Not remembered: the words follow the language shown now.
            if (part.running) {
                syncText(part.state)?.steps?.forEach { step ->
                    Muted(step.text, Modifier.padding(top = 8.dp))
                    step.fraction?.let { ProgressLine(it, Modifier.padding(top = 6.dp), height = 4.dp) }
                }
            }
        }
    }
}

/** [UpdateDetails] on a card, as the corner message was drawn. */
@Composable
private fun UpdateCard(status: UpdateStatus, modifier: Modifier = Modifier) {
    val colour = if (status.phase == UpdatePhase.FAILED) Palette.danger else LocalAccent.current.color
    UpdateDetails(
        status,
        modifier.widthIn(max = 380.dp).fillMaxWidth().clip(CardShape).background(Palette.surfaceHigh).border(2.dp, colour, CardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

/**
 * Over every screen but playback: on a TV, the card under the playlist switcher while it has focus (its outline is in
 * the top bar, see TopBar); on a phone, the line at the bottom ([linePadding]) that opens the details.
 */
@Composable
fun BoxScope.UpdateOverlay(status: UpdateStatus, nav: Navigator, cardPadding: PaddingValues, linePadding: PaddingValues) {
    if (nav.current.screen.isPlayback) {
        // A phone's sheet left open does not open again by itself after playback.
        if (status.sheetOpen) SideEffect { status.sheetOpen = false }
        return
    }
    if (LocalFormFactor.current.isTv) {
        if (!status.focused || status.phase == UpdatePhase.NONE) return
        // Seen: a failure no longer shows once its card closes.
        DisposableEffect(Unit) { onDispose { status.seen() } }
        UpdateCard(status, Modifier.align(Alignment.TopEnd).padding(cardPadding))
    } else if (status.phase != UpdatePhase.NONE || status.sheetOpen) {
        // An open sheet stays when the run's tick has gone.
        UpdateLine(status, Modifier.align(Alignment.BottomCenter).padding(linePadding))
    }
}

/** A phone's line: "Updating", a tick when done, or the failure in red. A tap opens the details on a sheet. */
@Composable
private fun UpdateLine(status: UpdateStatus, modifier: Modifier) {
    val accent = LocalAccent.current.color
    val failed = status.phase == UpdatePhase.FAILED
    val colour = if (failed) Palette.danger else accent
    val text = when (status.phase) {
        UpdatePhase.FAILED -> R.string.common_last_update_failed
        UpdatePhase.DONE -> R.string.common_update_done
        else -> R.string.common_updating
    }
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Palette.surfaceHigh).border(1.dp, colour, RoundedCornerShape(50))
            .onPlainTap { status.sheetOpen = true }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        UpdateRing(status, 10.dp, colour) { if (status.phase == UpdatePhase.DONE) UpdateTick(colour, 10.dp) }
        Text(stringResource(text), style = MaterialTheme.typography.labelMedium, color = colour, maxLines = 1)
    }
    if (status.sheetOpen) {
        PhoneSheet(onDismiss = {
            status.sheetOpen = false
            status.seen()
        }) {
            UpdateDetails(status, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp))
        }
    }
}

/** The phone line's ring: its gap and its width. */
private val RING_GAP = 1.5.dp
private val RING_STROKE = 2.dp
private const val QUARTER = 90f

/** The gap between two arcs, as a share of the outline. */
private const val ARC_GAP = 0.04f
private const val TRACK_ALPHA = 0.3f
private const val PULSE_MS = 500
