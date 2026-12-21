package io.meshdriving.app.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HexAndFmtTest {

    @Test
    fun hexRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x0F, 0x7F, 0x80.toByte(), 0xFF.toByte())
        val hex = Hex.encode(bytes)
        assertEquals("000f7f80ff", hex)
        assertArrayEquals(bytes, Hex.decode(hex))
        assertArrayEquals(bytes, Hex.decode("000F7F80FF"))
        assertEquals("0f7f", Hex.encode(bytes, 1, 2))
    }

    @Test
    fun invalidHexReturnsNull() {
        assertNull(Hex.decodeOrNull("abc"))
        assertNull(Hex.decodeOrNull("zz"))
        assertArrayEquals(ByteArray(0), Hex.decodeOrNull("  "))
    }

    @Test
    fun littleEndianIntegers() {
        val b = ByteArray(4)
        Hex.putU32le(b, 0, 0x78563412L)
        assertArrayEquals(byteArrayOf(0x12, 0x34, 0x56, 0x78), b)
        assertEquals(0x78563412L, Hex.u32le(b, 0))
        assertEquals(0x78563412, Hex.i32le(b, 0))

        Hex.putU32le(b, 0, (-2L) and 0xFFFFFFFFL)
        assertEquals(-2, Hex.i32le(b, 0))
        assertEquals(0xFFFFFFFEL, Hex.u32le(b, 0))

        val two = byteArrayOf(0x34, 0x12)
        assertEquals(0x1234, Hex.u16le(two, 0))
    }

    @Test
    fun chunksSplitsByWidthAndCount() {
        assertEquals(listOf("aabb", "ccdd"), Hex.chunks("aabbccdd", 2, 2))
        assertEquals(listOf("aa", "bb", "cc"), Hex.chunks("aabbcc", 1, 5))
        assertEquals(listOf("aabbccdd"), Hex.chunks("aabbccdd", 4, 1))
        assertEquals(emptyList<String>(), Hex.chunks("", 2, 3))
    }

    @Test
    fun byteArrayExtensions() {
        assertEquals("0a0b", byteArrayOf(0x0A, 0x0B).toHex())
        assertEquals("0b", byteArrayOf(0x0A, 0x0B).toHex(1, 1))
    }

    @Test
    fun fmtSnrAndRssi() {
        assertEquals("+5.3 dB", Fmt.snr(5.25))
        assertEquals("-2.0 dB", Fmt.snr(-2.0))
        assertEquals("+5.3", Fmt.snrShort(5.25))
        assertEquals("0.0", Fmt.snrShort(0.0))
        assertEquals("—", Fmt.snr(null))
        assertEquals("—", Fmt.snr(Double.NaN))
        assertEquals("-92 dBm", Fmt.rssi(-92))
        assertEquals("—", Fmt.rssi(null))
    }

    @Test
    fun fmtRelativeTimes() {
        val t = 1_700_000_000_000L
        assertEquals("never", Fmt.relative(null, t))
        assertEquals("never", Fmt.relative(0, t))
        assertEquals("now", Fmt.relative(t - 1_000, t))
        assertEquals("45s ago", Fmt.relative(t - 45_000, t))
        assertEquals("5m ago", Fmt.relative(t - 5 * 60_000, t))
        assertEquals("3h ago", Fmt.relative(t - 3 * 3_600_000, t))
        assertEquals("2d ago", Fmt.relative(t - 2 * 86_400_000, t))
        assertEquals("now", Fmt.relative(t + 5_000, t))

        assertEquals("42s", Fmt.relativeShort(t - 42_000, t))
        assertEquals("5m", Fmt.relativeShort(t - 5 * 60_000, t))
        assertEquals("3h", Fmt.relativeShort(t - 3 * 3_600_000, t))
        assertEquals("2d", Fmt.relativeShort(t - 2 * 86_400_000, t))
        assertEquals("—", Fmt.relativeShort(null, t))

        assertEquals("now", Fmt.ageShort(t - 4_999, t))
        assertEquals("12s", Fmt.ageShort(t - 12_000, t))
        assertEquals("3m", Fmt.ageShort(t - 3 * 60_000, t))
        assertEquals("2h", Fmt.ageShort(t - 2 * 3_600_000, t))
        assertEquals("4d", Fmt.ageShort(t - 4 * 86_400_000, t))
        assertEquals("now", Fmt.ageShort(t + 1_000, t))
        assertEquals("never", Fmt.ageShort(null, t))
    }

    @Test
    fun fmtDurationDistancePercent() {
        assertEquals("0:00", Fmt.duration(0))
        assertEquals("1:05", Fmt.duration(65_000))
        assertEquals("1:01:01", Fmt.duration(3_661_000))
        assertEquals("0:00", Fmt.duration(-500))

        assertEquals("850 m", Fmt.distance(850.0))
        assertEquals("1.5 km", Fmt.distance(1500.0))
        assertEquals("—", Fmt.distance(null))

        assertEquals("55%", Fmt.percent(0.551))
        assertEquals("100%", Fmt.percent(1.0))
        assertEquals("0%", Fmt.percent(0.0))
    }

    @Test
    fun fmtBatteryAndKmh() {
        assertEquals("4.10 V", Fmt.battery(4100))
        assertNull(Fmt.battery(null))
        assertNull(Fmt.battery(0))
        assertEquals("36 km/h", Fmt.kmh(10f))
        assertEquals("—", Fmt.kmh(null))
    }
}
