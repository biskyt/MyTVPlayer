package com.biskyt.mytvplayer

import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.biskyt.mytvplayer.core.m3u.M3uEntry
import com.biskyt.mytvplayer.core.m3u.M3uParser
import com.biskyt.mytvplayer.core.net.ProxyClients
import com.biskyt.mytvplayer.data.Settings
import com.biskyt.mytvplayer.player.PlaybackEngine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures channel changes with the app's own player (PlaybackEngine), on public live channels from the iptv-org lists
 * (the owner, 2026-12-02: iptv-org for live TV tests). A measurement only: it fails on nothing that a channel does.
 *
 * For each change it records the time from the change to the first byte of the reply, to STATE_READY and to the first
 * picture shown. One stream plays at a time, as in the app: one connection to the provider.
 *
 * It needs the network, so it runs only when asked (the benchmark workflow, .github/workflows/benchmark.yml):
 * `-Pandroid.testInstrumentationRunnerArguments.channelChange=true`. The smoke tests skip it.
 */
@RunWith(AndroidJUnit4::class)
class ChannelChangeTimes {
    private val args = InstrumentationRegistry.getArguments()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val container = instrumentation.targetContext.container

    /** One change: the times in ms from the change, or null if it did not happen within [WAIT_MS]. */
    private data class Change(val channel: String, val firstByteMs: Long?, val readyMs: Long?, val firstFrameMs: Long?, val error: String?)

    @Test
    fun change_channels() {
        assumeTrue("asked for with channelChange=true", args.getString("channelChange") == "true")
        val channels = channelsFromIptvOrg()
        Log.i(TAG, "Channels: ${channels.joinToString { "${it.name} (${it.url})" }}")
        assumeTrue("iptv-org's list has none of the channels", channels.isNotEmpty())

        // When the first reply after a change began (OkHttp's own event, on its threads).
        val firstByteAt = AtomicLong()
        // The new channel's server: a late reply for the channel before does not count.
        val host = AtomicReference<String>()
        // The app's own player client (its time-outs and User-Agent), with an event listener added.
        val client = playerClient(container.http).newBuilder().eventListener(
            object : EventListener() {
                override fun responseHeadersStart(call: Call) {
                    if (call.request().url.host == host.get()) firstByteAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }
            }
        ).build()
        lateinit var engine: PlaybackEngine
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        onMain {
            engine = PlaybackEngine(instrumentation.targetContext, Settings(), ProxyClients(client))
            engine.player.setVideoSurface(surface)
        }

        val changes = mutableListOf<Change>()
        // Two rounds: the first opens each server for the first time, the second shows a change between known ones.
        repeat(ROUNDS) {
            for (channel in channels) {
                // The first picture always comes after STATE_READY, and an error ends both waits.
                val frame = CountDownLatch(1)
                var readyAt = 0L
                var frameAt = 0L
                var error: String? = null
                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY && readyAt == 0L) {
                            readyAt = SystemClock.elapsedRealtime()
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        if (frameAt == 0L) frameAt = SystemClock.elapsedRealtime()
                        frame.countDown()
                    }

                    override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                        error = e.errorCodeName
                        frame.countDown()
                    }
                }
                firstByteAt.set(0L)
                host.set(channel.url.toHttpUrl().host)
                var start = 0L
                onMain {
                    engine.player.addListener(listener)
                    start = SystemClock.elapsedRealtime()
                    engine.play(channel.url, hls = null, proxy = null, userAgent = channel.userAgent, referrer = channel.referrer)
                }
                frame.await(WAIT_MS, TimeUnit.MILLISECONDS)
                onMain { engine.player.removeListener(listener) }
                fun since(t: Long) = if (t == 0L) null else t - start
                val change = Change(channel.name, since(firstByteAt.get()), since(readyAt), since(frameAt), error)
                Log.i(TAG, change.toString())
                changes += change
                // A few seconds of play, as a viewer gives a channel before changing again.
                SystemClock.sleep(WATCH_MS)
            }
        }
        onMain { engine.release() }
        surface.release()
        texture.release()
        report(changes)
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /**
     * The channels now, from iptv-org's news list, by their tvg-id (addresses change; the ids stay). Read with the
     * app's own parser and client, as the app reads a playlist.
     */
    private fun channelsFromIptvOrg(): List<M3uEntry> {
        val entries = mutableListOf<M3uEntry>()
        container.http.newCall(Request.Builder().url(IPTV_ORG_NEWS).build()).execute().use { response ->
            val reader = response.body?.charStream()?.buffered() ?: return emptyList()
            runBlocking { M3uParser.parse(reader) { entries += it } }
        }
        return CHANNEL_IDS.mapNotNull { id -> entries.firstOrNull { it.tvgId == id } }
    }

    /** Writes the results to the log and to a file that Gradle copies to the build's outputs. */
    private fun report(changes: List<Change>) {
        val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val text = buildString {
            appendLine("Channel changes on $device. Times in ms from the change; - is none within ${WAIT_MS / 1000} s.")
            appendLine("channel\tfirst byte\tready\tfirst frame\terror")
            changes.forEach { c ->
                appendLine("${c.channel}\t${c.firstByteMs ?: "-"}\t${c.readyMs ?: "-"}\t${c.firstFrameMs ?: "-"}\t${c.error ?: ""}")
            }
            fun median(values: List<Long>): String {
                val v = values.sorted()
                val mid = v.size / 2
                return when {
                    v.isEmpty() -> "-"
                    v.size % 2 == 1 -> v[mid].toString()
                    else -> ((v[mid - 1] + v[mid]) / 2).toString()
                }
            }
            appendLine(
                "median\t${median(changes.mapNotNull { it.firstByteMs })}\t${median(changes.mapNotNull { it.readyMs })}" +
                    "\t${median(changes.mapNotNull { it.firstFrameMs })}"
            )
        }
        text.lines().forEach { Log.i(TAG, it) }
        // Gradle's place for a test's own files (it copies them to build/outputs/connected_android_test_additional_output).
        val dir = File(checkNotNull(args.getString("additionalTestOutputDir")) { "run it through Gradle" })
        File(dir.apply { mkdirs() }, "channel-change-times-api-${Build.VERSION.SDK_INT}.tsv").writeText(text)
    }

    private companion object {
        const val TAG = "ChannelChange"
        const val IPTV_ORG_NEWS = "https://iptv-org.github.io/iptv/categories/news.m3u"

        /** Broadcasters' own live news streams (HLS), in iptv-org's list. */
        val CHANNEL_IDS = listOf(
            "AlJazeera.qa@English",
            "ABCNews.au@Sydney",
            "CBSNewsNewYork.us@SD",
            "DW.de@English",
            "ABCNewsLive1.us@SD",
        )
        const val ROUNDS = 2
        const val WAIT_MS = 30_000L
        const val WATCH_MS = 3_000L
    }
}
