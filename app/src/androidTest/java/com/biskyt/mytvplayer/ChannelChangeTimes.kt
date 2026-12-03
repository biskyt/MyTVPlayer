package com.biskyt.mytvplayer

import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.biskyt.mytvplayer.core.net.ProxyClients
import com.biskyt.mytvplayer.data.Settings
import com.biskyt.mytvplayer.player.PlaybackEngine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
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
 * It needs the network, so it runs only when asked (the benchmark workflow, .github/workflows/benchmark-spike.yml):
 * `-Pandroid.testInstrumentationRunnerArguments.channelChange=true`. The smoke tests skip it.
 */
@RunWith(AndroidJUnit4::class)
class ChannelChangeTimes {
    private val args = InstrumentationRegistry.getArguments()
    private val main = Handler(Looper.getMainLooper())

    /** One change: the times in ms from the change, or null if it did not happen within [WAIT_MS]. */
    private data class Change(val channel: String, val firstByteMs: Long?, val readyMs: Long?, val firstFrameMs: Long?, val error: String?)

    @Test
    fun change_channels() {
        assumeTrue("asked for with channelChange=true", args.getString("channelChange") == "true")
        val channels = channelsFromIptvOrg()
        Log.i(TAG, "Channels: ${channels.joinToString { "${it.first} (${it.second})" }}")
        assumeTrue("iptv-org's list has none of the channels", channels.isNotEmpty())

        // When the first reply after a change began (OkHttp's own event, on its threads).
        val firstByteAt = AtomicLong()
        // The new channel's server: a late reply for the channel before does not count.
        val host = AtomicReference<String>()
        val client = OkHttpClient.Builder().eventListener(
            object : EventListener() {
                override fun responseHeadersStart(call: Call) {
                    if (call.request().url.host == host.get()) firstByteAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                }
            }
        ).build()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        lateinit var engine: PlaybackEngine
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        onMain {
            engine = PlaybackEngine(context, Settings(), ProxyClients(client))
            engine.player.setVideoSurface(surface)
        }

        val changes = mutableListOf<Change>()
        // Two rounds: the first opens each server for the first time, the second shows a change between known ones.
        repeat(ROUNDS) {
            for ((name, url) in channels) {
                val ready = CountDownLatch(1)
                val frame = CountDownLatch(1)
                var readyAt = 0L
                var frameAt = 0L
                var error: String? = null
                val listener = object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY && readyAt == 0L) {
                            readyAt = SystemClock.elapsedRealtime()
                            ready.countDown()
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        if (frameAt == 0L) frameAt = SystemClock.elapsedRealtime()
                        frame.countDown()
                    }

                    override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                        error = e.errorCodeName
                        ready.countDown()
                        frame.countDown()
                    }
                }
                firstByteAt.set(0L)
                host.set(url.toHttpUrl().host)
                var start = 0L
                onMain {
                    engine.player.addListener(listener)
                    start = SystemClock.elapsedRealtime()
                    engine.play(url, hls = true, proxy = null)
                }
                ready.await(WAIT_MS, TimeUnit.MILLISECONDS)
                frame.await(WAIT_MS, TimeUnit.MILLISECONDS)
                onMain { engine.player.removeListener(listener) }
                fun since(t: Long) = if (t == 0L) null else t - start
                val change = Change(name, since(firstByteAt.get()), since(readyAt), since(frameAt), error)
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

    private fun onMain(block: () -> Unit) {
        val done = CountDownLatch(1)
        main.post {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        done.await()
    }

    /** The channels' addresses now, from iptv-org's news list, by their tvg-id (addresses change; the ids stay). */
    private fun channelsFromIptvOrg(): List<Pair<String, String>> {
        val request = Request.Builder().url(IPTV_ORG_NEWS).header("User-Agent", USER_AGENT).build()
        val body = OkHttpClient().newCall(request).execute().use { it.body?.string().orEmpty() }
        val lines = body.lines()
        return CHANNEL_IDS.mapNotNull { id ->
            val at = lines.indexOfFirst { it.startsWith("#EXTINF") && it.contains("tvg-id=\"$id\"") }
            val url = lines.getOrNull(at + 1)?.trim()
            if (at < 0 || url.isNullOrEmpty() || url.startsWith("#")) null else lines[at].substringAfterLast(',') to url
        }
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
            fun median(values: List<Long>) = values.sorted().let { if (it.isEmpty()) "-" else it[it.size / 2].toString() }
            appendLine(
                "median\t${median(changes.mapNotNull { it.firstByteMs })}\t${median(changes.mapNotNull { it.readyMs })}" +
                    "\t${median(changes.mapNotNull { it.firstFrameMs })}"
            )
        }
        text.lines().forEach { Log.i(TAG, it) }
        // Gradle's place for a test's own files (it copies them to build/outputs/connected_android_test_additional_output).
        val dir = args.getString("additionalTestOutputDir")?.let(::File)
            ?: InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
        dir?.let { File(it.apply { mkdirs() }, "channel-change-times-api-${Build.VERSION.SDK_INT}.tsv").writeText(text) }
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
