package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.xtream.XtreamException
import com.biskyt.mytvplayer.core.xtream.XtreamException.Reason
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The downloads of an update from each server (its host and port), the owner 2026-12-04: at most [SAME_TIME] at the
 * same time. Some providers refuse a connection when an account has too many. So a download that fails with a network
 * or server error ([worthRetry]) tries again once, alone, when the other downloads from its server have ended.
 *
 * The downloads are the account check (which does not try again: it shows nothing when it fails) and the channel list, the movie and series lists, M3U playlists and guides (also
 * a guide that the user adds). The check of a playlist that the user adds, and the pages of films and series, do not
 * count. Each download first waits for [beforeEach] (the app: the first seconds of playback, see PlaybackEngine.updatesWait).
 * The update holds its turn (see SyncManager) while it waits: it is the update that waits, not the work after it.
 */
class ServerSlots(private val beforeEach: suspend () -> Unit = {}) {
    /** The downloads that run from each server; [SAME_TIME] while one tries again alone. */
    private val running = HashMap<String, MutableStateFlow<Int>>()

    /**
     * Runs [block] when a download from [url]'s server can start. When it throws an error that is [worthRetry], or
     * [failed] says that its result failed, it runs again once, alone. [block] must not wait for another download from the same server.
     */
    suspend fun <T> withSlot(url: String, failed: (T) -> Boolean = { false }, block: suspend () -> T): T {
        val count = synchronized(running) { running.getOrPut(serverOf(url)) { MutableStateFlow(0) } }
        val first = try {
            run(count, 1, block)
        } catch (e: IOException) {
            if (!worthRetry(e)) throw e
            return run(count, SAME_TIME, block)
        }
        return if (failed(first)) run(count, SAME_TIME, block) else first
    }

    /** Runs [block] once [places] of the [SAME_TIME] are free on its server. */
    private suspend fun <T> run(count: MutableStateFlow<Int>, places: Int, block: suspend () -> T): T {
        beforeEach()
        while (true) {
            val now = count.first { it + places <= SAME_TIME }
            if (count.compareAndSet(now, now + places)) break
        }
        try {
            return block()
        } finally {
            count.update { it - places }
        }
    }

    companion object {
        /** The most downloads from one server at the same time. */
        const val SAME_TIME = 3
    }
}

/** The server of [url]: its host and port (an address that can't be read: the address itself). */
/**
 * True for a failure that can go away when the server's other downloads have ended: no connection, no answer, or the
 * server refusing the download (some providers refuse one with too many connections). Not a failed login, a bad address
 * or data that does not read: those fail the same way again.
 */
fun worthRetry(e: Throwable): Boolean = when (e) {
    is XtreamException -> when (e.reason) {
        Reason.UNREACHABLE, Reason.EMPTY_RESPONSE, Reason.SERVER_ERROR -> true
        // An M3U download (see PlaylistRepository.fetch): refused, or broken off.
        Reason.OTHER -> e.code != 0 || e.cause is IOException
        else -> false
    }
    is GuideError -> e.refused
    else -> e is IOException
}

internal fun serverOf(url: String): String = url.trim().toHttpUrlOrNull()?.let { "${it.host}:${it.port}" } ?: url
