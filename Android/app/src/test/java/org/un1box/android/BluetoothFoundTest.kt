package org.un1box.android

import org.junit.Assert.*
import org.junit.Test

class BluetoothFoundTest {
    private fun device(address: String, signal: Int, name: String = "Phone") =
        NearbyDevice(address, name, "phone", signal, paired = false)

    @Test fun theClosestDeviceComesFirst() {
        val list = listOf(device("AA", -80), device("BB", -40)).withFound(device("CC", -60))
        assertEquals(listOf("BB", "CC", "AA"), list.map { it.address })
    }

    @Test fun aSecondReportReplacesTheFirstForItsAddress() {
        // The scan answers for the same device again: one row, and the newest signal.
        val list = listOf(device("AA", -82, "Old name")).withFound(device("AA", -55, "New name"))
        assertEquals(1, list.size)
        assertEquals("New name", list.single().name)
        assertEquals(-55, list.single().signal)
    }

    @Test fun anEmptyListIsJustTheOneFound() {
        assertEquals(listOf("AA"), emptyList<NearbyDevice>().withFound(device("AA", -70)).map { it.address })
    }
}
