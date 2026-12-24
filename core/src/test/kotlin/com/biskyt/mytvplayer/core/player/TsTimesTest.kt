package com.biskyt.mytvplayer.core.player

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A made-up MPEG-TS file: 188-byte packets, a clock (PCR) in each tenth packet. */
class TsTimesTest {
    /** One packet of stream [pid], with the clock [clockMs] if given. */
    private fun packet(pid: Int, clockMs: Long? = null): ByteArray {
        val p = ByteArray(188) { 0x11 }
        p[0] = 0x47
        p[1] = (pid shr 8 and 0x1F).toByte()
        p[2] = pid.toByte()
        if (clockMs == null) {
            p[3] = 0x10
        } else {
            val ticks = clockMs * 90
            p[3] = 0x30
            p[4] = 7
            p[5] = 0x10
            p[6] = (ticks shr 25).toByte()
            p[7] = (ticks shr 17).toByte()
            p[8] = (ticks shr 9).toByte()
            p[9] = (ticks shr 1).toByte()
            p[10] = (ticks shl 7).toByte()
        }
        return p
    }

    /**
     * [seconds] of file from the clock [fromMs]: [packetsPerSecond] packets a second, each tenth with the clock. [rate]
     * gives another number of packets for a second (a bit rate that changes).
     */
    private fun file(
        seconds: Int,
        fromMs: Long = 53_280_000,
        packetsPerSecond: Int = 100,
        rate: (Int) -> Int = { packetsPerSecond }
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (s in 0 until seconds) {
            val n = rate(s)
            for (i in 0 until n) out.write(packet(256, if (i % 10 == 0) fromMs + s * 1000L + i * 1000L / n else null))
        }
        return out.toByteArray()
    }

    private fun TsTimes.feedAll(data: ByteArray, position: Long = 0, step: Int = 7_001) {
        var at = 0
        while (at < data.size) {
            val n = minOf(step, data.size - at)
            feed(data, at, n, position + at)
            at += n
        }
    }

    @Test
    fun `the moments of what was read are found, whatever the size of each read`() {
        val data = file(60)
        // (A read of three packets at least finds where they start: a player reads far more at a time.)
        for (step in listOf(600, 1_000, 7_001, 65_536)) {
            val times = TsTimes().apply { feedAll(data, step = step) }
            // 100 packets a second: second 30 starts at packet 3,000.
            assertEquals("step $step", 30 * 100 * 188L, times.byteAt(30_000, data.size.toLong(), 60_000))
            assertEquals("step $step", 30_000L, times.offsetAt(30 * 100 * 188L))
            assertEquals("step $step", 0L, times.offsetAt(0))
        }
    }

    @Test
    fun `with nothing read, a moment is in proportion to the whole file`() {
        assertEquals(500_000L, TsTimes().byteAt(15_000, 2_000_000, 60_000))
        assertNull(TsTimes().offsetAt(0))
    }

    @Test
    fun `a moment in a part not read is between the nearest known points, not in proportion to the whole file`() {
        // The first 30 s have twice the bit rate of the last 30 s.
        val data = file(60) { if (it < 30) 200 else 100 }
        val total = data.size.toLong()
        val middle = 30 * 200 * 188L
        // Only the start and seconds 30 to 34 were read (a skip landed there).
        val times = TsTimes()
        times.feedAll(data.copyOfRange(0, 2 * 200 * 188))
        times.feedAll(data.copyOfRange(middle.toInt(), middle.toInt() + 5 * 100 * 188), position = middle)
        // Second 45 is after the point at second 34: in a line from there to the file's end.
        val truth = middle + 15 * 100 * 188L
        assertTrue(abs(times.byteAt(45_000, total, 60_000) - truth) < 100 * 188)
        // In proportion to the whole file, it is 5 s of the last part's rate off.
        assertTrue(abs(TsTimes().byteAt(45_000, total, 60_000) - truth) > 4 * 100 * 188)
        // The place that a skip lands at says exactly which moment it is.
        assertEquals(32_000L, times.offsetAt(middle + 2 * 100 * 188L))
    }

    @Test
    fun `packets that start at another place after a join of two files are found again`() {
        // As a provider joins the files of two minutes: the second one starts 100 bytes in.
        val first = file(30)
        val second = file(30, fromMs = 53_280_000 + 30_000)
        val data = first + ByteArray(100) { 0x22 } + second
        val times = TsTimes().apply { feedAll(data) }
        assertEquals(45_000L, times.offsetAt(first.size + 100 + 15 * 100 * 188L))
    }

    @Test
    fun `a clock that goes back makes the points useless, and the whole file's proportion is used`() {
        // Ten minutes back (not the clock's own new start after 26 hours, which is far more).
        val data = file(30) + file(30, fromMs = 53_280_000 - 600_000)
        val times = TsTimes().apply { feedAll(data) }
        assertNull(times.offsetAt(0))
        assertEquals(data.size / 2L, times.byteAt(30_000, data.size.toLong(), 60_000))
    }

    @Test
    fun `a file that is not MPEG-TS gives no points`() {
        val times = TsTimes().apply { feedAll(ByteArray(500_000) { (it * 31).toByte() }) }
        assertNull(times.offsetAt(0))
    }
}
