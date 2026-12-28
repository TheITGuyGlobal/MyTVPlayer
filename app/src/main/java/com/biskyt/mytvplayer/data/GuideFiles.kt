package com.biskyt.mytvplayer.data

import com.biskyt.mytvplayer.core.epg.ReadAhead
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/** The guides' files in [cacheDir]: each guide's download, packed, with its server's version tags, and how it is read. */
internal class GuideFiles(private val cacheDir: File) {
    fun source(id: Long) = File(cacheDir, "epg/source-$id.xml.gz")

    /** Present for a guide whose channels aren't all before its programmes: its channels are read from the whole file. */
    fun interleaved(id: Long) = File(cacheDir, "epg/source-$id.interleaved")

    /**
     * Downloads a source's file, saved gzipped (compressing it if the server sent plain XML). Returns the server's
     * version tags for it (for [meta]), or null when the server says it hasn't changed since the last download (then
     * the copy kept is used). [onProgress] gets the percentage done when the server gives the size.
     *
     * The request asks for gzip itself. OkHttp then gives the bytes as the server sent them, with their size: XML that
     * the server packs on the way is saved as it came. Without this, OkHttp unpacked it, with no size, and it was
     * packed again here.
     */
    fun download(s: EpgSourceEntity, client: OkHttpClient, onProgress: (Int) -> Unit): String? {
        val target = source(s.id)
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        val meta = meta(s.id)
        val (etag, modified) = versionOf(s)
        val request = Request.Builder().url(FreeGuides.addressNow(s.url)).header("Accept-Encoding", "gzip").apply {
            etag?.let { header("If-None-Match", it) }
            modified?.let { header("If-Modified-Since", it) }
        }.build()
        val tags = client.newCall(request).execute().use { response ->
            if (response.code == HttpURLConnection.HTTP_NOT_MODIFIED) return null
            if (!response.isSuccessful) throw GuideError.server(response.code)
            val length = response.body!!.contentLength()
            val counted = CountingInputStream(response.body!!.byteStream(), length, onProgress)
            val body = BufferedInputStream(counted, PEEK)
            val gz = body.startsGzip()
            // A packed file that the server packed again on the way: unpacked once, as OkHttp did.
            val twice = gz && response.header("Content-Encoding").equals("gzip", ignoreCase = true) && body.holdsGzip()
            tmp.outputStream().use { out ->
                if (gz) {
                    (if (twice) GZIPInputStream(body, 64 * 1024) else body).copyTo(out)
                } else {
                    object : GZIPOutputStream(out, 64 * 1024) {
                        init {
                            def.setLevel(Deflater.BEST_SPEED)
                        }
                    }.use { body.copyTo(it) }
                }
            }
            "${s.url}\n${response.header("ETag").orEmpty()}\n${response.header("Last-Modified").orEmpty()}\n"
        }
        meta.delete()
        if (!tmp.renameTo(target)) throw GuideError.notSaved()
        return tags
    }

    /**
     * The server's version tags for the copy of [s] kept, an ETag and a Last-Modified time: null for one that it did
     * not send, and both null when the copy is gone or is from another address.
     */
    private fun versionOf(s: EpgSourceEntity): Pair<String?, String?> {
        val lines = meta(s.id).takeIf { source(s.id).exists() && it.exists() }?.readLines().orEmpty()
        return lines.takeIf { it.firstOrNull() == s.url }.orEmpty().map { it.ifEmpty { null } }.let { it.getOrNull(1) to it.getOrNull(2) }
    }

    /** Whether the server gave a version tag for the copy of [s] kept: it can then say that the file has not changed. */
    fun hasVersion(s: EpgSourceEntity): Boolean = versionOf(s).let { (etag, modified) -> etag != null || modified != null }

    /** The source's file, unpacked; [onProgress] (if given) gets the percentage of it read so far. */
    fun open(sourceId: Long, onProgress: ((Int) -> Unit)? = null): InputStream {
        val file = source(sourceId)
        val raw: InputStream = file.inputStream().let { if (onProgress != null) CountingInputStream(it, file.length(), onProgress) else it }
        // Unpacked on a thread of its own, ahead of what reads it, at an update's priority.
        return ReadAhead(GZIPInputStream(raw.buffered(64 * 1024), 64 * 1024), name = "guide-unpack-$sourceId") { UpdatePriority.lower() }
    }

    /**
     * Runs [read], which reads the source's file to its end. If it fails (the file is cut short, or damaged), the file is
     * not kept as the server's version: the next update downloads it again. Its channels, at its start, read well, so
     * its tags were saved. Nothing checks the packed data as it downloads.
     */
    inline fun <T> forgetIfBad(sourceId: Long, read: () -> T): T =
        runCatching(read).onFailure { if (it !is CancellationException) meta(sourceId).delete() }.getOrThrow()

    private fun InputStream.gzipMagic() = read() == 0x1f && read() == 0x8b

    private fun InputStream.startsGzip(): Boolean {
        mark(2)
        return gzipMagic().also { reset() }
    }

    /** Whether this gzip stream's content also starts as gzip. It reads no more than the buffer keeps ([PEEK]). */
    private fun BufferedInputStream.holdsGzip(): Boolean {
        mark(PEEK)
        // A small buffer, so that the unpacking reads little more than the gzip header, which the mark keeps.
        return runCatching { GZIPInputStream(this, 512).gzipMagic() }.getOrDefault(false)
            .also { reset() }
    }

    /** The address, then the server's version tags (ETag, Last-Modified), of the downloaded file: to ask next time whether it changed. */
    fun meta(id: Long) = File(cacheDir, "epg/source-$id.meta")

    private companion object {
        /** The start of a download kept to look at, in bytes. */
        const val PEEK = 64 * 1024
    }
}
