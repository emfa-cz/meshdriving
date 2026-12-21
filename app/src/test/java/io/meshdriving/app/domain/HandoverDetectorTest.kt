package io.meshdriving.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandoverDetectorTest {

    private val t0 = 1_700_000_000_000L

    @Test
    fun firstObservationOnlySetsBaseline() {
        val d = HandoverDetector(minStableMs = 5_000L)
        assertNull(d.observe("A", 4.0, 0.9, t0))
        assertEquals("A", d.currentKey())
        assertNull(d.observe("A", 5.0, 1.0, t0 + 1_000L))
        assertEquals("A", d.currentKey())
    }

    @Test
    fun requiresStableNewLeaderBeforeEmitting() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("A", 4.0, 0.8, t0)
        // B appears at t0 + 1 s; still pending at t0 + 5 s (4 s elapsed).
        assertNull(d.observe("B", -2.0, 0.6, t0 + 1_000L))
        assertNull(d.observe("B", -2.5, 0.62, t0 + 5_000L))
        assertEquals("A", d.currentKey())
        // At t0 + 6 s B has led for 5 full seconds: handover confirmed.
        val ev = d.observe("B", -2.5, 0.65, t0 + 6_000L)
        assertEquals("A", ev!!.fromKey)
        assertEquals("B", ev.toKey)
        assertEquals(4.0, ev.fromSnr!!, 1e-9)
        assertEquals(-2.5, ev.toSnr!!, 1e-9)
        assertEquals(0.8, ev.fromShare!!, 1e-9)
        assertEquals(0.65, ev.toShare!!, 1e-9)
        assertEquals("B", d.currentKey())
    }

    @Test
    fun flickerBetweenTwoCloseLeadersProducesNoEvents() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("A", 1.0, 0.52, t0)
        // B leads for 3 s, then A leads again.
        assertNull(d.observe("B", 0.8, 0.48, t0 + 1_000L))
        assertNull(d.observe("B", 0.8, 0.49, t0 + 4_000L))
        assertNull(d.observe("A", 1.0, 0.51, t0 + 5_000L))
        // A new B attempt must restart the stability timer.
        assertNull(d.observe("B", 0.9, 0.50, t0 + 6_000L))
        assertNull(d.observe("B", 0.9, 0.50, t0 + 10_000L))
        val ev = d.observe("B", 0.9, 0.50, t0 + 11_000L)
        assertEquals("A", ev!!.fromKey)
        assertEquals("B", ev.toKey)
    }

    @Test
    fun silenceKeepsActiveRelaySoNextDifferentRelayIsHandover() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("A", 3.0, 1.0, t0)
        // Window empties for a while.
        assertNull(d.observe(null, null, null, t0 + 130_000L))
        assertEquals("A", d.currentKey())
        // Later B appears and stays.
        assertNull(d.observe("B", 1.0, 1.0, t0 + 200_000L))
        val ev = d.observe("B", 1.2, 1.0, t0 + 205_000L)
        assertEquals("A", ev!!.fromKey)
        assertEquals("B", ev.toKey)
        assertEquals(3.0, ev.fromSnr!!, 1e-9)
        assertEquals(1.2, ev.toSnr!!, 1e-9)
    }

    @Test
    fun silenceCancelsPendingCandidate() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("A", 3.0, 1.0, t0)
        assertNull(d.observe("B", 1.0, 0.6, t0 + 1_000L))
        assertNull(d.observe(null, null, null, t0 + 3_000L))
        // B returns; its stability clock restarts here, so no event at t0 + 7 s.
        assertNull(d.observe("B", 1.0, 0.6, t0 + 4_000L))
        assertNull(d.observe("B", 1.0, 0.6, t0 + 7_000L))
        assertEquals("B", d.observe("B", 1.0, 0.6, t0 + 9_000L)!!.toKey)
    }

    @Test
    fun rebindDoesNotTriggerHandoverForResolvedHash() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("h:a1b2", 2.0, 1.0, t0)
        d.rebind("h:a1b2", "a1b2c3d4" + "0".repeat(56))
        assertEquals("a1b2c3d4" + "0".repeat(56), d.currentKey())
        // Same physical relay, now resolved: no event after the stability window.
        assertNull(d.observe("a1b2c3d4" + "0".repeat(56), 2.2, 1.0, t0 + 10_000L))
    }

    @Test
    fun resetClearsBaseline() {
        val d = HandoverDetector(minStableMs = 5_000L)
        d.observe("A", 2.0, 1.0, t0)
        d.reset()
        assertNull(d.currentKey())
        assertNull(d.observe("B", 1.0, 1.0, t0 + 10_000L))
        assertEquals("B", d.currentKey())
    }
}
