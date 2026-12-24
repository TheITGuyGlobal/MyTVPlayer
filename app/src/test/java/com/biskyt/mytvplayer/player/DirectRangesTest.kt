package com.biskyt.mytvplayer.player

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.biskyt.mytvplayer.testutil.PlainApp
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A stream's requests from inside its file go straight to where its address was redirected to (the owner's provider,
 * 2026-12-24: each request through the provider's redirect took 0.85 s more, and a skip makes 2 or 3 requests).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApp::class)
class DirectRangesTest {
    /** The paths asked for, in order, with the first byte asked for ("/file?key=1 from 500"). */
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())

    /** The file's server takes each key once, as a server whose keys are for one request. */
    private var keysOnce = false

    /** The file's server sends the whole file whatever part is asked for. */
    private var wholeFile = false

    /** The file's server drops the connection of a request with this key. */
    private var dropKey: String? = null
    private var keys = 0
    private val used = HashSet<String>()

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val from = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore("-")?.toInt() ?: 0
                asked += "${url.encodedPath}${url.encodedQuery?.let { "?$it" }.orEmpty()} from $from"
                return when {
                    // The provider's address: only a redirect, with a new key each time.
                    url.encodedPath == "/movie.mkv" -> MockResponse().setResponseCode(302).setHeader("Location", "/file?key=${++keys}")
                    keysOnce && !used.add(url.queryParameter("key")!!) -> MockResponse().setResponseCode(403)
                    url.queryParameter("key") == dropKey -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    wholeFile || from == 0 -> MockResponse().setBody(FILE)
                    else -> MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-${FILE.length - 1}/${FILE.length}")
                        .setBody(FILE.substring(from))
                }
            }
        }
        start()
    }
    private val redirects = Redirects()
    private val source = DirectRanges(OkHttpDataSource.Factory { OkHttpClient().newCall(it) }.createDataSource(), redirects)
    private val movie = Uri.parse(server.url("/movie.mkv").toString())

    @After
    fun tearDown() = server.shutdown()

    /** What the source gives from [position] of [uri], read to the end. */
    private fun read(position: Long, uri: Uri = movie): String {
        source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toString(Charsets.UTF_8.name())
    }

    @Test
    fun `a request from inside the file goes straight to the redirect's address, and one from the start does not`() {
        assertEquals(FILE, read(0))
        assertEquals(FILE.substring(500), read(500))
        assertEquals(FILE.substring(900), read(900))
        // From the start again (as a live stream opened again is): through the provider, which gives a new key. The
        // newest key is then used: the first one can be too old.
        assertEquals(FILE, read(0))
        assertEquals(FILE.substring(700), read(700))
        assertEquals(
            listOf(
                "/movie.mkv from 0",
                "/file?key=1 from 0",
                "/file?key=1 from 500",
                "/file?key=1 from 900",
                "/movie.mkv from 0",
                "/file?key=2 from 0",
                "/file?key=2 from 700"
            ),
            asked
        )
    }

    @Test
    fun `a server that refuses its address a second time gets the stream's later requests through the provider`() {
        keysOnce = true
        assertEquals(FILE, read(0))
        assertEquals(FILE.substring(500), read(500))
        assertEquals(FILE.substring(900), read(900))
        assertEquals(
            listOf(
                "/movie.mkv from 0",
                "/file?key=1 from 0",
                // Refused: through the provider, and no direct try after it.
                "/file?key=1 from 500",
                "/movie.mkv from 500",
                "/file?key=2 from 500",
                "/movie.mkv from 900",
                "/file?key=3 from 900",
            ),
            asked
        )
    }

    @Test
    fun `a reply that is not the part asked for is not used`() {
        assertEquals(FILE, read(0))
        // The whole file with "200": through the provider, where the player's source reads on to the part asked for.
        wholeFile = true
        assertEquals(FILE.substring(500), read(500))
        assertEquals(
            listOf("/movie.mkv from 0", "/file?key=1 from 0", "/file?key=1 from 500", "/movie.mkv from 500", "/file?key=2 from 500"),
            asked
        )
    }

    @Test
    fun `a server that does not answer at the redirect's address gets the stream's later requests through the provider`() {
        assertEquals(FILE, read(0))
        // The file's server drops the connection for key 1, and answers for a new key.
        dropKey = "1"
        assertEquals(FILE.substring(500), read(500))
        assertEquals(FILE.substring(900), read(900))
        assertEquals(
            listOf(
                "/movie.mkv from 0",
                "/file?key=1 from 0",
                "/file?key=1 from 500",
                "/movie.mkv from 500",
                "/file?key=2 from 500",
                "/movie.mkv from 900",
                "/file?key=3 from 900"
            ),
            // OkHttp tries a dropped connection again by itself: each try once here.
            asked.distinct()
        )
    }

    @Test
    fun `a new stream uses nothing of the last one, and an address that is not redirected stays as it is`() {
        assertEquals(FILE, read(0))
        redirects.clear()
        assertEquals(FILE.substring(500), read(500))
        assertEquals(listOf("/movie.mkv from 0", "/file?key=1 from 0", "/movie.mkv from 500", "/file?key=2 from 500"), asked)
        asked.clear()
        val file = Uri.parse(server.url("/file?key=9").toString())
        assertEquals(FILE, read(0, file))
        assertEquals(FILE.substring(500), read(500, file))
        assertEquals(listOf("/file?key=9 from 0", "/file?key=9 from 500"), asked)
    }

    @Test
    fun `only the newest few addresses are kept, as a long stream in parts has a new one for each part`() {
        val parts = (1..20).map { Uri.parse(server.url("/movie.mkv?part=$it").toString()) }
        parts.forEach { redirects.opened(it, Uri.parse("http://files.example/$it")) }
        assertEquals(8, parts.count { redirects.of(it) != null })
        assertEquals(Uri.parse("http://files.example/${parts.last()}"), redirects.of(parts.last()))
    }

    @Test
    fun `a refusal by the provider itself is the player's error, as before`() {
        assertEquals(FILE, read(0))
        keysOnce = true
        used += listOf("1", "2")
        assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) { read(500) }
    }

    private companion object {
        val FILE = (0 until 1_000).joinToString("") { (it % 10).toString() }
    }
}
