package com.biskyt.mytvplayer.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The most `IN (…)` arguments passed in one query (Android before 12 allows 999): longer lists go in chunks. */
const val MAX_SQL_ARGS = 900

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlist ORDER BY id")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist WHERE id = :id")
    suspend fun get(id: Long): PlaylistEntity?

    @Query("UPDATE playlist SET expiresAt = :expiresAt, maxConnections = :maxConnections WHERE id = :id")
    suspend fun setAccount(id: Long, expiresAt: Long?, maxConnections: Int?)

    @Query("UPDATE playlist SET lastSyncAt = :at WHERE id = :id")
    suspend fun setLastSync(id: Long, at: Long)

    @Query("SELECT * FROM playlist ORDER BY id")
    suspend fun all(): List<PlaylistEntity>

    @Insert
    suspend fun insert(p: PlaylistEntity): Long

    @Upsert
    suspend fun upsert(p: PlaylistEntity)

    @Query("DELETE FROM playlist WHERE id = :id")
    suspend fun delete(id: Long)

    // Rows belonging to a playlist, removed together when it is deleted.
    @Query("DELETE FROM category WHERE playlistId = :pid")
    suspend fun deleteCategories(pid: Long)

    @Query("DELETE FROM channel WHERE playlistId = :pid")
    suspend fun deleteChannels(pid: Long)

    @Query("DELETE FROM favourite WHERE playlistId = :pid")
    suspend fun deleteFavourites(pid: Long)

    @Query("DELETE FROM recent WHERE playlistId = :pid")
    suspend fun deleteRecents(pid: Long)

    @Query("DELETE FROM channel_epg_mapping WHERE playlistId = :pid")
    suspend fun deleteMappings(pid: Long)

    @Query("DELETE FROM playlist_epg_source WHERE playlistId = :pid")
    suspend fun deleteGuideLinks(pid: Long)

    @Query("DELETE FROM movie WHERE playlistId = :pid")
    suspend fun deleteMovies(pid: Long)

    @Query("DELETE FROM series WHERE playlistId = :pid")
    suspend fun deleteSeries(pid: Long)

    @Query("DELETE FROM episode WHERE playlistId = :pid")
    suspend fun deleteEpisodes(pid: Long)

    @Query("UPDATE playlist SET vodFeedHash = :hash WHERE id = :id")
    suspend fun setVodFeedHash(id: Long, hash: Long?)

    @Query("DELETE FROM watch_progress WHERE playlistId = :pid")
    suspend fun deleteProgress(pid: Long)

    @Query("DELETE FROM sync_tombstone WHERE playlistId = :pid")
    suspend fun deleteTombstones(pid: Long)

    @Query("DELETE FROM vod_favourite WHERE playlistId = :pid")
    suspend fun deleteVodFavourites(pid: Long)
}

/** A category's number of channels (not hidden), movies or series now, by its type. */
private const val COUNT_NOW = """CASE type
             WHEN 'live' THEN (SELECT COUNT(*) FROM channel c WHERE c.playlistId = :pid AND c.categoryId = category.categoryId AND c.hidden = 0)
             WHEN 'movie' THEN (SELECT COUNT(*) FROM movie m WHERE m.playlistId = :pid AND m.categoryId = category.categoryId)
             ELSE (SELECT COUNT(*) FROM series s WHERE s.playlistId = :pid AND s.categoryId = category.categoryId) END"""

@Dao
interface CategoryDao {
    // Every query is for one [CategoryEntity.type]: live, movie or series.

    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type ORDER BY sortOrder")
    fun observe(pid: Long, type: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type ORDER BY sortOrder")
    suspend fun all(pid: Long, type: String): List<CategoryEntity>

    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type AND categoryId = :id")
    suspend fun get(pid: Long, type: String, id: String): CategoryEntity?

    /** The categories [ids] (a search's few, far below SQLite's limit on arguments). */
    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type AND categoryId IN (:ids)")
    suspend fun byIds(pid: Long, type: String, ids: Collection<String>): List<CategoryEntity>

    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type AND included = 1 ORDER BY sortOrder")
    fun observeIncluded(pid: Long, type: String): Flow<List<CategoryEntity>>

    /**
     * Live TV's (or the Radio section's) included categories: with [all] (both kinds shown) every one, as before; else
     * those that have a channel of [kinds] (see ChannelKinds).
     */
    @Query(
        """SELECT * FROM category k WHERE k.playlistId = :pid AND k.type = 'live' AND k.included = 1
           AND (:all OR EXISTS (SELECT 1 FROM channel c WHERE c.playlistId = k.playlistId AND c.categoryId = k.categoryId
               AND c.hidden = 0 AND c.radio IN (:kinds)))
           ORDER BY k.sortOrder"""
    )
    fun observeLiveIncluded(pid: Long, kinds: List<Boolean>, all: Boolean): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category WHERE playlistId = :pid AND type = :type AND included = 1")
    suspend fun included(pid: Long, type: String): List<CategoryEntity>

    @Upsert
    suspend fun upsert(items: List<CategoryEntity>)

    @Query("UPDATE category SET included = :included WHERE playlistId = :pid AND type = :type AND categoryId IN (:ids)")
    suspend fun setIncluded(pid: Long, type: String, ids: List<String>, included: Boolean)

    @Query("UPDATE category SET restricted = :restricted WHERE playlistId = :pid AND type = :type AND categoryId = :id")
    suspend fun setRestricted(pid: Long, type: String, id: String, restricted: Boolean)

    /** Only the counts that changed are written: a refresh that changes nothing writes nothing. */
    @Query(
        """UPDATE category SET channelCount = $COUNT_NOW
           WHERE playlistId = :pid AND type = :type AND channelCount != $COUNT_NOW"""
    )
    suspend fun refreshCounts(pid: Long, type: String)

    @Query("DELETE FROM category WHERE playlistId = :pid AND type = :type")
    suspend fun deleteAll(pid: Long, type: String)

    /** At most [MAX_SQL_ARGS] [ids] at a time. */
    @Query("DELETE FROM category WHERE playlistId = :pid AND type = :type AND categoryId IN (:ids)")
    suspend fun delete(pid: Long, type: String, ids: List<String>)
}

// Parental controls (see ParentalEntity). An item of a restricted category is left out while locked, and also from
// recently watched, "Continue watching" or search when that option is on. With no parental row (NULL), it's left out.
// The parental row is read once per query, and the restricted categories only while they are needed.
private const val P_LOCKED = "(SELECT locked FROM parental)"
private const val P_RECENT = "(SELECT locked OR hideRecent FROM parental)"
private const val P_CARRY_ON = "(SELECT locked OR hideCarryOn FROM parental)"
private const val P_SEARCH = "(SELECT locked OR hideSearch FROM parental)"
private const val P_HIDE_RECENT = "(SELECT hideRecent FROM parental)"
private const val P_HIDE_CARRY_ON = "(SELECT hideCarryOn FROM parental)"

// Restricted categories of :pid, as a list SQLite builds once per query (not a lookup for each item).
private const val RESTRICTED_OF = "SELECT categoryId FROM category WHERE playlistId = :pid AND restricted = 1 AND type ="
private const val RESTRICTED_LIVE = "($RESTRICTED_OF '$CAT_LIVE')"
private const val RESTRICTED_MOVIE = "($RESTRICTED_OF '$CAT_MOVIE')"
private const val RESTRICTED_SERIES = "($RESTRICTED_OF '$CAT_SERIES')"
private const val CHANNEL_RESTRICTED = "channel.categoryId IN $RESTRICTED_LIVE"
private const val C_RESTRICTED = "c.categoryId IN $RESTRICTED_LIVE"
private const val MOVIE_RESTRICTED = "movie.categoryId IN $RESTRICTED_MOVIE"
private const val M_RESTRICTED = "m.categoryId IN $RESTRICTED_MOVIE"
private const val SERIES_RESTRICTED = "series.categoryId IN $RESTRICTED_SERIES"
private const val S_RESTRICTED = "s.categoryId IN $RESTRICTED_SERIES"

/** A watch_progress row (unaliased) of a restricted movie, or of an episode of a restricted series, of playlist :pid. */
private const val PROGRESS_RESTRICTED =
    "EXISTS (SELECT 1 FROM movie m WHERE watch_progress.kind = '$VOD_MOVIE' AND m.playlistId = :pid" +
        " AND m.streamId = watch_progress.itemId AND $M_RESTRICTED)" +
        " OR EXISTS (SELECT 1 FROM series s WHERE s.playlistId = :pid AND s.seriesId = watch_progress.seriesId AND $S_RESTRICTED)"

// Continue watching: not finished (or an episode with another after it), and of a series only its latest episode.
private const val CARRY_ON_LEFT = "(NOT (durationMs > 0 AND positionMs >= durationMs * :finished) OR hasNext)"
private const val CARRY_ON_LATEST =
    "(seriesId IS NULL OR updatedAt = (SELECT MAX(x.updatedAt) FROM watch_progress x" +
        " WHERE x.playlistId = watch_progress.playlistId AND x.seriesId = watch_progress.seriesId))"

/** A channel (the table unnamed) that may be shown: not restricted while locked. */
private const val CHANNEL_OPEN = "NOT ($P_LOCKED AND $CHANNEL_RESTRICTED)"

/** A channel of the kinds a list shows, TV or radio (see ChannelKinds); and one named c. */
private const val KIND = "radio IN (:kinds)"
private const val C_KIND = "c.radio IN (:kinds)"

/** A channel named c that may be shown. */
private const val C_OPEN = "NOT ($P_LOCKED AND $C_RESTRICTED)"
private const val MOVIE_OPEN = "NOT ($P_LOCKED AND $MOVIE_RESTRICTED)"
private const val M_OPEN = "NOT ($P_LOCKED AND $M_RESTRICTED)"
private const val SERIES_OPEN = "NOT ($P_LOCKED AND $SERIES_RESTRICTED)"
private const val S_OPEN = "NOT ($P_LOCKED AND $S_RESTRICTED)"

/** A channel (the table unnamed) that may be shown in search. */
private const val CHANNEL_SEARCHABLE = "NOT ($P_SEARCH AND $CHANNEL_RESTRICTED)"

/** A channel named c that may be shown among recently watched channels. */
private const val C_RECENT_OPEN = "NOT ($P_RECENT AND $C_RESTRICTED)"

// The favourite channels of :pid (c the channel, f the favourite), and their order: the user's, else channel numbers.
private const val CHANNEL_FAVOURITE_JOIN =
    "FROM channel c JOIN favourite f ON f.playlistId = c.playlistId AND f.streamId = c.streamId WHERE c.playlistId = :pid"
private const val CHANNEL_FAVOURITES = "$CHANNEL_FAVOURITE_JOIN AND $C_OPEN"
private const val CHANNEL_FAVOURITE_ORDER = "ORDER BY f.position, c.position, c.name"

/** A channel number starting with the typed digits (channels without a number are stored as 0 and never match). */
private const val NUMBER_MATCH = "(number > 0 AND CAST(number AS TEXT) LIKE :q || '%')"

/** Contains the typed text, taken literally: callers escape it with likeArg (so "%" and "_" aren't wildcards). */
private const val LIKE_Q = "LIKE '%' || :q || '%' ESCAPE '\\'"

/** A channel matches a typed filter by name, or by the start of its number. Shared by the lists and search. */
private const val CHANNEL_MATCH = "(name $LIKE_Q OR $NUMBER_MATCH)"

/** Lightweight row used to restore user preferences across syncs. */
data class ChannelPrefs(val streamId: Long, val hidden: Boolean, val sortOrder: Int?)

@Dao
interface ChannelDao {
    // Ordering shared by every list so zapping follows what the user sees.
    // Users can override the provider order with sortOrder.

    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND $KIND
           AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY position, name"""
    )
    fun pageAll(pid: Long, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND categoryId = :cat AND $KIND
           AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY position, name"""
    )
    fun pageCategory(pid: Long, cat: String, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query("SELECT c.* $CHANNEL_FAVOURITES AND $C_KIND AND (:q = '' OR $CHANNEL_MATCH) $CHANNEL_FAVOURITE_ORDER")
    fun pageFavourites(pid: Long, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query(
        """SELECT c.* FROM channel c JOIN recent r ON r.playlistId = c.playlistId AND r.streamId = c.streamId
           WHERE c.playlistId = :pid AND $C_RECENT_OPEN AND $C_KIND AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY r.watchedAt DESC"""
    )
    fun pageRecent(pid: Long, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query("SELECT streamId FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND $KIND ORDER BY position, name")
    suspend fun idsAll(pid: Long, kinds: List<Boolean>): List<Long>

    /** Search: the same match as the list filter (name, or the number's start), first [limit] in list order. */
    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_SEARCHABLE AND $KIND
           AND $CHANNEL_MATCH ORDER BY position, name LIMIT :limit"""
    )
    suspend fun search(pid: Long, q: String, limit: Int, kinds: List<Boolean>): List<ChannelEntity>

    @Query(
        "SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_SEARCHABLE AND $KIND AND $NUMBER_MATCH ORDER BY number LIMIT :limit"
    )
    suspend fun searchNumber(pid: Long, q: String, limit: Int, kinds: List<Boolean>): List<ChannelEntity>

    @Query(
        "SELECT streamId FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND categoryId = :cat AND $KIND ORDER BY position, name"
    )
    suspend fun idsCategory(pid: Long, cat: String, kinds: List<Boolean>): List<Long>

    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND archiveDays > 0 AND $KIND
           AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY position, name"""
    )
    fun pageCatchup(pid: Long, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query(
        "SELECT streamId FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND archiveDays > 0 AND $KIND ORDER BY position, name"
    )
    suspend fun idsCatchup(pid: Long, kinds: List<Boolean>): List<Long>

    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND categoryId = :cat AND hidden = 0 AND $CHANNEL_OPEN AND archiveDays > 0 AND $KIND
           AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY position, name"""
    )
    fun pageCatchupCategory(pid: Long, cat: String, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query(
        """SELECT streamId FROM channel WHERE playlistId = :pid AND categoryId = :cat AND hidden = 0 AND $CHANNEL_OPEN AND archiveDays > 0 AND $KIND
           ORDER BY position, name"""
    )
    suspend fun idsCatchupCategory(pid: Long, cat: String, kinds: List<Boolean>): List<Long>

    @Query(
        """SELECT c.categoryId AS categoryId, k.name AS name, k.lang AS lang, COUNT(*) AS count
           FROM channel c JOIN category k ON k.playlistId = c.playlistId AND k.type = 'live' AND k.categoryId = c.categoryId
           WHERE c.playlistId = :pid AND c.hidden = 0 AND c.archiveDays > 0 AND $C_KIND AND k.included = 1 AND NOT ($P_LOCKED AND k.restricted = 1)
           GROUP BY c.categoryId ORDER BY k.sortOrder"""
    )
    fun observeCatchupCategories(pid: Long, kinds: List<Boolean>): Flow<List<CategoryCount>>

    @Query("SELECT EXISTS(SELECT 1 FROM channel WHERE playlistId = :pid AND hidden = 0 AND archiveDays > 0 AND $KIND)")
    fun observeHasCatchup(pid: Long, kinds: List<Boolean>): Flow<Boolean>

    @Query("DELETE FROM channel WHERE playlistId = :pid AND categoryId = :cat")
    suspend fun deleteCategory(pid: Long, cat: String)

    @Query("SELECT c.streamId $CHANNEL_FAVOURITES AND $C_KIND $CHANNEL_FAVOURITE_ORDER")
    suspend fun idsFavourites(pid: Long, kinds: List<Boolean>): List<Long>

    @Query(
        "SELECT c.streamId FROM channel c JOIN recent r ON r.playlistId = c.playlistId AND r.streamId = c.streamId WHERE c.playlistId = :pid AND $C_RECENT_OPEN AND $C_KIND ORDER BY r.watchedAt DESC"
    )
    suspend fun idsRecent(pid: Long, kinds: List<Boolean>): List<Long>

    @Query("SELECT c.* $CHANNEL_FAVOURITES AND $C_KIND $CHANNEL_FAVOURITE_ORDER LIMIT :limit")
    fun observeFavourites(pid: Long, limit: Int, kinds: List<Boolean>): Flow<List<ChannelEntity>>

    /** The favourite channels for the TV's home screen: never a restricted one, locked or not (see LauncherSync). */
    @Query("SELECT c.* $CHANNEL_FAVOURITE_JOIN AND NOT $C_RESTRICTED $CHANNEL_FAVOURITE_ORDER LIMIT :limit")
    fun observeLauncherFavourites(pid: Long, limit: Int): Flow<List<ChannelEntity>>

    /** Whether channel [id] may open from the TV's home screen: a favourite, and not restricted. */
    @Query("SELECT EXISTS(SELECT 1 $CHANNEL_FAVOURITE_JOIN AND c.streamId = :id AND NOT $C_RESTRICTED)")
    suspend fun launcherMayOpen(pid: Long, id: Long): Boolean

    @Query(
        "SELECT c.* FROM channel c JOIN recent r ON r.playlistId = c.playlistId AND r.streamId = c.streamId WHERE c.playlistId = :pid AND $C_RECENT_OPEN AND $C_KIND ORDER BY r.watchedAt DESC LIMIT :limit"
    )
    fun observeRecent(pid: Long, limit: Int, kinds: List<Boolean>): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channel WHERE playlistId = :pid AND streamId = :id")
    suspend fun get(pid: Long, id: Long): ChannelEntity?

    /** [get], unless it's restricted while locked (parental controls). */
    @Query("SELECT * FROM channel WHERE playlistId = :pid AND streamId = :id AND $CHANNEL_OPEN")
    suspend fun getOpen(pid: Long, id: Long): ChannelEntity?

    @Query("SELECT * FROM channel WHERE playlistId = :pid AND number = :number AND hidden = 0 AND $CHANNEL_OPEN AND $KIND LIMIT 1")
    suspend fun byNumber(pid: Long, number: Int, kinds: List<Boolean>): ChannelEntity?

    @Query("SELECT COUNT(*) FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_OPEN AND $KIND")
    fun observeCount(pid: Long, kinds: List<Boolean>): Flow<Int>

    /** The longest catch-up any channel offers (0 when none do): how far back the TV guide can go. */
    @Query("SELECT COALESCE(MAX(archiveDays), 0) FROM channel WHERE playlistId = :pid AND hidden = 0")
    suspend fun maxArchiveDays(pid: Long): Int

    @Query("SELECT streamId, hidden, sortOrder FROM channel WHERE playlistId = :pid AND (hidden = 1 OR sortOrder IS NOT NULL)")
    suspend fun prefs(pid: Long): List<ChannelPrefs>

    @Upsert
    suspend fun upsert(items: List<ChannelEntity>)

    /** At most [MAX_SQL_ARGS] [ids]. */
    @Query("SELECT * FROM channel WHERE playlistId = :pid AND streamId IN (:ids)")
    suspend fun byIds(pid: Long, ids: List<Long>): List<ChannelEntity>

    @Query("SELECT streamId FROM channel WHERE playlistId = :pid")
    suspend fun ids(pid: Long): List<Long>

    /** Every stored channel of the playlist, hidden or not. */
    @Query("SELECT COUNT(*) FROM channel WHERE playlistId = :pid")
    suspend fun count(pid: Long): Int

    /** At most [MAX_SQL_ARGS] [ids]. */
    @Query("DELETE FROM channel WHERE playlistId = :pid AND streamId IN (:ids)")
    suspend fun deleteIds(pid: Long, ids: List<Long>)

    @Query("UPDATE channel SET hidden = :hidden WHERE playlistId = :pid AND streamId = :id")
    suspend fun setHidden(pid: Long, id: Long, hidden: Boolean)

    // The user's own order, as Move up and down (until 1.2.1) set it; kept, and restored from backups.
    @Query("UPDATE channel SET sortOrder = :order, position = COALESCE(:order, number) WHERE playlistId = :pid AND streamId = :id")
    suspend fun setSortOrder(pid: Long, id: Long, order: Int?)

    @Query("SELECT * FROM channel WHERE playlistId = :pid AND hidden = 1 AND $CHANNEL_OPEN ORDER BY COALESCE(shortName, name)")
    fun observeHidden(pid: Long): Flow<List<ChannelEntity>>

    @Query("SELECT streamId, name, providerEpgId FROM channel WHERE playlistId = :pid")
    suspend fun names(pid: Long): List<ChannelName>
}

@Dao
interface ParentalDao {
    @Upsert
    suspend fun set(state: ParentalEntity)

    @Query("SELECT * FROM parental")
    suspend fun get(): ParentalEntity?

    /**
     * Forgets what was watched in playlist [pid]'s restricted categories. With hideRecent on, it forgets recently watched
     * channels. With hideCarryOn on, it forgets how far films and episodes got.
     */
    @Transaction
    suspend fun forgetRestricted(pid: Long) {
        forgetRecent(pid)
        forgetProgress(pid)
    }

    /** [forgetRestricted] for every playlist. */
    @Transaction
    suspend fun forgetRestricted() = playlistIds().forEach { forgetRestricted(it) }

    @Query("SELECT id FROM playlist")
    suspend fun playlistIds(): List<Long>

    @Query(
        """DELETE FROM recent WHERE playlistId = :pid AND $P_HIDE_RECENT
           AND EXISTS (SELECT 1 FROM channel c WHERE c.playlistId = :pid AND c.streamId = recent.streamId AND $C_RESTRICTED)"""
    )
    suspend fun forgetRecent(pid: Long)

    @Query(
        """DELETE FROM watch_progress WHERE playlistId = :pid AND $P_HIDE_CARRY_ON AND ($PROGRESS_RESTRICTED)"""
    )
    suspend fun forgetProgress(pid: Long)
}

/** A category and how many of something it has. */
data class CategoryCount(val categoryId: String, val name: String, val lang: String?, val count: Int)

data class ChannelName(val streamId: Long, val name: String, val providerEpgId: String?)

/** A guide channel chosen for a channel with catch-up, and how many days its catch-up goes back. */
data class CatchupGuideChannel(val xmlId: String, val days: Int)

@Dao
interface FavouriteDao {
    @Query("SELECT streamId FROM favourite WHERE playlistId = :pid")
    fun observeIds(pid: Long): Flow<List<Long>>

    @Query("SELECT streamId FROM favourite WHERE playlistId = :pid")
    suspend fun ids(pid: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(f: FavouriteEntity)

    @Query("DELETE FROM favourite WHERE playlistId = :pid AND streamId = :id")
    suspend fun remove(pid: Long, id: Long)

    @Query("SELECT COALESCE(MAX(position), 0) FROM favourite WHERE playlistId = :pid")
    suspend fun lastPosition(pid: Long): Long

    @Query("UPDATE favourite SET position = :position WHERE playlistId = :pid AND streamId = :id")
    suspend fun setPosition(pid: Long, id: Long, position: Long)

    @Upsert
    suspend fun touchRecent(r: RecentEntity)

    @Query(
        "DELETE FROM recent WHERE playlistId = :pid AND streamId NOT IN (SELECT streamId FROM recent WHERE playlistId = :pid ORDER BY watchedAt DESC LIMIT :keep)"
    )
    suspend fun trimRecent(pid: Long, keep: Int)

    @Query("DELETE FROM recent WHERE playlistId = :pid AND streamId = :id")
    suspend fun removeRecent(pid: Long, id: Long)

    /** When channel [id] was last watched (null: not among the recent ones). */
    @Query("SELECT watchedAt FROM recent WHERE playlistId = :pid AND streamId = :id")
    suspend fun watchedAt(pid: Long, id: Long): Long?
}

/** A programme found by search, with its channel. */
data class ProgrammeHit(
    val streamId: Long,
    val channelName: String,
    val logoUrl: String?,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subtitle: String?
)

/** Now/next row: a programme for a playlist channel with the channel's time shift already applied. */
data class ChannelProgramme(
    val streamId: Long,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subtitle: String?,
    val description: String?,
    /** Series, film or neither (a ProgrammeKind constant), and an episode's place in its series. */
    val kind: Int = 0,
    val season: Int? = null,
    val episode: Int? = null
)

/** Mapping row joined with its guide channel name, for the matching screen. */
data class MappingInfo(
    val streamId: Long,
    val sourceId: Long?,
    val xmlId: String?,
    val manual: Boolean,
    val score: Double,
    val offsetMinutes: Int,
    val displayName: String?,
    val sourceName: String?
)

@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_source ORDER BY id")
    fun observeSources(): Flow<List<EpgSourceEntity>>

    @Query("UPDATE epg_source SET lastImportAt = :at WHERE id = :id")
    suspend fun setLastImport(id: Long, at: Long)

    @Query("UPDATE epg_source SET programmesUntil = :until WHERE id = :id")
    suspend fun setProgrammesUntil(id: Long, until: Long)

    /** After loading programmes for some more channels: they can only add to when the guide's programmes end. */
    @Query("UPDATE epg_source SET programmesUntil = MAX(programmesUntil, :until) WHERE id = :id")
    suspend fun raiseProgrammesUntil(id: Long, until: Long)

    @Query("UPDATE epg_source SET lastError = :error WHERE id = :id")
    suspend fun setSourceError(id: Long, error: String?)

    @Query("UPDATE epg_source SET lastError = NULL WHERE id = :id AND lastError IS NOT NULL")
    suspend fun clearSourceError(id: Long)

    // Only these columns: a long import mustn't write back an older copy of the rest (a new address, say).
    @Query("UPDATE epg_source SET lastImportAt = :at, channelCount = :channelCount, lastError = :error WHERE id = :id")
    suspend fun setImportResult(id: Long, at: Long, channelCount: Int, error: String?)

    @Query("SELECT * FROM playlist_epg_source")
    fun observeLinks(): Flow<List<PlaylistEpgSourceEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun link(links: List<PlaylistEpgSourceEntity>)

    @Query("DELETE FROM playlist_epg_source WHERE playlistId = :pid AND sourceId = :sourceId")
    suspend fun unlink(pid: Long, sourceId: Long)

    /**
     * The guides switched on for [pid], in its order: the user's, and where that says nothing (before database 14), the
     * provider's own guide first and then the order they were added in.
     */
    @Query(GUIDE_ORDER)
    suspend fun guideOrder(pid: Long): List<Long>

    /** [guideOrder], as it changes: what the Guide sources screen shows. */
    @Query(GUIDE_ORDER)
    fun observeGuideOrder(pid: Long): Flow<List<Long>>

    @Query("SELECT * FROM playlist_epg_source WHERE playlistId = :pid")
    suspend fun links(pid: Long): List<PlaylistEpgSourceEntity>

    /** Returns 0 if the guide is not on for [pid]. */
    @Query("UPDATE playlist_epg_source SET position = :position WHERE playlistId = :pid AND sourceId = :sourceId")
    suspend fun setPosition(pid: Long, sourceId: Long, position: Int): Int

    /** The place after [pid]'s last guide. */
    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_epg_source WHERE playlistId = :pid")
    suspend fun nextPosition(pid: Long): Int

    @Query("DELETE FROM playlist_epg_source WHERE sourceId = :sourceId")
    suspend fun deleteLinksForSource(sourceId: Long)

    @Query("SELECT EXISTS (SELECT 1 FROM playlist_epg_source WHERE sourceId = :sourceId)")
    suspend fun isUsed(sourceId: Long): Boolean

    @Query("SELECT xmlId FROM epg_channel WHERE sourceId = :sourceId")
    suspend fun channelXmlIds(sourceId: Long): List<String>

    @Query("SELECT id FROM epg_source")
    suspend fun allSourceIds(): List<Long>

    /** The guides switched on for any of [pids]. */
    @Query("SELECT * FROM epg_source WHERE id IN (SELECT sourceId FROM playlist_epg_source WHERE playlistId IN (:pids)) ORDER BY id")
    suspend fun sourcesFor(pids: List<Long>): List<EpgSourceEntity>

    @Query("SELECT * FROM epg_source WHERE playlistId = :pid")
    suspend fun providerSource(pid: Long): EpgSourceEntity?

    @Query("SELECT * FROM epg_source WHERE id = :id")
    suspend fun source(id: Long): EpgSourceEntity?

    @Query("SELECT playlistId FROM playlist_epg_source WHERE sourceId = :sourceId")
    suspend fun playlistsOf(sourceId: Long): List<Long>

    @Query("SELECT * FROM epg_source WHERE url = :url LIMIT 1")
    suspend fun sourceByUrl(url: String): EpgSourceEntity?

    @Insert
    suspend fun insertSource(s: EpgSourceEntity): Long

    @Upsert
    suspend fun upsertSource(s: EpgSourceEntity)

    @Query("DELETE FROM epg_source WHERE id = :id")
    suspend fun deleteSource(id: Long)

    @Query("DELETE FROM channel_epg_mapping WHERE sourceId = :sourceId")
    suspend fun deleteMappingsForSource(sourceId: Long)

    @Query("SELECT * FROM channel_epg_mapping WHERE sourceId = :sourceId AND manual = 1")
    suspend fun manualMappingsFor(sourceId: Long): List<ChannelEpgMappingEntity>

    /** [pid]'s automatic matching that found nothing, so the next update tries again. */
    @Query("DELETE FROM channel_epg_mapping WHERE playlistId = :pid AND manual = 0 AND sourceId IS NULL")
    suspend fun deleteFailedAutoMappings(pid: Long)

    /** Programmes of the guides no playlist uses (found among the few guides, then deleted by key). */
    @Query("DELETE FROM programme WHERE sourceId IN (SELECT id FROM epg_source WHERE id NOT IN (SELECT sourceId FROM playlist_epg_source))")
    suspend fun clearUnusedProgrammes()

    /** Automatic matches to guides switched off for their playlist (the user's own choices stay, for when one is back). */
    @Query(
        """DELETE FROM channel_epg_mapping WHERE manual = 0 AND sourceId IS NOT NULL AND NOT EXISTS
             (SELECT 1 FROM playlist_epg_source l WHERE l.playlistId = channel_epg_mapping.playlistId
                AND l.sourceId = channel_epg_mapping.sourceId)"""
    )
    suspend fun deleteUnlinkedAutoMappings()

    @Query("DELETE FROM epg_channel WHERE sourceId = :sourceId")
    suspend fun clearChannels(sourceId: Long)

    @Upsert
    suspend fun upsertChannels(items: List<EpgChannelEntity>)

    /** The channels of the guides switched on for [pid]: what its matching chooses from. */
    @Query("SELECT e.* FROM epg_channel e JOIN playlist_epg_source l ON l.sourceId = e.sourceId WHERE l.playlistId = :pid")
    suspend fun channelsFor(pid: Long): List<EpgChannelEntity>

    /** The guide channels to choose from by hand for [pid]: those of its guides switched on. */
    @Query(
        """SELECT e.* FROM epg_channel e JOIN playlist_epg_source l ON l.sourceId = e.sourceId
           WHERE l.playlistId = :pid AND (:q = '' OR e.displayName $LIKE_Q OR e.xmlId $LIKE_Q)
           ORDER BY e.displayName LIMIT :limit"""
    )
    suspend fun searchChannels(pid: Long, q: String, limit: Int): List<EpgChannelEntity>

    @Query("DELETE FROM programme WHERE sourceId = :sourceId")
    suspend fun clearProgrammes(sourceId: Long)

    @Query("DELETE FROM programme WHERE sourceId = :sourceId AND stamp != :stamp")
    suspend fun deleteOlderProgrammes(sourceId: Long, stamp: Long)

    @Query("DELETE FROM programme WHERE sourceId = :sourceId AND xmlId IN (:xmlIds) AND stamp != :stamp")
    suspend fun deleteOlderProgrammes(sourceId: Long, xmlIds: List<String>, stamp: Long)

    /** What is on at [at] on guide channels [xmlIds] of guide [sourceId] (a guide channel's choice, see GuideMatching). */
    @Query(
        "SELECT * FROM programme WHERE sourceId = :sourceId AND xmlId IN (:xmlIds) " +
            "AND startMs <= :at AND startMs > :at - $MAX_PROGRAMME_MS AND stopMs > :at ORDER BY startMs"
    )
    suspend fun programmesAt(sourceId: Long, xmlIds: List<String>, at: Long): List<ProgrammeEntity>

    /** Whether guide [sourceId] has any programmes stored. */
    @Query("SELECT EXISTS(SELECT 1 FROM programme WHERE sourceId = :sourceId)")
    suspend fun hasProgrammes(sourceId: Long): Boolean

    /** When guide channel [xmlId] of guide [sourceId]'s stored programmes end (null for none). */
    @Query("SELECT MAX(stopMs) FROM programme WHERE sourceId = :sourceId AND xmlId = :xmlId")
    suspend fun programmesEnd(sourceId: Long, xmlId: String): Long?

    /** Those of guide channels [xmlIds] of guide [sourceId] with programmes stored. */
    @Query("SELECT DISTINCT xmlId FROM programme WHERE sourceId = :sourceId AND xmlId IN (:xmlIds)")
    suspend fun xmlIdsWithProgrammes(sourceId: Long, xmlIds: List<String>): List<String>

    /**
     * Deletes programmes that ended before [before], except those of guide channels chosen for channels with catch-up,
     * kept for as many days back as the catch-up goes, [maxDays] at most (they fill catch-up: see CatchupRepository).
     */
    @Query(
        """DELETE FROM programme WHERE stopMs < :before AND NOT EXISTS (
               SELECT 1 FROM channel_epg_mapping m JOIN channel c ON c.playlistId = m.playlistId AND c.streamId = m.streamId
               WHERE m.sourceId = programme.sourceId AND m.xmlId = programme.xmlId AND c.archiveDays > 0
                 AND programme.stopMs >= :now - MIN(c.archiveDays, :maxDays) * 86400000)"""
    )
    suspend fun pruneProgrammes(before: Long, now: Long, maxDays: Int)

    /** The guide channels of [sourceId] chosen for channels with catch-up, each with the most days of catch-up. */
    @Query(
        """SELECT m.xmlId AS xmlId, MAX(c.archiveDays) AS days FROM channel_epg_mapping m
           JOIN playlist_epg_source l ON l.playlistId = m.playlistId AND l.sourceId = m.sourceId
           JOIN channel c ON c.playlistId = m.playlistId AND c.streamId = m.streamId
           WHERE m.sourceId = :sourceId AND c.archiveDays > 0 AND m.xmlId IS NOT NULL
           GROUP BY m.xmlId"""
    )
    suspend fun catchupXmlIds(sourceId: Long): List<CatchupGuideChannel>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProgrammes(items: List<ProgrammeEntity>)

    /**
     * Search: programmes on now or later whose title matches, on visible channels that use the guide, soonest first.
     * Scans every stored programme (only guide channels in use, for a few days), so search asks for 3+ letters.
     */
    @Query(
        """SELECT m.streamId, COALESCE(c.shortName, c.name) AS channelName, c.logoUrl, p.startMs + m.offsetMinutes * 60000 AS startMs,
                  p.stopMs + m.offsetMinutes * 60000 AS stopMs, p.title, p.subtitle
           FROM programme p JOIN channel_epg_mapping m ON m.sourceId = p.sourceId AND m.xmlId = p.xmlId
           JOIN channel c ON c.playlistId = m.playlistId AND c.streamId = m.streamId
           JOIN playlist_epg_source l ON l.playlistId = m.playlistId AND l.sourceId = m.sourceId
           WHERE m.playlistId = :pid AND c.hidden = 0 AND NOT ($P_SEARCH AND $C_RESTRICTED)
             AND p.startMs > :from - m.offsetMinutes * 60000 - $MAX_PROGRAMME_MS
             AND p.stopMs > :from - m.offsetMinutes * 60000
             AND p.title $LIKE_Q
           ORDER BY startMs, c.position LIMIT :limit"""
    )
    suspend fun searchProgrammes(pid: Long, q: String, from: Long, limit: Int): List<ProgrammeHit>

    /** The guide channels of [sourceId] that a playlist using it has chosen: those whose programmes are stored. */
    @Query(
        """SELECT DISTINCT m.xmlId FROM channel_epg_mapping m
           JOIN playlist_epg_source l ON l.playlistId = m.playlistId AND l.sourceId = m.sourceId
           WHERE m.sourceId = :sourceId"""
    )
    suspend fun mappedXmlIds(sourceId: Long): List<String>

    // Time bounds are applied to the bare startMs column (offset moved to the other side) so SQLite can range-scan the
    // (sourceId, xmlId, startMs) primary key; programmes are assumed to last at most MAX_PROGRAMME_MS.
    @Query(
        """SELECT m.streamId, p.startMs + m.offsetMinutes * 60000 AS startMs, p.stopMs + m.offsetMinutes * 60000 AS stopMs,
                  p.title, p.subtitle, CASE WHEN :details THEN p.description END AS description, p.kind, p.season, p.episode
           FROM channel_epg_mapping m JOIN programme p ON p.sourceId = m.sourceId AND p.xmlId = m.xmlId
           JOIN playlist_epg_source l ON l.playlistId = m.playlistId AND l.sourceId = m.sourceId
           WHERE m.playlistId = :pid AND m.streamId IN (:ids)
             AND p.startMs > :from - m.offsetMinutes * 60000 - $MAX_PROGRAMME_MS
             AND p.startMs < :to - m.offsetMinutes * 60000
             AND p.stopMs > :from - m.offsetMinutes * 60000
           ORDER BY m.streamId, p.startMs"""
    )
    suspend fun programmes(pid: Long, ids: List<Long>, from: Long, to: Long, details: Boolean): List<ChannelProgramme>

    @Query("SELECT streamId FROM channel_epg_mapping WHERE playlistId = :pid AND manual = 1")
    suspend fun manualStreamIds(pid: Long): List<Long>

    /**
     * Channels for automatic matching, other than those with a manual choice: never tried, or matched to a guide channel
     * that has since gone from its guide; [retryFailed] adds those tried before without a match; [visibleOnly] leaves
     * out hidden channels.
     */
    @Query(
        """SELECT c.streamId, c.name, c.providerEpgId FROM channel c
           LEFT JOIN channel_epg_mapping m ON m.playlistId = c.playlistId AND m.streamId = c.streamId
           WHERE c.playlistId = :pid AND (:visibleOnly = 0 OR c.hidden = 0)
             AND (m.streamId IS NULL
                  OR (m.manual = 0 AND m.sourceId IS NULL AND :retryFailed)
                  OR (m.manual = 0 AND m.sourceId IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM epg_channel e WHERE e.sourceId = m.sourceId AND e.xmlId = m.xmlId)))"""
    )
    suspend fun namesToMatch(pid: Long, retryFailed: Boolean, visibleOnly: Boolean): List<ChannelName>

    @Query(
        """SELECT m.streamId, m.sourceId, m.xmlId, m.manual, m.score, m.offsetMinutes, e.displayName, s.name AS sourceName
           FROM channel_epg_mapping m LEFT JOIN epg_channel e ON e.sourceId = m.sourceId AND e.xmlId = m.xmlId
           LEFT JOIN epg_source s ON s.id = m.sourceId
           WHERE m.playlistId = :pid AND m.streamId IN (:ids)"""
    )
    suspend fun mappingInfo(pid: Long, ids: List<Long>): List<MappingInfo>

    @Query("SELECT * FROM channel_epg_mapping WHERE playlistId = :pid AND streamId = :id")
    suspend fun mapping(pid: Long, id: Long): ChannelEpgMappingEntity?

    @Upsert
    suspend fun upsertMappings(items: List<ChannelEpgMappingEntity>)

    @Query("DELETE FROM channel_epg_mapping WHERE playlistId = :pid AND streamId = :id")
    suspend fun deleteMapping(pid: Long, id: Long)

    @Query("DELETE FROM channel_epg_mapping WHERE manual = 0 AND playlistId = :pid")
    suspend fun clearAutoMappings(pid: Long)

    /** Channels with their current guide choice joined in, so rows update by themselves when a mapping changes. */
    @Query(
        """SELECT c.*, m.sourceId AS mapSourceId, m.manual AS mapManual, m.score AS mapScore, m.offsetMinutes AS mapOffset,
                  e.displayName AS guideName, s.name AS sourceName
           FROM channel c
           LEFT JOIN channel_epg_mapping m ON m.playlistId = c.playlistId AND m.streamId = c.streamId
           LEFT JOIN epg_channel e ON e.sourceId = m.sourceId AND e.xmlId = m.xmlId
           LEFT JOIN epg_source s ON s.id = m.sourceId
           WHERE c.playlistId = :pid AND c.hidden = 0 AND $C_OPEN AND (:q = '' OR c.name $LIKE_Q)
             AND CASE :status WHEN 1 THEN m.sourceId IS NULL WHEN 2 THEN m.manual = 0 AND m.sourceId IS NOT NULL WHEN 3 THEN m.manual = 1 ELSE 1 END
           ORDER BY c.position, c.name"""
    )
    fun pageForMatching(pid: Long, q: String, status: Int): PagingSource<Int, MatchRow>

    @Query(
        """SELECT
             (SELECT COUNT(*) FROM channel c WHERE c.playlistId = :pid AND c.hidden = 0) AS total,
             (SELECT COUNT(*) FROM channel c WHERE c.playlistId = :pid AND c.hidden = 0 AND NOT EXISTS
                (SELECT 1 FROM channel_epg_mapping m WHERE m.playlistId = c.playlistId AND m.streamId = c.streamId AND m.sourceId IS NOT NULL)) AS unmatched,
             (SELECT COUNT(*) FROM channel_epg_mapping m WHERE m.playlistId = :pid AND m.manual = 0 AND m.sourceId IS NOT NULL) AS auto,
             (SELECT COUNT(*) FROM channel_epg_mapping m WHERE m.playlistId = :pid AND m.manual = 1) AS manual"""
    )
    fun observeMatchCounts(pid: Long): Flow<MatchCounts>

    @Query(
        """SELECT COALESCE(SUM(has), 0) AS withGuide, COUNT(*) - COALESCE(SUM(has), 0) AS noGuide FROM
             (SELECT EXISTS (SELECT 1 FROM channel_epg_mapping m WHERE m.playlistId = c.playlistId AND m.streamId = c.streamId
                AND m.sourceId IS NOT NULL) AS has
              FROM channel c WHERE c.playlistId = :pid AND c.hidden = 0)"""
    )
    suspend fun coverage(pid: Long): GuideCoverage
}

/** Longest programme the time-range queries allow for; IPTV guides often use 24-hour placeholder entries. */
const val MAX_PROGRAMME_MS = 26 * 3_600_000L

data class MatchRow(
    @androidx.room.Embedded val channel: ChannelEntity,
    val mapSourceId: Long?,
    val mapManual: Boolean?,
    val mapScore: Double?,
    val mapOffset: Int?,
    val guideName: String?,
    val sourceName: String?
)

data class MatchCounts(val total: Int, val unmatched: Int, val auto: Int, val manual: Int)

/** How many of a playlist's visible channels have a guide and how many have none. */
data class GuideCoverage(val withGuide: Int, val noGuide: Int)

/** A poster in a movie or series grid: only what the grid shows, so paging holds as little as possible. */
data class VodCard(val id: Long, val title: String, val year: Int?, val imageUrl: String?)

/**
 * A movie or series found by a search, with the name of its category ([category]; blank for an M3U title with no
 * group, null if its category is gone) and that category's group ([categoryLang]). The same film is often in several
 * categories (languages, qualities).
 */
data class VodHit(
    val id: Long,
    val title: String,
    val year: Int?,
    val imageUrl: String?,
    val category: String?,
    val categoryLang: String?
) {
    val card get() = VodCard(id, title, year, imageUrl)
}

private const val MOVIE_CARD = "SELECT streamId AS id, title, year, posterUrl AS imageUrl"
private const val SERIES_CARD = "SELECT seriesId AS id, title, year, coverUrl AS imageUrl"

// Favourite movies and series of :pid (f is the favourite), and their order: the user's, else newest first.
private const val MOVIE_FAVOURITE_JOIN =
    "FROM movie m JOIN vod_favourite f ON f.playlistId = m.playlistId AND f.kind = 'movie' AND f.itemId = m.streamId WHERE m.playlistId = :pid"
private const val SERIES_FAVOURITE_JOIN =
    "FROM series s JOIN vod_favourite f ON f.playlistId = s.playlistId AND f.kind = 'series' AND f.itemId = s.seriesId WHERE s.playlistId = :pid"
private const val MOVIE_FAVOURITES = "$MOVIE_FAVOURITE_JOIN AND $M_OPEN"
private const val SERIES_FAVOURITES = "$SERIES_FAVOURITE_JOIN AND $S_OPEN"
private const val FAVOURITE_ORDER = "ORDER BY f.position, f.addedAt DESC"

/** Movies, series, favourites among them, and how far the user has watched. */
@Dao
interface VodDao {
    // Lists filter by title as the user types; provider order unless sorted by date.

    @Query("$MOVIE_CARD FROM movie WHERE playlistId = :pid AND $MOVIE_OPEN AND (:q = '' OR title $LIKE_Q) ORDER BY position, title")
    fun pageMovies(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query(
        "$MOVIE_CARD FROM movie WHERE playlistId = :pid AND $MOVIE_OPEN AND categoryId = :cat AND (:q = '' OR title $LIKE_Q) ORDER BY position, title"
    )
    fun pageMovieCategory(pid: Long, cat: String, q: String): PagingSource<Int, VodCard>

    @Query("$MOVIE_CARD FROM movie WHERE playlistId = :pid AND $MOVIE_OPEN AND (:q = '' OR title $LIKE_Q) ORDER BY added DESC")
    fun pageMoviesByAdded(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query("$MOVIE_CARD $MOVIE_FAVOURITES AND (:q = '' OR m.title $LIKE_Q) $FAVOURITE_ORDER")
    fun pageMovieFavourites(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query("$MOVIE_CARD $MOVIE_FAVOURITES $FAVOURITE_ORDER LIMIT :limit")
    fun observeMovieFavourites(pid: Long, limit: Int): Flow<List<VodCard>>

    @Query("$SERIES_CARD FROM series WHERE playlistId = :pid AND $SERIES_OPEN AND (:q = '' OR title $LIKE_Q) ORDER BY position, title")
    fun pageSeries(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query(
        "$SERIES_CARD FROM series WHERE playlistId = :pid AND $SERIES_OPEN AND categoryId = :cat AND (:q = '' OR title $LIKE_Q) ORDER BY position, title"
    )
    fun pageSeriesCategory(pid: Long, cat: String, q: String): PagingSource<Int, VodCard>

    @Query("$SERIES_CARD FROM series WHERE playlistId = :pid AND $SERIES_OPEN AND (:q = '' OR title $LIKE_Q) ORDER BY lastModified DESC")
    fun pageSeriesByUpdated(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query("$SERIES_CARD $SERIES_FAVOURITES AND (:q = '' OR s.title $LIKE_Q) $FAVOURITE_ORDER")
    fun pageSeriesFavourites(pid: Long, q: String): PagingSource<Int, VodCard>

    @Query("$SERIES_CARD $SERIES_FAVOURITES $FAVOURITE_ORDER LIMIT :limit")
    fun observeSeriesFavourites(pid: Long, limit: Int): Flow<List<VodCard>>

    // One favourite's card, as in the lists above: null if it is not a favourite (or not shown) any more.

    @Query("$MOVIE_CARD $MOVIE_FAVOURITES AND m.streamId = :id")
    suspend fun movieFavourite(pid: Long, id: Long): VodCard?

    @Query("$SERIES_CARD $SERIES_FAVOURITES AND s.seriesId = :id")
    suspend fun seriesFavourite(pid: Long, id: Long): VodCard?

    /** The favourite movies for the TV's home screen: never a restricted one, locked or not (see LauncherSync). */
    @Query("$MOVIE_CARD $MOVIE_FAVOURITE_JOIN AND NOT $M_RESTRICTED $FAVOURITE_ORDER LIMIT :limit")
    fun observeLauncherMovieFavourites(pid: Long, limit: Int): Flow<List<VodCard>>

    /** The favourite series for the TV's home screen: never a restricted one, locked or not (see LauncherSync). */
    @Query("$SERIES_CARD $SERIES_FAVOURITE_JOIN AND NOT $S_RESTRICTED $FAVOURITE_ORDER LIMIT :limit")
    fun observeLauncherSeriesFavourites(pid: Long, limit: Int): Flow<List<VodCard>>

    /** Whether movie [id] may open from the TV's home screen: a favourite, and not restricted. */
    @Query("SELECT EXISTS(SELECT 1 $MOVIE_FAVOURITE_JOIN AND m.streamId = :id AND NOT $M_RESTRICTED)")
    suspend fun launcherMayOpenMovie(pid: Long, id: Long): Boolean

    /** Whether series [id] may open from the TV's home screen: a favourite, and not restricted. */
    @Query("SELECT EXISTS(SELECT 1 $SERIES_FAVOURITE_JOIN AND s.seriesId = :id AND NOT $S_RESTRICTED)")
    suspend fun launcherMayOpenSeries(pid: Long, id: Long): Boolean

    /** The favourite movies' ids, in order. */
    @Query("SELECT m.streamId $MOVIE_FAVOURITES $FAVOURITE_ORDER")
    suspend fun idsMovieFavourites(pid: Long): List<Long>

    /** The favourite series' ids, in order. */
    @Query("SELECT s.seriesId $SERIES_FAVOURITES $FAVOURITE_ORDER")
    suspend fun idsSeriesFavourites(pid: Long): List<Long>

    @Query("SELECT COALESCE(MAX(position), 0) FROM vod_favourite WHERE playlistId = :pid AND kind = :kind")
    suspend fun lastFavouritePosition(pid: Long, kind: String): Long

    @Query("SELECT itemId FROM vod_favourite WHERE playlistId = :pid AND kind = :kind")
    suspend fun favouriteIds(pid: Long, kind: String): List<Long>

    @Query("UPDATE vod_favourite SET position = :position WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    suspend fun setFavouritePosition(pid: Long, kind: String, id: Long, position: Long)

    @Query("SELECT COUNT(*) FROM movie WHERE playlistId = :pid AND $MOVIE_OPEN")
    fun observeMovieCount(pid: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM series WHERE playlistId = :pid AND $SERIES_OPEN")
    fun observeSeriesCount(pid: Long): Flow<Int>

    @Query("SELECT (SELECT COUNT(*) FROM movie WHERE playlistId = :pid) + (SELECT COUNT(*) FROM series WHERE playlistId = :pid)")
    suspend fun titleCount(pid: Long): Int

    /** The stored films ([type] CAT_MOVIE) or series (CAT_SERIES) of the playlist. */
    @Query(
        """SELECT CASE :type WHEN '$CAT_MOVIE' THEN (SELECT COUNT(*) FROM movie WHERE playlistId = :pid)
             ELSE (SELECT COUNT(*) FROM series WHERE playlistId = :pid) END"""
    )
    suspend fun titleCount(pid: Long, type: String): Int

    // The titles first, then the category of each one found: not for every title that matches a short query.
    @Query(
        """SELECT h.id, h.title, h.year, h.imageUrl, c.name AS category, c.lang AS categoryLang FROM (
             SELECT streamId AS id, title, year, posterUrl AS imageUrl, categoryId, position FROM movie
             WHERE playlistId = :pid AND NOT ($P_SEARCH AND $MOVIE_RESTRICTED) AND title $LIKE_Q ORDER BY position, title LIMIT :limit
           ) h LEFT JOIN category c ON c.playlistId = :pid AND c.type = '$CAT_MOVIE' AND c.categoryId = h.categoryId
           ORDER BY h.position, h.title"""
    )
    suspend fun searchMovies(pid: Long, q: String, limit: Int): List<VodHit>

    @Query(
        """SELECT h.id, h.title, h.year, h.imageUrl, c.name AS category, c.lang AS categoryLang FROM (
             SELECT seriesId AS id, title, year, coverUrl AS imageUrl, categoryId, position FROM series
             WHERE playlistId = :pid AND NOT ($P_SEARCH AND $SERIES_RESTRICTED) AND title $LIKE_Q ORDER BY position, title LIMIT :limit
           ) h LEFT JOIN category c ON c.playlistId = :pid AND c.type = '$CAT_SERIES' AND c.categoryId = h.categoryId
           ORDER BY h.position, h.title"""
    )
    suspend fun searchSeries(pid: Long, q: String, limit: Int): List<VodHit>

    /** Every movie of :pid a person's page can show (restricted ones hidden while locked, as the lists hide them). */
    @Query("$MOVIE_CARD FROM movie WHERE playlistId = :pid AND $MOVIE_OPEN")
    suspend fun movieCards(pid: Long): List<VodCard>

    /** Every series of :pid a person's page can show (restricted ones hidden while locked, as the lists hide them). */
    @Query("$SERIES_CARD FROM series WHERE playlistId = :pid AND $SERIES_OPEN")
    suspend fun seriesCards(pid: Long): List<VodCard>

    // Whole lists, used by tests (screens page).
    @Query("SELECT * FROM movie WHERE playlistId = :pid ORDER BY position, title")
    suspend fun moviesSnapshot(pid: Long): List<MovieEntity>

    @Query("SELECT * FROM series WHERE playlistId = :pid ORDER BY position, title")
    suspend fun seriesSnapshot(pid: Long): List<SeriesEntity>

    @Query("SELECT * FROM movie WHERE playlistId = :pid AND streamId = :id")
    suspend fun movie(pid: Long, id: Long): MovieEntity?

    @Query("SELECT * FROM series WHERE playlistId = :pid AND seriesId = :id")
    suspend fun series(pid: Long, id: Long): SeriesEntity?

    // Replace, not upsert: these rows hold no user state, and upserting tens of thousands of existing rows costs a
    // failed insert each.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMovies(items: List<MovieEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSeries(items: List<SeriesEntity>)

    @Query("DELETE FROM movie WHERE playlistId = :pid AND categoryId = :cat")
    suspend fun deleteMovieCategory(pid: Long, cat: String)

    /** A category's series, and their episodes (M3U). */
    @Transaction
    suspend fun deleteSeriesCategory(pid: Long, cat: String) {
        deleteEpisodesInCategory(pid, cat)
        deleteSeriesRows(pid, cat)
    }

    @Query(
        "DELETE FROM episode WHERE playlistId = :pid AND seriesId IN (SELECT seriesId FROM series WHERE playlistId = :pid AND categoryId = :cat)"
    )
    suspend fun deleteEpisodesInCategory(pid: Long, cat: String)

    @Query("DELETE FROM series WHERE playlistId = :pid AND categoryId = :cat")
    suspend fun deleteSeriesRows(pid: Long, cat: String)

    // A refresh reads the stored rows of each batch, to write only those that changed, and then deletes those it
    // didn't list (see RowSync). At most MAX_SQL_ARGS ids at a time.

    @Query("SELECT * FROM movie WHERE playlistId = :pid AND streamId IN (:ids)")
    suspend fun moviesByIds(pid: Long, ids: List<Long>): List<MovieEntity>

    @Query("SELECT streamId FROM movie WHERE playlistId = :pid")
    suspend fun movieIds(pid: Long): List<Long>

    @Query("DELETE FROM movie WHERE playlistId = :pid AND streamId IN (:ids)")
    suspend fun deleteMovieIds(pid: Long, ids: List<Long>)

    @Query("SELECT * FROM series WHERE playlistId = :pid AND seriesId IN (:ids)")
    suspend fun seriesByIds(pid: Long, ids: List<Long>): List<SeriesEntity>

    @Query("SELECT seriesId FROM series WHERE playlistId = :pid")
    suspend fun seriesIds(pid: Long): List<Long>

    @Query("DELETE FROM series WHERE playlistId = :pid AND seriesId IN (:ids)")
    suspend fun deleteSeriesIds(pid: Long, ids: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(items: List<EpisodeEntity>)

    @Query("SELECT * FROM episode WHERE playlistId = :pid AND episodeId IN (:ids)")
    suspend fun episodesByIds(pid: Long, ids: List<Long>): List<EpisodeEntity>

    @Query("SELECT episodeId FROM episode WHERE playlistId = :pid")
    suspend fun episodeIds(pid: Long): List<Long>

    @Query("DELETE FROM episode WHERE playlistId = :pid AND episodeId IN (:ids)")
    suspend fun deleteEpisodeIds(pid: Long, ids: List<Long>)

    @Query("SELECT * FROM episode WHERE playlistId = :pid AND seriesId = :seriesId ORDER BY season, number")
    suspend fun episodes(pid: Long, seriesId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episode WHERE playlistId = :pid AND episodeId = :id")
    suspend fun episode(pid: Long, id: Long): EpisodeEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM vod_favourite WHERE playlistId = :pid AND kind = :kind AND itemId = :id)")
    fun observeFavourite(pid: Long, kind: String, id: Long): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavourite(f: VodFavouriteEntity)

    @Query("SELECT itemId FROM vod_favourite WHERE playlistId = :pid AND kind = :kind")
    fun observeFavouriteIds(pid: Long, kind: String): Flow<List<Long>>

    @Query("DELETE FROM vod_favourite WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    suspend fun removeFavourite(pid: Long, kind: String, id: Long)

    @Upsert
    suspend fun saveProgress(p: WatchProgressEntity)

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    suspend fun progress(pid: Long, kind: String, id: Long): WatchProgressEntity?

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND seriesId = :seriesId")
    suspend fun seriesProgress(pid: Long, seriesId: Long): List<WatchProgressEntity>

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND seriesId = :seriesId")
    fun observeSeriesProgress(pid: Long, seriesId: Long): Flow<List<WatchProgressEntity>>

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = 'movie' AND itemId = :id")
    fun observeMovieProgress(pid: Long, id: Long): Flow<WatchProgressEntity?>

    /**
     * "Continue watching", newest first: unfinished movies, and per series its most recent episode, unless that was
     * finished and the last one. [finished] is [WatchProgressEntity.FINISHED_FRACTION].
     */
    @Query(
        "SELECT * FROM watch_progress WHERE playlistId = :pid AND NOT ($P_CARRY_ON AND ($PROGRESS_RESTRICTED))" +
            " AND $CARRY_ON_LEFT AND $CARRY_ON_LATEST ORDER BY updatedAt DESC LIMIT :limit"
    )
    fun observeCarryOn(pid: Long, limit: Int, finished: Double): Flow<List<WatchProgressEntity>>

    /** [observeCarryOn] for the TV's home screen: never a restricted film or series, locked or not (see LauncherSync). */
    @Query(
        "SELECT * FROM watch_progress WHERE playlistId = :pid AND NOT ($PROGRESS_RESTRICTED)" +
            " AND $CARRY_ON_LEFT AND $CARRY_ON_LATEST ORDER BY updatedAt DESC LIMIT :limit"
    )
    fun observeLauncherCarryOn(pid: Long, limit: Int, finished: Double): Flow<List<WatchProgressEntity>>

    /** Whether film or episode [id] ([kind]) may open from the TV's home screen: it has a place saved, and is not restricted. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM watch_progress WHERE playlistId = :pid AND kind = :kind AND itemId = :id" +
            " AND NOT ($PROGRESS_RESTRICTED))"
    )
    suspend fun launcherMayOpen(pid: Long, kind: String, id: Long): Boolean

    @Query(
        "DELETE FROM watch_progress WHERE playlistId = :pid AND rowid NOT IN (SELECT rowid FROM watch_progress WHERE playlistId = :pid ORDER BY updatedAt DESC LIMIT :keep)"
    )
    suspend fun trimProgress(pid: Long, keep: Int)

    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = 'movie' AND itemId = :id")
    suspend fun deleteMovieProgress(pid: Long, id: Long)

    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND seriesId = :seriesId")
    suspend fun deleteSeriesProgress(pid: Long, seriesId: Long)

    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND itemId = :id")
    suspend fun deleteEpisodeProgress(pid: Long, id: Long)

    /** An episode's row only while it's up next, not started. Returns how many rows went (0 or 1). */
    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND itemId = :id AND positionMs = 0")
    suspend fun deleteUpNext(pid: Long, id: Long): Int

    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    suspend fun deleteProgress(pid: Long, kind: String, id: Long)

    // --- the sync between TVs (see ProgressSync) ---

    @Upsert
    suspend fun addTombstones(t: List<SyncTombstoneEntity>)

    @Query("SELECT * FROM sync_tombstone")
    suspend fun tombstones(): List<SyncTombstoneEntity>

    /** A series forgotten on another TV at [before]: its episodes saved before then. Returns how many went. */
    @Query("DELETE FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND seriesId = :seriesId AND updatedAt < :before")
    suspend fun deleteSeriesProgressBefore(pid: Long, seriesId: Long, before: Long): Int

    @Query("DELETE FROM sync_tombstone WHERE deletedAt < :before")
    suspend fun pruneTombstones(before: Long)
}

/** Everything a backup holds (see BackupRepository), read and replaced as a whole. */
@Dao
interface BackupDao {
    @Query("SELECT * FROM category")
    suspend fun categories(): List<CategoryEntity>

    /** Only channels the user hid or moved: the next sync keeps these choices and fills in the rest. */
    @Query("SELECT * FROM channel WHERE hidden = 1 OR sortOrder IS NOT NULL")
    suspend fun channelChoices(): List<ChannelEntity>

    @Query("SELECT * FROM favourite")
    suspend fun favourites(): List<FavouriteEntity>

    @Query("SELECT * FROM vod_favourite")
    suspend fun vodFavourites(): List<VodFavouriteEntity>

    /** For older versions, which read [EpgSourceEntity.enabled]: on if any playlist uses it. */
    @Query(
        """SELECT id, name, url, playlistId, EXISTS (SELECT 1 FROM playlist_epg_source l WHERE l.sourceId = s.id) AS enabled,
                  lastImportAt, channelCount, lastError, programmesUntil
           FROM epg_source s ORDER BY id"""
    )
    suspend fun epgSources(): List<EpgSourceEntity>

    @Query("SELECT * FROM playlist_epg_source")
    suspend fun guideLinks(): List<PlaylistEpgSourceEntity>

    /** Automatic matches are worked out again on the next guide update. */
    @Query("SELECT * FROM channel_epg_mapping WHERE manual = 1")
    suspend fun manualMappings(): List<ChannelEpgMappingEntity>

    @Query("SELECT * FROM watch_progress")
    suspend fun progress(): List<WatchProgressEntity>

    @Insert
    @Suppress("LongParameterList") // one per table
    suspend fun insert(
        playlists: List<PlaylistEntity>,
        categories: List<CategoryEntity>,
        channels: List<ChannelEntity>,
        favourites: List<FavouriteEntity>,
        vodFavourites: List<VodFavouriteEntity>,
        epgSources: List<EpgSourceEntity>,
        guideLinks: List<PlaylistEpgSourceEntity>,
        mappings: List<ChannelEpgMappingEntity>,
        progress: List<WatchProgressEntity>
    )
}

/** The user's choices that the sync between TVs keeps the same (see SyncChoiceEntity and ChoiceKinds). */
@Dao
interface SyncChoiceDao {
    @Upsert
    suspend fun upsert(rows: List<SyncChoiceEntity>)

    @Query("SELECT * FROM sync_choice")
    suspend fun all(): List<SyncChoiceEntity>

    @Query("SELECT * FROM sync_choice WHERE playlistId = :pid AND kind = :kind AND itemId IN (:ids)")
    suspend fun get(pid: Long, kind: String, ids: List<String>): List<SyncChoiceEntity>

    @Query("DELETE FROM sync_choice WHERE playlistId = :pid")
    suspend fun deletePlaylist(pid: Long)

    /** "None" choices (a favourite removed, for example) older than [before]: the other TVs have them by then. */
    @Query("DELETE FROM sync_choice WHERE value IS NULL AND at < :before")
    suspend fun pruneNone(before: Long)

    @Query("SELECT EXISTS (SELECT 1 FROM sync_choice WHERE playlistId = 0 AND kind = :kind)")
    suspend fun has(kind: String): Boolean

    // Choices made before this version (or restored from a backup) have no row yet: they get one, as the oldest
    // choice, so that a choice made since on any TV wins over them. Rows already there stay. See SyncedChoices.seed.

    @Query(
        "INSERT OR IGNORE INTO sync_choice SELECT playlistId, :kind, CAST(streamId AS TEXT), CAST(position AS TEXT), addedAt " +
            "FROM favourite"
    )
    suspend fun seedFavourites(kind: String)

    /** [prefix] and the type make the kind. */
    @Query(
        "INSERT OR IGNORE INTO sync_choice SELECT playlistId, :prefix || kind, CAST(itemId AS TEXT), CAST(position AS TEXT), " +
            "addedAt FROM vod_favourite"
    )
    suspend fun seedVodFavourites(prefix: String)

    @Query("INSERT OR IGNORE INTO sync_choice SELECT playlistId, :kind, CAST(streamId AS TEXT), :on, watchedAt FROM recent")
    suspend fun seedRecent(kind: String, on: String)

    @Query("INSERT OR IGNORE INTO sync_choice SELECT playlistId, :kind, CAST(streamId AS TEXT), :on, 1 FROM channel WHERE hidden = 1")
    suspend fun seedHidden(kind: String, on: String)

    /** Every category's tick: a TV that loads its categories later takes these. */
    @Query(
        "INSERT OR IGNORE INTO sync_choice SELECT playlistId, :prefix || type, categoryId, " +
            "CASE included WHEN 1 THEN :on ELSE :off END, 1 FROM category"
    )
    suspend fun seedIncluded(prefix: String, on: String, off: String)

    /** Only categories restricted (or not) other than as they start: [adult] ones start restricted. */
    @Query(
        "INSERT OR IGNORE INTO sync_choice SELECT playlistId, :prefix || type, categoryId, " +
            "CASE restricted WHEN 1 THEN :on ELSE :off END, 1 FROM category WHERE restricted != COALESCE(lang = :adult, 0)"
    )
    suspend fun seedRestricted(prefix: String, on: String, off: String, adult: String)

    /** Guides that the user added (not a provider's own guide, whose address holds the login). */
    @Query(
        "INSERT OR IGNORE INTO sync_choice SELECT l.playlistId, :kind, s.url, s.name, 1 " +
            "FROM playlist_epg_source l JOIN epg_source s ON s.id = l.sourceId WHERE s.playlistId IS NULL"
    )
    suspend fun seedGuides(kind: String)
}

/** The order of a playlist's guides: see EpgDao.guideOrder. */
private const val GUIDE_ORDER =
    "SELECT l.sourceId FROM playlist_epg_source l JOIN epg_source s ON s.id = l.sourceId WHERE l.playlistId = :pid " +
        "ORDER BY l.position, s.playlistId IS NULL, l.sourceId"

/** The keys of the Xtream lists that each playlist's last refresh wrote (see ListSumEntity). */
@Dao
interface ListSumDao {
    @Query("SELECT listKey FROM list_sum WHERE playlistId = :pid AND type = :type")
    suspend fun key(pid: Long, type: String): Long?

    @Query("SELECT imagesAt FROM list_sum WHERE playlistId = :pid AND type = :type")
    suspend fun imagesAt(pid: Long, type: String): Long?

    /** Saves the key only while the playlist is there: a playlist deleted during its refresh gets no key. */
    @Query(
        "INSERT OR REPLACE INTO list_sum (playlistId, type, listKey, imagesAt) SELECT id, :type, :key, :imagesAt FROM playlist WHERE id = :pid"
    )
    suspend fun save(pid: Long, type: String, key: Long, imagesAt: Long)

    @Query("DELETE FROM list_sum WHERE playlistId = :pid AND type = :type")
    suspend fun forget(pid: Long, type: String)

    @Query("DELETE FROM list_sum WHERE playlistId = :pid")
    suspend fun forgetPlaylist(pid: Long)
}
