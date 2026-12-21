package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshPacketTest {

    private fun header(route: Int, type: Int, version: Int = 0): Int =
        (version shl 6) or ((type and 0x0F) shl 2) or (route and 0x03)

    @Test
    fun floodedPacketWithTwoByteHashes() {
        // route FLOOD(1), payload ADVERT(4), version 0 -> 0x11
        // path_len: hashSize 2 -> bits6-7 = 1, hops = 2 -> 0x42
        val raw = byteArrayOf(
            header(RouteType.FLOOD, PayloadType.ADVERT).toByte(),
            0x42,
            0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(),
            1, 2, 3, 4, 5,
        )
        val p = MeshPacket.parse(raw)!!
        assertEquals(RouteType.FLOOD, p.routeType)
        assertEquals(PayloadType.ADVERT, p.payloadType)
        assertEquals(0, p.version)
        assertEquals(2, p.hashSize)
        assertEquals(2, p.hopCount)
        assertEquals(listOf("aabb", "ccdd"), p.pathHashes)
        assertEquals("ccdd", p.lastHopHash)
        assertEquals("aabb", p.firstHopHash)
        assertTrue(p.isFlood)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), p.payload)
    }

    @Test
    fun directPacketOneByteHash() {
        // route DIRECT(2), payload TXT_MSG(2) -> 0x0A ; path_len hashSize 1, hops 3 -> 0x03
        val raw = byteArrayOf(
            header(RouteType.DIRECT, PayloadType.TXT_MSG).toByte(),
            0x03,
            0x10, 0x20, 0x30,
            0x7F, 0x01,
        )
        val p = MeshPacket.parse(raw)!!
        assertEquals(RouteType.DIRECT, p.routeType)
        assertEquals(PayloadType.TXT_MSG, p.payloadType)
        assertFalse(p.isFlood)
        assertEquals(1, p.hashSize)
        assertEquals(listOf("10", "20", "30"), p.pathHashes)
        assertEquals("30", p.lastHopHash)
        assertArrayEquals(byteArrayOf(0x7F, 0x01), p.payload)
    }

    @Test
    fun transportFloodSkipsFourTransportCodeBytes() {
        // route TRANSPORT_FLOOD(0), payload GRP_TXT(5) -> 0x14
        val raw = byteArrayOf(
            header(RouteType.TRANSPORT_FLOOD, PayloadType.GRP_TXT).toByte(),
            0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), // transport codes
            0x41, // hashSize 2, hops 1
            0x12, 0x34,
            9, 9, 9,
        )
        val p = MeshPacket.parse(raw)!!
        assertEquals(RouteType.TRANSPORT_FLOOD, p.routeType)
        assertTrue(p.isFlood)
        assertEquals(PayloadType.GRP_TXT, p.payloadType)
        assertEquals(listOf("1234"), p.pathHashes)
        assertArrayEquals(byteArrayOf(9, 9, 9), p.payload)
    }

    @Test
    fun zeroHopPacket() {
        val raw = byteArrayOf(
            header(RouteType.FLOOD, PayloadType.ADVERT).toByte(),
            0x00,
            0x42, 0x43,
        )
        val p = MeshPacket.parse(raw)!!
        assertEquals(0, p.hopCount)
        assertTrue(p.pathHashes.isEmpty())
        assertNull(p.lastHopHash)
        assertArrayEquals(byteArrayOf(0x42, 0x43), p.payload)
        assertEquals("direct / zero-hop", p.pathLabel())
    }

    @Test
    fun truncatedPacketsReturnNull() {
        assertNull(MeshPacket.parse(ByteArray(0)))
        assertNull(MeshPacket.parse(byteArrayOf(0x11)))
        // transport route without 4 transport bytes
        assertNull(MeshPacket.parse(byteArrayOf(0x14, 0x00, 0x41)))
        // path claims 4 hops of 2 bytes but only 3 bytes follow
        assertNull(MeshPacket.parse(byteArrayOf(0x11, 0x44, 1, 2, 3)))
    }

    @Test
    fun versionBitsAreParsed() {
        val raw = byteArrayOf(header(RouteType.FLOOD, PayloadType.ACK, version = 2).toByte(), 0x00, 0x01)
        val p = MeshPacket.parse(raw)!!
        assertEquals(2, p.version)
        assertEquals(PayloadType.ACK, p.payloadType)
    }

    private fun buildAdvertPayload(
        pubkey: ByteArray,
        timestamp: Long,
        type: Int,
        latRaw: Int?,
        lonRaw: Int?,
        feat1: Boolean = false,
        feat2: Boolean = false,
        name: String? = null,
    ): ByteArray {
        var flags = type and 0x0F
        if (latRaw != null && lonRaw != null) flags = flags or 0x10
        if (feat1) flags = flags or 0x20
        if (feat2) flags = flags or 0x40
        if (name != null) flags = flags or 0x80
        val out = ArrayList<Byte>()
        for (b in pubkey) out.add(b)
        val ts = ByteArray(4).also { Hex.putU32le(it, 0, timestamp) }
        for (b in ts) out.add(b)
        repeat(64) { out.add(0) } // signature
        out.add(flags.toByte())
        if (latRaw != null && lonRaw != null) {
            val la = ByteArray(4).also { Hex.putU32le(it, 0, latRaw.toLong() and 0xFFFFFFFFL) }
            val lo = ByteArray(4).also { Hex.putU32le(it, 0, lonRaw.toLong() and 0xFFFFFFFFL) }
            for (b in la) out.add(b)
            for (b in lo) out.add(b)
        }
        if (feat1) { out.add(1); out.add(2) }
        if (feat2) { out.add(3); out.add(4) }
        if (name != null) for (b in name.toByteArray(Charsets.UTF_8)) out.add(b)
        return out.toByteArray()
    }

    @Test
    fun advertWithLocationAndName() {
        val pk = ByteArray(32) { (it + 7).toByte() }
        val payload = buildAdvertPayload(pk, 1_700_000_000L, AdvType.REPEATER, 52_520_000, 13_405_000, name = "Berlin-Relay")
        val info = MeshPacket.parseAdvert(payload)!!
        assertEquals(Hex.encode(pk), info.pubkey)
        assertEquals(1_700_000_000L, info.timestamp)
        assertEquals(AdvType.REPEATER, info.type)
        assertEquals(52.52, info.lat!!, 1e-9)
        assertEquals(13.405, info.lon!!, 1e-9)
        assertEquals("Berlin-Relay", info.name)
    }

    @Test
    fun advertWithFeaturesAndZeroLocation() {
        val pk = ByteArray(32) { 1 }
        val payload = buildAdvertPayload(pk, 99, AdvType.ROOM, 0, 0, feat1 = true, feat2 = true, name = "Room")
        val info = MeshPacket.parseAdvert(payload)!!
        assertNull(info.lat)
        assertNull(info.lon)
        assertEquals(AdvType.ROOM, info.type)
        assertEquals("Room", info.name)
    }

    @Test
    fun advertWithoutName() {
        val pk = ByteArray(32) { 2 }
        val payload = buildAdvertPayload(pk, 5, AdvType.CHAT, null, null)
        val info = MeshPacket.parseAdvert(payload)!!
        assertEquals("", info.name)
        assertEquals(AdvType.CHAT, info.type)
    }

    @Test
    fun shortAdvertPayloadRejected() {
        assertNull(MeshPacket.parseAdvert(ByteArray(100)))
    }

    @Test
    fun advertOfExtractsFromFullPacket() {
        val pk = ByteArray(32) { (0x40 + it).toByte() }
        val advert = buildAdvertPayload(pk, 1234, AdvType.REPEATER, 10_000_000, 20_000_000, name = "R1")
        val raw = byteArrayOf(header(RouteType.FLOOD, PayloadType.ADVERT).toByte(), 0x00) + advert
        val packet = MeshPacket.parse(raw)!!
        val info = MeshPacket.advertOf(packet)
        assertNotNull(info)
        assertEquals("R1", info!!.name)
        assertEquals(10.0, info.lat!!, 1e-9)

        val notAdvert = MeshPacket.parse(byteArrayOf(header(RouteType.FLOOD, PayloadType.TXT_MSG).toByte(), 0x00, 1))!!
        assertNull(MeshPacket.advertOf(notAdvert))
    }
}
