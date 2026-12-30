package com.violetwire.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class VodTextTest {
    @Test
    fun readsBothTwitchAndKickDates() {
        val zone = ZoneId.of("America/Los_Angeles")
        assertEquals(vodDate("2026-12-27T20:27:38Z", zone), vodDate("2026-12-27 20:27:38", zone))
        assertNull(vodDate("", zone))
    }

    @Test
    fun formatsLengths() {
        assertEquals("10:27:46", vodDuration(37_666))
        assertEquals("1:05", vodDuration(65))
    }
}
