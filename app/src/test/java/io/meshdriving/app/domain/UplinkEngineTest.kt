package io.meshdriving.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UplinkEngineTest {

    private val now = 1_700_000_000_000L

    @Test
    fun payloadWeights() {
        assertEquals(0.0, UplinkEngine.weightFor(UplinkEngine.PAYLOAD_TRACE), 1e-9)
        assertEquals(0.30, UplinkEngine.weightFor(UplinkEngine.PAYLOAD_CONTROL), 1e-9)
        assertEquals(0.55, UplinkEngine.weightFor(UplinkEngine.PAYLOAD_ADVERT), 1e-9)
        assertEquals(1.0, UplinkEngine.weightFor(2), 1e-9) // text message
        assertEquals(1.0, UplinkEngine.weightFor(5), 1e-9) // group text
    }

    @Test
    fun emptyObservationsYieldNoCarrier() {
        val ev = UplinkEngine.evaluate(emptyList(), now, 120)
        assertNull(ev.current)
        assertTrue(ev.alternatives.isEmpty())
        assertEquals(0, ev.totalEvents)
        assertNull(ev.lastEventTs)
        assertEquals("No data", ev.confidenceLabel)
    }

    @Test
    fun recentTrafficOutweighsOlderAdverts() {
        val observations = listOf(
            CarrierObservation(now - 10_000, "A", 1.0, 5.0, -80),
            CarrierObservation(now - 20_000, "A", 0.55, 6.0, -82),
            CarrierObservation(now - 5_000, "B", 1.0, 2.0, -95),
            CarrierObservation(now - 30_000, "B", 1.0, 3.0, -92),
        )
        val ev = UplinkEngine.evaluate(observations, now, 120)
        val cur = ev.current!!
        assertEquals("B", cur.key)
        assertEquals(1, ev.alternatives.size)
        assertEquals("A", ev.alternatives[0].key)
        assertEquals(4, ev.totalEvents)
        assertEquals(now - 5_000, ev.lastEventTs)
        assertEquals(2, cur.count)
        assertEquals(2.0, cur.lastSnr, 1e-9)
        assertEquals(3.0, cur.maxSnr, 1e-9)
        assertEquals(2.5, cur.avgSnr, 1e-9)
        assertEquals(-95, cur.lastRssi)
        assertEquals(1.0, cur.share + ev.alternatives[0].share, 1e-9)
        assertTrue(cur.share > 0.5)
        assertEquals("Medium confidence", ev.confidenceLabel)
    }

    @Test
    fun singleCarrierIsHighConfidence() {
        val observations = listOf(
            CarrierObservation(now - 1_000, "A", 1.0, 7.0, -70),
            CarrierObservation(now - 2_000, "A", 1.0, 8.0, -68),
        )
        val ev = UplinkEngine.evaluate(observations, now, 120)
        assertEquals("A", ev.current!!.key)
        assertEquals(1.0, ev.current!!.share, 1e-9)
        assertEquals("High confidence", ev.confidenceLabel)
        assertTrue(ev.alternatives.isEmpty())
    }

    @Test
    fun tracePacketsAndZeroWeightAreIgnored() {
        val observations = listOf(
            CarrierObservation(now - 1_000, "A", 1.0, 7.0, -70),
            CarrierObservation(now - 500, "B", 0.0, 9.0, -60), // trace
        )
        val ev = UplinkEngine.evaluate(observations, now, 120)
        assertEquals("A", ev.current!!.key)
        assertEquals(1, ev.totalEvents)
    }

    @Test
    fun observationsOutsideWindowAreDropped() {
        val observations = listOf(
            CarrierObservation(now - 121_000, "OLD", 1.0, 9.0, -60),
            CarrierObservation(now - 60_000, "NEW", 1.0, 4.0, -90),
            CarrierObservation(now + 10_000, "FUTURE", 1.0, 9.0, -60), // more than 5 s ahead
        )
        val ev = UplinkEngine.evaluate(observations, now, 120)
        assertEquals("NEW", ev.current!!.key)
        assertEquals(1, ev.totalEvents)
        assertTrue(ev.alternatives.isEmpty())
    }

    @Test
    fun decayFadesOlderPacketsWithinWindow() {
        val halfLife = 40_000L // window 120 s / 3
        val observations = listOf(
            CarrierObservation(now - halfLife, "OLD", 1.0, 1.0, -90), // one half-life old
            CarrierObservation(now - 1_000, "RECENT", 1.0, 2.0, -88),
        )
        val ev = UplinkEngine.evaluate(observations, now, 120)
        assertEquals("RECENT", ev.current!!.key)
        val oldScore = ev.alternatives[0].score
        val recentScore = ev.current!!.score
        // OLD score = 0.15 + 0.85 * 0.5 = 0.575 ; RECENT is close to 1.0
        assertEquals(0.575, oldScore, 0.02)
        assertTrue(recentScore > 0.95)
    }

    @Test
    fun shortWindowIsClampedToTenSeconds() {
        val ev = UplinkEngine.evaluate(
            listOf(CarrierObservation(now - 8_000, "A", 1.0, 5.0, -80)),
            now, 2,
        )
        assertEquals(10_000L, ev.windowMs)
        assertNotNull(ev.current)
    }

    @Test
    fun alternativesAreCappedAndOrderedByScore() {
        val observations = (1..6).map { i ->
            CarrierObservation(now - i * 1_000L, "C$i", 1.0, i.toDouble(), -80)
        }
        val ev = UplinkEngine.evaluate(observations, now, 120, maxAlternatives = 4)
        assertEquals("C1", ev.current!!.key)
        assertEquals(4, ev.alternatives.size)
        assertEquals(listOf("C2", "C3", "C4", "C5"), ev.alternatives.map { it.key })
        assertEquals(6, ev.totalEvents)
    }

    @Test
    fun confidenceThresholds() {
        // The label describes the top candidate's share of the decayed score.
        fun labelFor(vararg weights: Double): String {
            val keys = listOf("A", "B", "C", "D")
            val observations = weights.mapIndexed { i, w -> CarrierObservation(now - i, keys[i], w, 1.0, -80) }
            return UplinkEngine.evaluate(observations, now, 120).confidenceLabel
        }
        assertEquals("High confidence", labelFor(0.70, 0.30))
        assertEquals("Medium confidence", labelFor(0.50, 0.50))
        assertEquals("Medium confidence", labelFor(0.40, 0.30, 0.30))
        assertEquals("Low confidence", labelFor(0.35, 0.33, 0.32))
    }

    @Test
    fun geoCases() {
        // One degree of longitude on the equator is ~111.19 km.
        val d = Geo.haversineMeters(0.0, 0.0, 0.0, 1.0)
        assertEquals(111_195.0, d, 50.0)
        assertEquals(0.0, Geo.haversineMeters(52.5, 13.4, 52.5, 13.4), 1e-6)
        // Berlin -> Paris is roughly 878 km.
        val bp = Geo.haversineMeters(52.52, 13.405, 48.8566, 2.3522)
        assertEquals(878_000.0, bp, 5_000.0)

        assertTrue(Geo.isValid(52.5, 13.4))
        assertFalse(Geo.isValid(0.0, 0.0))
        assertFalse(Geo.isValid(null, 13.4))
        assertFalse(Geo.isValid(91.0, 0.0))
        assertFalse(Geo.isValid(10.0, 181.0))
        assertFalse(Geo.isValid(Double.NaN, 10.0))
    }
}
