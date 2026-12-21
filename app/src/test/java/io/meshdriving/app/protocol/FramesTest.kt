package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FramesTest {

    @Test
    fun appStartPadsSevenZeroBytes() {
        val f = Frames.appStart("MeshDriving")
        assertEquals(Cmd.APP_START, f[0].toInt() and 0xFF)
        for (i in 1..7) assertEquals(0, f[i].toInt())
        assertEquals("MeshDriving", String(f, 8, f.size - 8, Charsets.UTF_8))
        assertEquals(8 + 11, f.size)
    }

    @Test
    fun traceFrameLayoutAndEmptyPathPadding() {
        val f = Frames.sendTracePath(0x11223344L, 0xAABBCCDDL, 1, byteArrayOf(0x01, 0x02, 0x03, 0x04))
        assertEquals(Cmd.SEND_TRACE_PATH, f[0].toInt() and 0xFF)
        assertEquals(0x11223344L, Hex.u32le(f, 1))
        assertEquals(0xAABBCCDDL, Hex.u32le(f, 5))
        assertEquals(1, f[9].toInt() and 0xFF)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), f.copyOfRange(10, 14))

        // Firmware rejects frames with len <= 10, so an empty path is padded with one zero byte.
        val empty = Frames.sendTracePath(1, 2, 0, ByteArray(0))
        assertEquals(11, empty.size)
        assertEquals(0, empty[10].toInt())
    }

    @Test
    fun pathDiscoveryFrame() {
        val pk = ByteArray(32) { it.toByte() }
        val f = Frames.sendPathDiscovery(pk)
        assertEquals(34, f.size)
        assertEquals(Cmd.SEND_PATH_DISCOVERY_REQ, f[0].toInt() and 0xFF)
        assertEquals(0, f[1].toInt())
        assertArrayEquals(pk, f.copyOfRange(2, 34))
    }

    @Test
    fun resetPathFrame() {
        val pk = ByteArray(32) { (0xF0 - it).toByte() }
        val f = Frames.resetPath(pk)
        assertEquals(33, f.size)
        assertEquals(Cmd.RESET_PATH, f[0].toInt() and 0xFF)
        assertArrayEquals(pk, f.copyOfRange(1, 33))
    }

    @Test
    fun pathLengthByteHelpers() {
        assertEquals(1, Frames.pathHashLenFromByte(0x05))
        assertEquals(2, Frames.pathHashLenFromByte(0x45))
        assertEquals(3, Frames.pathHashLenFromByte(0x82))
        assertEquals(4, Frames.pathHashLenFromByte(0xC0))
        assertEquals(5, Frames.pathHopCountFromByte(0x45))
        assertEquals(10, Frames.pathByteLen(0x45))
        assertEquals(4, Frames.pathByteLen(0xC1))
        assertEquals(0, Frames.pathByteLen(0x00))
    }

    private fun buildContactBody(
        pubkey: ByteArray,
        type: Int,
        flags: Int,
        outPathLenByte: Int,
        outPath: ByteArray,
        name: String,
        lastAdvert: Long,
        latRaw: Int,
        lonRaw: Int,
        lastModified: Long,
    ): ByteArray {
        val body = ByteArray(147)
        System.arraycopy(pubkey, 0, body, 0, 32)
        body[32] = type.toByte()
        body[33] = flags.toByte()
        body[34] = outPathLenByte.toByte()
        System.arraycopy(outPath, 0, body, 35, minOf(64, outPath.size))
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, body, 99, minOf(31, nameBytes.size))
        Hex.putU32le(body, 131, lastAdvert)
        Hex.putU32le(body, 135, latRaw.toLong() and 0xFFFFFFFFL)
        Hex.putU32le(body, 139, lonRaw.toLong() and 0xFFFFFFFFL)
        Hex.putU32le(body, 143, lastModified)
        return body
    }

    @Test
    fun contactBodyRoundTrip() {
        val pk = ByteArray(32) { (it + 1).toByte() }
        val body = buildContactBody(
            pubkey = pk, type = AdvType.REPEATER, flags = 0, outPathLenByte = 0x42,
            outPath = byteArrayOf(0xAA.toByte(), 0x01, 0xBB.toByte(), 0x02),
            name = "Hilltop", lastAdvert = 1_700_000_000L,
            latRaw = 48_123_456, lonRaw = -11_987_654, lastModified = 1_700_000_100L,
        )
        val frame = byteArrayOf(Resp.CONTACT.toByte()) + body
        val parsed = Frames.parse(frame)
        assertTrue(parsed is Incoming.Contact)
        val c = (parsed as Incoming.Contact).payload
        assertEquals(Hex.encode(pk), c.pubkey)
        assertEquals(AdvType.REPEATER, c.type)
        assertEquals(0x42, c.outPathLenByte)
        assertEquals("aa01bb02", c.outPath)
        assertEquals("Hilltop", c.name)
        assertEquals(1_700_000_000L, c.lastAdvert)
        assertEquals(48.123456, c.lat!!, 1e-9)
        assertEquals(-11.987654, c.lon!!, 1e-9)
        assertEquals(1_700_000_100L, c.lastModified)
    }

    @Test
    fun contactWithoutRouteOrLocation() {
        val pk = ByteArray(32) { 0x5A }
        val body = buildContactBody(pk, AdvType.CHAT, 0, 0xFF, ByteArray(0), "Base", 10, 0, 0, 10)
        val c = Frames.parseContactBody(body)!!
        assertEquals("", c.outPath)
        assertNull(c.lat)
        assertNull(c.lon)
    }

    @Test
    fun shortContactBodyRejected() {
        assertNull(Frames.parseContactBody(ByteArray(100)))
    }

    @Test
    fun tracePushParsing() {
        // [0x89][reserved][pathLen][flags][tag u32][auth u32][hashes...][snrs...][final snr]
        val pathLen = 6 // three 2-byte hashes
        val frame = ByteArray(12 + pathLen + 3 + 1)
        frame[0] = Push.TRACE_DATA.toByte()
        frame[1] = 0
        frame[2] = pathLen.toByte()
        frame[3] = 1 // hashLen = 2
        Hex.putU32le(frame, 4, 0x01020304L)
        Hex.putU32le(frame, 8, 0x05060708L)
        // hashes
        frame[12] = 0xAA.toByte(); frame[13] = 0x01
        frame[14] = 0xBB.toByte(); frame[15] = 0x02
        frame[16] = 0xCC.toByte(); frame[17] = 0x03
        // snrs: +2.5, -2.0, +6.0 dB (quarter-dB units)
        frame[18] = 10
        frame[19] = (-8).toByte()
        frame[20] = 24
        // final snr: -1.0 dB
        frame[21] = (-4).toByte()

        val parsed = Frames.parse(frame)
        assertTrue(parsed is Incoming.Trace)
        val t = (parsed as Incoming.Trace).trace
        assertEquals(2, t.hashLen)
        assertEquals(1, t.flags)
        assertEquals(0x01020304L, t.tag)
        assertEquals(0x05060708L, t.authCode)
        assertEquals(listOf("aa01", "bb02", "cc03"), t.hashes)
        assertEquals(listOf(2.5, -2.0, 6.0), t.snrs)
        assertEquals(-1.0, t.finalSnr, 1e-9)
    }

    @Test
    fun tracePushTruncatedRejected() {
        val frame = ByteArray(14)
        frame[0] = Push.TRACE_DATA.toByte()
        frame[2] = 6
        assertNull(Frames.parseTrace(frame))
    }

    @Test
    fun pathDiscoveryPushParsing() {
        // body after 0x8D: [reserved][prefix 6][outLen][outPath][inLen][inPath]
        val prefix = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
        val outPath = byteArrayOf(0xA1.toByte(), 0x01, 0xB2.toByte(), 0x02)
        val inPath = byteArrayOf(0xC3.toByte(), 0x03)
        val body = byteArrayOf(0) + prefix + byteArrayOf(0x42) + outPath + byteArrayOf(0x41) + inPath
        val frame = byteArrayOf(Push.PATH_DISCOVERY_RESPONSE.toByte()) + body
        val parsed = Frames.parse(frame)
        assertTrue(parsed is Incoming.PathDiscovery)
        val d = (parsed as Incoming.PathDiscovery).discovery
        assertEquals("112233445566", d.prefixHex)
        assertEquals(0x42, d.outPathLenByte)
        assertEquals("a101b202", d.outPath)
        assertEquals(0x41, d.inPathLenByte)
        assertEquals("c303", d.inPath)
    }

    @Test
    fun rxLogPushParsing() {
        val raw = byteArrayOf(0x11, 0x42, 0xAA.toByte(), 0xBB.toByte())
        val frame = byteArrayOf(Push.LOG_RX_DATA.toByte(), 14, (-90).toByte()) + raw
        val parsed = Frames.parse(frame)
        assertTrue(parsed is Incoming.RxLog)
        val rx = parsed as Incoming.RxLog
        assertEquals(3.5, rx.snr, 1e-9)
        assertEquals(-90, rx.rssi)
        assertArrayEquals(raw, rx.raw)
    }

    @Test
    fun rxLogNegativeSnr() {
        val frame = byteArrayOf(Push.LOG_RX_DATA.toByte(), (-22).toByte(), (-110).toByte(), 0x11, 0x00)
        val rx = Frames.parse(frame) as Incoming.RxLog
        assertEquals(-5.5, rx.snr, 1e-9)
        assertEquals(-110, rx.rssi)
    }

    @Test
    fun batteryParsing() {
        val body = ByteArray(10)
        body[0] = 0x10; body[1] = 0x0F // 0x0F10 = 3856 mV
        Hex.putU32le(body, 2, 120)
        Hex.putU32le(body, 6, 4096)
        val b = Frames.parse(byteArrayOf(Resp.BATT_AND_STORAGE.toByte()) + body)
        assertTrue(b is Incoming.Battery)
        val info = (b as Incoming.Battery).info
        assertEquals(3856, info.milliVolts)
        assertEquals(120L, info.usedKb)
        assertEquals(4096L, info.totalKb)
    }

    @Test
    fun deviceInfoPathHashMode() {
        val body = ByteArray(81)
        body[0] = 3
        body[1] = 100 // maxContacts = 200
        body[2] = 8
        val build = "19 Feb 2025".toByteArray()
        System.arraycopy(build, 0, body, 7, build.size)
        val model = "Heltec V3".toByteArray()
        System.arraycopy(model, 0, body, 19, model.size)
        val ver = "v1.7.0".toByteArray()
        System.arraycopy(ver, 0, body, 59, ver.size)
        body[79] = 1
        body[80] = 2
        val d = Frames.parseDeviceInfo(body)!!
        assertEquals(3, d.firmwareVersion)
        assertEquals(200, d.maxContacts)
        assertEquals(8, d.maxChannels)
        assertEquals("19 Feb 2025", d.buildDate)
        assertEquals("Heltec V3", d.model)
        assertEquals("v1.7.0", d.firmwareVersionStr)
        assertTrue(d.repeatEnabled)
        assertEquals(2, d.pathHashMode)
    }

    @Test
    fun selfInfoParsing() {
        val body = ByteArray(57 + 6)
        body[0] = 1
        body[1] = 20
        body[2] = 22
        for (i in 0 until 32) body[3 + i] = (i + 0x10).toByte()
        Hex.putU32le(body, 35, 52_000_000L and 0xFFFFFFFFL)
        Hex.putU32le(body, 39, (-1_000_000L) and 0xFFFFFFFFL)
        body[43] = 0
        body[44] = 1
        Hex.putU32le(body, 47, 869_525L)
        Hex.putU32le(body, 51, 250_000L)
        body[55] = 11
        body[56] = 5
        System.arraycopy("MyNode".toByteArray(), 0, body, 57, 6)
        val s = Frames.parseSelfInfo(body)!!
        assertEquals(1, s.advertType)
        assertEquals(20, s.txPower)
        assertEquals(22, s.maxTxPower)
        assertEquals("101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f", s.publicKey)
        assertEquals(52.0, s.lat!!, 1e-9)
        assertEquals(-1.0, s.lon!!, 1e-9)
        assertEquals(869_525L, s.radioFreqKhz)
        assertEquals(250_000L, s.radioBandwidthHz)
        assertEquals(11, s.spreadFactor)
        assertEquals(5, s.codingRate)
        assertEquals("MyNode", s.name)
    }

    @Test
    fun errorAndSentFrames() {
        val err = Frames.parse(byteArrayOf(Resp.ERR.toByte(), 3))
        assertTrue(err is Incoming.Error)
        assertEquals(3, (err as Incoming.Error).code)

        val sent = ByteArray(9)
        sent[0] = Resp.SENT.toByte()
        Hex.putU32le(sent, 1, 0xDEADBEEFL)
        Hex.putU32le(sent, 5, 6000)
        val s = Frames.parse(sent)
        assertTrue(s is Incoming.Sent)
        assertEquals(0xDEADBEEFL, (s as Incoming.Sent).tag)
        assertEquals(6000L, s.timeoutMs)

        assertTrue(Frames.parse(byteArrayOf(Resp.OK.toByte())) is Incoming.Ok)
    }

    @Test
    fun writeableFrameLimit() {
        assertTrue(Frames.isWriteableFrame(ByteArray(176)))
        assertFalse(Frames.isWriteableFrame(ByteArray(177)))
        assertFalse(Frames.isWriteableFrame(ByteArray(0)))
    }

    @Test
    fun contactsStartAndEndFrames() {
        val start = ByteArray(5)
        start[0] = Resp.CONTACTS_START.toByte()
        Hex.putU32le(start, 1, 42)
        val s = Frames.parse(start)
        assertNotNull(s as? Incoming.ContactsStart)
        assertEquals(42, (s as Incoming.ContactsStart).count)

        val end = ByteArray(5)
        end[0] = Resp.END_OF_CONTACTS.toByte()
        Hex.putU32le(end, 1, 1_700_000_000L)
        val e = Frames.parse(end) as Incoming.EndOfContacts
        assertEquals(1_700_000_000L, e.mostRecentLastmod)
    }
}
