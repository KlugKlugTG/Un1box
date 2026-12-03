package org.un1box.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PinGuestClockTest {
    private fun recordDir(): File {
        val base = File(System.getProperty("java.io.tmpdir"), "un1box-pin-${System.nanoTime()}")
        File(base, "base").mkdirs()
        File(base, "base/device.lock.json").writeText("{\"format\":1}")
        return base
    }

    @Test
    fun missingDeviceReturnsNotFound() {
        val dir = File(System.getProperty("java.io.tmpdir"), "un1box-pin-missing-${System.nanoTime()}")
        assertEquals("Device record not found", pinGuestClock(dir, 123L))
    }

    @Test
    fun pinWritesEpochToStateFile() {
        val dir = recordDir()
        assertEquals("Guest clock pinned; applies at the next start", pinGuestClock(dir, 1700000000L))
        val f = File(dir, "state/rtc-epoch")
        assertTrue(f.isFile)
        assertEquals("1700000000", f.readText())
    }

    @Test
    fun zeroClearsPin() {
        val dir = recordDir()
        pinGuestClock(dir, 1700000000L)
        assertEquals("Guest uses the host clock from the next start", pinGuestClock(dir, 0L))
        assertFalse(File(dir, "state/rtc-epoch").exists())
    }

    @Test
    fun negativeClearsPin() {
        val dir = recordDir()
        pinGuestClock(dir, 1700000000L)
        pinGuestClock(dir, -5L)
        assertFalse(File(dir, "state/rtc-epoch").exists())
    }
}