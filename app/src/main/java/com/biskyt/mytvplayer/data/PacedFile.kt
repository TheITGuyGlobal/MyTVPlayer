package com.biskyt.mytvplayer.data

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

/**
 * A file for a large download: it waits for the storage after each [STEP_BYTES]. Android keeps what an app writes in
 * memory, and writes it to the storage later. A TV's storage can be much slower than its network: 5 to 9 MB a second on
 * the owner's Philips TV (2026-12-31), where an update downloaded 131 MB of lists in 12 seconds. All that waited in the
 * queue of the storage, so the database and the screen (which reads the app's own code from there) waited up to 24
 * seconds for their turn. With a wait after each step, the queue stays short, and only the download is slower.
 */
internal class PacedFile(file: File, private val sync: (FileOutputStream) -> Unit = { it.fd.sync() }) : OutputStream() {
    private val out = FileOutputStream(file)
    private var waiting = 0

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        waiting += len
        if (waiting >= STEP_BYTES) step()
    }

    private fun step() {
        waiting = 0
        sync(out)
    }

    /** Waits for the rest too: a list can come as many small files. */
    override fun close() = out.use { if (waiting > 0) step() }

    companion object {
        const val STEP_BYTES = 1024 * 1024
    }
}

/** Packs what it gets into [out], as fast as it can: the lists are then about a fifth of their size. */
internal fun fastGzip(out: OutputStream): GZIPOutputStream = object : GZIPOutputStream(out, 64 * 1024) {
    init {
        def.setLevel(Deflater.BEST_SPEED)
    }
}
