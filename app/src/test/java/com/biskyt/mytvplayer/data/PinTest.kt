package com.biskyt.mytvplayer.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parental controls' PIN (see Pin in ParentalRepository.kt). */
class PinTest {
    @Test
    fun `a PIN is kept hashed, and only the same PIN matches`() {
        val stored = Pin.hash("1234")
        assertFalse("1234" in stored)
        assertTrue(Pin.matches("1234", stored))
        assertFalse(Pin.matches("4321", stored))
        assertNotEquals(stored, Pin.hash("1234")) // a new salt each time
    }
}
