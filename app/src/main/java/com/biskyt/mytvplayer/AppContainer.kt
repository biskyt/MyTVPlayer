package com.biskyt.mytvplayer

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.LocaleList
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.request.crossfade
import com.biskyt.mytvplayer.core.net.ImageAddress
import com.biskyt.mytvplayer.core.net.IpLookup
import com.biskyt.mytvplayer.core.net.ProxyClients
import com.biskyt.mytvplayer.core.sync.DriveStore
import com.biskyt.mytvplayer.core.sync.GoogleAuth
import com.biskyt.mytvplayer.core.sync.SyncException
import com.biskyt.mytvplayer.core.vod.DownloadNames
import com.biskyt.mytvplayer.core.xtream.CatchupProgramme
import com.biskyt.mytvplayer.data.BackupFile
import com.biskyt.mytvplayer.data.BackupRepository
import com.biskyt.mytvplayer.data.CatchupRepository
import com.biskyt.mytvplayer.data.CategoryStore
import com.biskyt.mytvplayer.data.ChannelRepository
import com.biskyt.mytvplayer.data.ChoiceLog
import com.biskyt.mytvplayer.data.CrashLog
import com.biskyt.mytvplayer.data.Downloads
import com.biskyt.mytvplayer.data.DriveBackup
import com.biskyt.mytvplayer.data.EpgRepository
import com.biskyt.mytvplayer.data.ExternalIp
import com.biskyt.mytvplayer.data.Favourites
import com.biskyt.mytvplayer.data.HomeRowsReceiver
import com.biskyt.mytvplayer.data.ImageCalls
import com.biskyt.mytvplayer.data.LauncherSync
import com.biskyt.mytvplayer.data.LauncherTarget
import com.biskyt.mytvplayer.data.ParentalRepository
import com.biskyt.mytvplayer.data.PersonRepository
import com.biskyt.mytvplayer.data.PlaylistRepository
import com.biskyt.mytvplayer.data.ProgrammeBatch
import com.biskyt.mytvplayer.data.ProgressSync
import com.biskyt.mytvplayer.data.ProxyMonitor
import com.biskyt.mytvplayer.data.SearchRepository
import com.biskyt.mytvplayer.data.ServerSlots
import com.biskyt.mytvplayer.data.SettingsRepository
import com.biskyt.mytvplayer.data.SimilarRepository
import com.biskyt.mytvplayer.data.SyncAccount
import com.biskyt.mytvplayer.data.SyncManager
import com.biskyt.mytvplayer.data.SyncedChoices
import com.biskyt.mytvplayer.data.TmdbRepository
import com.biskyt.mytvplayer.data.UpdateStatsStore
import com.biskyt.mytvplayer.data.UpdatesTogether
import com.biskyt.mytvplayer.data.VodRepository
import com.biskyt.mytvplayer.data.VpnMonitor
import com.biskyt.mytvplayer.data.dataStore
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.proxy
import com.biskyt.mytvplayer.launcher.LauncherHost
import com.biskyt.mytvplayer.launcher.LauncherImages
import com.biskyt.mytvplayer.launcher.LauncherWriter
import com.biskyt.mytvplayer.launcher.TvLauncher
import com.biskyt.mytvplayer.player.Ac3Encoder
import com.biskyt.mytvplayer.player.PlaybackEngine
import com.biskyt.mytvplayer.ui.common.UpdateStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * How the app names itself to servers. Some hosts (Wikimedia, archive.org) refuse or throttle clients that don't say
 * who they are and how to reach their maker. Sent with downloads, pictures and streams, except a stream whose M3U entry
 * gives its own (`http-user-agent`).
 */
val USER_AGENT = "MyTVPlayer/${BuildConfig.VERSION_NAME} (+https://github.com/biskyt/MyTVPlayer)"

/** The longest wait for the external IP lookup, from the request to the last byte. */
private const val IP_TIMEOUT_S = 10L

/**
 * The player's streams' client: a shorter wait to connect. A read waits as long as the player's own stall check does
 * at most (PlaybackEngine.ON_DEMAND_REBUFFER_MS), which finds a stall where it should: a shorter read time-out would
 * end a film on a slow server first (MyPlexPlayer's review, 2026-11-23).
 */
internal fun playerClient(http: OkHttpClient): OkHttpClient = http.newBuilder()
    .connectTimeout(PLAYER_CONNECT_S, TimeUnit.SECONDS)
    .readTimeout(PlaybackEngine.ON_DEMAND_REBUFFER_MS, TimeUnit.MILLISECONDS)
    .build()

private const val PLAYER_CONNECT_S = 10L

/** Background work that needs the network waits until the TV is online. */
private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Hand-wired dependencies: small enough that a DI framework would only add start-up time. */
/** [launcherWriter]: what writes the cards to the TV's home screen (see LauncherSync); none in the JVM tests. */
class AppContainer(context: Context, launcherWriter: LauncherWriter = TvLauncher(context)) {
    /** For work that outlives a screen (downloads). */
    val appContext: Context = context.applicationContext

    /** Starts a download (see Downloads); tests note it instead, as they have no background scheduler. */
    var startDownload: (url: String, place: DownloadNames.Place) -> Unit = { url, place -> Downloads.start(appContext, url, place) }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDatabase = AppDatabase.create(context)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // Downloads and pictures (logos, posters) say who's asking, unless a request already does.
        .addInterceptor { chain ->
            val r = chain.request()
            chain.proceed(if (r.header("User-Agent") == null) r.newBuilder().header("User-Agent", USER_AGENT).build() else r)
        }
        .build()
    val settings = SettingsRepository(context)
    val tmdb = TmdbRepository(context.cacheDir, http, settings)
    private val syncAccount = SyncAccount(context.dataStore)
    val progressSync: ProgressSync = ProgressSync(
        db,
        syncAccount,
        BuildConfig.GOOGLE_CLIENT_ID.takeIf { it.isNotBlank() }?.let { GoogleAuth(http, it, BuildConfig.GOOGLE_CLIENT_SECRET) },
        appScope,
        { token -> DriveStore(http, token) },
        choices = { syncedChoices },
        onChoices = { pid, reload -> sync.refreshFor(pid, reload.types, reload.guides, reload.rematch) }
    )

    /** Keeps the user's changes for the sync between TVs. */
    private val choiceLog = ChoiceLog(db, progressSync)
    val parental = ParentalRepository(db, settings, appScope, choiceLog)

    /** One client for each playlist proxy: the playlists, their guides and the player share them. */
    val proxies = ProxyClients(http)

    /** The same for the player's streams (see [playerClient]). */
    val playerProxies = ProxyClients(playerClient(http))

    /**
     * What an update's download waits for first: the first seconds of playback (see PlaybackEngine.updatesWait). Tests
     * do not wait: their clock is not the one that a wait uses.
     */
    var updatesWait: suspend () -> Unit = { PlaybackEngine.updatesWait() }

    /** The downloads from each server, shared by the channels, movies and series, and the guides. */
    private val serverSlots = ServerSlots(beforeEach = { updatesWait() })

    /** What the background updates show, kept while the app runs: a failure seen does not show again (see UpdateStatus). */
    val updateStatus = UpdateStatus()
    val epg = EpgRepository(
        db,
        http,
        context.filesDir,
        appScope,
        proxies = proxies,
        serverSlots = serverSlots,
        log = choiceLog,
        // Not together while a player is open: the reads would take cores from it.
        programmeReads = { together -> ProgrammeBatch.reads(context, together && PlaybackEngine.openCount == 0) }
    )
    val categoryStore = CategoryStore(db, choiceLog)
    val playlists = PlaylistRepository(db, http, settings, epg, context.cacheDir.resolve("playlists"), categoryStore, proxies, serverSlots)
    val channels = ChannelRepository(db, choiceLog)

    /**
     * The active playlist's proxy (null: none), read once for the images and the proxy warning. Nothing until the
     * playlists are read (the images wait for it).
     */
    private val activeProxy =
        playlists.observeActive().map { it?.proxy }.distinctUntilChanged().shareIn(appScope, SharingStarted.WhileSubscribed(), replay = 1)

    /** For images: through the active playlist's proxy. Made at the first image, not for a process that loads none. */
    val imageCalls by lazy { ImageCalls(appScope, activeProxy, proxies) }

    // When playback stops (or the user forgets something), Continue watching goes to the TV's home screen at once (the
    // owner, 2026-11-15), not once changes settle. While that is off, only the setting is read.
    val vod = VodRepository(db, playlists, categoryStore, progressSync, choiceLog, { launcherSync.playbackStopped() }, serverSlots)
    private val syncedChoices by lazy { SyncedChoices(db, channels, vod, categoryStore, parental, epg) }
    val favourites = Favourites(appScope, settings, channels, vod)
    val search = SearchRepository(db)
    val people = PersonRepository(vod, tmdb)
    val similar = SimilarRepository(vod, tmdb)
    val catchup = CatchupRepository(playlists, guide = { p, ch, from, to ->
        epg.programmes(p.id, listOf(ch.streamId), from, to, details = false)[ch.streamId].orEmpty()
            .map { CatchupProgramme(it.startMs, it.stopMs, it.title, it.description, hasArchive = true) }
    })

    /** How the last run of each part of the updates went (Misc settings › Last update). */
    val updateStats = UpdateStatsStore(context.filesDir)

    val sync: SyncManager = SyncManager(
        appScope,
        playlists,
        vod,
        epg,
        settings,
        // Not together while a player is open: one task at a time leaves more of the processor to it.
        together = { UpdatesTogether.allowed(appContext) && PlaybackEngine.openCount == 0 },
        otherTvChoices = { progressSync.awaitRunning() },
        stats = updateStats
    )
    val vpn = VpnMonitor(context, appScope)

    /** Whether the active playlist's proxy works: checked only while it shows (setting "Warn if the proxy is not working"). */
    val proxyMonitor by lazy { ProxyMonitor(vpn.network, activeProxy, playlists::checkProxy, appScope) }

    // No pooled connection: one opened before a VPN started would still show the address without it.
    // A limit for the whole call: a server that answers very slowly fails after 10 s, and the lookup is tried again.
    val externalIp =
        ExternalIp(
            vpn.network,
            IpLookup(
                http.newBuilder()
                    .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                    .callTimeout(IP_TIMEOUT_S, TimeUnit.SECONDS)
                    .build()
            )::lookup,
            appScope
        )
    val backup = BackupRepository(db, settings, epg, sync)
    val backupFile = BackupFile(context)
    val driveBackup = DriveBackup(progressSync::drive)
    val crashLog = CrashLog(context.filesDir, BuildConfig.VERSION_NAME)

    /** A backup file another app (e.g. a file manager's "Open with") handed to MyTVPlayer, until it's offered to restore. */
    val openedFile = MutableStateFlow<Uri?>(null)

    /** Continue watching and the favourite channels on the TV's home screen: nothing runs while the setting is off. */
    val launcherSync = LauncherSync(context, appScope, settings, db, launcherWriter)

    init {
        // A launcher's request starts the app only while there is something to refresh: the sync or the home rows.
        val needed = combine(settings.settings.map { it.launcherRows }, syncAccount.state.map { it.on }) { rows, sync -> rows || sync }
        HomeRowsReceiver.follow(context, appScope, needed)
    }

    /** A card on the TV's home screen opened the app, until it's shown (see AppRoot). */
    val launcherTarget = MutableStateFlow<LauncherTarget?>(null)

    /** The TV guide, asked for by another app (see MainActivity): AppRoot opens it, then sets this back. */
    val openGuide = MutableStateFlow(false)
}

open class MyTvApp : Application(), SingletonImageLoader.Factory, LauncherHost {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // First, so a crash while setting up the rest is recorded too.
        installCrashLog()
        AppText.init(this)
        deviceLocales = resources.configuration.locales
        container = AppContainer(this, launcherWriter())
        scheduleDailyRefresh()
        loadDolbyEncoder()
    }

    /**
     * With Send surround sound as Dolby Digital on, its library loads now, off the main thread, so the first player
     * does not wait for it. With the setting off, nothing is loaded.
     */
    protected open fun loadDolbyEncoder() {
        container.appScope.launch(Dispatchers.IO) { if (container.settings.current().surroundAsDolby) Ac3Encoder.available }
    }

    // The device's language changed: words from AppText follow it (unless a language is chosen in Settings).
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.locales != deviceLocales) AppText.init(this)
        deviceLocales = newConfig.locales
    }

    private var deviceLocales: LocaleList? = null

    protected open fun installCrashLog() = CrashLog(filesDir, BuildConfig.VERSION_NAME).install()

    protected open fun scheduleDailyRefresh() {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.DAYS).setConstraints(online).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily-refresh", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** A poster or logo for the TV's home screen, fetched as the app fetches its pictures (the playlist's proxy). */
    override fun launcherImage(url: String): ByteArray? = runCatching {
        container.imageCalls.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val source = r.body?.source()?.takeIf { r.isSuccessful } ?: return@use null
            // Not more than a picture can be: a server that sends something else is not read to the end.
            source.request(LauncherImages.MAX_BYTES + 1L)
            if (source.buffer.size > LauncherImages.MAX_BYTES) null else source.readByteArray()
        }
    }.getOrNull()

    override fun republishLauncher() = container.launcherSync.republish()

    /** What writes the cards to the TV's home screen: the TV provider (the JVM tests have none). */
    protected open fun launcherWriter(): LauncherWriter = TvLauncher(this)

    /** Channel logos: decoded at row size, small memory cache, disk cache capped so storage stays low. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { container.imageCalls }))
            add(KeylessDiskCache)
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.12).build() }
        .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("logos")).maxSizeBytes(LOGO_CACHE_BYTES).build() }
        .crossfade(false)
        .build()

    companion object {
        const val LOGO_CACHE_BYTES = 30L * 1024 * 1024
    }
}

val Context.container: AppContainer get() = (applicationContext as MyTvApp).container

/**
 * Saves each picture on disk under its address without its key (see ImageAddress), so that a new key for the same
 * picture finds the saved copy and does not download it again.
 */
internal object KeylessDiskCache : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val key = ImageAddress.withoutKey(url)
        if (key == url || chain.request.diskCacheKey != null) return chain.proceed()
        return chain.withRequest(chain.request.newBuilder().diskCacheKey(key).build()).proceed()
    }
}

/**
 * Finishes the sync between TVs after the user leaves the app with changes not sent yet (see ProgressSync), so they do
 * not wait for the next time the app opens. It waits until the TV is online.
 */
class ProgressSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        applicationContext.container.progressSync.finish()
        Result.success()
    } catch (e: SyncException) {
        // A few tries, for a connection that comes and goes; the next time the app opens syncs anyway.
        if (e.reason == SyncException.Reason.SIGNED_OUT || runAttemptCount >= TRIES) Result.success() else Result.retry()
    }

    companion object {
        private const val TRIES = 4

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<ProgressSyncWorker>().setConstraints(online).build()
            // One at a time: if one waits already, it sends these changes too.
            WorkManager.getInstance(context).enqueueUniqueWork("progress-sync", ExistingWorkPolicy.KEEP, request)
        }
    }
}

/**
 * A launcher's request to refresh the app's rows on the TV's home screen (see HomeRowsReceiver; MyTVLauncher sends it as
 * the TV wakes and as its Home shows, the owner 2026-11-15): what was watched on the other TVs comes in (when the sync
 * between TVs is on), then Continue watching and the app's rows are written again (when that setting is on). With both
 * off, nothing is done. At most once in [MIN_GAP_MS], as any app can ask.
 */
class HomeRowsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong(LAST, 0) in 0 until MIN_GAP_MS) return Result.success()
        val c = applicationContext.container
        try {
            c.progressSync.finish(always = true)
        } catch (e: SyncException) {
            // (Written from what this TV has: the next request, or opening the app, syncs again.)
            Log.w(TAG, "Could not sync for the home rows", e)
        }
        // Not written again if nothing changed since this process last wrote them.
        c.launcherSync.refresh(again = false)
        // Only once done: a run that WorkManager stopped (the TV went offline) is done in full when it runs again.
        prefs.edit().putLong(LAST, System.currentTimeMillis()).apply()
        return Result.success()
    }

    companion object {
        private const val TAG = "HomeRowsWorker"
        internal const val PREFS = "home-rows"
        private const val LAST = "last-refresh"

        /** MyTVLauncher asks at most once in 5 minutes: a little less, so that its requests are not skipped. */
        const val MIN_GAP_MS = 3 * 60_000L

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<HomeRowsWorker>().setConstraints(online).build()
            // One at a time: a request while one waits or runs is that one.
            WorkManager.getInstance(context).enqueueUniqueWork("home-rows", ExistingWorkPolicy.KEEP, request)
        }
    }
}

/** Daily refresh of the playlist in use: its channels, films and series, and its TV guide. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        c.sync.refreshAllNow()
        // Storage housekeeping: everything else (logos, programmes, recents) is size- or age-limited as it is written.
        c.epg.deleteOrphanFiles()
        c.db.compactIfWorthwhile()
        return Result.success()
    }
}
