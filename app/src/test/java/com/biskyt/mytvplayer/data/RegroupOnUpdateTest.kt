package com.biskyt.mytvplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.CategoryEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** After an update of the app, the saved categories get this version's groups at once, not at the playlist's next update. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class RegroupOnUpdateTest {
    private val provider = FakeProvider()
    private val c = ApplicationProvider.getApplicationContext<TestApp>().container

    @After
    fun tearDown() = provider.close()

    @Test
    fun `saved categories are grouped again once for each version of the app, with their ticks kept`() = runBlocking {
        provider.seriesCategories = listOf("21" to "SRS | EN - DRAMA", "22" to "SRS | FR - DRAME")
        val id = c.addHomeTv(provider, vod = true)
        c.categoryStore.choose(id, CAT_SERIES, listOf("22"), included = true)
        suspend fun groups() = c.db.categories().all(id, CAT_SERIES).map { it.lang to it.included }

        /** As a version that did not know these names saved them. */
        fun forget() = c.db.openHelper.writableDatabase.execSQL("UPDATE category SET lang = NULL WHERE type = '$CAT_SERIES'")
        forget()
        c.settings.setRegroupedBy(1)
        c.regroupCategories()
        assertEquals(listOf("UK" to true, "FR" to true), groups())

        // Not again until the app is updated.
        forget()
        c.regroupCategories()
        assertEquals(listOf(null to true, null to true), groups())
    }

    @Test
    fun `a favourite takes its category's new group, unless its id names something else now`() = runBlocking {
        val id = c.addHomeTv(provider, vod = true)
        val sql = c.db.openHelper.writableDatabase
        val film = c.db.vod().movie(id, 501)!!
        c.vod.setFavourite(id, CAT_MOVIE, 501, true)
        c.db.vod().fillSavedNames(id)

        suspend fun savedLang(category: String): String? {
            // As an older version saved it: an English Canadian section.
            sql.execSQL("UPDATE category SET name = '$category', lang = 'CA' WHERE playlistId = $id AND categoryId = '${film.categoryId}'")
            sql.execSQL("UPDATE vod_favourite SET savedLang = 'CA'")
            c.categoryStore.regroup(id, isM3u = false)
            return c.db.vod().favourites(id, CAT_MOVIE).single().savedLang
        }
        assertEquals("QC", savedLang("QC - FILMS"))
        sql.execSQL("UPDATE vod_favourite SET savedName = 'Another film'")
        assertEquals("CA", savedLang("QC - FILMS"))
    }

    @Test
    fun `a restored tick is the user's, so it stays when the section's language is found`() = runBlocking {
        val id = c.addHomeTv(provider, vod = true)
        val french = CategoryEntity(id, "19", "VOD | FR - DRAME", null, included = true, sortOrder = 19, type = CAT_MOVIE)
        c.db.categories().upsert(listOf(french))
        c.backup.apply(c.backup.read(c.backup.export().inputStream()))
        c.categoryStore.regroup(id, isM3u = false)
        val now = c.db.categories().all(id, CAT_MOVIE).single { it.categoryId == "19" }
        assertEquals("FR" to true, now.lang to now.included)
    }
}
