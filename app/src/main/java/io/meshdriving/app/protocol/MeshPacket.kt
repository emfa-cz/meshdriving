package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex

data class AdvertInfo(
    val pubkey: String,
    val timestamp: Long,
    val type: Int,
    val name: String,
    val lat: Double?,
    val lon: Double?,
)

/**
 * A raw MeshCore radio packet as delivered by PUSH_CODE_LOG_RX_DATA (0x88).
 *
 * Layout: [header][transport codes (4, optional)][path_len][path][payload]
 *  - header bits 0-1 route, 2-5 payload type, 6-7 version
 *  - path_len bits 0-5 hop count, bits 6-7 hash size - 1
 */
data class ParsedPacket(
    val header: Int,
    val routeType: Int,
    val payloadType: Int,
    val version: Int,
    val hashSize: Int,
    val hopCount: Int,
    val pathHashes: List<String>,
    val payload: ByteArray,
) {
    val isFlood: Boolean get() = RouteType.isFlood(routeType)
    val lastHopHash: String? get() = pathHashes.lastOrNull()
    val firstHopHash: String? get() = pathHashes.firstOrNull()

    fun pathLabel(): String =
        if (pathHashes.isEmpty()) "direct / zero-hop" else pathHashes.joinToString(" › ")
}

object MeshPacket {
    fun parse(raw: ByteArray): ParsedPacket? {
        if (raw.size < 2) return null
        val header = raw[0].toInt() and 0xFF
        val route = header and 0x03
        val type = (header ushr 2) and 0x0F
        val version = (header ushr 6) and 0x03
        var idx = 1
        if (route == RouteType.TRANSPORT_FLOOD || route == RouteType.TRANSPORT_DIRECT) {
            if (raw.size < idx + 4) return null
            idx += 4
        }
        if (raw.size <= idx) return null
        val pathByte = raw[idx].toInt() and 0xFF
        idx++
        val hashSize = ((pathByte ushr 6) and 0x03) + 1
        val hops = pathByte and 0x3F
        val pathBytes = hops * hashSize
        if (raw.size < idx + pathBytes) return null
        val hashes = ArrayList<String>(hops)
        for (i in 0 until hops) {
            hashes.add(Hex.encode(raw, idx + i * hashSize, hashSize))
        }
        idx += pathBytes
        val payload = if (idx < raw.size) raw.copyOfRange(idx, raw.size) else ByteArray(0)
        return ParsedPacket(header, route, type, version, hashSize, hops, hashes, payload)
    }

    /**
     * Parses an advert payload: pubkey(32) + timestamp(4) + signature(64) + app data.
     * App data flags: bits 0-3 node type, 0x10 lat/lon, 0x20 feat1, 0x40 feat2, 0x80 name.
     */
    fun parseAdvert(payload: ByteArray): AdvertInfo? {
        if (payload.size < 101) return null
        val pubkey = Hex.encode(payload, 0, 32)
        val timestamp = Hex.u32le(payload, 32)
        var idx = 100
        val flags = payload[idx].toInt() and 0xFF
        idx++
        val type = flags and 0x0F
        var lat: Double? = null
        var lon: Double? = null
        if (flags and 0x10 != 0) {
            if (idx + 8 > payload.size) return null
            val latRaw = Hex.i32le(payload, idx)
            val lonRaw = Hex.i32le(payload, idx + 4)
            idx += 8
            if (!(latRaw == 0 && lonRaw == 0)) {
                lat = latRaw / 1_000_000.0
                lon = lonRaw / 1_000_000.0
            }
        }
        if (flags and 0x20 != 0) {
            if (idx + 2 > payload.size) return null
            idx += 2
        }
        if (flags and 0x40 != 0) {
            if (idx + 2 > payload.size) return null
            idx += 2
        }
        var name = ""
        if (flags and 0x80 != 0) {
            name = Frames.readCString(payload, idx, payload.size - idx)
        }
        return AdvertInfo(pubkey, timestamp, type, name, lat, lon)
    }

    /** Convenience: extracts advert info from a full parsed ADVERT packet. */
    fun advertOf(packet: ParsedPacket): AdvertInfo? {
        if (packet.payloadType != PayloadType.ADVERT) return null
        return parseAdvert(packet.payload)
    }
}
