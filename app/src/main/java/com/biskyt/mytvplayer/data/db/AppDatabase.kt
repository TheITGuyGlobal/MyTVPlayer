package com.biskyt.mytvplayer.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.biskyt.mytvplayer.core.epg.CategoryLanguageDetector

@Database(
    version = 23,
    exportSchema = true,
    // 2: M3U playlists (playlist.kind; channel.streamUrl/userAgent/referrer).
    // 3: movies and series (category.type; movie, series, watch_progress, vod_favourite).
    // 4: what a programme is (programme.kind, season, episode).
    // 5: an index for catch-up channels.
    // 6: M3U movies and series (playlist.moviesUrl/seriesUrl/vodFeedHash; movie.streamUrl; episode) and catch-up
    //    (channel.catchupType/catchupSource).
    // 7: the user's order of favourites (favourite.position, vod_favourite.position).
    // 8: guides switched on per playlist (playlist_epg_source; see MIGRATION_7_8).
    // 9: when each guide's programmes end (epg_source.programmesUntil).
    // 10: parental controls (category.restricted, adult categories restricted; parental).
    // 11: progress this TV forgot, for the sync between TVs (sync_tombstone).
    // 12: a proxy for each playlist (playlist.proxyType, proxyHost, proxyPort, proxyUsername, proxyPassword).
    // 13: the user's choices, with when each last changed, for the sync between TVs (sync_choice).
    // 15: radio stations (channel.radio).
    // 16: the key of each Xtream list that a playlist's last refresh wrote (list_sum).
    // 17: no syncStamp in channel, movie, series and episode (see DropSyncStamp).
    // 18: when a list last wrote its new image keys (list_sum.imagesAt; see XtreamLists.images).
    // 19: channels' short names (channel.shortName; see ShortChannelNames).
    // 20: each favourite's name and language group, and a film's or series' year, to find it again when a provider's
    //     ids change (favourite.savedName/savedLang, vod_favourite.savedName/savedYear/savedLang; see MIGRATION_19_20).
    // 21: indexes for the film and series grids sorted by title or by rating (see VodSort).
    // 22: what to add to the provider's clock in catch-up (playlist.catchupShiftMin).
    // 23: the new episodes of the series in the watch list (followed_series, new_episode).
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10, spec = AppDatabase.RestrictAdult::class),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17, spec = AppDatabase.DropSyncStamp::class),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 20, to = 21),
        AutoMigration(from = 21, to = 22),
        AutoMigration(from = 22, to = 23)
    ],
    entities = [
        PlaylistEntity::class, CategoryEntity::class, ChannelEntity::class, FavouriteEntity::class, RecentEntity::class,
        EpgSourceEntity::class, EpgChannelEntity::class, ProgrammeEntity::class, ChannelEpgMappingEntity::class,
        MovieEntity::class, SeriesEntity::class, EpisodeEntity::class, WatchProgressEntity::class, VodFavouriteEntity::class,
        PlaylistEpgSourceEntity::class, ParentalEntity::class, SyncTombstoneEntity::class,
        SyncChoiceEntity::class, ListSumEntity::class, FollowedSeriesEntity::class, NewEpisodeEntity::class
    ]
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun categories(): CategoryDao
    abstract fun channels(): ChannelDao
    abstract fun favourites(): FavouriteDao
    abstract fun epg(): EpgDao
    abstract fun vod(): VodDao
    abstract fun backup(): BackupDao
    abstract fun parental(): ParentalDao
    abstract fun choices(): SyncChoiceDao
    abstract fun listSums(): ListSumDao
    abstract fun newEpisodes(): NewEpisodeDao

    /** Version 10: the adult categories that are already stored start restricted, as new ones do. */
    class RestrictAdult : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE category SET restricted = 1 WHERE lang = '${CategoryLanguageDetector.ADULT}'")
        }
    }

    /**
     * Version 17: the time of the last refresh that wrote each row is not kept any more (see RowSync). SQLite before 3.35
     * (Android 7.1 has 3.9.2) cannot drop a column, so Room makes each table again: it makes a new table, copies the
     * rows, drops the old table, renames the new one and makes the indexes again.
     */
    @DeleteColumn(tableName = "channel", columnName = "syncStamp")
    @DeleteColumn(tableName = "movie", columnName = "syncStamp")
    @DeleteColumn(tableName = "series", columnName = "syncStamp")
    @DeleteColumn(tableName = "episode", columnName = "syncStamp")
    class DropSyncStamp : AutoMigrationSpec

    /**
     * Gives space back to the system after large deletes (old programmes, removed playlists). SQLite never shrinks the
     * file on its own; this only runs VACUUM when at least a quarter of the file is free pages, so it is usually a no-op.
     */
    fun compactIfWorthwhile() {
        val db = openHelper.writableDatabase
        val pages = db.query("PRAGMA page_count").use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val free = db.query("PRAGMA freelist_count").use { if (it.moveToFirst()) it.getLong(0) else 0L }
        if (pages > 0 && free * 4 >= pages) db.execSQL("VACUUM")
    }

    /**
     * Empties every table in the current transaction (unlike clearAllTables, which can't run inside one). Room's
     * change tracking uses triggers, so open lists still update.
     */
    fun clearEveryTable() {
        val db = openHelper.writableDatabase
        val tables = db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                // The parental controls row is the app's state, not backed-up data: kept.
                "AND name NOT IN ('android_metadata', 'room_master_table', 'parental')"
        ).use { c ->
            List(c.count) {
                c.moveToNext()
                c.getString(0)
            }
        }
        tables.forEach { db.execSQL("DELETE FROM `$it`") }
    }

    companion object {
        fun create(context: Context): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "mytvplayer.db")
            // Write-ahead logging lets the list read while a background sync writes.
            .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(MIGRATION_7_8, MIGRATION_19_20)
            .build()

        /**
         * Each favourite's name and language group, and a film's or series' year, from the lists as they are now (the
         * owner, 2026-12-13): so that "Re-match favourites and watch status" can find it again after the provider's ids
         * change. Later favourites save theirs when they are added.
         */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `favourite` ADD COLUMN `savedName` TEXT")
                db.execSQL("ALTER TABLE `favourite` ADD COLUMN `savedLang` TEXT")
                db.execSQL("ALTER TABLE `vod_favourite` ADD COLUMN `savedName` TEXT")
                db.execSQL("ALTER TABLE `vod_favourite` ADD COLUMN `savedYear` INTEGER")
                db.execSQL("ALTER TABLE `vod_favourite` ADD COLUMN `savedLang` TEXT")
                db.execSQL(FILL_CHANNEL_NAMES)
                db.execSQL(FILL_VOD_NAMES.replace("TABLE", "movie").replace("ID", "streamId").replace("TYPE", "movie"))
                db.execSQL(FILL_VOD_NAMES.replace("TABLE", "series").replace("ID", "seriesId").replace("TYPE", "series"))
            }
        }

        private const val FILL_CHANNEL_NAMES =
            "UPDATE favourite SET " +
                "savedName = (SELECT c.name FROM channel c " +
                "WHERE c.playlistId = favourite.playlistId AND c.streamId = favourite.streamId), " +
                "savedLang = (SELECT g.lang FROM channel c JOIN category g ON g.playlistId = c.playlistId AND g.type = 'live' " +
                "AND g.categoryId = c.categoryId WHERE c.playlistId = favourite.playlistId AND c.streamId = favourite.streamId)"

        private const val FILL_VOD_NAMES =
            "UPDATE vod_favourite SET " +
                "savedName = (SELECT t.title FROM TABLE t " +
                "WHERE t.playlistId = vod_favourite.playlistId AND t.ID = vod_favourite.itemId), " +
                "savedYear = (SELECT t.year FROM TABLE t WHERE t.playlistId = vod_favourite.playlistId AND t.ID = vod_favourite.itemId), " +
                "savedLang = (SELECT g.lang FROM TABLE t JOIN category g ON g.playlistId = t.playlistId AND g.type = 'TYPE' " +
                "AND g.categoryId = t.categoryId WHERE t.playlistId = vod_favourite.playlistId AND t.ID = vod_favourite.itemId) " +
                "WHERE kind = 'TYPE'"

        /**
         * Guides switched on per playlist. Each guide that was on stays on where it was used: a provider's own guide for
         * its playlist, any other for every playlist.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_epg_source` (`playlistId` INTEGER NOT NULL, `sourceId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`playlistId`, `sourceId`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_epg_source_sourceId` ON `playlist_epg_source` (`sourceId`)")
                db.execSQL(
                    """INSERT OR IGNORE INTO playlist_epg_source (playlistId, sourceId)
                       SELECT p.id, s.id FROM epg_source s JOIN playlist p ON s.playlistId IS NULL OR p.id = s.playlistId
                       WHERE s.enabled = 1"""
                )
            }
        }
    }
}
