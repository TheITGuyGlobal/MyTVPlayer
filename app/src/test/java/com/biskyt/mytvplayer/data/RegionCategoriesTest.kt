package com.biskyt.mytvplayer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.core.xtream.XtreamCategory
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CategoryEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.PlainApp
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Categories named after a region and then a language ("GLOBAL: [FR] SERIES", since 1.61.0). Up to 1.60.0 they were all
 * Global, so a new playlist included them all: that does not count as the user's choice of each language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class RegionCategoriesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var store: CategoryStore
    private var pid = 0L

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val http = OkHttpClient()
        store = CategoryStore(db) { Locale.UK }
        val epg = EpgRepository(db, http, context.cacheDir.resolve("test-epg"), scope)
        val playlists = PlaylistRepository(db, http, SettingsRepository(context), epg, context.cacheDir.resolve("test-playlists"), store)
        pid = playlists.add("Home", provider.url, "me", "secret")
        // As 1.60.0 saved them: the ones that name a region were Global, and included as Global.
        db.categories().upsert(
            listOf(
                saved("1", "GLOBAL: [EN] DRAMA [1080p]", "GLOBAL"),
                saved("2", "GLOBAL: [FR] SERIES VF [1080p]", "GLOBAL"),
                saved("3", "EN: COMEDY [1080p]", "UK"),
            )
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        provider.close()
    }

    private fun saved(id: String, name: String, lang: String) =
        CategoryEntity(pid, id, name, lang, included = true, sortOrder = id.toInt(), type = CAT_SERIES)

    private val remote = listOf(
        XtreamCategory("1", "GLOBAL: [EN] DRAMA [1080p]"),
        XtreamCategory("2", "GLOBAL: [FR] SERIES VF [1080p]"),
        XtreamCategory("3", "EN: COMEDY [1080p]"),
        XtreamCategory("4", "FR: NOUVEAUTÉS [1080p]"),
        XtreamCategory("5", "GLOBAL: [MULTI-LANG] KIDS [1080p]"),
    )

    private suspend fun included() = db.categories().all(pid, CAT_SERIES).associate { it.categoryId to it.included }

    @Test
    fun `a Global category now in a language the user has not chosen is no longer included`() = runBlocking {
        store.store(pid, CAT_SERIES, remote)
        val langs = db.categories().all(pid, CAT_SERIES).associate { it.categoryId to it.lang }
        assertEquals(mapOf("1" to "UK", "2" to "FR", "3" to "UK", "4" to "FR", "5" to "GLOBAL"), langs)
        // English is the user's (3), Global still is (5 is new); French was only there as Global, so 2 and 4 are left out.
        assertEquals(mapOf("1" to true, "2" to false, "3" to true, "4" to false, "5" to true), included())
    }

    @Test
    fun `once in its language, the user's choice is kept`() = runBlocking {
        store.store(pid, CAT_SERIES, remote)
        store.choose(pid, CAT_SERIES, listOf("2"), included = true)
        store.store(pid, CAT_SERIES, remote)
        assertEquals(true, included()["2"])
    }
}
