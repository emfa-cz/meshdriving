package io.meshdriving.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkHealthTest {

    private val now = 1_700_000_000_000L

    private fun candidate(
        key: String,
        avgSnr: Double,
        share: Double,
        lastTs: Long = now - 1_000L,
    ) = UplinkCandidate(
        key = key, score = share * 10.0, share = share, lastTs = lastTs, count = 4,
        lastSnr = avgSnr, lastRssi = -80, maxSnr = avgSnr, avgSnr = avgSnr,
    )

    private fun eval(
        current: UplinkCandidate?,
        alternatives: List<UplinkCandidate> = emptyList(),
        windowMs: Long = 120_000L,
    ) = UplinkEvaluation(current, alternatives, if (current == null) 0 else 4, current?.lastTs, windowMs)

    @Test
    fun noTrafficYieldsNoData() {
        val h = LinkHealthEngine.evaluate(eval(null), now)
        assertFalse(h.hasData)
        assertEquals(0, h.score)
        assertEquals("No data", h.label)
        assertNull(h.avgSnr)
        assertNull(h.marginDb)
        assertNull(h.ageMs)
    }

    @Test
    fun strongFreshSingleLeaderScoresExcellent() {
        val c = candidate("A", avgSnr = 10.0, share = 1.0, lastTs = now - 1_000L)
        val h = LinkHealthEngine.evaluate(eval(c), now)
        assertTrue(h.hasData)
        assertEquals(40, h.signalPts)
        assertEquals(20, h.confidencePts)
        // Age 1 s of a 120 s window: ~19.8 -> 20 rounded.
        assertEquals(20, h.freshnessPts)
        // Sole leader gets the full margin bonus.
        assertEquals(20, h.marginPts)
        assertEquals(100, h.score)
        assertEquals("Excellent", h.label)
        assertNull(h.marginDb)
        assertEquals(10.0, h.avgSnr!!, 1e-9)
        assertEquals(1_000L, h.ageMs)
        assertEquals(1.0f, h.fraction, 1e-6f)
    }

    @Test
    fun weakOldContestedLeaderScoresPoorly() {
        val c = candidate("A", avgSnr = -22.0, share = 0.35, lastTs = now - 118_000L)
        val alt = candidate("B", avgSnr = -20.0, share = 0.34, lastTs = now - 100_000L)
        val h = LinkHealthEngine.evaluate(eval(c, listOf(alt)), now)
        assertEquals(0, h.signalPts)
        assertEquals(7, h.confidencePts) // 0.35 * 20 = 7
        assertEquals(0, h.freshnessPts) // only 2 s of 120 s left -> 0.33 -> 0
        assertEquals(0, h.marginPts) // negative margin
        assertEquals(7, h.score)
        assertEquals("Poor", h.label)
        assertEquals(-2.0, h.marginDb!!, 1e-9)
    }

    @Test
    fun marginRewardsClearSnrLeadOverRunnerUp() {
        val c = candidate("A", avgSnr = 4.0, share = 0.75)
        val smallLead = LinkHealthEngine.evaluate(
            eval(c, listOf(candidate("B", avgSnr = 2.0, share = 0.25))), now,
        )
        val bigLead = LinkHealthEngine.evaluate(
            eval(c, listOf(candidate("B", avgSnr = -8.0, share = 0.25))), now,
        )
        assertEquals(2.0, smallLead.marginDb!!, 1e-9)
        assertEquals(5, smallLead.marginPts) // 2 / 8 * 20 = 5
        assertEquals(20, bigLead.marginPts) // 12 dB clamps to full marks
        assertTrue(bigLead.score > smallLead.score)
    }

    @Test
    fun scoreIsClampedAndGradesMatchThresholds() {
        val c = candidate("A", avgSnr = 25.0, share = 1.0, lastTs = now)
        val h = LinkHealthEngine.evaluate(eval(c, listOf(candidate("B", avgSnr = 50.0, share = 0.0))), now)
        assertTrue(h.score in 0..100)
        assertEquals(40, h.signalPts)
        assertEquals(0, h.marginPts)

        assertEquals("Excellent", LinkHealthEngine.grade(80))
        assertEquals("Good", LinkHealthEngine.grade(79))
        assertEquals("Good", LinkHealthEngine.grade(60))
        assertEquals("Fair", LinkHealthEngine.grade(59))
        assertEquals("Fair", LinkHealthEngine.grade(40))
        assertEquals("Weak", LinkHealthEngine.grade(39))
        assertEquals("Weak", LinkHealthEngine.grade(20))
        assertEquals("Poor", LinkHealthEngine.grade(19))
    }

    @Test
    fun freshAgeIsRelativeToWindowLength() {
        val shortWindow = candidate("A", avgSnr = 5.0, share = 1.0, lastTs = now - 30_000L)
        val longWindow = candidate("A", avgSnr = 5.0, share = 1.0, lastTs = now - 30_000L)
        val hShort = LinkHealthEngine.evaluate(eval(shortWindow, windowMs = 60_000L), now)
        val hLong = LinkHealthEngine.evaluate(eval(longWindow, windowMs = 240_000L), now)
        assertEquals(10, hShort.freshnessPts) // half the window elapsed
        assertEquals(18, hLong.freshnessPts) // 30 s of 240 s elapsed
        assertTrue(hLong.score > hShort.score)
    }
}
