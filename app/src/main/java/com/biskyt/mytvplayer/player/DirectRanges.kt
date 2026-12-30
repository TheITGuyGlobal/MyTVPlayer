package com.biskyt.mytvplayer.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.biskyt.mytvplayer.core.player.TsTimes
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException

/**
 * Where the addresses of the stream that plays were redirected to. A provider's address for a film, an episode or a
 * catch-up stream only redirects to the server that has the file, with a key in the new address. The player asks for
 * such a file many times: 3 times as it opens (the start, the end for its length, the start again), and 2 or 3 times
 * for each skip. Measured with the owner's provider (2026-12-24): its redirect takes 0.85 s each time, and the file's
 * server 0.3 s.
 *
 * So only a stream's first request, from its start, goes to the provider's address. A later request from inside the
 * file ([DirectRanges]) goes straight to the address that the redirect gave. If that fails (a key used once or too
 * old, a server that stopped), the request goes to the provider's address again, and this stream's later ones do too.
 */
internal class Redirects {
    // The newest few: a film or a catch-up stream has one address, and an HLS stream a new one for each part.
    private val known = object : LinkedHashMap<Uri, Uri>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, Uri>) = size > KEPT
    }

    /** A new stream: nothing of the last one is used. */
    @Synchronized
    fun clear() = known.clear()

    /** The address that [address] was redirected to, if it can be used. */
    @Synchronized
    fun of(address: Uri): Uri? = known[address]?.takeIf { it != REFUSED }

    /** A request to the redirect's address failed: [address] is used from now on. */
    @Synchronized
    fun refused(address: Uri) {
        known[address] = REFUSED
    }

    /**
     * [address] opened as [opened] (the same when it was not redirected). The newest address counts: a stream that is
     * opened again gets a new key, and the last one can be too old by then.
     */
    @Synchronized
    fun opened(address: Uri, opened: Uri?) {
        if (opened != null && opened != address && known[address] != REFUSED) known[address] = opened
    }

    private companion object {
        val REFUSED: Uri = Uri.EMPTY
        const val KEPT = 8
    }
}

/**
 * A file that plays from a place inside it, as a stream of its own (the owner, 2026-12-24: a skip in catch-up was
 * still slow). A provider's catch-up stream is one MPEG-TS file, which has no index: to skip in it, the player
 * searches for the moment with 2 or 3 requests. With the place worked out by the app ([times]), the file is opened
 * [from] that byte with one request, and the player gets no length for it: it then plays what comes, with no look at
 * the file's end and no search.
 */
internal class FilePart {
    /** The address of the stream that plays. */
    @Volatile var stream: Uri? = null
        private set

    /** The byte of the file that the stream starts at (0: the whole file, as the player asks for it). */
    @Volatile var from = 0L
        private set

    /** The file's whole length, from its first open at its start (0: not known). */
    @Volatile var bytes = 0L

    /** Where the file's moments are, noted as its bytes are read: only for a stream that asks for it. */
    @Volatile var times: TsTimes? = null
        private set

    /** The clock at the start of a live stream, only for a stream that asks for it. */
    @Volatile var liveClock: TsTimes? = null
        private set

    /**
     * A new stream at [address], from its start. With [noteTimes], where its moments are is noted as it is read. With
     * [noteClock], only its clock at its start.
     */
    fun whole(address: Uri, noteTimes: Boolean, noteClock: Boolean = false) {
        stream = address
        from = 0
        bytes = 0
        times = if (noteTimes) TsTimes() else null
        liveClock = if (noteClock) TsTimes(startOnly = true) else null
    }

    /** The live stream opens again: its clock can be another one now (its encoder started again). */
    fun again() {
        if (liveClock != null) liveClock = TsTimes(startOnly = true)
    }

    /** The same stream again, from [byte] of its file. */
    fun part(byte: Long) {
        from = byte
    }
}

/**
 * An HTTP source whose requests from inside a file go straight to where the file's address was redirected to (see
 * [Redirects]). A request from the start of a file, as every request of a live stream is, goes to the address given,
 * except a later one for a catch-up file whose length is known (see [openAt]).
 * It also opens a file from a place inside it as a stream of its own (see [FilePart]).
 */
@UnstableApi
internal class DirectRanges(
    private val upstream: HttpDataSource,
    private val redirects: Redirects,
    private val part: FilePart = FilePart(),
    private val resumeWaitMs: Long = RESUME_WAIT_MS,
) : HttpDataSource by upstream {
    /** Where the next byte read is in the file. */
    private var at = 0L

    /**
     * The times of the file that this source reads: those of the stream that plays, as it was when this source opened.
     * A source of the stream before goes on for a moment after a new stream starts, and its bytes are not the new file's.
     */
    private var times: TsTimes? = null

    /** The request of a part of the file (see [FilePart]), to go on from after a failure; null for any other request. */
    private var partSpec: DataSpec? = null

    /** How many times in a row the part's connection was opened again with no byte read. */
    private var resumes = 0

    override fun open(dataSpec: DataSpec): Long {
        val mine = dataSpec.uri == part.stream
        times = if (mine) part.times ?: part.liveClock else null
        val from = if (mine) part.from else 0L
        partSpec = null
        if (from == 0L) return openAt(dataSpec).also { if (mine && dataSpec.position == 0L && it > 0) part.bytes = it }
        val spec = dataSpec.buildUpon().setPosition(from + dataSpec.position).build()
        openAt(spec)
        partSpec = spec
        resumes = 0
        // No length: the player then takes what comes as a stream that it cannot skip in.
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        while (true) {
            val read = try {
                upstream.read(buffer, offset, length)
            } catch (e: IOException) {
                resume(e)
                continue
            }
            if (read > 0) {
                times?.feed(buffer, offset, read, at)
                at += read
                resumes = 0
            }
            return read
        }
    }

    /**
     * After the read of a part failed with [e]: opens the file again from the byte that it got to. The player cannot do
     * this itself: with no length, it takes the stream as live and loads it again from its start, which is the place of
     * the skip (seen with a sample of a real stream: the picture went back to there). A film's file has a length, and
     * the player goes on from the byte itself. Throws [e] when this is not a part, the load was stopped, or the file
     * gave no byte in [RESUME_TRIES] tries in a row.
     */
    private fun resume(e: IOException) {
        val spec = partSpec
        if (spec == null || stopped(e)) throw e
        while (resumes < RESUME_TRIES) {
            // (Not before the first try: a connection that the server closed while the player was paused opens at once.)
            if (resumes > 0) pause(resumeWaitMs)
            resumes++
            runCatching { upstream.close() }
            try {
                openAt(spec.buildUpon().setPosition(at).build())
                return
            } catch (again: IOException) {
                if (stopped(again)) throw again
                Log.i(TAG, "The part did not open again", again)
            }
        }
        throw e
    }

    /** The player stopped the load (a new skip): not a failure. A read that timed out is a failure. */
    private fun stopped(e: IOException) = listOf(e, e.cause).any { it is InterruptedIOException && it !is SocketTimeoutException }

    private fun pause(ms: Long) = try {
        Thread.sleep(ms)
    } catch (_: InterruptedException) {
        // The player stopped the load.
        throw InterruptedIOException()
    }

    private fun openAt(dataSpec: DataSpec): Long {
        at = dataSpec.position
        val start = dataSpec.position == 0L
        // The start of a catch-up file again, once its first open gave its length: the player asks for the start two
        // times as it opens such a file (before and after it reads the end for the length). The provider's address
        // can refuse a request that comes soon after another (error 401, seen with the owner's provider, 2026-12-24:
        // one connection for each account), and its redirect takes longer than the file's own server.
        val fileAgain = start && dataSpec.uri == part.stream && part.times != null && part.bytes > 0
        val direct = if (!start || fileAgain) redirects.of(dataSpec.uri) else null
        if (direct != null) {
            // Only "this part of the file" counts as the server's yes (from the start, the file itself too): anything
            // else can be another file or an error page.
            val length = try {
                upstream.open(dataSpec.withUri(direct)).takeIf {
                    upstream.responseCode == HttpURLConnection.HTTP_PARTIAL || start && upstream.responseCode == HttpURLConnection.HTTP_OK
                }
            } catch (e: InterruptedIOException) {
                // A load that the player stopped (a new skip) is not the server's failure.
                throw e
            } catch (e: IOException) {
                if (e.cause is InterruptedIOException) throw e
                Log.i(TAG, "The redirect's address failed: the provider's address again", e)
                null
            }
            if (length != null) return length
            runCatching { upstream.close() }
            redirects.refused(dataSpec.uri)
        }
        return upstream.open(dataSpec).also { redirects.opened(dataSpec.uri, upstream.uri) }
    }

    private companion object {
        const val TAG = "DirectRanges"

        /** How many times in a row a part's connection is opened again with no byte read, before its failure is the player's. */
        const val RESUME_TRIES = 4
        const val RESUME_WAIT_MS = 2_000L
    }
}
