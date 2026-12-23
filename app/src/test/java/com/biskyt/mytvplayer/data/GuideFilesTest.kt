package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A guide's download is saved packed, however the server sends it, and opens as the XML. */
class GuideFilesTest {
    @get:Rule
    val dir = TemporaryFolder()
    private val server = MockWebServer()
    private val xml = (
        "<tv>" + "<programme start=\"20261222180000 +0000\" channel=\"bbc1\"><title>News</title></programme>".repeat(2_000) +
            "</tv>"
        )
        .toByteArray()

    @After
    fun tearDown() = server.shutdown()

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    /** Downloads [body] with [encoding] as its Content-Encoding. Returns the file saved, what it unpacks to, and the progress. */
    private fun download(body: ByteArray, encoding: String?): Triple<ByteArray, ByteArray, List<Int>> {
        server.enqueue(MockResponse().setBody(Buffer().write(body)).apply { encoding?.let { setHeader("Content-Encoding", it) } })
        val files = GuideFiles(dir.newFolder())
        val source = EpgSourceEntity(id = 1, name = "Guide", url = server.url("/guide.xml").toString())
        val progress = ArrayList<Int>()
        files.download(source, OkHttpClient()) { progress += it }
        assertEquals("gzip", server.takeRequest().getHeader("Accept-Encoding"))
        return Triple(files.source(1).readBytes(), GZIPInputStream(files.source(1).inputStream()).use { it.readBytes() }, progress)
    }

    @Test
    fun `XML that the server packs on the way is saved as it came, not unpacked and packed again`() {
        val packed = gzip(xml)
        val (saved, opened, progress) = download(packed, "gzip")
        assertArrayEquals(packed, saved)
        assertArrayEquals(xml, opened)
        // The size is known, so the download reports how far it is.
        assertTrue(progress.toString(), progress.lastOrNull() == 100)
    }

    @Test
    fun `a packed file that the server packs again on the way is unpacked once`() {
        val packed = gzip(xml)
        val (saved, opened, _) = download(gzip(packed), "gzip")
        assertArrayEquals(packed, saved)
        assertArrayEquals(xml, opened)
    }

    @Test
    fun `a packed file, and plain XML, are saved packed`() {
        val packed = gzip(xml)
        val (saved, opened, _) = download(packed, null)
        assertArrayEquals(packed, saved)
        assertArrayEquals(xml, opened)
        assertArrayEquals(xml, download(xml, null).second)
    }
}
