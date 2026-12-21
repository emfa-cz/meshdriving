package io.meshdriving.app.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleScannerFilterTest {

    @Test
    fun acceptsMeshCoreServiceUuid() {
        assertTrue(advertisesMeshCore(listOf("6e400001-b5a3-f393-e0a9-e50e24dcca9e")))
        assertTrue(
            advertisesMeshCore(
                listOf("0000180f-0000-1000-8000-00805f9b34fb", "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
            ),
        )
    }

    @Test
    fun rejectsOtherAdvertisers() {
        assertFalse(advertisesMeshCore(emptyList()))
        assertFalse(advertisesMeshCore(listOf("0000180f-0000-1000-8000-00805f9b34fb")))
        // The RX/TX characteristics share the base UUID but are not the advertised service.
        assertFalse(advertisesMeshCore(listOf("6e400002-b5a3-f393-e0a9-e50e24dcca9e")))
        assertFalse(advertisesMeshCore(listOf("6e400003-b5a3-f393-e0a9-e50e24dcca9e")))
    }
}
