package com.biskyt.mytvplayer.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.biskyt.mytvplayer.testutil.PlainApp
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    /** The file's server drops the connection of its next request for a part, after half of what was asked for. */
    @Volatile private var cutNext = false

    /** After that, the servers drop every connection at once. */
    @Volatile private var downAfterCut = false

    @Volatile private var down = false

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val from = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore("-")?.toInt() ?: 0
                asked += "${url.encodedPath}${url.encodedQuery?.let { "?$it" }.orEmpty()} from $from"
                val part = MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-${FILE.length - 1}/${FILE.length}")
                    .setBody(FILE.substring(from))
                return when {
                    down -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    from > 0 && url.encodedPath == "/file" && cutNext -> {
                        cutNext = false
                        down = downAfterCut
                        part.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    }
                    // The provider's address: only a redirect, with a new key each time.
                    url.encodedPath == "/movie.mkv" -> MockResponse().setResponseCode(302).setHeader("Location", "/file?key=${++keys}")
                    keysOnce && !used.add(url.queryParameter("key")!!) -> MockResponse().setResponseCode(403)
                    url.queryParameter("key") == dropKey -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    wholeFile || from == 0 -> MockResponse().setBody(FILE)
                    else -> part
                }
            }
        }
        start()
    }
    private val redirects = Redirects()
    private val part = FilePart()
    private val source =
        DirectRanges(OkHttpDataSource.Factory { OkHttpClient().newCall(it) }.createDataSource(), redirects, part, resumeWaitMs = 10)
    private val movie = Uri.parse(server.url("/movie.mkv").toString())

    @After
    fun tearDown() = server.shutdown()

    /** The length that the source gave for the last [read]. */
    private var length = 0L

    /** What the source gives from [position] of [uri], read to the end. */
    private fun read(position: Long, uri: Uri = movie): String {
        length = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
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
    fun `a catch-up file's start is asked for again at the redirect's address, once its length is known`() {
        // The player asks for the start two times as it opens such a file. The provider's address can refuse the second.
        part.whole(movie, noteTimes = true)
        assertEquals(FILE, read(0))
        assertEquals(FILE, read(0))
        assertEquals(FILE.length.toLong(), length)
        assertEquals(listOf("/movie.mkv from 0", "/file?key=1 from 0", "/file?key=1 from 0"), asked)
        // A stream whose times are not noted (a film, a live channel) asks the provider each time, as before.
        asked.clear()
        part.whole(movie, noteTimes = false)
        redirects.clear()
        read(0)
        read(0)
        assertEquals(listOf("/movie.mkv from 0", "/file?key=2 from 0", "/movie.mkv from 0", "/file?key=3 from 0"), asked)
    }

    @Test
    fun `a catch-up file's start that its server refuses is asked for through the provider`() {
        keysOnce = true
        part.whole(movie, noteTimes = true)
        assertEquals(FILE, read(0))
        assertEquals(FILE, read(0))
        assertEquals(
            listOf("/movie.mkv from 0", "/file?key=1 from 0", "/file?key=1 from 0", "/movie.mkv from 0", "/file?key=2 from 0"),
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
    fun `a file played from a place inside it is one request to the redirect's address, with no length`() {
        // The owner, 2026-12-24: a skip in catch-up, in a file with no index, took the player 2 or 3 requests.
        part.whole(movie, noteTimes = false)
        assertEquals(FILE, read(0))
        assertEquals(FILE.length.toLong(), length)
        assertEquals(FILE.length.toLong(), part.bytes)
        asked.clear()
        // From byte 400: the player asks for the stream from its start, and gets the file from there.
        part.part(400)
        assertEquals(FILE.substring(400), read(0))
        assertEquals(C.LENGTH_UNSET.toLong(), length)
        assertEquals(listOf("/file?key=1 from 400"), asked)
        // A position is counted from the part's start.
        assertEquals(FILE.substring(650), read(250))
        // Another address is not the stream's file: as it is.
        val other = Uri.parse(server.url("/file?key=9").toString())
        assertEquals(FILE, read(0, other))
        // A new stream starts from its file's start again.
        part.whole(movie, noteTimes = false)
        assertEquals(FILE, read(0))
    }

    @Test
    fun `a part whose connection drops goes on from the byte that it got to`() {
        // With no length, the player takes the part as live TV: after a failure, it loads the stream again from its
        // start, which is the place of the skip. So the source goes on itself, as the player does in a film's file.
        part.whole(movie, noteTimes = false)
        read(0)
        asked.clear()
        part.part(400)
        cutNext = true
        assertEquals(FILE.substring(400), read(0))
        assertEquals(2, asked.size)
        assertEquals("/file?key=1 from 400", asked[0])
        val again = asked[1].substringAfter("/file?key=1 from ").toInt()
        assertTrue("from $again", again in 401 until FILE.length)
    }

    @Test
    fun `a part that does not open again is the player's failure`() {
        part.whole(movie, noteTimes = false)
        read(0)
        part.part(400)
        cutNext = true
        downAfterCut = true
        assertThrows(IOException::class.java) { read(0) }
    }

    @Test
    fun `a whole file whose connection drops is left to the player, which goes on from the byte itself`() {
        part.whole(movie, noteTimes = false)
        read(0)
        asked.clear()
        cutNext = true
        assertThrows(IOException::class.java) { read(300) }
        assertEquals(listOf("/file?key=1 from 300"), asked)
    }

    @Test
    fun `the bytes read are given to the file's times with their place in the file`() {
        part.whole(movie, noteTimes = true)
        read(0)
        part.part(400)
        read(0)
        // (The made-up file is not MPEG-TS: it has no moments. What counts here is that reading it does no harm.)
        assertEquals(null, part.times?.offsetAt(0))
        assertEquals(500L, part.times?.byteAt(30_000, 1_000, 60_000))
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
