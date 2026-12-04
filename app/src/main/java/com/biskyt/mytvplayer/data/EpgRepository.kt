package com.biskyt.mytvplayer.data

import android.util.Xml
import androidx.room.withTransaction
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.epg.ChannelMatcher
import com.biskyt.mytvplayer.core.epg.ChannelNames
import com.biskyt.mytvplayer.core.epg.EpgCandidate
import com.biskyt.mytvplayer.core.epg.EpgMatch
import com.biskyt.mytvplayer.core.epg.ReadAhead
import com.biskyt.mytvplayer.core.epg.XmltvChannel
import com.biskyt.mytvplayer.core.epg.XmltvParser
import com.biskyt.mytvplayer.core.epg.XmltvProgramme
import com.biskyt.mytvplayer.core.net.ProxyClients
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.ChannelEpgMappingEntity
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.data.db.EpgChannelEntity
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import com.biskyt.mytvplayer.data.db.MAX_SQL_ARGS
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.PlaylistEpgSourceEntity
import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import com.biskyt.mytvplayer.data.db.proxy
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Which channels automatic matching looks at, and how sure it must be. */
enum class MatchScope(val threshold: Double) {
    /** Every channel without a manual choice (when a guide is first loaded). */
    ALL(ChannelMatcher.AUTO_THRESHOLD),

    /** Channels new since the last update, or whose guide channel has gone. */
    NEW(ChannelMatcher.AUTO_THRESHOLD),

    /** As [NEW], plus channels tried before without a match (a guide's channel list changed). */
    RETRY(ChannelMatcher.AUTO_THRESHOLD)
}

/** How many days ahead the guide's programmes are kept, and the TV guide goes. */
const val GUIDE_DAYS_AHEAD = 7

/**
 * The version of the automatic matching rules. Raise it when they change, so every channel is matched again once.
 * 2: the best score wins over the order of the guides, and a name's country prefix lowers other countries' guides.
 */
private const val MATCH_RULES = 2
private const val MATCH_RULES_PREFIX = "match-rules-$MATCH_RULES-"

/**
 * How long the steps of a guide's last update took, in ms; null for a step that did not run. [matching] is for all of
 * the update's guides together, and [saving] is the part of [programmes] spent writing to the database.
 */
data class GuideTimes(
    val download: Long? = null,
    val channels: Long? = null,
    val matching: Long? = null,
    val programmes: Long? = null,
    val saving: Long? = null,
)

/**
 * TV guide data: XMLTV sources, which guide channel each playlist channel uses, and programme lookups.
 *
 * To keep storage small on low-end boxes, every source's channel list is stored (needed for matching) but programmes
 * are only stored for guide channels that some playlist channel actually uses, up to [GUIDE_DAYS_AHEAD] days ahead. The
 * downloaded file is kept (gzipped) so a newly mapped channel can be filled in without downloading again.
 */
class EpgRepository(
    private val db: AppDatabase,
    private val http: OkHttpClient,
    private val cacheDir: File,
    /** Runs the debounced re-imports after manual guide changes. */
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A provider's own guide goes through its playlist's proxy, as the rest of the playlist does. */
    private val proxies: ProxyClients = ProxyClients(http),
    /** Keeps the user's changes for the sync between TVs: the guides switched on, and the guide channels chosen. */
    private val log: ChoiceLog = ChoiceLog(db),
    /** Programmes written to the database in one go, worked out when each guide is read (see ProgrammeBatch; tests make it small). */
    private val programmeBatch: () -> Int = { ProgrammeBatch.LEAST },
) {
    private val epg = db.epg()

    private val _changes = MutableStateFlow(0)

    /** Ticks whenever programme data or a channel's guide choice changes, so screens can reload now/next. */
    val changes: StateFlow<Int> = _changes

    private fun changed() = _changes.update { it + 1 }

    private val _times = MutableStateFlow<Map<Long, GuideTimes>>(emptyMap())

    /** How long each guide's last update took, by source id (since the app started; not saved). */
    val times: StateFlow<Map<Long, GuideTimes>> = _times

    private fun time(sourceId: Long, step: (GuideTimes) -> GuideTimes) =
        _times.update { it + (sourceId to step(it[sourceId] ?: GuideTimes())) }

    /**
     * Built from the channels of a playlist's guides and reused while matching it (building it is the slow part), with
     * the playlist's id. Dropped after each import's matching step and when the matching screen closes, so it doesn't
     * hold memory while watching TV.
     */
    @Volatile private var matcherCache: Pair<Long, ChannelMatcher>? = null

    private suspend fun matcher(playlistId: Long): ChannelMatcher = matcherCache?.takeIf { it.first == playlistId }?.second
        ?: run {
            val generation = matcherGeneration.get()
            // The user's order of guides, once they have set one (see moveSource); until then, the best match wins.
            val ordered = epg.links(playlistId).any { it.position != 0 }
            val rank = if (ordered) epg.guideOrder(playlistId).withIndex().associate { it.value to it.index } else emptyMap()
            // A free country guide's country (see ChannelMatcher: a name's country prefix prefers its own country).
            val countries = epg.sourcesFor(listOf(playlistId)).associate { it.id to FreeGuides.countryOf(it.url) }
            val matcher = ChannelMatcher(
                // Normalized afresh rather than from nameNorm, so guides stored by an older version follow today's rules.
                epg.channelsFor(playlistId).map {
                    EpgCandidate(it.sourceId, it.xmlId, it.displayName, ChannelNames.normalize(it.displayName), countries[it.sourceId])
                }
            ) { rank[it] ?: 0 }
            // Not kept if it was let go while being built: it may hold the guides or their order from before.
            if (generation == matcherGeneration.get()) matcherCache = playlistId to matcher
            matcher
        }

    /** Counts each [releaseMatcher]. */
    private val matcherGeneration = AtomicInteger()

    fun observeSources() = epg.observeSources()

    /** Which guides are switched on for which playlists. */
    fun observeLinks() = epg.observeLinks()

    /** The guides switched on for [playlistId], in its order (see moveSource). */
    fun observeGuideOrder(playlistId: Long) = epg.observeGuideOrder(playlistId)

    fun observeMatchCounts(playlistId: Long) = epg.observeMatchCounts(playlistId)

    suspend fun coverage(playlistId: Long) = epg.coverage(playlistId)

    fun pageForMatching(playlistId: Long, query: String, status: Int) = androidx.paging.Pager(androidx.paging.PagingConfig(pageSize = 40)) {
        epg.pageForMatching(playlistId, likeArg(query), status)
    }.flow

    /**
     * The playlist's own guide, switched on for it, and named once when added ("My TV guide"); like any saved name,
     * never translated after.
     */
    suspend fun ensureProviderSource(p: PlaylistEntity, xmltvUrl: String) {
        val existing = epg.providerSource(p.id)
        if (existing == null) {
            db.withTransaction {
                val id = epg.insertSource(
                    EpgSourceEntity(name = appString(R.string.data_provider_guide_name, p.name), url = xmltvUrl, playlistId = p.id)
                )
                linkLast(p.id, id)
            }
        } else if (existing.url != xmltvUrl) {
            epg.upsertSource(existing.copy(url = xmltvUrl, lastImportAt = 0)) // a different guide: match everything again
        }
    }

    /**
     * Named after its address when [name] is blank; switched on for [playlistId]. A guide another playlist added
     * already (by address) is switched on for this one instead, so it's still downloaded once.
     */
    suspend fun addSource(name: String, url: String, playlistId: Long): Long {
        val address = url.trim()
        val source = db.withTransaction {
            val source = epg.sourceByUrl(address) ?: EpgSourceEntity(name = name.trim().ifEmpty { address }, url = address).let {
                it.copy(id = epg.insertSource(it))
            }
            linkLast(playlistId, source.id)
            source
        }
        if (!source.isProviders) log.record(playlistId, ChoiceKinds.GUIDE, address, source.name)
        return source.id
    }

    /**
     * Switched off for [playlistId], its channels matched to the guide automatically are matched afresh at the next
     * update (to its other guides); the user's own choices stay, for when it's back. A guide no playlist uses any more
     * loses its programmes and isn't updated. Switched on, the next update tries it for the playlist's channels that
     * found no guide (downloading it again, to read it in full, if no other playlist was using it). Returns whether
     * it needs loading now that it's on: it had no programmes (no playlist used it), or they're out of date.
     */
    suspend fun setSourceOn(playlistId: Long, source: EpgSourceEntity, on: Boolean): Boolean {
        val wasUsed = db.withTransaction {
            epg.isUsed(source.id).also {
                if (on) {
                    linkLast(playlistId, source.id)
                    epg.deleteFailedAutoMappings(playlistId)
                } else {
                    epg.unlink(playlistId, source.id)
                    clearSwitchedOff()
                }
            }
        }
        if (on && !wasUsed) metaFile(source.id).delete() // no "not changed" from the server: its programmes went
        releaseMatcher()
        changed()
        // Not a provider's own guide: its address holds the login, and each TV adds its own.
        if (!source.isProviders) log.record(playlistId, ChoiceKinds.GUIDE, source.url, if (on) source.name else null)
        return on && (!wasUsed || isOutOfDate(source))
    }

    /**
     * Switches guide [sourceId] on for [playlistId] (one already on keeps its place): last in its order, once the user has
     * set one; until then, at place 0 as the others (see matcher).
     */
    private suspend fun linkLast(playlistId: Long, sourceId: Long) {
        val ordered = epg.links(playlistId).any { it.position != 0 }
        epg.link(listOf(PlaylistEpgSourceEntity(playlistId, sourceId, if (ordered) epg.nextPosition(playlistId) else 0)))
    }

    /**
     * Moves guide [sourceId] one place [up] or down in [playlistId]'s order of guides, which decides between guides that
     * both match a channel (see ChannelMatcher.autoMatch; the owner, 2026-11-13). Returns false at either end. The
     * channels matched automatically are matched again by [rematch].
     */
    suspend fun moveSource(playlistId: Long, sourceId: Long, up: Boolean): Boolean {
        val order = db.withTransaction {
            val before = epg.guideOrder(playlistId)
            Favourites.moved(before, sourceId, if (up) -1 else 1).takeIf { it != before }
                // Every guide's place, so that the order is set in full (before database 14 all were 0).
                ?.also { it.forEachIndexed { place, id -> epg.setPosition(playlistId, id, place) } }
        } ?: return false
        releaseMatcher()
        // Synced by address; not another playlist's own guide, whose address holds its login (see syncKey).
        val sources = epg.sourcesFor(listOf(playlistId)).associateBy { it.id }
        val places = order.withIndex().mapNotNull { (place, id) ->
            sources[id]?.takeIf { !it.isProviders || it.playlistId == playlistId }?.let { it.syncKey to place.toString() }
        }
        log.record(playlistId, ChoiceKinds.GUIDE_ORDER, places.toMap())
        return true
    }

    /**
     * After the order of [playlistId]'s guides changed: its channels are matched again (not those the user chose), and
     * the programmes of the guide channels newly matched are loaded. Returns the error of each guide that failed.
     */
    suspend fun rematch(playlistId: Long, onProgress: (GuideStep) -> Unit = {}): Map<Long, String> = reading.withLock {
        withContext(Dispatchers.IO) {
            HashMap<Long, String>().also { errors ->
                matchAndLoad(
                    listOf(playlistId),
                    epg.sourcesFor(listOf(playlistId)),
                    Downloads(emptySet(), MatchScope.ALL),
                    errors,
                    onProgress
                )
            }
        }
    }

    /** After a playlist went: the programmes of guides no playlist uses any more. */
    suspend fun clearUnused() = db.withTransaction { clearSwitchedOff() }

    /** What the guides switched off left (see [setSourceOn]). */
    private suspend fun clearSwitchedOff() {
        epg.clearUnusedProgrammes()
        epg.deleteUnlinkedAutoMappings()
    }

    suspend fun removeSource(id: Long) {
        val source = epg.source(id) ?: return
        val users = epg.playlistsOf(id)
        val chosen = epg.manualMappingsFor(id)
        db.withTransaction {
            epg.clearProgrammes(id)
            epg.clearChannels(id)
            epg.deleteMappingsForSource(id)
            epg.deleteLinksForSource(id)
            epg.deleteSource(id)
        }
        sourceFile(id).delete()
        releaseMatcher()
        changed()
        if (!source.isProviders) users.forEach { log.record(it, ChoiceKinds.GUIDE, source.url, null) }
        // The channels matched to it by the user are matched automatically again.
        chosen.groupBy({ it.playlistId }, { it.streamId.toString() }).forEach { (pid, ids) ->
            log.record(pid, ChoiceKinds.GUIDE_CHANNEL, ids.associateWith { null })
        }
    }

    /**
     * Downloads and imports the guides switched on for [playlistIds], then re-runs automatic matching for them; guides
     * no playlist uses aren't downloaded. A source that fails doesn't stop the others: returns each failed source's
     * error, by id (also kept as its lastError). With [only], just that source is downloaded again; the others are
     * used as last downloaded. With [outOfDate], only the guides due an update are, and nothing is done if none is.
     */
    suspend fun importAll(
        playlistIds: List<Long>,
        only: Long? = null,
        outOfDate: Boolean = false,
        onProgress: (GuideStep) -> Unit = {}
    ): Map<Long, String> = reading.withLock { importAllNow(playlistIds, only, outOfDate, onProgress) }

    private suspend fun importAllNow(
        playlistIds: List<Long>,
        only: Long?,
        outOfDate: Boolean,
        onProgress: (GuideStep) -> Unit
    ): Map<Long, String> = withContext(Dispatchers.IO) {
        val errors = HashMap<Long, String>()
        val sources = epg.sourcesFor(playlistIds)
        val due = sources.filter {
            !sourceFile(it.id).exists() ||
                when {
                    only != null -> it.id == only
                    outOfDate -> isOutOfDate(it)
                    else -> true
                }
        }
        // Once after the matching rules change, every channel is matched again (not those the user chose).
        val stale = playlistIds.filterNot { matchRulesFile(it).exists() }
        if (outOfDate && due.isEmpty() && stale.isEmpty()) return@withContext errors
        _times.update { all -> all - sources.map { it.id }.toSet() }
        db.withTransaction { clearSwitchedOff() }
        val downloads = downloadAll(due, errors, onProgress).let { if (stale.isEmpty()) it else Downloads(it.fresh, MatchScope.ALL) }
        matchAndLoad(playlistIds, sources, downloads, errors, onProgress)
        stale.forEach { matchRulesFile(it).apply { parentFile?.mkdirs() }.writeText("") }
        errors
    }

    /** Present once [playlistId]'s channels were matched with today's rules ([MATCH_RULES]). */
    private fun matchRulesFile(playlistId: Long) = File(cacheDir, "epg/$MATCH_RULES_PREFIX$playlistId")

    /**
     * Matches [playlistIds]' channels to [sources] (the [downloads]' scope says which channels), then loads the
     * programmes: all of those just downloaded or out of date, else only those of the guide channels newly matched. Each
     * failure is added to [errors].
     */
    private suspend fun matchAndLoad(
        playlistIds: List<Long>,
        sources: List<EpgSourceEntity>,
        downloads: Downloads,
        errors: MutableMap<Long, String>,
        onProgress: (GuideStep) -> Unit
    ) {
        // Sources not read in full afterwards: which guide channels they supply before matching, so only what
        // matching adds is read.
        val fresh = downloads.fresh
        val mappedBefore = sources.filterNot { readInFull(it, it.id in fresh) }
            .associate { it.id to epg.mappedXmlIds(it.id).toHashSet() }
        onProgress(GuideStep.Matching())
        val matchingMs = measureTimeMillis { playlistIds.forEach { autoMatch(it, downloads.scope, onProgress) } }
        sources.forEach { s -> time(s.id) { it.copy(matching = matchingMs) } }
        releaseMatcher()
        val late = HashMap<Long, List<EpgChannelEntity>>()
        for (s in sources) {
            importProgrammesOf(s, s.id in fresh, mappedBefore[s.id].orEmpty(), errors, onProgress)
                ?.let { if (it.isNotEmpty()) late[s.id] = it }
        }
        if (late.isNotEmpty()) addLateChannels(late, playlistIds, onProgress)
        epg.pruneProgrammes(clock() - KEEP_PAST_MS, clock(), MAX_CATCHUP_DAYS)
        synchronized(noProgrammes) { noProgrammes.clear() }
        changed()
    }

    /**
     * Due a full read (what switching to a playlist updates): its stored programmes reach less than [SHORT_AHEAD_MS]
     * ahead, and it was not read in the last [REREAD_AFTER_MS]. As at most [KEEP_FUTURE_MS] are stored from each read,
     * a guide with a week of programmes is read every 4 days, and one with only a day or two (or none) daily.
     */
    fun isOutOfDate(s: EpgSourceEntity): Boolean {
        val now = clock()
        val stored = minOf(s.programmesUntil, s.lastImportAt + KEEP_FUTURE_MS)
        return now - s.lastImportAt > REREAD_AFTER_MS && stored - now < SHORT_AHEAD_MS
    }

    /** What [downloadAll] found: the sources downloaded anew, and how much matching that calls for. */
    private class Downloads(val fresh: Set<Long>, val scope: MatchScope)

    /**
     * Downloads [sources] and reads their channels, adding each failure to [errors]. Guides from different servers
     * download at the same time, at most [PARALLEL_DOWNLOADS]: a guide server often sends more slowly than the TV can
     * receive. Guides from the same server download one after the other, so that a provider's server gets one request
     * at a time. The channel lists are read one guide at a time, to keep the memory and the CPU that they use as before.
     */
    private suspend fun downloadAll(
        sources: List<EpgSourceEntity>,
        errors: MutableMap<Long, String>,
        onProgress: (GuideStep) -> Unit
    ): Downloads {
        val slots = Semaphore(PARALLEL_DOWNLOADS)
        val channelReads = Mutex()
        val progress = RunningProgress(onProgress)
        // The proxy of each guide: a provider's guide goes through its playlist's proxy, if it has one.
        val proxyOf = sources.associate { s -> s.id to s.playlistId?.let { db.playlists().get(it) }?.proxy }
        val results = coroutineScope {
            downloadGroups(sources).map { group ->
                async {
                    group.map { s -> s to slots.withPermit { progress.run(s.id) { load(s, proxyOf[s.id], channelReads, it) } } }
                }
            }.awaitAll().flatten()
        }
        // Everything is matched again only when a guide loads for the first time; otherwise matches are kept, and
        // channels without one are tried again only if a guide's channel list changed.
        var firstLoad = false
        var guideChanged = false
        val fresh = HashSet<Long>()
        for ((s, result) in results) {
            result.exceptionOrNull()?.let { errors[s.id] = describe(it) }
            val count = result.getOrNull() ?: continue // failed, or not changed on the server
            fresh += s.id
            if (s.lastImportAt == 0L) firstLoad = true
            if (count != s.channelCount) guideChanged = true
        }
        val scope = when {
            firstLoad -> MatchScope.ALL
            guideChanged -> MatchScope.RETRY
            else -> MatchScope.NEW
        }
        return Downloads(fresh, scope)
    }

    /**
     * Shows the last step of each guide that downloads now: the step alone when one runs, or all of them
     * ([GuideStep.Together]) when several run at the same time.
     */
    private class RunningProgress(private val onProgress: (GuideStep) -> Unit) {
        /** The last step of each guide running, in the order they started. */
        private val running = LinkedHashMap<Long, GuideStep?>()

        suspend fun <T> run(id: Long, block: suspend ((GuideStep) -> Unit) -> T): T {
            synchronized(running) { running[id] = null }
            try {
                return block { step ->
                    synchronized(running) {
                        running[id] = step
                        show()
                    }
                }
            } finally {
                // Cancelled (for example, another playlist chosen): the update has stopped, so it shows nothing more.
                val shows = currentCoroutineContext().isActive
                synchronized(running) {
                    running -= id
                    if (shows) show()
                }
            }
        }

        private fun show() {
            val steps = running.values.filterNotNull()
            when (steps.size) {
                0 -> Unit
                1 -> onProgress(steps.single())
                else -> onProgress(GuideStep.Together(steps))
            }
        }
    }

    /** All of a source's programmes are read if it was just downloaded, or those stored are running short. */
    private fun readInFull(s: EpgSourceEntity, fresh: Boolean) = fresh || isOutOfDate(s)

    /**
     * Stores a source's programmes after matching: all of them if it was just downloaded ([fresh]) or its stored ones
     * are running short; otherwise only for channels newly matched to it (since [mappedBefore]), or nothing. Returns
     * channels found after programmes (see [addLateChannels]), or null if it failed (added to [errors]).
     */
    private suspend fun importProgrammesOf(
        s: EpgSourceEntity,
        fresh: Boolean,
        mappedBefore: Set<String>,
        errors: MutableMap<Long, String>,
        onProgress: (GuideStep) -> Unit
    ): List<EpgChannelEntity>? {
        if (!sourceFile(s.id).exists()) return emptyList()
        val mapped = epg.mappedXmlIds(s.id).toHashSet()
        val full = readInFull(s, fresh)
        val wanted = if (full) mapped else mapped - mappedBefore
        if (wanted.isEmpty() && !full) return emptyList()
        val started = System.currentTimeMillis()
        return runCatching {
            importProgrammes(
                s.id,
                wanted,
                if (full) ImportMode.ALL else ImportMode.THESE,
                known = if (full) epg.channelXmlIds(s.id).toHashSet() else null,
                onProgress = { percent -> onProgress(GuideStep.Loading(s.name, percent / 100f)) }
            ).also { read ->
                if (full) time(s.id) { it.copy(programmes = System.currentTimeMillis() - started, saving = read.savingMs) }
                // Unchanged but read again in full: counts from now. (Not a guide never read well, nor one that failed.)
                if (full && !fresh && s.lastImportAt != 0L && s.id !in errors) epg.setLastImport(s.id, clock())
            }.late
        }.onFailure { e ->
            // E.g. a file cut off part-way: the channels at its start read fine, so say so here.
            epg.setSourceError(s.id, GuideError.saved(e))
            errors[s.id] = describe(e)
        }.getOrNull()
    }

    /**
     * A guide that lists channels after programmes (against the XMLTV format, e.g. guides joined end to end): its
     * channel list was read short. Adds the rest, matches again and reloads its programmes; later updates read such a
     * guide in full ([interleavedMarker]).
     */
    private suspend fun addLateChannels(late: Map<Long, List<EpgChannelEntity>>, playlistIds: List<Long>, onProgress: (GuideStep) -> Unit) {
        for ((id, rows) in late) {
            rows.chunked(BATCH).forEach { epg.upsertChannels(it) }
            interleavedMarker(id).createNewFile()
        }
        releaseMatcher()
        playlistIds.forEach { autoMatch(it, MatchScope.RETRY, onProgress) }
        releaseMatcher()
        late.keys.forEach { id -> runCatching { importProgrammes(id, epg.mappedXmlIds(id).toHashSet()) } }
    }

    /**
     * Downloads one source and reads its channels: their number, null if the file hadn't changed on the server (nothing
     * is read again), or why it failed (also stored with the source).
     */
    private suspend fun load(
        s: EpgSourceEntity,
        proxy: ProxySettings?,
        channelReads: Mutex,
        onProgress: (GuideStep) -> Unit
    ): Result<Int?> {
        onProgress(GuideStep.Downloading(s.name))
        val result = runCatching {
            val client = proxies.forProxy(proxy)
            val started = System.currentTimeMillis()
            val tags = download(s, client) { percent -> onProgress(GuideStep.Downloading(s.name, percent / 100f)) }
            val downloaded = System.currentTimeMillis()
            time(s.id) { it.copy(download = downloaded - started) }
            if (tags == null) return@runCatching null
            // Shown while it waits for another guide's read too: otherwise its full download bar looks stuck.
            onProgress(GuideStep.Reading(s.name))
            channelReads.withLock {
                val read = System.currentTimeMillis()
                // The tags only once the file has read well: a bad copy is fetched again next time, not kept as unchanged.
                importChannels(s).also {
                    metaFile(s.id).writeText(tags)
                    time(s.id) { t -> t.copy(channels = System.currentTimeMillis() - read) }
                }
            }
        }
        // A cancelled update is not this guide's failure: it is not saved as its error.
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        if (result.getOrNull() == null && result.isSuccess) {
            if (s.lastError != null) epg.setSourceError(s.id, null)
            return result
        }
        epg.setImportResult(
            s.id,
            at = if (result.isSuccess) clock() else s.lastImportAt,
            channelCount = result.getOrNull() ?: s.channelCount,
            error = result.exceptionOrNull()?.let(GuideError::saved)
        )
        return result
    }

    /**
     * Matches a playlist's channels ([scope] says which) to guide channels. A channel with nothing good enough is stored
     * with no guide, so later updates know it was tried. Returns a row for every channel checked.
     */
    suspend fun autoMatch(
        playlistId: Long,
        scope: MatchScope = MatchScope.ALL,
        onProgress: (GuideStep) -> Unit = {}
    ): List<ChannelEpgMappingEntity> = withContext(Dispatchers.Default) {
        val channels = when (scope) {
            MatchScope.ALL -> {
                val manual = epg.manualStreamIds(playlistId).toHashSet()
                db.channels().names(playlistId).filter { it.streamId !in manual }
            }
            MatchScope.NEW -> epg.namesToMatch(playlistId, retryFailed = false, visibleOnly = false)
            MatchScope.RETRY -> epg.namesToMatch(playlistId, retryFailed = true, visibleOnly = false)
        }
        // Building the matcher is the slow part: skip it when there's nothing to match.
        if (channels.isEmpty() && scope != MatchScope.ALL) return@withContext emptyList()
        val matcher = matcher(playlistId)
        var reportedAt = 0L
        val rows = channels.mapIndexed { i, c ->
            // Matching is quick per channel: progress at most twice a second, as for downloads.
            if (i % PROGRESS_EVERY == 0 && System.currentTimeMillis() - reportedAt >= REPORT_EVERY_MS) {
                reportedAt = System.currentTimeMillis()
                onProgress(GuideStep.Matching(i, channels.size))
            }
            val m = matcher.autoMatch(c.name, c.providerEpgId, scope.threshold)
            ChannelEpgMappingEntity(
                playlistId,
                c.streamId,
                m?.candidate?.sourceId,
                m?.candidate?.xmlId,
                manual = false,
                score = m?.score ?: 0.0
            )
        }
        onProgress(GuideStep.Matching(channels.size, channels.size))
        db.withTransaction {
            if (scope == MatchScope.ALL) epg.clearAutoMappings(playlistId)
            rows.chunked(BATCH).forEach { epg.upsertMappings(it) }
        }
        rows
    }

    fun releaseMatcher() {
        matcherGeneration.incrementAndGet()
        matcherCache = null
    }

    /** Guide channels for [playlistId]'s channel [channelName], from the guides switched on for it, best first. */
    suspend fun suggestions(playlistId: Long, channelName: String, providerEpgId: String?, limit: Int = 8): List<EpgMatch> =
        withContext(Dispatchers.Default) {
            matcher(playlistId).suggestions(channelName, providerEpgId, limit)
        }

    suspend fun searchGuideChannels(playlistId: Long, query: String) = epg.searchChannels(playlistId, likeArg(query), 50)

    suspend fun mappingInfo(playlistId: Long, ids: List<Long>) = if (ids.isEmpty()) emptyList() else epg.mappingInfo(playlistId, ids)

    /** The user's choice for a channel. Programmes for the chosen guide channel are loaded from the cached file. */
    suspend fun setManual(playlistId: Long, streamId: Long, sourceId: Long, xmlId: String, offsetMinutes: Int = 0) = applyMapping(
        ChannelEpgMappingEntity(playlistId, streamId, sourceId, xmlId, manual = true, score = 1.0, offsetMinutes = offsetMinutes)
    )

    private suspend fun applyMapping(m: ChannelEpgMappingEntity) {
        epg.upsertMappings(listOf(m))
        if (m.sourceId != null && m.xmlId != null) {
            // Its programmes there already (read for the choice, see readOnNow): it shows at once, with no other pass.
            val end = epg.programmesEnd(m.sourceId, m.xmlId)
            if (end == null) queueProgrammeImport(m.sourceId, m.xmlId) else epg.raiseProgrammesUntil(m.sourceId, end)
        }
        changed()
        recordGuideChannel(m)
    }

    /** The user's choice for a channel ([m]), for the sync between TVs; an automatic match is none. */
    private suspend fun recordGuideChannel(m: ChannelEpgMappingEntity) {
        val choice = GuideChoice.of(m, m.sourceId?.let { epg.source(it) })
        log.record(m.playlistId, ChoiceKinds.GUIDE_CHANNEL, m.streamId, choice?.encode())
    }

    /**
     * What is on now on each of guide channels [channels] (guide id to xml ids), by guide and xml id: the choices for a
     * channel's guide (see GuideMatching). From what is stored; see [readOnNow].
     */
    suspend fun onNow(channels: Map<Long, Set<String>>): Map<Pair<Long, String>, ProgrammeEntity> {
        val at = clock()
        return channels.flatMap { (source, ids) ->
            ids.toList().chunked(MAX_SQL_ARGS).flatMap { epg.programmesAt(source, it, at) }
        }.groupBy { it.sourceId to it.xmlId }.mapValues { it.value.first() } // the first, if they overlap (as NowNextLoader)
    }

    /**
     * Reads the programmes of guide channels [channels] (guide id to xml ids) that have none stored: one pass over each
     * guide's file, for those channels only, one guide at a time (cancelled with the caller). Then a choice among them
     * shows what is on, and choosing it shows its programmes at once. A full update of the guide drops those of
     * channels still not used.
     */
    suspend fun readOnNow(channels: Map<Long, Set<String>>) = reading.withLock {
        withContext(Dispatchers.IO) {
            channels.forEach { (source, ids) ->
                currentCoroutineContext().ensureActive()
                val stored = ids.toList().chunked(MAX_SQL_ARGS).flatMap { epg.xmlIdsWithProgrammes(source, it) }.toSet()
                val empty = synchronized(noProgrammes) { noProgrammes[source].orEmpty().toSet() }
                val missing = ids - stored - empty
                if (missing.isEmpty()) return@forEach
                if (!sourceFile(source).exists()) return@forEach
                val read = runCatching { importProgrammes(source, missing, ImportMode.CHOICES) }
                    .onFailure { if (it is CancellationException) throw it }
                if (read.isFailure) return@forEach
                // Those the file has no programmes for: not read again for a choice until the guide is updated.
                val none = missing - epg.xmlIdsWithProgrammes(source, missing.toList()).toSet()
                synchronized(noProgrammes) { noProgrammes.getOrPut(source) { HashSet() } += none }
            }
        }
    }

    /** One reading of guide files at a time: an update, and the reads for a choice (see readOnNow), wait for each other. */
    private val reading = Mutex()

    /** By guide, its channels with no programmes in its file (see readOnNow): forgotten when guides are updated. */
    private val noProgrammes = HashMap<Long, MutableSet<String>>()

    /**
     * What [importProgrammes] stores: the guide's channels in full ([ALL], the others' programmes dropped), only those
     * asked for ([THESE]), or those for a choice only ([CHOICES], see readOnNow: when the used channels' programmes end
     * stays as it is, and it stops when cancelled).
     */
    private enum class ImportMode { ALL, THESE, CHOICES }

    private val pendingImports = HashMap<Long, MutableSet<String>>()
    private var importScheduled = false

    /**
     * Reading a guide file takes seconds on a slow box, so channels re-mapped in quick succession are collected and
     * their programmes loaded in one pass per guide. A running import is never cancelled; changes made while it runs
     * are picked up by the next one.
     */
    private fun queueProgrammeImport(sourceId: Long, xmlId: String) = synchronized(pendingImports) {
        pendingImports.getOrPut(sourceId) { HashSet() } += xmlId
        if (importScheduled) return@synchronized
        importScheduled = true
        scope.launch(Dispatchers.IO) {
            delay(REMAP_DEBOUNCE_MS)
            val work = synchronized(pendingImports) {
                importScheduled = false
                pendingImports.toMap().also { pendingImports.clear() }
            }
            work.forEach { (source, ids) -> runCatching { importProgrammes(source, ids, ImportMode.THESE) } }
            changed()
        }
    }

    suspend fun setNoGuide(playlistId: Long, streamId: Long) {
        val m = ChannelEpgMappingEntity(playlistId, streamId, null, null, manual = true, score = 0.0)
        epg.upsertMappings(listOf(m))
        changed()
        recordGuideChannel(m)
    }

    suspend fun setOffset(playlistId: Long, streamId: Long, offsetMinutes: Int) {
        val m = epg.mapping(playlistId, streamId)?.copy(offsetMinutes = offsetMinutes, manual = true) ?: return
        epg.upsertMappings(listOf(m))
        changed()
        recordGuideChannel(m)
    }

    suspend fun resetToAutomatic(playlistId: Long, streamId: Long, channelName: String, providerEpgId: String?) {
        epg.deleteMapping(playlistId, streamId)
        val m = withContext(Dispatchers.Default) { matcher(playlistId).autoMatch(channelName, providerEpgId) }
        if (m == null) {
            changed()
            log.record(playlistId, ChoiceKinds.GUIDE_CHANNEL, streamId, null)
        } else {
            applyMapping(
                ChannelEpgMappingEntity(playlistId, streamId, m.candidate.sourceId, m.candidate.xmlId, manual = false, score = m.score)
            )
        }
    }

    /**
     * Programmes overlapping [from]..[to] for the given channels, grouped by stream id and sorted by start.
     * Lists that only show titles pass [details] = false to skip loading descriptions.
     */
    suspend fun programmes(
        playlistId: Long,
        streamIds: Collection<Long>,
        from: Long,
        to: Long,
        details: Boolean = true
    ): Map<Long, List<ChannelProgramme>> {
        if (streamIds.isEmpty()) return emptyMap()
        return streamIds.chunked(MAX_SQL_ARGS).flatMap { epg.programmes(playlistId, it, from, to, details) }.groupBy { it.streamId }
    }

    /**
     * [p] with its description (lists of programmes are read without it: descriptions are large), as the guide has
     * it; [p] itself if it has one already or the guide no longer has [p].
     */
    suspend fun withDetails(playlistId: Long, p: ChannelProgramme): ChannelProgramme {
        if (p.description != null) return p
        return programmes(playlistId, listOf(p.streamId), p.startMs, p.stopMs)[p.streamId]?.firstOrNull { it.startMs == p.startMs } ?: p
    }

    /** Deletes cached guide files whose source no longer exists. */
    suspend fun deleteOrphanFiles() = withContext(Dispatchers.IO) {
        val valid = epg.allSourceIds().flatMap { listOf(sourceFile(it).name, interleavedMarker(it).name, metaFile(it).name) }.toSet()
        File(cacheDir, "epg").listFiles()?.filter { it.name !in valid && !it.name.startsWith(MATCH_RULES_PREFIX) }
            ?.forEach { it.delete() }
    }

    /** After the sources were replaced wholesale (restoring a backup): their downloaded files and matcher are stale. */
    suspend fun forgetDownloads() = withContext(Dispatchers.IO) {
        releaseMatcher()
        File(cacheDir, "epg").listFiles()?.forEach { it.delete() }
        changed()
    }

    // --- import internals ---

    private fun sourceFile(id: Long) = File(cacheDir, "epg/source-$id.xml.gz")

    /** Present for a guide whose channels aren't all before its programmes: its channels are read from the whole file. */
    private fun interleavedMarker(id: Long) = File(cacheDir, "epg/source-$id.interleaved")

    /**
     * Downloads a source's file, saved gzipped (compressing it if the server sent plain XML). Returns the server's
     * version tags for it (for [metaFile]), or null when the server says it hasn't changed since the last download (then
     * the copy kept is used). [onProgress] gets the percentage done when the server gives the size.
     */
    private fun download(s: EpgSourceEntity, client: OkHttpClient, onProgress: (Int) -> Unit): String? {
        val target = sourceFile(s.id)
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        val meta = metaFile(s.id)
        // The server's version tags for the copy kept, if it sent any (and the copy is still here, from this address).
        val lines = meta.takeIf { target.exists() && it.exists() }?.readLines().orEmpty()
        val (etag, modified) = lines.takeIf { it.firstOrNull() == s.url }.orEmpty()
            .map { it.ifEmpty { null } }.let { it.getOrNull(1) to it.getOrNull(2) }
        val request = Request.Builder().url(s.url).apply {
            etag?.let { header("If-None-Match", it) }
            modified?.let { header("If-Modified-Since", it) }
        }.build()
        val tags = client.newCall(request).execute().use { response ->
            if (response.code == HttpURLConnection.HTTP_NOT_MODIFIED) return null
            if (!response.isSuccessful) throw GuideError.server(response.code)
            val length = response.body!!.contentLength()
            val counted = CountingInputStream(response.body!!.byteStream(), length, onProgress)
            val body = BufferedInputStream(counted)
            body.mark(2)
            val gz = body.read() == 0x1f && body.read() == 0x8b
            body.reset()
            tmp.outputStream().use { out ->
                if (gz) {
                    body.copyTo(out)
                } else {
                    object : GZIPOutputStream(out, 64 * 1024) {
                        init {
                            def.setLevel(Deflater.BEST_SPEED)
                        }
                    }.use { body.copyTo(it) }
                }
            }
            "${s.url}\n${response.header("ETag").orEmpty()}\n${response.header("Last-Modified").orEmpty()}\n"
        }
        meta.delete()
        if (!tmp.renameTo(target)) throw GuideError.notSaved()
        return tags
    }

    /** The source's file, unpacked; [onProgress] (if given) gets the percentage of it read so far. */
    private fun open(sourceId: Long, onProgress: ((Int) -> Unit)? = null): InputStream {
        val file = sourceFile(sourceId)
        val raw: InputStream = file.inputStream().let { if (onProgress != null) CountingInputStream(it, file.length(), onProgress) else it }
        // Unpacked on a thread of its own, ahead of what reads it.
        return ReadAhead(GZIPInputStream(raw.buffered(64 * 1024), 64 * 1024), name = "guide-unpack-$sourceId")
    }

    /** The address, then the server's version tags (ETag, Last-Modified), of the downloaded file: to ask next time whether it changed. */
    private fun metaFile(id: Long) = File(cacheDir, "epg/source-$id.meta")

    private fun parser(start: Long = Long.MIN_VALUE, end: Long = Long.MAX_VALUE) = XmltvParser({ Xml.newPullParser() }, start, end)

    /** Replaces the stored channel list of a source. Returns the number of channels. */
    private suspend fun importChannels(s: EpgSourceEntity): Int {
        val rows = ArrayList<EpgChannelEntity>()
        open(s.id).use { input ->
            val onChannel: suspend (XmltvChannel) -> Unit = { c ->
                val name = c.names.firstOrNull() ?: c.id
                rows += EpgChannelEntity(s.id, c.id, name, ChannelNames.normalize(name))
            }
            if (interleavedMarker(s.id).exists()) {
                parser().parse(input, { false }, onChannel) {}
            } else {
                parser().parseChannels(input, onChannel)
            }
        }
        db.withTransaction {
            epg.clearChannels(s.id)
            rows.chunked(BATCH).forEach { epg.upsertChannels(it) }
        }
        releaseMatcher()
        return rows.size
    }

    /**
     * Stores programmes for [xmlIds] within the keep window, in batches as they are read. Rows are replaced in place
     * and older rows removed at the end, so screens never see a half-empty guide during an import.
     * A [mode] other than ALL limits the clean-up to [xmlIds] (used when one channel is re-mapped).
     */
    private suspend fun importProgrammes(
        sourceId: Long,
        xmlIds: Set<String>,
        mode: ImportMode = ImportMode.ALL,
        known: Set<String>? = null,
        onProgress: ((Int) -> Unit)? = null
    ): Imported {
        val onlyThese = mode != ImportMode.ALL
        // With [known] (the channels read before), returns any others the file has: see addLateChannels.
        val late = ArrayList<EpgChannelEntity>()
        if (!sourceFile(sourceId).exists()) return Imported(late)
        if (xmlIds.isEmpty() && known == null) {
            if (!onlyThese) {
                epg.clearProgrammes(sourceId) // nothing uses this guide any more
                epg.setProgrammesUntil(sourceId, 0)
            }
            return Imported(late)
        }
        val now = clock()
        val onChannel: (suspend (XmltvChannel) -> Unit)? = known?.let {
            { c ->
                if (c.id !in known) {
                    val name = c.names.firstOrNull() ?: c.id
                    late += EpgChannelEntity(sourceId, c.id, name, ChannelNames.normalize(name))
                }
            }
        }
        // Channels with catch-up keep their past programmes as far back as it goes (they fill it: see CatchupRepository).
        val catchupMs = epg.catchupXmlIds(sourceId).associate { it.xmlId to minOf(it.days, MAX_CATCHUP_DAYS) * DAY_MS }
        val parser = parser(now - maxOf(KEEP_PAST_MS, catchupMs.values.maxOrNull() ?: 0), now + KEEP_FUTURE_MS)
        fun kept(p: XmltvProgramme) = p.stopMs >= now - maxOf(KEEP_PAST_MS, catchupMs[p.channelId] ?: 0)
        // A choice's channels (see readOnNow): stops as soon as they are no longer shown, not at the end. (Not an update:
        // its callers keep a failure as the guide's error.)
        val job = if (mode == ImportMode.CHOICES) currentCoroutineContext()[Job] else null
        // A choice's few channels are written at the end, all or nothing: stopped part-way, it leaves none, so they
        // are not taken as stored (see readOnNow, applyMapping).
        val savingMs = ProgrammeWriter(db, programmeBatch(), stored = epg.hasProgrammes(sourceId)).write({
            open(sourceId, onProgress)
        }, allAtEnd = mode == ImportMode.CHOICES) { input, add ->
            parser.parse(input, wantProgrammes = {
                job?.ensureActive()
                it in xmlIds
            }, onChannel = onChannel, onProgramme = { p ->
                if (kept(p)) {
                    add(
                        ProgrammeEntity(
                            sourceId, p.channelId, p.startMs, p.stopMs, p.title, p.subtitle, p.description, now, p.kind, p.season, p.episode
                        )
                    )
                }
            })
        }
        // When its matched channels' programmes end ("Programmes up to" on the guide sources screen), with the clean-up.
        val until = parser.latestEndMs ?: 0
        db.withTransaction {
            if (onlyThese) {
                xmlIds.chunked(MAX_SQL_ARGS).forEach { epg.deleteOlderProgrammes(sourceId, it, now) }
                if (mode == ImportMode.THESE) epg.raiseProgrammesUntil(sourceId, until)
            } else {
                epg.deleteOlderProgrammes(sourceId, now)
                epg.setProgrammesUntil(sourceId, until)
            }
        }
        return Imported(late, savingMs)
    }

    /** What [importProgrammes] found: channels listed after programmes (see addLateChannels), and how long it wrote. */
    private class Imported(val late: List<EpgChannelEntity>, val savingMs: Long = 0)

    private companion object {
        const val BATCH = 1000

        const val DAY_MS = 24 * 3_600_000L

        /** A guide is read in full again at most this often, so a guide with only a day or two is read daily. */
        const val REREAD_AFTER_MS = 20 * 3_600_000L

        /** A guide is read in full again when its stored programmes reach less than this far ahead. */
        const val SHORT_AHEAD_MS = 3 * DAY_MS
        const val PROGRESS_EVERY = 100
        const val KEEP_PAST_MS = 2 * 3_600_000L

        /** The most days back that past programmes are kept for a channel with catch-up. */
        const val MAX_CATCHUP_DAYS = 7
        const val KEEP_FUTURE_MS = GUIDE_DAYS_AHEAD * DAY_MS
        const val REMAP_DEBOUNCE_MS = 1_500L

        /** The most guides that download at the same time, each from its own server. */
        const val PARALLEL_DOWNLOADS = 3
    }
}

/**
 * Puts [sources] in groups whose guides download one at a time: those from one server (its host and port). A guide
 * through a proxy is grouped by its own server too, so a fast proxy gets the full gain. Two playlists on one SOCKS proxy
 * with different logins can send each other's login at any time (see SocksLogins), so the groups do not try to prevent it.
 */
internal fun downloadGroups(sources: List<EpgSourceEntity>): Collection<List<EpgSourceEntity>> =
    sources.groupBy { s -> s.url.toHttpUrlOrNull()?.let { "${it.host}:${it.port}" } ?: s.url }.values
