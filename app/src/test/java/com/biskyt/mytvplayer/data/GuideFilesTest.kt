package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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

    /** The owner, 2026-12-28: iptv-epg.org renamed the UK guide's file, and the guide of everyone who had it got error 404. */
    @Test
    fun `the free UK guide is downloaded by its new name, and any other guide from its own address`() {
        val asked = ArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            asked += chain.request().url.toString()
            Response.Builder().request(
                chain.request()
            ).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(xml.toResponseBody()).build()
        }.build()
        val files = GuideFiles(dir.newFolder())
        listOf("https://iptv-epg.org/files/epg-gb.xml.gz", "https://iptv-epg.org/files/epg-us.xml.gz", "http://guide.example/epg-gb.xml.gz")
            .forEach { files.download(EpgSourceEntity(id = 1, name = "Guide", url = it), client) {} }
        assertEquals(
            listOf(
                "https://iptv-epg.org/files/epg-uk.xml.gz",
                "https://iptv-epg.org/files/epg-us.xml.gz",
                "http://guide.example/epg-gb.xml.gz"
            ),
            asked
        )
    }
}
