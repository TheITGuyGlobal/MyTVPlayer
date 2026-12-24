package com.biskyt.mytvplayer.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection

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
 * An HTTP source whose requests from inside a file go straight to where the file's address was redirected to (see
 * [Redirects]). A request from the start of a file, as every request of a live stream is, goes to the address given.
 */
@UnstableApi
internal class DirectRanges(private val upstream: HttpDataSource, private val redirects: Redirects) : HttpDataSource by upstream {
    override fun open(dataSpec: DataSpec): Long {
        val direct = if (dataSpec.position > 0) redirects.of(dataSpec.uri) else null
        if (direct != null) {
            // Only "this part of the file" counts as the server's yes: anything else can be another file or an error page.
            val length = try {
                upstream.open(dataSpec.withUri(direct)).takeIf { upstream.responseCode == HttpURLConnection.HTTP_PARTIAL }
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
    }
}
