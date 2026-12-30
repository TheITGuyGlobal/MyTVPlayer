package com.biskyt.mytvplayer.core.player

/**
 * Where the moments of an MPEG-TS file are, from the file's own clock (its PCR time stamps, about one each 40 ms), as
 * the file's bytes go by. A provider's catch-up stream is such a file, with no index: to skip in it, a player searches
 * for the moment with 2 or 3 requests (the owner, 2026-12-24: a skip in catch-up was slow). With this, the app works
 * the place out itself, and a skip is one request.
 *
 * [feed] gets each run of bytes that is read, with its place in the file, on the thread that reads. It keeps one known
 * point (a place and its time) for each second of the file that went by. [byteAt] gives the place of a moment between
 * the two nearest known points, and [offsetAt] the moment of a place.
 *
 * [startOnly]: only the clock at the start is wanted ([start]), as for a live stream. Later bytes are not looked at.
 */
class TsTimes(private val startOnly: Boolean = false) {
    /** The stream's clock at its start ([clockMs]), and the time when that was read. */
    class Start(val clockMs: Long, val at: Long = System.currentTimeMillis())

    /** A place in the file and the file's clock there, in ms. */
    private class Point(val byte: Long, val clockMs: Long)

    private val points = ArrayList<Point>()

    /** The clock at the file's start, once its first bytes went by. */
    @get:Synchronized
    var start: Start? = null
        private set
    private val originMs: Long? get() = start?.clockMs

    /** The stream of the file that carries the clock: the first one seen with it. */
    private var clockPid = -1

    /** Where the next packet starts, or -1 when the packets' places are not known (the start, a jump, a join of two files). */
    private var nextPacket = -1L

    /** Where the bytes fed last ended: bytes fed from another place are a jump. */
    private var fedTo = -1L

    /** The clock does not rise with the place: the points are not used. */
    private var broken = false

    /** [length] bytes of the file from [data] at [offset], which are at [position] of the file. */
    @Synchronized
    fun feed(data: ByteArray, offset: Int, length: Int, position: Long) {
        if (broken || length <= 0 || startOnly && start != null) return
        if (position != fedTo) nextPacket = -1
        fedTo = position + length
        val end = offset + length
        var at = if (nextPacket < 0) offset else (nextPacket - position).toInt() + offset
        while (at < end) {
            if (nextPacket < 0) {
                at = syncFrom(data, at, end)
                if (at < 0) return
            } else if (data[at] != SYNC) {
                // Not a packet's start: two files were joined here. Look for the next packet from this place.
                nextPacket = -1
                continue
            }
            if (at + CLOCK_END <= end) read(data, at, position + (at - offset))
            at += PACKET
            nextPacket = position + (at - offset)
        }
    }

    /** The first place from [from] where three packets in a row start, or -1 if [data] has none before [end]. */
    private fun syncFrom(data: ByteArray, from: Int, end: Int): Int {
        var i = from
        while (i + 2 * PACKET < end) {
            if (data[i] == SYNC && data[i + PACKET] == SYNC && data[i + 2 * PACKET] == SYNC) return i
            i++
        }
        return -1
    }

    /** Notes the clock of the packet at [at] of [data], which is at [byte] of the file, if the packet has one. */
    private fun read(data: ByteArray, at: Int, byte: Long) {
        val hasField = data[at + 3].toInt() and ADAPTATION != 0
        if (!hasField || (data[at + 4].toInt() and 0xFF) < CLOCK_FIELD || data[at + 5].toInt() and HAS_CLOCK == 0) return
        val pid = (data[at + 1].toInt() and 0x1F shl 8) or (data[at + 2].toInt() and 0xFF)
        if (clockPid < 0) clockPid = pid
        if (pid != clockPid) return
        // 33 bits at 90 kHz.
        val ticks = (data[at + 6].toLong() and 0xFF shl 25) or (data[at + 7].toLong() and 0xFF shl 17) or
            (data[at + 8].toLong() and 0xFF shl 9) or (data[at + 9].toLong() and 0xFF shl 1) or (data[at + 10].toLong() and 0xFF shr 7)
        add(Point(byte, ticks / TICKS_PER_MS))
    }

    private fun add(p: Point) {
        if (broken) return
        if (originMs == null && p.byte < START_BYTES) start = Start(p.clockMs)
        // In order of place: after the last point before it.
        var i = points.size
        while (i > 0 && points[i - 1].byte > p.byte) i--
        val before = points.getOrNull(i - 1)
        val after = points.getOrNull(i)
        if (before != null && since(before, p) < 0 || after != null && since(p, after) < 0) {
            broken = true
            points.clear()
            start = null
            return
        }
        // One point for each second that went by.
        if (before != null && since(before, p) < APART_MS || after != null && since(p, after) < APART_MS) return
        points.add(i, p)
    }

    /** The time from [a] to [b]; the clock starts again from 0 after about 26 hours. */
    private fun since(a: Point, b: Point) = (b.clockMs - a.clockMs).let { if (it < -WRAP_MS / 2) it + WRAP_MS else it }

    /** How far into the file (in ms) the first known point at or after [byte] is, or null if none or the start is not known. */
    @Synchronized
    fun offsetAt(byte: Long): Long? {
        val origin = originMs ?: return null
        val p = points.firstOrNull { it.byte >= byte } ?: return null
        return (p.clockMs - origin).let { if (it < 0) it + WRAP_MS else it }
    }

    /**
     * The place of the moment [offsetMs] into a file of [totalBytes] and [totalMs]: between the nearest known points
     * before and after it, in a straight line. The file's start and end are known points too.
     */
    @Synchronized
    fun byteAt(offsetMs: Long, totalBytes: Long, totalMs: Long): Long {
        val origin = originMs
        var beforeMs = 0L
        var beforeByte = 0L
        var afterMs = totalMs
        var afterByte = totalBytes
        if (origin != null) {
            for (p in points) {
                val ms = (p.clockMs - origin).let { if (it < 0) it + WRAP_MS else it }
                if (ms <= offsetMs && ms >= beforeMs) {
                    beforeMs = ms
                    beforeByte = p.byte
                } else if (ms > offsetMs && ms < afterMs && p.byte > beforeByte) {
                    afterMs = ms
                    afterByte = p.byte
                    break
                }
            }
        }
        if (afterMs <= beforeMs || afterByte <= beforeByte) return beforeByte
        val part = (offsetMs - beforeMs).coerceIn(0, afterMs - beforeMs).toDouble() / (afterMs - beforeMs)
        return beforeByte + ((afterByte - beforeByte) * part).toLong()
    }

    internal companion object {
        private const val PACKET = 188
        private const val SYNC: Byte = 0x47

        /** A packet's bytes up to the end of its clock. */
        private const val CLOCK_END = 12
        private const val ADAPTATION = 0x20
        private const val HAS_CLOCK = 0x10

        /** The length of an adaptation field that has a clock, at least. */
        private const val CLOCK_FIELD = 7
        private const val TICKS_PER_MS = 90

        /** The clock starts again from 0 after this. */
        const val WRAP_MS = (1L shl 33) / TICKS_PER_MS

        /** A clock in the file's first bytes is the file's start. */
        private const val START_BYTES = 1_000_000L
        private const val APART_MS = 1_000L
    }
}
