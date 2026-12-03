package com.biskyt.mytvplayer.baselineprofile

import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * A playlist and its TV guide, served from the device itself, so that the journeys show full lists with no outside
 * network. The app is in another process, and it reaches this server at the device's own address.
 *
 * The port is fixed: the app keeps the playlist's address, and a later test class (in the same run or in the next run)
 * must find the server at that address again.
 */
object TestPlaylist {
    const val CHANNELS = 60
    const val FIRST_GROUP = "Benchmark News"
    private const val PORT = 8765
    private val groups = listOf(FIRST_GROUP, "Benchmark Sport", "Benchmark Films", "Benchmark Music")

    /**
     * The first channel plays a public news stream from the iptv-org lists (the owner, 2026-12-02: iptv-org for live
     * TV tests), so that the profile includes the start of real playback when CI has network. Playback does not need
     * to work for the profile: the other channels have no stream (the server answers 404).
     */
    private const val PUBLIC_STREAM = "https://live-hls-apps-aje-fa.getaj.net/AJE/index.m3u8"

    private const val HALF_HOUR_MS = 30 * 60_000L
    private const val PROGRAMMES = 24

    private val server: MockWebServer by lazy {
        MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.path) {
                    "/playlist.m3u" -> MockResponse().setBody(playlist())
                    "/guide.xml" -> MockResponse().setBody(guide(System.currentTimeMillis()))
                    else -> MockResponse().setResponseCode(404)
                }
            }
            start(InetAddress.getByName("127.0.0.1"), PORT)
        }
    }

    /** The playlist's address. The first call starts the server. */
    val url: String get() = server.url("/playlist.m3u").toString()

    fun channelName(number: Int) = "Benchmark channel %02d".format(Locale.ROOT, number)

    private fun channelId(number: Int) = "bench%02d.test".format(Locale.ROOT, number)

    private fun playlist() = buildString {
        appendLine("#EXTM3U x-tvg-url=\"${server.url("/guide.xml")}\"")
        for (n in 1..CHANNELS) {
            val group = groups[(n - 1) % groups.size]
            appendLine("#EXTINF:-1 tvg-id=\"${channelId(n)}\" tvg-chno=\"$n\" group-title=\"$group\",${channelName(n)}")
            appendLine(if (n == 1) PUBLIC_STREAM else server.url("/live/$n.ts").toString())
        }
    }

    /** Half-hour programmes on every channel, from an hour before [nowMs] to 11 hours after it. */
    private fun guide(nowMs: Long) = buildString {
        val time = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val first = nowMs - nowMs % HALF_HOUR_MS - 2 * HALF_HOUR_MS
        appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        appendLine("<tv>")
        for (n in 1..CHANNELS) {
            appendLine("<channel id=\"${channelId(n)}\"><display-name>${channelName(n)}</display-name></channel>")
        }
        for (n in 1..CHANNELS) {
            for (p in 0 until PROGRAMMES) {
                val start = first + p * HALF_HOUR_MS
                append("<programme start=\"${time.format(Date(start))}\" stop=\"${time.format(Date(start + HALF_HOUR_MS))}\" ")
                append("channel=\"${channelId(n)}\"><title>Programme ${p + 1} on $n</title>")
                appendLine("<desc>A test programme for the benchmark.</desc></programme>")
            }
        }
        appendLine("</tv>")
    }
}
