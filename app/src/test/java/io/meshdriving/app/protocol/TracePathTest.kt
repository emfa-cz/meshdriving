package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracePathTest {

    private val pubkey = "dd04" + "ab".repeat(30)

    @Test
    fun storedTwoByteRouteIsMirroredAroundTarget() {
        // out_path_len byte: hashLen 2 -> bits 6-7 = 1; hops = 3 -> 0x43
        val outPath = "aa01bb02cc03"
        val plan = TracePath.plan(pubkey, 0x43, outPath, devicePathHashMode = 1).getOrThrow()
        assertEquals(2, plan.hashLen)
        assertEquals(1, plan.flags)
        assertEquals(3, plan.outHops)
        assertFalse(plan.isDirect)
        assertEquals("dd04", plan.targetHash)
        assertEquals(3, plan.targetIndex)
        assertEquals(listOf("aa01", "bb02", "cc03", "dd04", "cc03", "bb02", "aa01"), plan.entries)
        assertEquals(14, plan.pathBytes.size)
        assertEquals("aa01bb02cc03dd04cc03bb02aa01", plan.pathHex)
    }

    @Test
    fun threeByteStoredHashesAreTruncatedToTwoBytes() {
        // hashLen 3 -> bits 6-7 = 2; hops = 2 -> 0x82
        val plan = TracePath.plan(pubkey, 0x82, "aa0102bb0304", devicePathHashMode = 2).getOrThrow()
        assertEquals(2, plan.hashLen)
        assertEquals(1, plan.flags)
        assertEquals(listOf("aa01", "bb03", "dd04", "bb03", "aa01"), plan.entries)
        assertEquals(2, plan.targetIndex)
        assertEquals(10, plan.pathBytes.size)
    }

    @Test
    fun oneByteStoredHashesStayOneByte() {
        // hashLen 1, hops 2 -> 0x02
        val plan = TracePath.plan(pubkey, 0x02, "a1b2", devicePathHashMode = 1).getOrThrow()
        assertEquals(1, plan.hashLen)
        assertEquals(0, plan.flags)
        assertEquals(listOf("a1", "b2", "dd", "b2", "a1"), plan.entries)
        assertEquals(5, plan.pathBytes.size)
    }

    @Test
    fun fourByteStoredHashesUseTwoByteTraceFlags() {
        // traceHashLen(4) == 4 -> flags 2; stored hashLen 4 -> bits 6-7 = 3; hops 1 -> 0xC1
        val plan = TracePath.plan(pubkey, 0xC1, "01020304", devicePathHashMode = 2).getOrThrow()
        assertEquals(4, plan.hashLen)
        assertEquals(2, plan.flags)
        assertEquals(listOf("01020304", "dd04abab", "01020304"), plan.entries)
        assertEquals(12, plan.pathBytes.size)
    }

    @Test
    fun noStoredPathFallsBackToDirectTrace() {
        // out_path_len 0xFF means unknown route
        val plan = TracePath.plan(pubkey, 0xFF, "", devicePathHashMode = 1).getOrThrow()
        assertTrue(plan.isDirect)
        assertEquals(0, plan.outHops)
        assertEquals(0, plan.targetIndex)
        assertEquals(2, plan.hashLen)
        assertEquals(1, plan.flags)
        assertEquals(listOf("dd04"), plan.entries)
        assertEquals("dd04", plan.targetHash)

        // hash mode 0 companions only understand 1-byte hashes
        val legacy = TracePath.plan(pubkey, 0xFF, "", devicePathHashMode = 0).getOrThrow()
        assertEquals(1, legacy.hashLen)
        assertEquals(0, legacy.flags)
        assertEquals(listOf("dd"), legacy.entries)
    }

    @Test
    fun zeroHopOutPathIsTreatedAsDirect() {
        val plan = TracePath.plan(pubkey, 0x00, "", devicePathHashMode = 1).getOrThrow()
        assertTrue(plan.isDirect)
        assertEquals(listOf("dd04"), plan.entries)
    }

    @Test
    fun storedPathShorterThanLengthByteFails() {
        val result = TracePath.plan(pubkey, 0x43, "aa01bb02", devicePathHashMode = 1)
        assertTrue(result.isFailure)
    }

    @Test
    fun invalidPublicKeyFails() {
        assertTrue(TracePath.plan("zz", 0xFF, "", 1).isFailure)
        assertTrue(TracePath.plan("aabb", 0xFF, "", 1).isFailure)
    }

    @Test
    fun tooManyHopsFails() {
        // 32 hops -> 65 entries, above the 64-entry limit
        val outPath = "ab".repeat(64)
        val result = TracePath.plan(pubkey, (1 shl 6) or 32, outPath, devicePathHashMode = 1)
        assertTrue(result.isFailure)
        assertNotNull(result.exceptionOrNull())
    }

    @Test
    fun storedPathHelpers() {
        assertFalse(TracePath.hasStoredPath(0xFF))
        assertFalse(TracePath.hasStoredPath(0x00))
        assertTrue(TracePath.hasStoredPath(0x42))
        assertEquals(2, TracePath.storedHashLen(0x42))
        assertEquals(2, TracePath.storedHopCount(0x42))
        assertEquals(listOf("aa01", "bb02"), TracePath.storedHops(0x42, "aa01bb02"))
        assertEquals(emptyList<String>(), TracePath.storedHops(0xFF, ""))
        assertEquals(listOf("aa", "bb", "cc"), TracePath.storedHops(0x03, "aabbcc"))
    }

    @Test
    fun entriesToBytesConcatenatesHex() {
        val bytes = TracePath.entriesToBytes(listOf("aa01", "bb", "cc02"))
        assertEquals("aa01bbcc02", Hex.encode(bytes))
    }

    @Test
    fun flagsForUnsupportedHashLenThrows() {
        var threw = false
        try {
            TracePath.flagsForHashLen(3)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
