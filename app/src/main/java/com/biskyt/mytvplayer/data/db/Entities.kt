package com.biskyt.mytvplayer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

const val KIND_XTREAM = "xtream"
const val KIND_M3U = "m3u"

/**
 * An IPTV source. [kind] is [KIND_XTREAM] (server + login) or [KIND_M3U] ([server] holds the playlist URL and the
 * login fields are empty).
 */
@Entity(tableName = "playlist")
@Serializable
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(defaultValue = KIND_XTREAM) val kind: String = KIND_XTREAM,
    val server: String,
    val username: String,
    val password: String,
    val lastSyncAt: Long = 0,
    val expiresAt: Long? = null,
    val maxConnections: Int? = null,
    /** M3U: optional playlists of movies and of series (either may hold both: episodes are told apart by name). */
    val moviesUrl: String? = null,
    val seriesUrl: String? = null,
    /** A fingerprint of the movie and series playlists last loaded, so unchanged ones aren't loaded again. */
    val vodFeedHash: Long? = null,
    /**
     * The proxy that all of this playlist's traffic goes through (its login, lists, guide and streams): [ProxyType]'s
     * name, or null for none. The user name and password are optional.
     */
    val proxyType: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
) {
    val isM3u: Boolean get() = kind == KIND_M3U

    /** Whether it has movies and series: Xtream accounts, and M3U playlists with a movie or series playlist. */
    val hasVod: Boolean get() = !isM3u || !moviesUrl.isNullOrBlank() || !seriesUrl.isNullOrBlank()

    /** Channels are refreshed in the background when the last download is older than this. */
    fun isStale(now: Long = System.currentTimeMillis()) = now - lastSyncAt > 12 * 3_600_000L
}

/**
 * The key of an Xtream list (live channels, films or series) that the last refresh of a playlist wrote (see
 * XtreamLists). [type] is a category type ([CAT_LIVE], [CAT_MOVIE] or [CAT_SERIES]). A refresh that finds the same key
 * does not read the list. The key is deleted with its playlist, and when the playlist's address, login or proxy
 * changes, so that the next refresh reads every list.
 *
 * This is the first table with a foreign key. Because of it, Room turns on `PRAGMA foreign_keys` for every connection.
 * So the database enforces each foreign key added later. Also, a REPLACE of a parent row deletes that row first, and its
 * ON DELETE CASCADE then deletes the child rows.
 */
@Entity(
    tableName = "list_sum",
    primaryKeys = ["playlistId", "type"],
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)]
)
data class ListSumEntity(
    val playlistId: Long,
    val type: String,
    val listKey: Long,
    /** When a refresh of the list last wrote the image addresses with their new keys (see XtreamLists.images). */
    @ColumnInfo(defaultValue = "0") val imagesAt: Long = 0,
)

/** What a category holds. */
const val CAT_LIVE = "live"
const val CAT_MOVIE = "movie"
const val CAT_SERIES = "series"

/** Movies and series where they're shown side by side: series first. */
val VOD_TYPES = listOf(CAT_SERIES, CAT_MOVIE)

/**
 * A provider category of one [type] (providers number live, movie and series categories separately). Only items from
 * [included] categories are downloaded.
 */
@Entity(tableName = "category", primaryKeys = ["playlistId", "type", "categoryId"])
@Serializable
data class CategoryEntity(
    val playlistId: Long,
    val categoryId: String,
    val name: String,
    /** Language/country group detected from the name (see CategoryLanguageDetector), null if unknown. */
    val lang: String?,
    val included: Boolean,
    val sortOrder: Int,
    /** Channels, movies or series in it. */
    val channelCount: Int = 0,
    @ColumnInfo(defaultValue = CAT_LIVE) val type: String = CAT_LIVE,
    /** Restricted (parental controls): adult categories by default. See [ParentalEntity]. */
    @ColumnInfo(defaultValue = "0") val restricted: Boolean = false
)

/**
 * Parental controls, one row kept from the settings and the PIN lock (see ParentalRepository), which list queries read:
 * items of restricted categories are left out while [locked], and from recently watched, "Continue watching" and search
 * when [hideRecent], [hideCarryOn] or [hideSearch] is on. With no row, they are left out everywhere.
 */
@Entity(tableName = "parental")
data class ParentalEntity(
    @PrimaryKey val id: Int = 0,
    val locked: Boolean,
    val hideRecent: Boolean,
    val hideCarryOn: Boolean,
    val hideSearch: Boolean
)

/** A movie from the provider's list. [title] and [year] are cleaned from the provider's name (see VodTitles). */
@Entity(
    tableName = "movie",
    primaryKeys = ["playlistId", "streamId"],
    // Title is in the order indexes so paged lists never sort (many providers number every title the same).
    indices = [
        Index(
            "playlistId",
            "categoryId",
            "position",
            "title"
        ), Index("playlistId", "position", "title"), Index("playlistId", "added")
    ]
)
data class MovieEntity(
    val playlistId: Long,
    val streamId: Long,
    val title: String,
    val year: Int?,
    val categoryId: String,
    val posterUrl: String?,
    val rating: Double?,
    val added: Long,
    val extension: String,
    /** Provider order. */
    val position: Int,
    /** M3U: where it plays from (Xtream movies are played by [streamId] and [extension]). */
    val streamUrl: String? = null
)

@Entity(
    tableName = "series",
    primaryKeys = ["playlistId", "seriesId"],
    indices = [
        Index("playlistId", "categoryId", "position", "title"),
        Index("playlistId", "position", "title"),
        Index("playlistId", "lastModified")
    ]
)
data class SeriesEntity(
    val playlistId: Long,
    val seriesId: Long,
    val title: String,
    val year: Int?,
    val categoryId: String,
    val coverUrl: String?,
    val rating: Double?,
    val lastModified: Long,
    val position: Int
)

/** An episode from an M3U series playlist (Xtream episodes are fetched from the provider when a series is opened). */
@Entity(tableName = "episode", primaryKeys = ["playlistId", "episodeId"], indices = [Index("playlistId", "seriesId", "season", "number")])
data class EpisodeEntity(
    val playlistId: Long,
    val episodeId: Long,
    val seriesId: Long,
    val season: Int,
    val number: Int,
    /** The playlist's title; blank when it gave none (the app names it when shown, see episodeTitle). */
    val title: String,
    val streamUrl: String
)

const val VOD_MOVIE = "movie"
const val VOD_EPISODE = "episode"

/**
 * How far into a movie or episode the user got, for resuming and "Continue watching" (which shows [title] and
 * [imageUrl] without another lookup). [kind] is [VOD_MOVIE] or [VOD_EPISODE].
 */
@Entity(
    tableName = "watch_progress",
    primaryKeys = ["playlistId", "kind", "itemId"],
    indices = [Index("playlistId", "updatedAt"), Index("playlistId", "seriesId", "updatedAt")]
)
@Serializable
data class WatchProgressEntity(
    val playlistId: Long,
    val kind: String,
    val itemId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val title: String,
    val imageUrl: String?,
    /** Episodes: the series they belong to, and where in it. */
    val seriesId: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    /** Episodes: whether another follows, so a finished one still leads "Continue watching" to the next. */
    val hasNext: Boolean = false
) {
    val finished: Boolean get() = durationMs > 0 && positionMs >= durationMs * FINISHED_FRACTION

    /** Not yet, for the episode up next after one watched: its row is there for "Continue watching". */
    val started: Boolean get() = positionMs > 0
    val fraction: Float get() = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    val remainingMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)

    companion object {
        /** Past this share of the running time (the credits), something counts as watched. */
        const val FINISHED_FRACTION = 0.92
    }
}

/**
 * This TV forgot how far a film or an episode got, at [deletedAt]. [kind] is [VOD_MOVIE], [VOD_EPISODE], or
 * [CAT_SERIES] for a whole series ([itemId] is then the series): the other TVs forget all its episodes, those this TV
 * never had too. Kept for [KEEP_DAYS] days, so that the other TVs forget it too (see ProgressSync), and not a row
 * from an older copy takes its place.
 */
@Entity(tableName = "sync_tombstone", primaryKeys = ["playlistId", "kind", "itemId"])
data class SyncTombstoneEntity(val playlistId: Long, val kind: String, val itemId: Long, val deletedAt: Long) {
    companion object {
        const val KEEP_DAYS = 60L
    }
}

/**
 * The last change to one of the user's choices that the sync between TVs keeps the same (see ChoiceKinds): made on
 * this TV, or taken from another TV. [itemId] is the provider's id of the item; [value] is null for "none" (a
 * favourite removed, for example). A change made while the sync is off is kept too, so it is sent when it is on.
 */
@Entity(tableName = "sync_choice", primaryKeys = ["playlistId", "kind", "itemId"])
data class SyncChoiceEntity(val playlistId: Long, val kind: String, val itemId: String, val value: String?, val at: Long)

/**
 * A favourite movie or series. [kind] is [CAT_MOVIE] or [CAT_SERIES]. [position]: where the user put it (0, as for
 * favourites from before 1.2.0, keeps the original order: newest first).
 */
@Entity(tableName = "vod_favourite", primaryKeys = ["playlistId", "kind", "itemId"])
@Serializable
data class VodFavouriteEntity(
    val playlistId: Long,
    val kind: String,
    val itemId: Long,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "0") val position: Long = 0
)

/**
 * Provider fields are refreshed on every sync; [hidden] and [sortOrder] are the user's and survive syncs.
 * [position] is the effective list order (the user's [sortOrder], else the provider number), stored so lists of
 * thousands of channels page straight from an index instead of sorting every row.
 */
@Entity(
    tableName = "channel",
    primaryKeys = ["playlistId", "streamId"],
    indices = [
        Index("playlistId", "hidden", "position", "name"),
        Index("playlistId", "categoryId", "hidden", "position", "name"),
        Index("playlistId", "number"),
        // The Catch-up list, and whether a playlist has one (asked on every screen).
        Index("playlistId", "hidden", "archiveDays")
    ]
)
@Serializable
data class ChannelEntity(
    val playlistId: Long,
    val streamId: Long,
    val number: Int,
    val name: String,
    val categoryId: String,
    val logoUrl: String?,
    val providerEpgId: String?,
    /** Catch-up days offered by the provider (0: no catch-up). */
    val archiveDays: Int,
    val hidden: Boolean = false,
    val sortOrder: Int? = null,
    val position: Int = sortOrder ?: number,
    /** M3U channels carry their own URL (and sometimes required HTTP headers); Xtream URLs are built from the login. */
    val streamUrl: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    /** M3U catch-up: how the archive's address is made (see M3uCatchup), and the playlist's address template. */
    val catchupType: String? = null,
    val catchupSource: String? = null,
    /** A radio station, as the provider marks it (see ChannelKinds): read with the channel, at no extra cost. */
    @ColumnInfo(defaultValue = "0") val radio: Boolean = false,
    /**
     * The name shown, without what its category says already (ShortChannelNames), or null to show [name]. [name] stays
     * the provider's, for the guide matching.
     */
    val shortName: String? = null
) {
    /** The name to show. */
    val shownName: String get() = shortName ?: name
}

/** [position]: where the user put it (0, as for favourites from before 1.2.0, keeps channel-number order). */
@Entity(tableName = "favourite", primaryKeys = ["playlistId", "streamId"])
@Serializable
data class FavouriteEntity(
    val playlistId: Long,
    val streamId: Long,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "0") val position: Long = 0
)

@Entity(tableName = "recent", primaryKeys = ["playlistId", "streamId"], indices = [Index("playlistId", "watchedAt")])
data class RecentEntity(val playlistId: Long, val streamId: Long, val watchedAt: Long)

/**
 * An XMLTV guide source, stored once however many playlists use it ([PlaylistEpgSourceEntity]). Provider guides are
 * added automatically with [playlistId] set.
 */
@Entity(tableName = "epg_source")
@Serializable
data class EpgSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val playlistId: Long? = null,
    /** Before database version 8: whether it was on (for every playlist). Since, only written to backups, for older versions. */
    val enabled: Boolean = true,
    val lastImportAt: Long = 0,
    val channelCount: Int = 0,
    val lastError: String? = null,
    /** When the last programme of the channels matched to it ends, as of its last full import (0: not known). */
    @ColumnInfo(defaultValue = "0") val programmesUntil: Long = 0
)

/**
 * A guide switched on for a playlist: only its playlists' channels are matched to it, and it's updated only for them.
 * [position] is its place in the playlist's order of guides (see EpgDao.guideOrder): 0 for all before database 14.
 */
@Entity(tableName = "playlist_epg_source", primaryKeys = ["playlistId", "sourceId"], indices = [Index("sourceId")])
@Serializable
data class PlaylistEpgSourceEntity(val playlistId: Long, val sourceId: Long, @ColumnInfo(defaultValue = "0") val position: Int = 0)

@Entity(tableName = "epg_channel", primaryKeys = ["sourceId", "xmlId"])
data class EpgChannelEntity(
    val sourceId: Long,
    val xmlId: String,
    val displayName: String,
    val nameNorm: String
)

@Entity(tableName = "programme", primaryKeys = ["sourceId", "xmlId", "startMs"], indices = [Index("stopMs")])
data class ProgrammeEntity(
    val sourceId: Long,
    val xmlId: String,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subtitle: String?,
    val description: String?,
    /** Import run that last wrote this row; rows from older runs are deleted once an import finishes. */
    @ColumnInfo(defaultValue = "0") val stamp: Long = 0,
    /** Series, film or neither (a ProgrammeKind constant), for "Find series" / "Find in Movies". */
    @ColumnInfo(defaultValue = "0") val kind: Int = 0,
    val season: Int? = null,
    val episode: Int? = null
)

/**
 * Which guide channel a playlist channel uses. [manual] mappings are the user's choice and are never overwritten
 * by automatic matching. A manual mapping with null [sourceId] means "no guide". [offsetMinutes] shifts programme times.
 */
@Entity(tableName = "channel_epg_mapping", primaryKeys = ["playlistId", "streamId"], indices = [Index("sourceId", "xmlId")])
@Serializable
data class ChannelEpgMappingEntity(
    val playlistId: Long,
    val streamId: Long,
    val sourceId: Long?,
    val xmlId: String?,
    val manual: Boolean,
    val score: Double,
    val offsetMinutes: Int = 0
)
