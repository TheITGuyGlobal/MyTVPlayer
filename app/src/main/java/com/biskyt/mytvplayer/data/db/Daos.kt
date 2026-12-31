package com.biskyt.mytvplayer.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.biskyt.mytvplayer.data.VodSort
import kotlinx.coroutines.flow.Flow

/** The most `IN (…)` arguments passed in one query (Android before 12 allows 999): longer lists go in chunks. */
const val MAX_SQL_ARGS = 900

/** The playlist `:pid` is deleted (see PlaylistDao's pieces). */
private const val GONE = "NOT EXISTS (SELECT 1 FROM playlist WHERE id = :pid)"

/** The row's playlist is there: not a row that a deleted playlist left (see PlaylistRepository.clearRemains). */
private const val HAS_PLAYLIST = "playlistId IN (SELECT id FROM playlist)"

/** The own guides of playlists that are deleted (see PlaylistRepository.clearRemains). */
private const val SOURCES_OF_DELETED =
    "SELECT id FROM epg_source WHERE playlistId IS NOT NULL AND playlistId NOT IN (SELECT id FROM playlist)"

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

    // Rows belonging to a playlist, removed together when it is deleted (see PlaylistRepository.remove).

    @Query("DELETE FROM favourite WHERE playlistId = :pid")
    suspend fun deleteFavourites(pid: Long)

    @Query("DELETE FROM recent WHERE playlistId = :pid")
    suspend fun deleteRecents(pid: Long)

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

    /*
     * What a deleted playlist left (see PlaylistRepository.clearRemains). Its large tables are deleted in pieces of
     * [n] rows, each a write of its own, so that the app's other writes get their turn between them. Each returns
     * how many rows it deleted. Each deletes only while the playlist is not there ([GONE]): a backup restored meanwhile
     * can bring a playlist back with the same id, and its new rows must stay.
     */

    @Query("DELETE FROM channel WHERE rowid IN (SELECT rowid FROM channel WHERE playlistId = :pid AND $GONE LIMIT :n)")
    suspend fun deleteSomeChannels(pid: Long, n: Int): Int

    @Query("DELETE FROM category WHERE rowid IN (SELECT rowid FROM category WHERE playlistId = :pid AND $GONE LIMIT :n)")
    suspend fun deleteSomeCategories(pid: Long, n: Int): Int

    @Query(
        "DELETE FROM channel_epg_mapping WHERE rowid IN (SELECT rowid FROM channel_epg_mapping WHERE playlistId = :pid AND $GONE LIMIT :n)"
    )
    suspend fun deleteSomeMappings(pid: Long, n: Int): Int

    @Query("DELETE FROM movie WHERE rowid IN (SELECT rowid FROM movie WHERE playlistId = :pid AND $GONE LIMIT :n)")
    suspend fun deleteSomeMovies(pid: Long, n: Int): Int

    @Query("DELETE FROM series WHERE rowid IN (SELECT rowid FROM series WHERE playlistId = :pid AND $GONE LIMIT :n)")
    suspend fun deleteSomeSeries(pid: Long, n: Int): Int

    @Query("DELETE FROM episode WHERE rowid IN (SELECT rowid FROM episode WHERE playlistId = :pid AND $GONE LIMIT :n)")
    suspend fun deleteSomeEpisodes(pid: Long, n: Int): Int

    /**
     * The ids of the playlists that have rows in a large table but no playlist any more: a playlist deleted, whose
     * rows are not all deleted yet. Each table's ids are read from its index one id at a time (the next id over the
     * last), not from all its rows: a few steps for each table, whatever its size.
     */
    @Query(
        """
        WITH RECURSIVE
          channel_ids(id) AS (
            SELECT min(playlistId) FROM channel
            UNION ALL SELECT (SELECT min(playlistId) FROM channel WHERE playlistId > channel_ids.id) FROM channel_ids WHERE id IS NOT NULL
          ),
          category_ids(id) AS (
            SELECT min(playlistId) FROM category
            UNION ALL SELECT (SELECT min(playlistId) FROM category WHERE playlistId > category_ids.id) FROM category_ids WHERE id IS NOT NULL
          ),
          channel_epg_mapping_ids(id) AS (
            SELECT min(playlistId) FROM channel_epg_mapping
            UNION ALL SELECT (SELECT min(playlistId) FROM channel_epg_mapping WHERE playlistId > channel_epg_mapping_ids.id) FROM channel_epg_mapping_ids WHERE id IS NOT NULL
          ),
          movie_ids(id) AS (
            SELECT min(playlistId) FROM movie
            UNION ALL SELECT (SELECT min(playlistId) FROM movie WHERE playlistId > movie_ids.id) FROM movie_ids WHERE id IS NOT NULL
          ),
          series_ids(id) AS (
            SELECT min(playlistId) FROM series
            UNION ALL SELECT (SELECT min(playlistId) FROM series WHERE playlistId > series_ids.id) FROM series_ids WHERE id IS NOT NULL
          ),
          episode_ids(id) AS (
            SELECT min(playlistId) FROM episode
            UNION ALL SELECT (SELECT min(playlistId) FROM episode WHERE playlistId > episode_ids.id) FROM episode_ids WHERE id IS NOT NULL
          )
        SELECT id FROM (SELECT id FROM channel_ids UNION SELECT id FROM category_ids UNION SELECT id FROM channel_epg_mapping_ids UNION SELECT id FROM movie_ids UNION SELECT id FROM series_ids UNION SELECT id FROM episode_ids)
        WHERE id IS NOT NULL AND id NOT IN (SELECT id FROM playlist)
        """
    )
    suspend fun deletedWithRows(): List<Long>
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

// The picture of a watch_progress row's film or series as the lists have it now.
private const val LISTED_PICTURE =
    "(CASE WHEN kind = '$VOD_MOVIE'" +
        " THEN (SELECT m.posterUrl FROM movie m WHERE m.playlistId = watch_progress.playlistId AND m.streamId = watch_progress.itemId)" +
        " ELSE (SELECT s.coverUrl FROM series s WHERE s.playlistId = watch_progress.playlistId AND s.seriesId = watch_progress.seriesId) END)"

// The listed and the saved picture without the query, where some providers put a key that changes at each download
// (see ImageAddress).
private const val LISTED_NO_QUERY = "substr($LISTED_PICTURE, 1, instr($LISTED_PICTURE || '?', '?') - 1)"
private const val SAVED_NO_QUERY = "substr(imageUrl, 1, instr(imageUrl || '?', '?') - 1)"

/**
 * A watch_progress row for "Continue watching" (the owner, 2026-12-14). Its picture is the listed one when the saved one
 * is the same address with another key: the cache keys on the whole address, so the saved one can be a picture that
 * it does not have. In other cases the saved picture stays. For example, the provider can give an old id to another
 * title. Lists each column of WatchProgressEntity.
 */
private const val CARRY_ON_ROW =
    "SELECT playlistId, kind, itemId, positionMs, durationMs, updatedAt, title, " +
        "CASE WHEN imageUrl IS NULL OR $LISTED_NO_QUERY = $SAVED_NO_QUERY THEN COALESCE($LISTED_PICTURE, imageUrl) ELSE imageUrl END" +
        " AS imageUrl, seriesId, season, episode, episodeTitle, hasNext FROM watch_progress"

// Continue watching: not finished (or an episode with another after it), and of a series only its latest episode.
private const val P_FINISHED = "(durationMs > 0 AND positionMs >= durationMs * :finished)"
private const val CARRY_ON_LEFT = "(NOT $P_FINISHED OR hasNext)"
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
// From the favourites (a few rows), in this order (CROSS JOIN): SQLite otherwise reads each of the playlist's channels
// to look for its favourite.
private const val CHANNEL_FAVOURITE_JOIN =
    "FROM favourite f CROSS JOIN channel c ON c.playlistId = f.playlistId AND c.streamId = f.streamId WHERE f.playlistId = :pid"
private const val CHANNEL_FAVOURITES = "$CHANNEL_FAVOURITE_JOIN AND $C_OPEN"
private const val CHANNEL_FAVOURITE_ORDER = "ORDER BY f.position, c.position, c.name"

/** A channel number starting with the typed digits (channels without a number are stored as 0 and never match). */
private const val NUMBER_MATCH = "(number > 0 AND CAST(number AS TEXT) LIKE :q || '%')"

/** Contains the typed text, taken literally: callers escape it with likeArg (so "%" and "_" aren't wildcards). */
private const val LIKE_Q = "LIKE '%' || :q || '%' ESCAPE '\\'"

/** The whole text, its start, or the start of a later word in it is the searched text (LIKE: whatever the letters' case). */
private const val IS_Q = "LIKE :q ESCAPE '\\'"
private const val STARTS_Q = "LIKE :q || '%' ESCAPE '\\'"
private const val WORD_Q = "LIKE '% ' || :q || '%' ESCAPE '\\'"

/** The name of a channel as shown (see ChannelEntity.shownName): the search ranks by it. */
private const val SHOWN_NAME = "COALESCE(shortName, name)"

/**
 * How close a name is to the searched text (the owner, 2026-12-23: the closest first, "NCIS" before "NCIS Sydney"):
 * 0 for the whole name, 1 for its start, 2 for the start of a later word, else 3.
 */
private const val CHANNEL_CLOSENESS =
    "CASE WHEN $SHOWN_NAME $IS_Q THEN 0 WHEN $SHOWN_NAME $STARTS_Q THEN 1 WHEN $SHOWN_NAME $WORD_Q THEN 2 ELSE 3 END"
private const val TITLE_CLOSENESS = "CASE WHEN title $IS_Q THEN 0 WHEN title $STARTS_Q THEN 1 WHEN title $WORD_Q THEN 2 ELSE 3 END"

/** A symbol that decorates a section title (SectionTitles.FIRST_SYMBOL to LAST_SYMBOL), by its number. */
private const val IS_SYMBOL = "BETWEEN 9472 AND 10175"

/** A name without the spaces and full stops after it, as a title with symbols can have ("✦●✦GENERALE✦●✦."). */
private const val TITLE_END = "RTRIM(name, ' .')"

/**
 * Not a section title. Providers put titles among a list's channels ("##### ENTERTAINMENT #####": 1,222 of the 29,038
 * channels of the owner's provider, 2026-12-23; "✦●✦ UEFA ✦●✦" on another). They stay in the channel lists, where
 * they divide a long list, and are left out of the search results. The same rule as core's SectionTitles: two "#"
 * signs or two symbols at each end, so 4 characters at least (a shorter name, or an empty one, has no characters to
 * test: without the length, the test is NULL and the row is left out).
 */
private const val NOT_A_TITLE = """(TRIM(name) NOT LIKE '##%##' AND NOT (
    length(LTRIM($TITLE_END)) >= 4
    AND unicode(LTRIM(name)) $IS_SYMBOL AND unicode(substr(LTRIM(name), 2, 1)) $IS_SYMBOL
    AND unicode(substr($TITLE_END, -1)) $IS_SYMBOL AND unicode(substr($TITLE_END, -2, 1)) $IS_SYMBOL))"""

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

    /**
     * Search: the same match as the list filter (name, or the number's start). The first [limit]: the channel with
     * that number, then the closest names first (see closeness), each in list order.
     */
    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_SEARCHABLE AND $KIND
           AND $CHANNEL_MATCH AND $NOT_A_TITLE
           ORDER BY CASE WHEN number > 0 AND CAST(number AS TEXT) = :q THEN 0 ELSE 1 END, $CHANNEL_CLOSENESS, position, name
           LIMIT :limit"""
    )
    suspend fun search(pid: Long, q: String, limit: Int, kinds: List<Boolean>): List<ChannelEntity>

    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND hidden = 0 AND $CHANNEL_SEARCHABLE AND $KIND AND $NUMBER_MATCH
           AND $NOT_A_TITLE ORDER BY number LIMIT :limit"""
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

    // "+archiveDays": not a term for an index, so that SQLite uses the category's index, which is in the list's order.
    @Query(
        """SELECT * FROM channel WHERE playlistId = :pid AND categoryId = :cat AND hidden = 0 AND $CHANNEL_OPEN AND +archiveDays > 0 AND $KIND
           AND (:q = '' OR $CHANNEL_MATCH)
           ORDER BY position, name"""
    )
    fun pageCatchupCategory(pid: Long, cat: String, q: String, kinds: List<Boolean>): PagingSource<Int, ChannelEntity>

    @Query(
        """SELECT streamId FROM channel WHERE playlistId = :pid AND categoryId = :cat AND hidden = 0 AND $CHANNEL_OPEN AND +archiveDays > 0 AND $KIND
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

    // "+hidden": not a term for an index, so that SQLite uses the one on the number.
    @Query("SELECT * FROM channel WHERE playlistId = :pid AND number = :number AND +hidden = 0 AND $CHANNEL_OPEN AND $KIND LIMIT 1")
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

    /** Every channel of :pid, with its category's language group: to find it in another playlist (see PlaylistCopy). */
    @Query(
        """SELECT c.streamId, c.name, c.providerEpgId, g.lang FROM channel c
           LEFT JOIN category g ON g.playlistId = c.playlistId AND g.type = '$CAT_LIVE' AND g.categoryId = c.categoryId
           WHERE c.playlistId = :pid"""
    )
    suspend fun copyNames(pid: Long): List<CopyChannel>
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

/** A channel and its category's language group, to find it in another playlist (see PlaylistCopy). */
data class CopyChannel(val streamId: Long, val name: String, val providerEpgId: String?, val lang: String?)

/** A movie or series and its category's language group, to find it in another playlist (see PlaylistCopy). */
data class CopyTitle(val id: Long, val title: String, val year: Int?, val lang: String?)

/** A guide channel chosen for a channel with catch-up, and how many days its catch-up goes back. */
data class CatchupGuideChannel(val xmlId: String, val days: Int)

@Dao
interface FavouriteDao {
    @Query("SELECT streamId FROM favourite WHERE playlistId = :pid")
    fun observeIds(pid: Long): Flow<List<Long>>

    @Query("SELECT streamId FROM favourite WHERE playlistId = :pid")
    suspend fun ids(pid: Long): List<Long>

    /** :pid's favourite channels with their saved names (see PlaylistCopy.rematch). */
    @Query("SELECT * FROM favourite WHERE playlistId = :pid")
    suspend fun all(pid: Long): List<FavouriteEntity>

    /**
     * Saves each favourite's name and language group as its channel has them now: with [all], every one whose channel
     * is in the list (after a re-match); else only those that have none yet (just added, or come from a backup or another
     * TV before the list).
     */
    @Query(
        """UPDATE favourite SET
             savedName = (SELECT c.name FROM channel c WHERE c.playlistId = favourite.playlistId AND c.streamId = favourite.streamId),
             savedLang = (SELECT g.lang FROM channel c JOIN category g ON g.playlistId = c.playlistId AND g.type = '$CAT_LIVE'
                          AND g.categoryId = c.categoryId WHERE c.playlistId = favourite.playlistId AND c.streamId = favourite.streamId)
           WHERE playlistId = :pid AND (:all OR savedName IS NULL)
             AND EXISTS (SELECT 1 FROM channel c WHERE c.playlistId = favourite.playlistId AND c.streamId = favourite.streamId)"""
    )
    suspend fun fillSavedNames(pid: Long, all: Boolean = false)

    /**
     * After categories got other language groups: each favourite whose channel still has its saved name takes its
     * category's group now, so that a re-match looks for it there.
     */
    @Query(
        """UPDATE favourite SET
             savedLang = (SELECT g.lang FROM channel t JOIN category g ON g.playlistId = t.playlistId AND g.type = '$CAT_LIVE'
                          AND g.categoryId = t.categoryId WHERE t.playlistId = favourite.playlistId AND t.streamId = favourite.streamId)
           WHERE playlistId = :pid
             AND EXISTS (SELECT 1 FROM channel t WHERE t.playlistId = favourite.playlistId AND t.streamId = favourite.streamId
                         AND t.name = favourite.savedName)"""
    )
    suspend fun updateSavedLangs(pid: Long)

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
    // (Not the own guide of a deleted playlist, which is still there while its rows are deleted.)
    @Query("SELECT * FROM epg_source WHERE id NOT IN ($SOURCES_OF_DELETED) ORDER BY id")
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

    /**
     * A piece ([n] rows) of the programmes of a deleted playlist's own guide, which goes in the background. Returns how
     * many it deleted. None when the guide's playlist is there (see PlaylistDao's pieces).
     */
    @Query(
        """
        DELETE FROM programme WHERE rowid IN (
            SELECT rowid FROM programme WHERE sourceId = :sourceId AND sourceId IN ($SOURCES_OF_DELETED) LIMIT :n
        )
        """
    )
    suspend fun clearSomeProgrammes(sourceId: Long, n: Int): Int

    /** The own guides of playlists that are deleted (see PlaylistRepository.clearRemains). */
    @Query(SOURCES_OF_DELETED)
    suspend fun sourcesOfDeleted(): List<Long>

    /** The guide channels that have stored programmes, and the rows that an update did not write (see ProgrammeWriter.deleteOthers). */
    @Query("SELECT DISTINCT xmlId FROM programme WHERE sourceId = :sourceId")
    suspend fun programmeXmlIds(sourceId: Long): List<String>

    @Query("SELECT rowid FROM programme WHERE sourceId = :sourceId AND xmlId IN (:xmlIds) AND stamp != :stamp")
    suspend fun olderProgrammeRowIds(sourceId: Long, xmlIds: List<String>, stamp: Long): List<Long>

    @Query("DELETE FROM programme WHERE rowid IN (:rowIds)")
    suspend fun deleteProgrammeRows(rowIds: List<Long>)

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
     * Scans the programmes from now of each guide channel that the playlist uses, so search asks for 3+ letters. The
     * tables are read in this order (CROSS JOIN): the guide channels in use, each one time (g), their programmes from
     * now (by the key), then for a title that matches, the channels that use it. From the channels, SQLite reads a guide
     * channel's programmes again for each channel that shares it (HD, FHD and 4K copies). From the programmes, it also
     * reads the past days kept for catch-up, and the guide channels that only another playlist uses.
     */
    @Query(
        """SELECT m.streamId, COALESCE(c.shortName, c.name) AS channelName, c.logoUrl, p.startMs + m.offsetMinutes * 60000 AS startMs,
                  p.stopMs + m.offsetMinutes * 60000 AS stopMs, p.title, p.subtitle
           FROM (SELECT x.sourceId, x.xmlId, MAX(x.offsetMinutes) AS latest FROM channel_epg_mapping x
                 JOIN playlist_epg_source l ON l.playlistId = x.playlistId AND l.sourceId = x.sourceId
                 WHERE x.playlistId = :pid GROUP BY x.sourceId, x.xmlId) g
           CROSS JOIN programme p ON p.sourceId = g.sourceId AND p.xmlId = g.xmlId
             AND p.startMs > :from - g.latest * 60000 - $MAX_PROGRAMME_MS
           CROSS JOIN channel_epg_mapping m ON m.sourceId = p.sourceId AND m.xmlId = p.xmlId AND +m.playlistId = :pid
           CROSS JOIN channel c ON c.playlistId = m.playlistId AND c.streamId = m.streamId
           WHERE c.hidden = 0 AND NOT ($P_SEARCH AND $C_RESTRICTED)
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

    /** The channels tried before with no match (see EpgRepository.autoMatch). */
    @Query("SELECT streamId FROM channel_epg_mapping WHERE playlistId = :pid AND manual = 0 AND sourceId IS NULL")
    suspend fun unmatchedStreamIds(pid: Long): List<Long>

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

/**
 * A poster in a movie or series grid: only what the grid shows, so paging holds as little as possible. [rating]: the
 * provider's, out of 10 (see ratingText).
 */
data class VodCard(val id: Long, val title: String, val year: Int?, val imageUrl: String?, val rating: Double? = null)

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
    val categoryLang: String?,
    val rating: Double?
) {
    val card get() = VodCard(id, title, year, imageUrl, rating)
}

private const val MOVIE_CARD = "SELECT streamId AS id, title, year, posterUrl AS imageUrl, rating"
private const val SERIES_CARD = "SELECT seriesId AS id, title, year, coverUrl AS imageUrl, rating"

/**
 * The films ([movies]) or series of [pid], all or of the category [cat], whose title has [q] (escaped with likeArg), in
 * the order of [sort]. All the titles are read in the order of an index (see MovieEntity), so a page of 200,000 films
 * needs no sort. By rating with the lowest first, a title with no rating is left out, and equal ratings are from Z to
 * A: the index's order, read from its end.
 */
internal fun sortedCards(movies: Boolean, pid: Long, cat: String?, q: String, sort: VodSort): SupportSQLiteQuery {
    val open = (if (movies) MOVIE_OPEN else SERIES_OPEN).replace(":pid", pid.toString())
    // A category's few titles are read from its own index and sorted: "+" keeps the indexes of all the titles from
    // being chosen for their order, which would read every title of the playlist to find the category's.
    val by = if (cat == null) "" else "+"
    val where = buildString {
        append("playlistId = $pid AND $open")
        if (cat != null) append(" AND categoryId = ?")
        if (q.isNotEmpty()) append(" AND title LIKE '%' || ? || '%' ESCAPE '\\'")
        if (sort == VodSort.RATING_LOW) append(" AND ${by}rating > 0")
    }
    val order = when (sort) {
        VodSort.DEFAULT -> "position, title"
        VodSort.TITLE -> "${by}title"
        VodSort.RATING_HIGH -> "${by}rating DESC, ${by}title"
        VodSort.RATING_LOW -> "${by}rating, ${by}title DESC"
    }
    val sql = "${if (movies) MOVIE_CARD else SERIES_CARD} FROM ${if (movies) "movie" else "series"} WHERE $where ORDER BY $order"
    return SimpleSQLiteQuery(sql, listOfNotNull(cat, q.ifEmpty { null }).toTypedArray())
}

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
    /** The films of a list in the order of a [VodSort] (see [sortedCards]). */
    @RawQuery(observedEntities = [MovieEntity::class, CategoryEntity::class, ParentalEntity::class])
    fun pageMovieCards(query: SupportSQLiteQuery): PagingSource<Int, VodCard>

    @RawQuery(observedEntities = [SeriesEntity::class, CategoryEntity::class, ParentalEntity::class])
    fun pageSeriesCards(query: SupportSQLiteQuery): PagingSource<Int, VodCard>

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

    /** :pid's favourite movies or series ([kind]) with their saved names (see PlaylistCopy.rematch). */
    @Query("SELECT * FROM vod_favourite WHERE playlistId = :pid AND kind = :kind")
    suspend fun favourites(pid: Long, kind: String): List<VodFavouriteEntity>

    // As FavouriteDao.fillSavedNames, for the favourite movies and series.

    @Query(
        """UPDATE vod_favourite SET
             savedName = (SELECT t.title FROM movie t WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId),
             savedYear = (SELECT t.year FROM movie t WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId),
             savedLang = (SELECT g.lang FROM movie t JOIN category g ON g.playlistId = t.playlistId AND g.type = '$CAT_MOVIE'
                          AND g.categoryId = t.categoryId WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId)
           WHERE playlistId = :pid AND kind = '$CAT_MOVIE' AND (:all OR savedName IS NULL)
             AND EXISTS (SELECT 1 FROM movie t WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId)"""
    )
    suspend fun fillMovieNames(pid: Long, all: Boolean)

    @Query(
        """UPDATE vod_favourite SET
             savedName = (SELECT t.title FROM series t WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId),
             savedYear = (SELECT t.year FROM series t WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId),
             savedLang = (SELECT g.lang FROM series t JOIN category g ON g.playlistId = t.playlistId AND g.type = '$CAT_SERIES'
                          AND g.categoryId = t.categoryId WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId)
           WHERE playlistId = :pid AND kind = '$CAT_SERIES' AND (:all OR savedName IS NULL)
             AND EXISTS (SELECT 1 FROM series t WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId)"""
    )
    suspend fun fillSeriesNames(pid: Long, all: Boolean)

    // As FavouriteDao.updateSavedLangs, for the favourite movies and series.

    @Query(
        """UPDATE vod_favourite SET
             savedLang = (SELECT g.lang FROM movie t JOIN category g ON g.playlistId = t.playlistId AND g.type = '$CAT_MOVIE'
                          AND g.categoryId = t.categoryId WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId)
           WHERE playlistId = :pid AND kind = '$CAT_MOVIE'
             AND EXISTS (SELECT 1 FROM movie t WHERE t.playlistId = vod_favourite.playlistId AND t.streamId = vod_favourite.itemId
                         AND t.title = vod_favourite.savedName)"""
    )
    suspend fun updateMovieLangs(pid: Long)

    @Query(
        """UPDATE vod_favourite SET
             savedLang = (SELECT g.lang FROM series t JOIN category g ON g.playlistId = t.playlistId AND g.type = '$CAT_SERIES'
                          AND g.categoryId = t.categoryId WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId)
           WHERE playlistId = :pid AND kind = '$CAT_SERIES'
             AND EXISTS (SELECT 1 FROM series t WHERE t.playlistId = vod_favourite.playlistId AND t.seriesId = vod_favourite.itemId
                         AND t.title = vod_favourite.savedName)"""
    )
    suspend fun updateSeriesLangs(pid: Long)

    @Transaction
    suspend fun fillSavedNames(pid: Long, all: Boolean = false) {
        fillMovieNames(pid, all)
        fillSeriesNames(pid, all)
    }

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

    // The titles first: every one is tested, and the closest are kept (see TITLE_CLOSENESS), from the index on the
    // title alone, which is much smaller than the table. Then the film and the category of each one found.
    @Query(
        """SELECT m.streamId AS id, m.title, m.year, m.posterUrl AS imageUrl, c.name AS category, c.lang AS categoryLang, m.rating FROM (
             SELECT rowid AS found, $TITLE_CLOSENESS AS closeness FROM movie
             WHERE playlistId = :pid AND NOT ($P_SEARCH AND $MOVIE_RESTRICTED) AND title $LIKE_Q
             ORDER BY closeness, title LIMIT :limit
           ) h CROSS JOIN movie m ON m.rowid = h.found
           LEFT JOIN category c ON c.playlistId = :pid AND c.type = '$CAT_MOVIE' AND c.categoryId = m.categoryId
           ORDER BY h.closeness, m.title"""
    )
    suspend fun searchMovies(pid: Long, q: String, limit: Int): List<VodHit>

    @Query(
        """SELECT s.seriesId AS id, s.title, s.year, s.coverUrl AS imageUrl, c.name AS category, c.lang AS categoryLang, s.rating FROM (
             SELECT rowid AS found, $TITLE_CLOSENESS AS closeness FROM series
             WHERE playlistId = :pid AND NOT ($P_SEARCH AND $SERIES_RESTRICTED) AND title $LIKE_Q
             ORDER BY closeness, title LIMIT :limit
           ) h CROSS JOIN series s ON s.rowid = h.found
           LEFT JOIN category c ON c.playlistId = :pid AND c.type = '$CAT_SERIES' AND c.categoryId = s.categoryId
           ORDER BY h.closeness, s.title"""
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

    // Every movie or series of :pid with its category's language group, to find it in another playlist (see PlaylistCopy).

    @Query(
        """SELECT m.streamId AS id, m.title, m.year, g.lang FROM movie m
           LEFT JOIN category g ON g.playlistId = m.playlistId AND g.type = '$CAT_MOVIE' AND g.categoryId = m.categoryId
           WHERE m.playlistId = :pid"""
    )
    suspend fun copyMovies(pid: Long): List<CopyTitle>

    @Query(
        """SELECT s.seriesId AS id, s.title, s.year, g.lang FROM series s
           LEFT JOIN category g ON g.playlistId = s.playlistId AND g.type = '$CAT_SERIES' AND g.categoryId = s.categoryId
           WHERE s.playlistId = :pid"""
    )
    suspend fun copySeries(pid: Long): List<CopyTitle>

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

    /** All of :pid's progress, oldest first: copied in that order, so the newest is newest in the copy too. */
    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid ORDER BY updatedAt")
    suspend fun progressOf(pid: Long): List<WatchProgressEntity>

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = 'episode' AND seriesId = :seriesId")
    fun observeSeriesProgress(pid: Long, seriesId: Long): Flow<List<WatchProgressEntity>>

    @Query("SELECT * FROM watch_progress WHERE playlistId = :pid AND kind = 'movie' AND itemId = :id")
    fun observeMovieProgress(pid: Long, id: Long): Flow<WatchProgressEntity?>

    /**
     * "Continue watching", newest first: unfinished movies, and per series its most recent episode, unless that was
     * finished and the last one. [finished] is [WatchProgressEntity.FINISHED_FRACTION].
     */
    @Query(
        "$CARRY_ON_ROW WHERE playlistId = :pid AND NOT ($P_CARRY_ON AND ($PROGRESS_RESTRICTED))" +
            " AND $CARRY_ON_LEFT AND $CARRY_ON_LATEST ORDER BY updatedAt DESC LIMIT :limit"
    )
    fun observeCarryOn(pid: Long, limit: Int, finished: Double): Flow<List<WatchProgressEntity>>

    /** [observeCarryOn] for the TV's home screen: never a restricted film or series, locked or not (see LauncherSync). */
    @Query(
        "$CARRY_ON_ROW WHERE playlistId = :pid AND NOT ($PROGRESS_RESTRICTED)" +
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

/**
 * A series in the watch list that is to be looked at (see NewEpisodeDao.due): its [modified] time now, when the user added
 * it to the watch list ([followedAt], in milliseconds), and what is known.
 */
data class DueSeries(
    val seriesId: Long,
    val modified: Long,
    val followedAt: Long,
    @Embedded(prefix = "k_") val known: FollowedSeriesEntity?
)

/** A series with a new episode, for its card: the most recent one that is not watched, and when it was added. */
data class NewEpisodeCard(@Embedded val series: VodCard, val season: Int, val number: Int, val addedAt: Long)

/** The new episode named n has not been watched. */
private const val N_UNWATCHED =
    "NOT EXISTS (SELECT 1 FROM watch_progress w WHERE w.playlistId = n.playlistId AND w.kind = '$VOD_EPISODE'" +
        " AND w.itemId = n.episodeId AND w.durationMs > 0 AND w.positionMs >= w.durationMs * :finished)"

/**
 * The series in the watch list with new episodes of :pid (n the episode, s the series), each with its episodes that are
 * not watched. From the new episodes (a few rows), in this order (CROSS JOIN), not from the playlist's series.
 */
private const val NEW_EPISODE_JOIN =
    "FROM new_episode n CROSS JOIN vod_favourite f ON f.playlistId = n.playlistId AND f.kind = '$CAT_SERIES' AND f.itemId = n.seriesId" +
        " CROSS JOIN series s ON s.playlistId = n.playlistId AND s.seriesId = n.seriesId WHERE n.playlistId = :pid AND $N_UNWATCHED"

/** Of each series only the last one, the series with the most recent first. SQLite takes the other columns from the row with the MAX. */
private const val NEW_EPISODE_CARD =
    "SELECT id, title, year, imageUrl, rating, season, number, addedAt FROM (" +
        "SELECT s.seriesId AS id, s.title, s.year, s.coverUrl AS imageUrl, s.rating, n.season, n.number, n.addedAt," +
        " MAX(n.season * 10000000000 + n.number) AS place $NEW_EPISODE_JOIN"
private const val NEW_EPISODE_ORDER = "GROUP BY n.seriesId) WHERE addedAt >= :since ORDER BY addedAt DESC, title LIMIT :limit"

/** The new episodes of the series in the watch list (see data/NewEpisodes.kt). [finished]: [WatchProgressEntity.FINISHED_FRACTION]. */
@Dao
interface NewEpisodeDao {
    /**
     * The series in the watch list to look at: those that the provider changed since the last look first, then those
     * never looked at. In no fixed order otherwise, so that some that always fail do not keep the others waiting for
     * ever. An M3U playlist gives no times, but has its episodes here: one after the last known is a change.
     */
    @Query(
        """SELECT s.seriesId, s.lastModified AS modified, f.addedAt AS followedAt,
                  k.playlistId AS k_playlistId, k.seriesId AS k_seriesId, k.seen AS k_seen,
                  k.added AS k_added, k.season AS k_season, k.number AS k_number
           FROM vod_favourite f CROSS JOIN series s ON s.playlistId = f.playlistId AND s.seriesId = f.itemId
           LEFT JOIN followed_series k ON k.playlistId = f.playlistId AND k.seriesId = f.itemId
           WHERE f.playlistId = :pid AND f.kind = '$CAT_SERIES' AND (k.seen IS NULL OR k.seen != s.lastModified
             OR EXISTS (SELECT 1 FROM episode e WHERE e.playlistId = f.playlistId AND e.seriesId = f.itemId
                        AND (e.season > k.season OR e.season = k.season AND e.number > k.number)))
           ORDER BY k.seen IS NULL, RANDOM()"""
    )
    suspend fun due(pid: Long): List<DueSeries>

    @Upsert
    suspend fun follow(s: FollowedSeriesEntity)

    @Query("SELECT * FROM new_episode WHERE playlistId = :pid AND seriesId = :seriesId")
    suspend fun of(pid: Long, seriesId: Long): List<NewEpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(episodes: List<NewEpisodeEntity>)

    @Query("DELETE FROM new_episode WHERE playlistId = :pid AND seriesId = :seriesId")
    suspend fun delete(pid: Long, seriesId: Long)

    /** Home's row: at most [limit] series, whose episode was added at [since] or later. */
    @Query("$NEW_EPISODE_CARD AND $S_OPEN $NEW_EPISODE_ORDER")
    fun observe(pid: Long, since: Long, limit: Int, finished: Double): Flow<List<NewEpisodeCard>>

    /** [observe] for the TV's home screen: never a restricted series, locked or not (see LauncherSync). */
    @Query("$NEW_EPISODE_CARD AND NOT $S_RESTRICTED $NEW_EPISODE_ORDER")
    fun observeLauncher(pid: Long, since: Long, limit: Int, finished: Double): Flow<List<NewEpisodeCard>>

    /**
     * The series in the watch list that the user finished, and that have a new episode after the one watched last: they
     * are to come back to "Continue watching". One that has another episode to go on with already is not among them.
     */
    @Query(
        """SELECT DISTINCT n.seriesId $NEW_EPISODE_JOIN AND EXISTS (
             SELECT 1 FROM watch_progress l WHERE l.playlistId = n.playlistId AND l.seriesId = n.seriesId AND l.hasNext = 0
             AND l.durationMs > 0 AND l.positionMs >= l.durationMs * :finished
             AND l.updatedAt = (SELECT MAX(x.updatedAt) FROM watch_progress x WHERE x.playlistId = n.playlistId AND x.seriesId = n.seriesId)
             AND (n.season > l.season OR n.season = l.season AND n.number > l.episode))"""
    )
    suspend fun toContinue(pid: Long, finished: Double): List<Long>

    // What is not needed any more: rows of series taken out of the watch list, and episodes watched (else they come back
    // when their progress goes, see trimProgress). A deleted playlist's go with it (their foreign key).

    @Query(
        "DELETE FROM followed_series WHERE playlistId = :pid AND seriesId NOT IN" +
            " (SELECT itemId FROM vod_favourite WHERE playlistId = :pid AND kind = '$CAT_SERIES')"
    )
    suspend fun forgetOthers(pid: Long)

    @Query(
        "DELETE FROM new_episode WHERE playlistId = :pid AND (seriesId NOT IN" +
            " (SELECT itemId FROM vod_favourite WHERE playlistId = :pid AND kind = '$CAT_SERIES')" +
            " OR episodeId IN (SELECT itemId FROM watch_progress WHERE playlistId = :pid AND kind = '$VOD_EPISODE'" +
            " AND $P_FINISHED))"
    )
    suspend fun deleteDone(pid: Long, finished: Double)

    @Transaction
    suspend fun prune(pid: Long, finished: Double) {
        forgetOthers(pid)
        deleteDone(pid, finished)
    }

    @Query("DELETE FROM followed_series WHERE playlistId = :pid")
    suspend fun forgetSeries(pid: Long)

    @Query("DELETE FROM new_episode WHERE playlistId = :pid")
    suspend fun forgetEpisodes(pid: Long)

    @Query("DELETE FROM followed_series WHERE playlistId = :pid AND seriesId = :seriesId")
    suspend fun forgetSeries(pid: Long, seriesId: Long)

    /** The series left the watch list: added again, it starts afresh. */
    @Transaction
    suspend fun unfollow(pid: Long, seriesId: Long) {
        forgetSeries(pid, seriesId)
        delete(pid, seriesId)
    }

    /** Nothing is known of [pid]'s series any more: its ids can be other series'. */
    @Transaction
    suspend fun forget(pid: Long) {
        forgetSeries(pid)
        forgetEpisodes(pid)
    }
}

/** Everything a backup holds (see BackupRepository), read and replaced as a whole. */
@Dao
interface BackupDao {
    // What a deleted playlist left is not in a backup (its rows are deleted in the background): [HAS_PLAYLIST].
    @Query("SELECT * FROM category WHERE $HAS_PLAYLIST")
    suspend fun categories(): List<CategoryEntity>

    /** Only channels the user hid or moved: the next sync keeps these choices and fills in the rest. */
    @Query("SELECT * FROM channel WHERE (hidden = 1 OR sortOrder IS NOT NULL) AND $HAS_PLAYLIST")
    suspend fun channelChoices(): List<ChannelEntity>

    @Query("SELECT * FROM favourite")
    suspend fun favourites(): List<FavouriteEntity>

    @Query("SELECT * FROM vod_favourite")
    suspend fun vodFavourites(): List<VodFavouriteEntity>

    /** For older versions, which read [EpgSourceEntity.enabled]: on if any playlist uses it. */
    @Query(
        """SELECT id, name, url, playlistId, EXISTS (SELECT 1 FROM playlist_epg_source l WHERE l.sourceId = s.id) AS enabled,
                  lastImportAt, channelCount, lastError, programmesUntil
           FROM epg_source s WHERE s.id NOT IN ($SOURCES_OF_DELETED) ORDER BY id"""
    )
    suspend fun epgSources(): List<EpgSourceEntity>

    @Query("SELECT * FROM playlist_epg_source WHERE sourceId NOT IN ($SOURCES_OF_DELETED)")
    suspend fun guideLinks(): List<PlaylistEpgSourceEntity>

    /** Automatic matches are worked out again on the next guide update. */
    @Query("SELECT * FROM channel_epg_mapping WHERE manual = 1 AND $HAS_PLAYLIST AND sourceId NOT IN ($SOURCES_OF_DELETED)")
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

    @Query("SELECT * FROM sync_choice WHERE playlistId = :pid AND kind = :kind")
    suspend fun ofPlaylist(pid: Long, kind: String): List<SyncChoiceEntity>

    @Query("SELECT * FROM sync_choice WHERE kind = :kind")
    suspend fun ofKind(kind: String): List<SyncChoiceEntity>

    @Query("DELETE FROM sync_choice WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    suspend fun deleteItem(pid: Long, kind: String, id: String)

    /** The value of one item's choice, as it changes (on this TV, or from another one). */
    @Query("SELECT value FROM sync_choice WHERE playlistId = :pid AND kind = :kind AND itemId = :id")
    fun observeValue(pid: Long, kind: String, id: String): Flow<String?>

    /**
     * Whether the user made any choice of [kind] in a playlist, later than [after], or the playlist has a row of the kind
     * [restored] (see CategoryStore.userChose).
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM sync_choice WHERE playlistId = :pid AND kind = :kind AND at > :after) " +
            "OR EXISTS (SELECT 1 FROM sync_choice WHERE playlistId = 0 AND kind = :restored AND itemId = CAST(:pid AS TEXT))"
    )
    suspend fun chosen(pid: Long, kind: String, after: Long, restored: String): Boolean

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
            "CASE included WHEN 1 THEN :on ELSE :off END, :at FROM category"
    )
    suspend fun seedIncluded(prefix: String, on: String, off: String, at: Long)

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
