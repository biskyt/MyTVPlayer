@file:OptIn(UnstableApi::class)

package com.biskyt.mytvplayer.ui.player

import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.player.PlaybackEngine
import com.biskyt.mytvplayer.player.ReconnectLog
import com.biskyt.mytvplayer.player.ScreenMode
import com.biskyt.mytvplayer.player.currentScreenMode
import com.biskyt.mytvplayer.player.displayAddress
import com.biskyt.mytvplayer.player.sameSize
import com.biskyt.mytvplayer.player.screenModes
import com.biskyt.mytvplayer.ui.common.displayLanguage
import com.biskyt.mytvplayer.ui.common.formatTime
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * The lines of the Stream info panel: the stream's address, its video and audio, the download speed now and on
 * average, the video decoder and its dropped frames, the screen's mode, the audio output and the buffer. It helps to
 * find why a stream plays badly or not at all. All of it is what the player knows already: nothing more is asked of
 * the stream. The codec names and units are technical, so they are not translated.
 */
fun streamInfo(engine: PlaybackEngine, audioOutput: String, screen: ScreenInfo?): List<String> {
    val player = engine.player
    val unknown = appString(R.string.player_info_unknown)
    return listOfNotNull(
        appString(R.string.player_info_address, engine.currentUrl?.let(::displayAddress) ?: unknown),
        appString(R.string.player_info_video, player.videoFormat?.let(::videoDetails) ?: unknown),
        appString(R.string.player_info_audio, player.audioFormat?.let(::audioDetails) ?: unknown),
        appString(R.string.player_info_download, engine.downloadRate.recentBps()?.let(::rate) ?: unknown),
        appString(R.string.player_info_download_average, engine.downloadRate.averageBps()?.let(::rate) ?: unknown),
        engine.videoDecoder?.let { appString(R.string.player_info_decoder, it) },
        player.videoDecoderCounters?.let { appString(R.string.player_info_dropped, it.droppedBufferCount) },
        screen?.line(),
        appString(R.string.player_audio_output, audioOutput.ifEmpty { unknown }),
        appString(R.string.player_info_buffer, player.totalBufferedDuration / MS_PER_SECOND)
    ) + engine.reconnects.entries.map(::reconnectLine)
}

/**
 * "Reconnect at 21:40, after 20 s with no picture: the new stream sent 34 s of video in its first 5 s." Much more video
 * than 5 s means that the server sent again what it holds of the channel, which plays again what was seen.
 */
private fun reconnectLine(r: ReconnectLog.Entry): String {
    val at = formatTime(r.atMs)
    val quiet = r.quietMs / MS_PER_SECOND
    val sent = r.sentMs ?: return appString(R.string.player_info_reconnect_measuring, at, quiet)
    return appString(R.string.player_info_reconnect, at, quiet, sent / MS_PER_SECOND, ReconnectLog.MEASURE_MS / MS_PER_SECOND)
}

/**
 * The Screen line of Stream info: "Screen: 1920×1080 at 50 Hz. Rates at this size: 23.98, 24, 25, 50, 59.94, 60 Hz." It
 * shows if the TV offers the rates that frame-rate matching needs (see MatchFrameRate). It shows also while that setting
 * is off.
 *
 * The modes that the display offers are read once, when the panel opens. After that, each [line] reads only the mode
 * in use, because the panel is read again each second.
 */
class ScreenInfo(private val display: Display) {
    private val modes = display.screenModes()
    private val rates = modes.ratesAtThisSize

    fun line(): String {
        val now = display.currentScreenMode()
        // At another size (not normal while a stream plays), the rates at that size.
        return screenLine(now, if (now.sameSize(modes.current)) rates else modes.copy(current = now).ratesAtThisSize)
    }

    private fun screenLine(current: ScreenMode, rates: List<Float>): String = appString(
        R.string.player_info_screen,
        "${current.width}×${current.height}",
        number(current.refreshRate.toDouble()),
        rates.joinToString(", ") { number(it.toDouble()) }
    )
}

/** For example "1920×1080 · avc1.4D4029 · 25 fps · HDR10 · 4.3 Mb/s". */
private fun videoDetails(f: Format) = listOfNotNull(
    if (f.width > 0 && f.height > 0) "${f.width}×${f.height}" else null,
    codec(f),
    f.frameRate.takeIf { it > 0 }?.let { "${number(it.toDouble())} fps" },
    dynamicRange(f),
    bitrate(f)
).joinToString(" · ")

/** "Dolby Vision", "HDR10", "HLG" or "SDR"; null when the stream does not say. */
private fun dynamicRange(f: Format): String? = when {
    f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
    f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
    f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
    f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_SDR -> "SDR"
    else -> null
}

/** For example "mp4a.40.2 · 6ch · 48 kHz · Dutch", or "Dolby Atmos · 6ch · 48 kHz". */
private fun audioDetails(f: Format) = listOfNotNull(
    PlaybackEngine.encodedName(f.sampleMimeType) ?: codec(f),
    f.channelCount.takeIf { it > 0 }?.let { appString(R.string.player_track_channels, it) },
    f.sampleRate.takeIf { it > 0 }?.let { "${number(it / HZ_PER_KHZ)} kHz" },
    f.language?.let(::displayLanguage),
    bitrate(f)
).joinToString(" · ")

/** The format's codec: its full codec string (avc1.4D4029) when known, or else its MIME type's subtype (avc). */
internal fun codec(f: Format) = f.codecs ?: f.sampleMimeType?.substringAfter('/')

private fun bitrate(f: Format): String? = listOf(f.bitrate, f.averageBitrate, f.peakBitrate).firstOrNull {
    it > 0
}?.let { rate(it.toLong()) }

/** "4.3 Mb/s", or "320 kb/s" below a megabit. */
private fun rate(bps: Long) = if (bps >= BPS_PER_MBPS) "${number(bps / BPS_PER_MBPS)} Mb/s" else "${bps / BPS_PER_KBPS} kb/s"

/** 25 as "25", 29.97 as "29.97", 3.0004 as "3". */
private fun number(value: Double) = DecimalFormat("0.##", DecimalFormatSymbols(Locale.ROOT)).format(value)

private const val MS_PER_SECOND = 1_000L
private const val HZ_PER_KHZ = 1_000.0
private const val BPS_PER_MBPS = 1_000_000.0
private const val BPS_PER_KBPS = 1_000
