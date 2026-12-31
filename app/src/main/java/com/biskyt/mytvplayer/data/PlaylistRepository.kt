package com.biskyt.mytvplayer.data

import android.util.Log
import androidx.room.withTransaction
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.epg.ShortChannelNames
import com.biskyt.mytvplayer.core.m3u.M3uCatchup
import com.biskyt.mytvplayer.core.m3u.M3uParser
import com.biskyt.mytvplayer.core.net.IpLookup
import com.biskyt.mytvplayer.core.net.ProxyCheck
import com.biskyt.mytvplayer.core.net.ProxyClients
import com.biskyt.mytvplayer.core.net.ProxySettings
import com.biskyt.mytvplayer.core.net.ServerReply
import com.biskyt.mytvplayer.core.xtream.XtreamAccount
import com.biskyt.mytvplayer.core.xtream.XtreamCategory
import com.biskyt.mytvplayer.core.xtream.XtreamClient
import com.biskyt.mytvplayer.core.xtream.XtreamCredentials
import com.biskyt.mytvplayer.core.xtream.XtreamException
import com.biskyt.mytvplayer.core.xtream.XtreamList
import com.biskyt.mytvplayer.core.xtream.XtreamLiveStream
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CategoryEntity
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.ChannelPrefs
import com.biskyt.mytvplayer.data.db.KIND_M3U
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.proxy
import com.biskyt.mytvplayer.data.db.withProxy
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

/** Playlists (Xtream accounts and M3U playlists) and downloading their channel lists. */
class PlaylistRepository(
    private val db: AppDatabase,
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    private val epg: EpgRepository,
    /** Where M3U playlists are downloaded to while being read (deleted afterwards). */
    private val workDir: File,
    private val categoryStore: CategoryStore,
    /** One client for each playlist proxy (see PlaylistEntity.proxy), shared with the guides and the player. */
    val proxies: ProxyClients = ProxyClients(http),
    /** The limit of downloads from each server (see ServerSlots). */
    private val serverSlots: ServerSlots = ServerSlots(),
    /** Notes the user's changes to the playlists, for the sync between TVs. */
    private val log: PlaylistLog = PlaylistLog(db),
) {
    private val playlists = db.playlists()
    private val categories = db.categories()
    private val channels = db.channels()

    /** Reads an Xtream refresh's lists, only those that changed since the last refresh. */
    val lists = XtreamLists(categoryStore, db.listSums(), workDir, ::prepareWorkDir)

    fun observePlaylists(): Flow<List<PlaylistEntity>> = playlists.observeAll()

    /** The playlist in use: the one chosen in Settings, or else the first (none: null). */
    fun observeActive(): Flow<PlaylistEntity?> = combine(settings.settings, playlists.observeAll()) { s, all ->
        all.firstOrNull { it.id == s.activePlaylistId } ?: all.firstOrNull()
    }.distinctUntilChanged()

    suspend fun get(id: Long): PlaylistEntity? = playlists.get(id)

    /** An update of [id] did not run, or was cut short: it is due the next time that the playlist is used. */
    suspend fun setDue(id: Long) = playlists.setLastSync(id, 0)

    suspend fun allIds(): List<Long> = playlists.all().map { it.id }

    fun client(p: PlaylistEntity) = client(p.server, p.username, p.password, p.proxy)

    private fun client(server: String, username: String, password: String, proxy: ProxySettings?) =
        XtreamClient(proxies.forProxy(proxy), XtreamCredentials(server, username, password))

    /**
     * Checks [proxy]: the public address without it and through it (ipinfo.io). The proxy works when the second one
     * answers with another address.
     */
    suspend fun checkProxy(proxy: ProxySettings): ProxyCheck =
        ProxyCheck.run({ IpLookup(fresh(http)).lookup() }, { IpLookup(fresh(proxies.through(proxy))).lookup() })

    /**
     * No pooled connection: one opened before a VPN started would still show the address without it. A limit for the
     * whole call, as for the external IP: a server that answers very slowly fails after it.
     */
    private fun fresh(client: OkHttpClient) = client.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .callTimeout(CHECK_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    /**
     * Reads the account's expiry date and connection limit, from an Xtream login or from an Xtream panel's M3U link
     * (`…/get.php?username=…&password=…`). Optional: if it fails, what was known is kept.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // any failure (network, odd answers) leaves it as it was
    private suspend fun refreshAccount(p: PlaylistEntity) {
        // A plain M3U link has no account (e.g. one that used to be a provider's link): nothing to show.
        if (accountClient(p) == null) return playlists.setAccount(p.id, null, null)
        val account = account(p) ?: return
        playlists.setAccount(p.id, account.expiresAtEpochSec, account.maxConnections)
    }

    /** The client of [p]'s provider account, or null for a plain M3U link. */
    private fun accountClient(p: PlaylistEntity) = if (p.isM3u) {
        xtreamLoginIn(p.server)?.let { (server, user, pass) -> client(server, user, pass, p.proxy) }
    } else {
        client(p)
    }

    /**
     * [p]'s provider account now: the connections it allows, and how many are open on all devices. Null for a plain
     * M3U link, or when the provider does not answer.
     */
    suspend fun account(p: PlaylistEntity): XtreamAccount? = try {
        accountClient(p)?.account()
    } catch (e: CancellationException) {
        throw e
    } catch (ignored: Exception) {
        null // no answer: the page shows what was stored
    }

    /** Checks the login works; throws XtreamException with a readable message otherwise. */
    suspend fun testLogin(server: String, username: String, password: String, proxy: ProxySettings? = null) {
        val active = withUserXtreamErrors { client(server, username, password, proxy).account().active }
        if (!active) throw XtreamException(appString(R.string.data_account_inactive))
    }

    /**
     * Saves a new playlist and makes it the active one. Everything that can fail (login, category download) happens
     * before anything is written, so a failed attempt leaves nothing behind.
     */
    suspend fun add(name: String, server: String, username: String, password: String, proxy: ProxySettings? = null): Long {
        val c = client(server.trim(), username.trim(), password, proxy)
        val active = withUserXtreamErrors { c.account().active }
        if (!active) throw XtreamException(appString(R.string.data_account_inactive))
        val remote = withUserXtreamErrors { c.liveCategories() }
        val id =
            insertAndActivate(
                PlaylistEntity(name = name, server = server.trim(), username = username.trim(), password = password).withProxy(proxy),
                remote
            )
        // Movie and series categories too, so they can be chosen before the first download. Providers without them
        // (or with a broken list) get them on a later sync.
        runCatching { categoryStore.store(id, CAT_MOVIE, c.movieCategories()) }
        runCatching { categoryStore.store(id, CAT_SERIES, c.seriesCategories()) }
        return id
    }

    /**
     * Saves a new M3U playlist (after checking it can be downloaded and read) and makes it the active one, with
     * optional movie and series playlists. A provider's M3U link (`…/get.php?username=…`) is added as its login
     * instead, which brings the provider's movies, series and catch-up; if the panel won't answer logins, as a playlist.
     */
    suspend fun addM3u(
        name: String,
        url: String,
        moviesUrl: String? = null,
        seriesUrl: String? = null,
        proxy: ProxySettings? = null,
    ): Long {
        // Only a plain link, with no movie or series playlists of its own: one asking for another stream format or
        // a selection of channels stays the playlist it is, as before.
        val plainLink = moviesUrl.isNullOrBlank() && seriesUrl.isNullOrBlank() && isPlainPanelLink(url)
        if (plainLink) {
            xtreamLoginIn(url)?.let { (server, user, pass) ->
                try {
                    return add(name, server, user, pass, proxy)
                } catch (_: IOException) {
                    // Not every panel answers logins as well as playlists: carry on with the playlist.
                }
            }
        }
        val remote = withM3u(url.trim(), proxy = proxy) { file -> m3uGroups(file) }
        val p = PlaylistEntity(
            name = name,
            kind = KIND_M3U,
            server = url.trim(),
            username = "",
            password = "",
            moviesUrl = moviesUrl?.trim()?.ifEmpty { null },
            seriesUrl = seriesUrl?.trim()?.ifEmpty { null }
        ).withProxy(proxy)
        return insertAndActivate(p, remote)
    }

    private suspend fun insertAndActivate(p: PlaylistEntity, remote: List<XtreamCategory>): Long {
        val id = db.withTransaction {
            playlists.insert(
                p.copy(
                    name = p.name.ifBlank { appString(R.string.data_playlist_default_name) }
                )
            ).also { categoryStore.store(it, CAT_LIVE, remote, groupByName = p.isM3u) }
        }
        settings.update { it.copy(activePlaylistId = id) }
        log.added(id)
        return id
    }

    /**
     * A playlist from another TV is here now, as [id]. That TV checked it: nothing is asked of the user, and no answer
     * is needed now. It is the active one only when this TV has no other. Its categories come first when they can, so
     * that the other TV's ticks count before its lists download.
     */
    suspend fun addedSynced(id: Long) {
        if (playlists.get(settings.current().activePlaylistId) == null) settings.update { it.copy(activePlaylistId = id) }
        val p = playlists.get(id) ?: return
        try {
            refreshCategories(id)
            if (!p.isM3u) {
                categoryStore.store(id, CAT_MOVIE, client(p).movieCategories())
                categoryStore.store(id, CAT_SERIES, client(p).seriesCategories())
            }
        } catch (e: IOException) {
            // (Not the error itself: its text can hold the address, with the login.)
            Log.i("Playlists", "No categories yet for a playlist from another TV: ${e.javaClass.simpleName}")
        }
    }

    /** Saves [p] as another TV changed it. Returns whether its server, login, addresses or proxy are others now. */
    suspend fun updateSynced(p: PlaylistEntity): Boolean {
        val old = playlists.get(p.id) ?: return false
        val moved = moved(old, p)
        if (moved) settings.forgetProvider(p.id)
        store(p, moved)
        return moved || old.moviesUrl != p.moviesUrl || old.seriesUrl != p.seriesUrl
    }

    /** Checks an M3U URL can be downloaded and looks like a playlist, reading only its first line. */
    suspend fun testM3u(url: String, proxy: ProxySettings? = null) = withContext(Dispatchers.IO) {
        fetch(url.trim(), proxy) { body -> checkPlaylist(body.charStream().buffered()) }
    }

    /** Checks a playlist's address (M3U) or login (Xtream) works; throws XtreamException with a readable message. */
    suspend fun testConnection(m3u: Boolean, server: String, username: String, password: String, proxy: ProxySettings? = null) =
        if (m3u) testM3u(server, proxy) else testLogin(server, username, password, proxy)

    suspend fun update(p: PlaylistEntity) {
        val old = playlists.get(p.id)
        val moved = old != null && moved(old, p)
        if (moved) {
            testConnection(p.isM3u, p.server, p.username, p.password, p.proxy)
            // Perhaps another provider now: what the old one fell back to may not apply.
            settings.forgetProvider(p.id)
        }
        if (old == null) return store(p, moved)
        // The connection test takes a while: a sync can have changed, or deleted, the playlist meanwhile.
        db.withTransaction {
            val now = playlists.get(p.id) ?: return@withTransaction
            val new = now.with(old.details().changed(p.details(), now.details()))
            store(new, moved)
            log.edited(now, new)
        }
    }

    private fun moved(old: PlaylistEntity, p: PlaylistEntity) =
        old.server != p.server || old.username != p.username || old.password != p.password || old.proxy != p.proxy

    private suspend fun store(p: PlaylistEntity, moved: Boolean) = db.withTransaction {
        // Another provider or login: the next refresh reads every list.
        if (moved) {
            db.listSums().forgetPlaylist(p.id)
            db.newEpisodes().forget(p.id)
        }
        playlists.upsert(if (moved) p.copy(lastSyncAt = 0) else p)
    }

    /**
     * Hides a category, as unticking it in Settings › Categories does: its channels (or titles) go now,
     * without downloading anything, and updates leave it out.
     */
    suspend fun hideCategory(cat: CategoryEntity) {
        categoryStore.hide(cat) {
            when (cat.type) {
                CAT_LIVE -> db.channels().deleteCategory(cat.playlistId, cat.categoryId)
                CAT_MOVIE -> db.vod().deleteMovieCategory(cat.playlistId, cat.categoryId)
                else -> db.vod().deleteSeriesCategory(cat.playlistId, cat.categoryId)
            }
            // The rows of the list are not all there now: if the category is ticked again, the next refresh reads it.
            db.listSums().forget(cat.playlistId, cat.type)
            db.categories().refreshCounts(cat.playlistId, cat.type)
        }
    }

    /** Deletes a playlist and all its data, and waits for it: [remove], then [clearRemains]. */
    suspend fun delete(id: Long) {
        remove(id)
        clearRemains()
    }

    /**
     * Takes a playlist out of the app, at once (the owner, 2026-12-24: the playlist's page said "Please wait" for a
     * long time, while one write deleted every channel, film, series, episode and programme). Only the playlist itself
     * and what the user made in it go here, which are small. The rest goes in the background ([clearRemains]): the
     * screens read it only with its playlist, and a backup and the list of guides leave it out (HAS_PLAYLIST and
     * SOURCES_OF_DELETED in Daos.kt).
     */
    suspend fun remove(id: Long) {
        log.deleting(id)
        removeSynced(id)
        log.deleted()
    }

    /** [remove], for a playlist that another TV deleted. */
    suspend fun removeSynced(id: Long) {
        db.withTransaction {
            playlists.deleteFavourites(id)
            playlists.deleteRecents(id)
            playlists.deleteGuideLinks(id)
            playlists.deleteProgress(id)
            playlists.deleteTombstones(id)
            playlists.deleteVodFavourites(id)
            db.choices().deletePlaylist(id)
            // Also deletes its list keys (list_sum: ON DELETE CASCADE).
            playlists.delete(id)
        }
        settings.forgetProvider(id)
        val next = playlists.all().firstOrNull()?.id ?: 0
        if (settings.current().activePlaylistId == id) settings.update { it.copy(activePlaylistId = next) }
    }

    /** One at a time: a delete and the app's start can both ask. */
    private val clearing = Mutex()

    /**
     * Deletes what deleted playlists left: their channels, categories, guide matches, films, series and episodes, then
     * their own guides, and the programmes that no playlist uses now. The large tables go in pieces ([PIECE] rows), so
     * that the app's other writes are not held up for long. The app's start asks too: when the app closed before the
     * end, or an update wrote rows after its playlist went, the rest goes then. A playlist's id is never used again,
     * so a new playlist cannot get these rows. With nothing left, it is one small read.
     */
    suspend fun clearRemains() = clearing.withLock {
        val ids = playlists.deletedWithRows()
        for (id in ids) {
            inPieces { playlists.deleteSomeChannels(id, it) }
            inPieces { playlists.deleteSomeMappings(id, it) }
            inPieces { playlists.deleteSomeMovies(id, it) }
            inPieces { playlists.deleteSomeSeries(id, it) }
            inPieces { playlists.deleteSomeEpisodes(id, it) }
            inPieces { playlists.deleteSomeCategories(id, it) }
        }
        val guides = db.epg().sourcesOfDeleted()
        for (source in guides) {
            // Before the guide itself goes in one write (see EpgRepository.removeSource), which is then short.
            inPieces { db.epg().clearSomeProgrammes(source, it) }
            // (Not a guide that a restored backup brought back with its playlist meanwhile.)
            if (source in db.epg().sourcesOfDeleted()) epg.removeSource(source)
        }
        if (ids.isNotEmpty() || guides.isNotEmpty()) epg.clearUnused()
    }

    private suspend inline fun inPieces(delete: (Int) -> Int) {
        while (delete(PIECE) == PIECE) yield()
    }

    /**
     * Downloads the category list. Existing choices are kept; new categories are included when their detected
     * language group matches one the user already includes (or, the first time, the TV's own country/language).
     * Returns true when it wrote a category (see CategoryStore.store).
     */
    suspend fun refreshCategories(playlistId: Long): Boolean {
        val p = playlists.get(playlistId) ?: return false
        val remote = if (p.isM3u) withM3u(p.server, proxy = p.proxy) { m3uGroups(it) } else client(p).liveCategories()
        return categoryStore.store(playlistId, CAT_LIVE, remote, groupByName = p.isM3u)
    }

    /**
     * Downloads the channels of included categories. Only a few categories → one request each;
     * otherwise one full request, dropping excluded rows as they stream in. Returns the channel count. [onDownloaded]
     * runs when the list has downloaded, before it is read: with how long that took (null: not known).
     */
    suspend fun syncChannels(playlistId: Long, onDownloaded: (Long?) -> Unit = {}, onProgress: (Int) -> Unit = {}): Int {
        val p = playlists.get(playlistId) ?: return 0
        // Alongside the download: a slow account answer mustn't hold up the channels.
        return coroutineScope {
            launch { serverSlots.withSlot(p.server) { refreshAccount(p) } }
            if (p.isM3u) {
                syncM3u(p, onDownloaded, onProgress)
            } else {
                serverSlots.withSlot(p.server) { syncXtream(p, playlistId, onDownloaded, onProgress) }
            }
        }.also {
            // Favourites that came without a name (from a backup or another TV, before the list): theirs now.
            db.favourites().fillSavedNames(playlistId)
        }
    }

    private suspend fun syncXtream(p: PlaylistEntity, playlistId: Long, onDownloaded: (Long?) -> Unit, onProgress: (Int) -> Unit): Int {
        val client = client(p)
        val categoriesChanged = refreshCategories(playlistId)
        val live = categories.all(playlistId, CAT_LIVE)
        val shortNames = ShortChannelNames.Names(live.associate { it.categoryId to it.name }::get)
        // A new rule, or a category's new name, gives new short names: the list is read again.
        val namesKey = live.filter { it.included }.joinToString("|", "${ShortChannelNames.RULES}|") { "${it.categoryId}=${it.name}" }
        val images = lists.images(playlistId, CAT_LIVE)
        val out = ChannelWriter(playlistId, onProgress, images.renew)
        val key = lists.readIfChanged(
            playlistId,
            CAT_LIVE,
            client,
            XtreamList.LIVE,
            client::liveStreams,
            XtreamLiveStream::categoryId,
            namesKey,
            onDownloaded
        ) { s ->
            out.add(
                ChannelEntity(
                    playlistId = playlistId, streamId = s.streamId, number = s.number, name = s.name, categoryId = s.categoryId,
                    logoUrl = s.logoUrl, providerEpgId = s.epgChannelId, archiveDays = s.archiveDays,
                    hidden = out.hidden(s.streamId), sortOrder = out.sortOrder(s.streamId),
                    radio = s.radio, shortName = shortNames.of(s.name, s.categoryId)
                )
            )
        }
        val count = out.finish(key != null, categoriesChanged) { key?.let { lists.save(playlistId, CAT_LIVE, it, images) } }
        epg.ensureProviderSource(p, client.xmltvUrl())
        return count
    }

    /**
     * M3U: the whole playlist comes in one file, read in a single pass that collects both its groups (stored as
     * categories) and the channels of included groups. Channel ids are derived from the guide id and name so
     * favourites and the user's choices survive providers rewriting stream URLs.
     */
    private suspend fun syncM3u(p: PlaylistEntity, onDownloaded: (Long?) -> Unit, onProgress: (Int) -> Unit): Int =
        withM3u(p.server, p.lastSyncAt == 0L, p.proxy, update = true, onDownloaded) { file ->
            var known = categories.all(p.id, CAT_LIVE)
            if (known.isEmpty()) {
                // Not normally reached (adding a playlist stores its groups), but the defaults need every group up front.
                categoryStore.store(p.id, CAT_LIVE, m3uGroups(file), groupByName = true)
                known = categories.all(p.id, CAT_LIVE)
            }
            // Included: existing groups as the user chose (entries in none as "Other" was, before 1.1.0); new groups by the
            // rule categoryStore.store applies when it records them below, from the same saved choices.
            val includesNew = categoryStore.includesNew(p.id, CAT_LIVE, known, groupByName = true)
            val chosen = known.associate { it.categoryId to it.included }
            val include = HashMap(chosen)
            val groups = LinkedHashSet<String>()
            val out = ChannelWriter(p.id, onProgress)
            val ids = HashSet<Long>()
            val shortNames = ShortChannelNames.Names { M3uCategories.category(it).name }
            var index = 0
            val guides = file.bufferedReader().use { reader ->
                M3uParser.parse(reader) { e ->
                    index++
                    // Ids are given to every entry, so a duplicate's id doesn't depend on which groups are included.
                    val id = uniqueId("${e.tvgId.orEmpty()}|${e.name}", ids)
                    val group = M3uCategories.idOf(e)
                    groups += group
                    if (!include.getOrPut(group) { M3uCategories.inherited(chosen, group) ?: includesNew(M3uCategories.category(group)) }) {
                        return@parse
                    }
                    val catchup = M3uCatchup.typeFor(e.catchup, e.catchupSource, e.url)
                    out.add(
                        ChannelEntity(
                            playlistId = p.id, streamId = id, number = e.number ?: index, name = e.name, categoryId = group,
                            logoUrl = e.logo, providerEpgId = e.tvgId?.substringBefore('@'),
                            archiveDays = if (catchup == null) 0 else M3uCatchup.daysFor(e.catchupDays),
                            hidden = out.hidden(id), sortOrder = out.sortOrder(id),
                            streamUrl = e.url, userAgent = e.userAgent, referrer = e.referrer,
                            catchupType = catchup, catchupSource = e.catchupSource, radio = e.radio,
                            shortName = shortNames.of(e.name, group)
                        )
                    )
                }
            }
            categoryStore.store(p.id, CAT_LIVE, groups.map(M3uCategories::category), groupByName = true)
            val count = out.finish(read = true, categoriesChanged = true)
            guides.firstOrNull()?.let { epg.ensureProviderSource(p, it) }
            count
        }

    /**
     * Writes one sync's channels in batches (keeping the user's hidden/order choices), then removes channels the
     * provider no longer lists and updates category counts.
     */
    private inner class ChannelWriter(private val playlistId: Long, onProgress: (Int) -> Unit, renewImages: Boolean = true) {
        val stamp = System.currentTimeMillis()
        private var prefs: Map<Long, ChannelPrefs>? = null
        private val batch = db.channelRows(playlistId, renewImages, onProgress)

        private suspend fun prefs() = prefs ?: channels.prefs(playlistId).associateBy { it.streamId }.also { prefs = it }

        suspend fun hidden(id: Long) = prefs()[id]?.hidden ?: false

        suspend fun sortOrder(id: Long) = prefs()[id]?.sortOrder

        suspend fun add(ch: ChannelEntity) = batch.add(ch)

        /**
         * After the channels were [read], or not (none changed). Returns the number of channels. The category counts can
         * change only when channels were read or [categoriesChanged]. [written] runs after a read, in the transaction
         * that deletes the channels not listed.
         */
        suspend fun finish(read: Boolean, categoriesChanged: Boolean, written: suspend () -> Unit = {}): Int {
            batch.flush()
            if (read || categoriesChanged) {
                db.withTransaction {
                    if (read) {
                        batch.deleteStale()
                        written()
                    }
                    categories.refreshCounts(playlistId, CAT_LIVE)
                }
            }
            playlists.setLastSync(playlistId, stamp)
            return if (read) batch.count else channels.count(playlistId)
        }
    }

    /**
     * Runs [block] on a downloaded copy of an M3U playlist. With [reuse], a copy from the last few minutes is used
     * instead, so adding a playlist and then loading its channels downloads it once. Each download goes to its own
     * temp file and is then swapped in whole, so concurrent readers never see a half-written file. An update's download
     * ([update]) counts towards its server's downloads and tries again once if it fails (see ServerSlots).
     * [onDownloaded] runs before [block]: with how long the download took (with a failed try, both tries), or null when
     * a copy was used.
     */
    @Suppress("LongParameterList") // all but the url and the block have defaults
    suspend fun <T> withM3u(
        url: String,
        reuse: Boolean = false,
        proxy: ProxySettings? = null,
        update: Boolean = false,
        onDownloaded: (Long?) -> Unit = {},
        block: suspend (File) -> T
    ): T = withContext(Dispatchers.IO) {
        prepareWorkDir()
        val now = System.currentTimeMillis()
        val cached = File(workDir, "playlist-${stableId(url)}.m3u")
        var took: Long? = null
        if (!reuse || !cached.exists() || now - cached.lastModified() > REUSE_DOWNLOAD_MS) {
            val temp = File.createTempFile("download", ".tmp", workDir)
            try {
                // Timed inside the server's slot: not the wait for its other downloads. A try that fails counts too.
                val download = suspend {
                    val start = System.currentTimeMillis()
                    try {
                        fetch(url, proxy) { body -> temp.outputStream().use { body.byteStream().copyTo(it) } }
                    } finally {
                        took = (took ?: 0) + System.currentTimeMillis() - start
                    }
                }
                if (update) serverSlots.withSlot(url, block = download) else download()
                temp.bufferedReader().use { checkPlaylist(it) }
                if (!temp.renameTo(cached)) throw XtreamException(appString(R.string.data_playlist_save_failed))
            } finally {
                temp.delete()
            }
        }
        onDownloaded(took)
        block(cached)
    }

    /**
     * Makes [workDir], and deletes its files older than [KEEP_DOWNLOAD_MS]: M3U copies, and Xtream lists left by a refresh
     * that the system stopped part way. Old copies are only deleted well after they stop being reused, so a slow reader
     * never loses its file.
     */
    private fun prepareWorkDir() {
        workDir.mkdirs()
        val old = System.currentTimeMillis() - KEEP_DOWNLOAD_MS
        workDir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    }

    /** Runs [block] on a successful download's body; failures become readable XtreamExceptions. */
    private fun <T> fetch(url: String, proxy: ProxySettings?, block: (ResponseBody) -> T): T {
        val request = runCatching { Request.Builder().url(url).build() }.getOrNull()
            ?: throw XtreamException(appString(R.string.data_playlist_address_invalid))
        return try {
            proxies.forProxy(proxy).newCall(request).execute().use {
                if (!it.isSuccessful) {
                    throw XtreamException(
                        withReply(appString(R.string.data_playlist_refused, it.code), ServerReply.of(it, request.url)),
                        code = it.code
                    )
                }
                block(it.body!!)
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: IOException) {
            throw XtreamException(appString(R.string.data_playlist_download_failed, e.message.toString()), e)
        }
    }

    private fun checkPlaylist(reader: BufferedReader) {
        val first = reader.lineSequence().firstOrNull { it.isNotBlank() }
        if (first == null || !M3uParser.looksLikePlaylist(first)) throw XtreamException(appString(R.string.data_not_m3u))
    }

    /** Distinct group titles in playlist order; channels without one go in a category with no name (see M3uCategories). */
    private suspend fun m3uGroups(file: File): List<XtreamCategory> {
        val groups = LinkedHashSet<String>()
        file.bufferedReader().use { reader -> M3uParser.parse(reader) { groups += M3uCategories.idOf(it) } }
        return groups.map(M3uCategories::category)
    }

    /** A [stableId] not yet in [taken] (which it's added to): the same name listed twice gets a second id. */
    fun uniqueId(key: String, taken: MutableSet<Long>): Long {
        var id = stableId(key)
        while (!taken.add(id)) id = stableId("$id#")
        return id
    }

    /** 64-bit FNV-1a hash, kept positive: a stable channel (or M3U movie or episode) id from text. */
    fun stableId(key: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (c in key) {
            h = h xor c.code.toLong()
            h *= 0x100000001b3L
        }
        return h and Long.MAX_VALUE
    }

    companion object {
        /**
         * How many rows of a deleted playlist one write deletes (see [clearRemains]). A larger piece holds the app's
         * other writes for longer. A smaller one tells the lists on screen more often that a table changed.
         */
        private const val PIECE = 5_000

        /** A panel link with nothing beyond the login and the usual playlist type and output (MPEG-TS, like logins play). */
        internal fun isPlainPanelLink(m3uUrl: String): Boolean {
            val url = m3uUrl.trim().toHttpUrlOrNull() ?: return false
            val allowed = setOf("username", "password", "type", "output")
            return url.queryParameterNames.all { it in allowed } &&
                url.queryParameter("output").let { it == null || it == "ts" || it == "mpegts" }
        }

        /** The server, user name and password in an Xtream panel's M3U link (`http://host:port/get.php?username=…`). */
        fun xtreamLoginIn(m3uUrl: String): Triple<String, String, String>? {
            val url = m3uUrl.trim().toHttpUrlOrNull()?.takeIf { it.pathSegments.lastOrNull() == "get.php" } ?: return null
            val user = url.queryParameter("username")?.takeIf { it.isNotEmpty() } ?: return null
            val pass = url.queryParameter("password") ?: return null
            val server = url.newBuilder().removePathSegment(url.pathSize - 1).query(null).build().toString().trimEnd('/')
            return Triple(server, user, pass)
        }

        private const val REUSE_DOWNLOAD_MS = 10 * 60_000L
        private const val KEEP_DOWNLOAD_MS = 60 * 60_000L
    }
}

/** The longest a proxy check's lookup may take, as for the external IP. */
private const val CHECK_TIMEOUT_S = 10L
