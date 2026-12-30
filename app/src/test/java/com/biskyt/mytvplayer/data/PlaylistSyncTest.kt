package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.sync.PlaylistDetails
import com.biskyt.mytvplayer.core.sync.ProgressFile
import com.biskyt.mytvplayer.core.sync.SyncFile
import com.biskyt.mytvplayer.core.sync.SyncStore
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.testutil.PlainApp
import com.biskyt.mytvplayer.testutil.eventually
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Sync playlists too": two TVs with one shared sync folder (the owner, 2026-12-27). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class PlaylistSyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder = Folder()
    private lateinit var a: Tv
    private lateinit var b: Tv

    private inner class Tv(val name: String) {
        val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

        /** How far this TV's clock is ahead. */
        @Volatile var ahead = 0L
        private val clock = { System.currentTimeMillis() + ahead }
        val taken = mutableListOf<PlaylistsTaken>()
        private val choices: SyncedChoices
        private val target: SyncedPlaylists
        val sync = ProgressSync(
            db,
            SyncAccount(PreferenceDataStoreFactory.create(scope = scope) { context.filesDir.resolve("playlists-$name.preferences_pb") }),
            null,
            scope,
            { folder },
            choices = { choices },
            playlistTarget = { target }
        )
        private val log = PlaylistLog(db, sync, { sync.syncsPlaylists }, clock)
        private val choiceLog = ChoiceLog(db, sync, clock)
        private val categories = CategoryStore(db, choiceLog) { Locale.UK }
        private val epg = EpgRepository(db, OkHttpClient(), context.cacheDir.resolve("epg-$name"), scope, log = choiceLog)
        private val settings = SettingsRepository(context)
        val playlists =
            PlaylistRepository(db, OkHttpClient(), settings, epg, context.cacheDir.resolve("lists-$name"), categories, log = log)
        val channels = ChannelRepository(db, choiceLog, clock)

        init {
            val vod = VodRepository(db, playlists, categories, sync, choiceLog)
            choices = SyncedChoices(db, channels, vod, categories, ParentalRepository(db, settings, scope, choiceLog), epg)
            target = SyncedPlaylists(db, log, playlists, clock) { taken += it }
        }

        suspend fun signIn(playlistsToo: Boolean) {
            sync.account.setPlaylistsToo(playlistsToo)
            sync.account.signIn("refresh", null)
            eventually("signed in") { sync.on && sync.syncsPlaylists == playlistsToo }
        }

        /** A playlist that was there before the sync. (Nothing listens at its address, so it fails at once.) */
        suspend fun had(name: String, password: String = "p") =
            db.playlists().insert(PlaylistEntity(name = name, server = SERVER, username = "me", password = password))

        suspend fun edit(id: Long, change: (PlaylistEntity) -> PlaylistEntity) {
            val old = db.playlists().get(id)!!
            db.playlists().upsert(change(old))
            log.edited(old, change(old))
        }

        /** The user added it here, while the setting was off or on. */
        suspend fun add(name: String, user: String = "me", password: String = "p"): Long {
            val id = db.playlists().insert(PlaylistEntity(name = name, server = SERVER, username = user, password = password))
            log.added(id)
            return id
        }

        /** As a backup's restore, which replaces every table. */
        suspend fun restore(name: String) {
            withContext(Dispatchers.IO) { db.clearEveryTable() }
            had(name)
        }

        suspend fun all() = db.playlists().all()

        suspend fun names() = all().map { it.name }

        suspend fun sync() = sync.finish(always = true)

        /** Sends this TV's changes as a change by the user does. */
        suspend fun send() {
            sync.changed(stopped = false)
            sync()
        }
    }

    @Before
    fun setUp() {
        context.filesDir.listFiles()?.filter { it.name.startsWith("playlists-") }?.forEach { it.delete() }
        a = Tv("a")
        b = Tv("b")
    }

    @After
    fun tearDown() {
        scope.cancel()
        a.db.close()
        b.db.close()
    }

    @Test
    fun `it is off unless turned on, and no login is sent then`() = runBlocking {
        a.had("Home", "secret")
        a.signIn(playlistsToo = false)
        a.sync()
        assertTrue(folder.of("a").playlists.isEmpty())
        b.signIn(playlistsToo = true)
        b.sync()
        assertEquals(emptyList<String>(), b.names())
        assertFalse(SyncAccount.State().playlistsToo)
    }

    @Test
    fun `a new TV gets the playlist with its login, and the choices made in it, in one sync`() = runBlocking {
        val id = a.had("Home", "secret")
        a.channels.setFavourite(id, 101, true)
        a.signIn(playlistsToo = true)
        a.sync()

        b.signIn(playlistsToo = true)
        b.sync()
        val p = b.all().single()
        assertEquals(listOf("Home", SERVER, "me", "secret"), listOf(p.name, p.server, p.username, p.password))
        assertEquals(listOf(101L), b.db.favourites().observeIds(p.id).first())
        assertEquals(listOf(PlaylistsTaken(refresh = listOf(p.id), changed = true)), b.taken)
        // The same again changes nothing.
        b.send()
        a.sync()
        b.sync()
        assertEquals(1, a.all().size)
        assertEquals(1, b.all().size)
        assertEquals(1, b.taken.size)
    }

    @Test
    fun `a new password and a new name reach the other TV, and the choices still match`() = runBlocking {
        val onA = a.had("Home", "old")
        val onB = b.had("Home", "old")
        a.signIn(playlistsToo = true)
        b.signIn(playlistsToo = true)
        a.sync()
        b.sync()
        assertEquals(1, b.all().size) // both had it: not a second one

        a.edit(onA) { it.copy(name = "Home TV", password = "new") }
        a.channels.setFavourite(onA, 102, true)
        a.send()
        b.sync()
        val p = b.all().single()
        assertEquals(listOf<Any>(onB, "Home TV", "new"), listOf(p.id, p.name, p.password))
        assertEquals(listOf(102L), b.db.favourites().observeIds(onB).first())
        assertEquals(listOf(onB), b.taken.last().refresh)

        // The newest change wins, whichever TV sends last.
        b.edit(onB) { it.copy(name = "Lounge") }
        b.send()
        a.send()
        assertEquals(listOf("Lounge"), a.names())
    }

    @Test
    fun `a playlist deleted on one TV goes from the other, and an older file does not bring it back`() = runBlocking {
        val id = a.had("Home")
        a.had("Other")
        val c = Tv("c").apply { had("Home") }
        listOf(a, b, c).forEach {
            it.signIn(playlistsToo = true)
            it.sync()
        }
        assertEquals(listOf("Home", "Other"), b.names())

        a.playlists.remove(id)
        a.send()
        b.sync()
        assertEquals(listOf("Other"), b.names())
        assertTrue(b.taken.last().removed)
        // The third TV was off: its file still has the playlist.
        b.sync.setPlaylistsToo(true).join() // reads every file again
        b.sync()
        a.sync()
        assertEquals(listOf("Other"), b.names())
        assertEquals(listOf("Other"), a.names())
        c.sync()
        assertEquals(listOf("Other"), c.names())
        c.db.close()
    }

    @Test
    fun `turning it on never deletes a playlist that this TV already had`() = runBlocking {
        val id = a.had("Home")
        a.signIn(playlistsToo = true)
        a.sync()
        a.playlists.remove(id)
        a.send()
        assertTrue(folder.of("a").playlists.single().deleted)

        b.had("Home")
        b.signIn(playlistsToo = true)
        b.sync()
        assertEquals(listOf("Home"), b.names())
        // It is on the other TV again.
        b.sync()
        a.sync()
        assertEquals(listOf("Home"), a.names())
    }

    @Test
    fun `nor one that was added here before the setting was on, or that a backup brought back`() = runBlocking {
        b.add("Home")
        val id = a.had("Home")
        a.signIn(playlistsToo = true)
        a.sync()
        a.playlists.remove(id)
        a.send()
        b.signIn(playlistsToo = true)
        b.sync()
        assertEquals(listOf("Home"), b.names())

        // Both TVs know the delete. Then one gets the playlist back from a backup.
        b.playlists.remove(b.all().single().id)
        b.send()
        a.sync()
        assertEquals(emptyList<String>(), a.names())
        a.restore("Home")
        a.sync.setPlaylistsToo(true).join()
        a.send()
        a.sync()
        b.sync()
        assertEquals(listOf("Home"), a.names())
        assertEquals(listOf("Home"), b.names())
    }

    @Test
    fun `nor one that another TV deleted while the whole sync was off here`() = runBlocking {
        val id = a.had("Home")
        listOf(a, b).forEach {
            it.signIn(playlistsToo = true)
            it.sync()
        }
        b.sync.stop().join()
        a.playlists.remove(id)
        a.send()
        b.sync.turnOn()
        b.sync()
        assertEquals(listOf("Home"), b.names())
    }

    @Test
    fun `a change made here keeps what a sync brought meanwhile`() {
        val old = PlaylistDetails("Home", "xtream", "http://a", "me", "1", proxyType = "HTTP", proxyHost = "p", proxyPort = 1)
        val synced = old.copy(password = "2", proxyHost = "q")
        assertEquals(synced.copy(name = "Lounge"), old.changed(old.copy(name = "Lounge"), synced))
        assertEquals(synced.copy(proxyHost = "p", proxyPort = 9), old.changed(old.copy(proxyPort = 9), synced))
        assertEquals("3", old.changed(old.copy(password = "3"), synced).password)
        assertEquals(60, old.changed(old.copy(name = "Lounge"), synced.copy(catchupShiftMin = 60)).catchupShiftMin)
    }

    @Test
    fun `two accounts at one provider with the same name stay two, and no login is replaced`() = runBlocking {
        a.add("TV", user = "anna", password = "1")
        b.add("TV", user = "ben", password = "2")
        listOf(a, b).forEach { it.signIn(playlistsToo = true) }
        a.sync()
        b.sync()
        a.sync()
        val both = setOf("anna" to "1", "ben" to "2")
        assertEquals(both, a.all().map { it.username to it.password }.toSet())
        assertEquals(both, b.all().map { it.username to it.password }.toSet())
    }

    @Test
    fun `a change counts as newer also when the other TV's clock is ahead`() = runBlocking {
        val id = a.had("Home", "1")
        listOf(a, b).forEach { it.signIn(playlistsToo = true) }
        a.sync()
        b.sync()
        b.ahead = 3_600_000
        b.edit(b.all().single().id) { it.copy(password = "2") }
        b.send()
        a.sync()
        a.edit(id) { it.copy(password = "3") }
        a.send()
        b.sync()
        assertEquals("3", b.all().single().password)
        a.playlists.remove(id)
        a.send()
        b.sync()
        assertEquals(emptyList<String>(), b.names())
    }

    @Test
    fun `an old login and a deleted playlist leave the other TV's file too`() = runBlocking {
        val id = a.had("Home", "old")
        listOf(a, b).forEach {
            it.signIn(playlistsToo = true)
            it.sync()
        }
        a.edit(id) { it.copy(password = "new") }
        a.send()
        b.sync()
        assertEquals("new", folder.of("b").playlists.single().details!!.password)
        a.playlists.remove(id)
        a.send()
        b.sync()
        assertTrue(folder.of("b").playlists.single().deleted)
    }

    @Test
    fun `turned off, the logins leave this TV's file and the playlists stay`() = runBlocking {
        val id = a.had("Home")
        a.signIn(playlistsToo = true)
        a.sync()
        assertEquals(1, folder.of("a").playlists.size)
        a.sync.setPlaylistsToo(false).join()
        eventually("sent without the playlists") { folder.of("a").playlists.isEmpty() }
        assertEquals(listOf("Home"), a.names())
        // A delete is then only this TV's.
        a.playlists.remove(id)
        assertEquals(0, a.db.choices().ofKind(ChoiceKinds.PLAYLIST_GONE).size)
    }

    /** The shared folder. Each TV's file has its own version, as in Drive. */
    private inner class Folder : SyncStore {
        private inner class File(val name: String, val content: ByteArray, val version: Int)

        private val files = ConcurrentHashMap<String, File>()

        fun of(tv: String): ProgressFile = runBlocking {
            val device = listOf(a, b).first { it.name == tv }.sync.account.device()
            ProgressFile.decode(files.values.single { it.name == ProgressFile.fileName(device) }.content)
        }

        override suspend fun list() = files.map { (id, f) -> SyncFile(id, f.name, f.version.toString()) }

        override suspend fun download(id: String) = files.getValue(id).content

        override suspend fun create(name: String, content: ByteArray) = name.also { files[it] = File(name, content, 1) }

        override suspend fun update(id: String, content: ByteArray) {
            files[id] = File(id, content, files.getValue(id).version + 1)
        }

        override suspend fun delete(id: String) {
            files.remove(id)
        }
    }

    private companion object {
        const val SERVER = "http://127.0.0.1:9"
    }
}
