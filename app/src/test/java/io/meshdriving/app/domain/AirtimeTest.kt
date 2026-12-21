package io.meshdriving.app.domain

import io.meshdriving.app.data.RxEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AirtimeTest {

    private val now = 1_700_000_000_000L

    @Test
    fun matchesSemtechReferenceValues() {
        // SF7 / BW125 kHz / CR 4/5, 10-byte payload, preamble 8, explicit header, CRC on.
        val sf7 = Airtime.timeOnAirMs(10, sf = 7, bwHz = 125_000L, codingRate = 5)
        assertEquals(41.216, sf7, 0.01)

        // SF12 / BW125 kHz / CR 4/5, 10-byte payload (low-data-rate optimisation kicks in).
        val sf12 = Airtime.timeOnAirMs(10, sf = 12, bwHz = 125_000L, codingRate = 5)
        assertEquals(991.232, sf12, 0.05)
    }

    @Test
    fun acceptsBothCodingRateConventions() {
        val denominatorStyle = Airtime.timeOnAirMs(20, sf = 9, bwHz = 125_000L, codingRate = 5)
        val numeratorStyle = Airtime.timeOnAirMs(20, sf = 9, bwHz = 125_000L, codingRate = 1)
        assertEquals(denominatorStyle, numeratorStyle, 1e-9)
        val cr48 = Airtime.timeOnAirMs(20, sf = 9, bwHz = 125_000L, codingRate = 8)
        val cr45 = Airtime.timeOnAirMs(20, sf = 9, bwHz = 125_000L, codingRate = 4)
        assertEquals(cr48, cr45, 1e-9)
    }

    @Test
    fun longerPayloadsAndWiderBandwidthsScaleAsExpected() {
        val small = Airtime.timeOnAirMs(10, sf = 8, bwHz = 125_000L, codingRate = 5)
        val large = Airtime.timeOnAirMs(100, sf = 8, bwHz = 125_000L, codingRate = 5)
        assertEquals(true, large > small)
        val wide = Airtime.timeOnAirMs(10, sf = 8, bwHz = 250_000L, codingRate = 5)
        assertEquals(small / 2.0, wide, 1e-6)
    }

    @Test
    fun invalidRadioParametersYieldZero() {
        assertEquals(0.0, Airtime.timeOnAirMs(10, sf = 4, bwHz = 125_000L, codingRate = 5), 1e-9)
        assertEquals(0.0, Airtime.timeOnAirMs(10, sf = 13, bwHz = 125_000L, codingRate = 5), 1e-9)
        assertEquals(0.0, Airtime.timeOnAirMs(10, sf = 8, bwHz = 0L, codingRate = 5), 1e-9)
        assertEquals(0.0, Airtime.timeOnAirMs(-1, sf = 8, bwHz = 125_000L, codingRate = 5), 1e-9)
    }

    private fun event(ts: Long, packetLen: Int) = RxEvent(
        id = 1, ts = ts, nodeKey = "n", hashHex = "aa", snr = 1.0, rssi = -90,
        routeType = 1, payloadType = 2, hops = 1, hashSize = 2, pathHex = "aabb",
        packetLen = packetLen, lat = null, lon = null, speedMps = null,
    )

    @Test
    fun channelLoadAggregatesOnlyEventsInsideWindow() {
        val airtime = Airtime.timeOnAirMs(100, sf = 9, bwHz = 125_000L, codingRate = 5)
        val events = listOf(
            event(now - 10_000L, 100),
            event(now - 20_000L, 100),
            event(now - 61_000L, 100), // outside 60 s window
            event(now + 1_000L, 100), // small clock skew is tolerated
        )
        val load = ChannelLoadEngine.evaluate(events, now, 60, 9, 125_000L, 5)
        assertNotNull(load)
        load!!
        assertEquals(3, load.packets)
        assertEquals(airtime * 3, load.airtimeMs, 1e-6)
        assertEquals(airtime * 3 / 60_000.0 * 100.0, load.utilizationPct, 1e-9)
        assertEquals("Normal", load.label)
    }

    @Test
    fun channelLoadLabelsFollowUtilizationThresholds() {
        // One SF12 packet is ~1 s on air, so fill the window with a known number of them.
        fun labelFor(count: Int): String {
            val events = List(count) { event(now - 1_000L - it, 10) }
            val load = ChannelLoadEngine.evaluate(events, now, 60, 12, 125_000L, 5)!!
            assertEquals(count, load.packets)
            return load.label
        }
        assertEquals("Quiet", labelFor(0))
        assertEquals("Quiet", labelFor(1)) // ~1.65 %
        assertEquals("Normal", labelFor(2)) // ~3.3 %
        assertEquals("Busy", labelFor(7)) // ~11.6 %
        assertEquals("Congested", labelFor(20)) // ~33 %
    }

    @Test
    fun channelLoadRejectsMissingRadioParameters() {
        assertNull(ChannelLoadEngine.evaluate(emptyList(), now, 60, 0, 125_000L, 5))
        assertNull(ChannelLoadEngine.evaluate(emptyList(), now, 60, 9, 0L, 5))
        assertNull(ChannelLoadEngine.evaluate(emptyList(), now, 0, 9, 125_000L, 5))
    }
}
