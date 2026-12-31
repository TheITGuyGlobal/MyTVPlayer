package com.biskyt.mytvplayer.data

import java.util.zip.GZIPInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A large download waits for the storage as it goes, so that the rest of the app gets its turn. */
class PacedFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `the storage gets a large file in steps`() {
        val file = folder.newFile()
        var steps = 0
        PacedFile(file) { steps++ }.use { out -> repeat(80) { out.write(ByteArray(PacedFile.STEP_BYTES / 16)) } }
        assertEquals(5, steps)
        assertEquals(5L * PacedFile.STEP_BYTES, file.length())
        // A small file waits as it closes.
        PacedFile(file) { steps++ }.use { it.write(1) }
        assertEquals(6, steps)
    }

    @Test fun `a packed file reads as it was`() {
        val file = folder.newFile()
        val text = List(20_000) { """{"stream_id":$it,"name":"Film $it"}""" }.joinToString().toByteArray()
        fastGzip(PacedFile(file)).use { it.write(text) }
        assertArrayEquals(text, GZIPInputStream(file.inputStream()).use { it.readBytes() })
        assertTrue(file.length() < text.size / 3)
    }
}
