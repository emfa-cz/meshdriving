package io.meshdriving.app.data

import io.meshdriving.app.core.Fmt
import io.meshdriving.app.protocol.AdvType

data class Contact(
    val pubkey: String,
    val type: Int,
    val flags: Int,
    val outPathLenByte: Int,
    val outPath: String,
    val name: String,
    val lastAdvert: Long,
    val lat: Double?,
    val lon: Double?,
    val lastModified: Long,
    val source: String, // "contact" (synced from companion), "advert", "cloud"
) {
    val typeLabel: String get() = AdvType.label(type)
    val shortId: String get() = pubkey.take(8)
    val hasLocation: Boolean get() = lat != null && lon != null
    val isRelay: Boolean get() = type == AdvType.REPEATER || type == AdvType.ROOM
}

data class NodeStat(
    val key: String, // contact pubkey, or "h:<hash>" when unresolved
    val pubkey: String?,
    val hashHex: String,
    val name: String?,
    val type: Int,
    val firstSeen: Long,
    val lastSeen: Long,
    val lastSnr: Double,
    val maxSnr: Double,
    val minSnr: Double,
    val lastRssi: Int,
    val maxRssi: Int,
    val rxCount: Int,
    val lastHops: Int,
    val lastPayloadType: Int,
    val lastRouteType: Int,
) {
    val isUnknown: Boolean get() = pubkey == null
    val shortHash: String get() = hashHex.uppercase()
}

data class RxEvent(
    val id: Long,
    val ts: Long,
    val nodeKey: String,
    val hashHex: String,
    val snr: Double,
    val rssi: Int,
    val routeType: Int,
    val payloadType: Int,
    val hops: Int,
    val hashSize: Int,
    val pathHex: String,
    val packetLen: Int,
    val lat: Double?,
    val lon: Double?,
    val speedMps: Float?,
)

data class TraceRecord(
    val id: Long,
    val ts: Long,
    val targetKey: String,
    val targetName: String?,
    val targetHash: String,
    val flags: Int,
    val hashLen: Int,
    val entries: List<String>,
    val snrs: List<Double>,
    val finalSnr: Double,
    val targetIndex: Int,
    val success: Boolean,
    val note: String?,
    val lat: Double?,
    val lon: Double?,
    val speedMps: Float?,
) {
    val entryCount: Int get() = entries.size
    val outboundSnrs: List<Double> get() = snrs.take(targetIndex + 1)
    val returnSnrs: List<Double> get() = snrs.drop(targetIndex + 1)
}

data class DriveSession(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long?,
    val distanceM: Double,
    val points: Int,
    val maxSpeedMps: Float,
    val label: String?,
) {
    val active: Boolean get() = endedAt == null
}

data class DriveState(
    val sessionId: Long,
    val startedAt: Long,
    val distanceM: Double,
    val points: Int,
    val maxSpeedMps: Float,
    val lastLat: Double?,
    val lastLon: Double?,
    val lastSpeedMps: Float?,
    val lastFixTs: Long?,
)

/** A node ready for display: stat row joined with contact/directory metadata. */
data class NodeView(
    val key: String,
    val pubkey: String?,
    val name: String,
    val hasRealName: Boolean,
    val type: Int,
    val hashHex: String,
    val shortId: String,
    val nameSource: String, // contact | advert | cloud | none
    val stat: NodeStat,
    val contact: Contact?,
    val lat: Double?,
    val lon: Double?,
) {
    val typeLabel: String get() = if (type >= 0) AdvType.label(type) else "Unknown node"
    val isRelay: Boolean get() = type == AdvType.REPEATER || type == AdvType.ROOM
    val canTrace: Boolean get() = contact != null && contact.isRelay
    val canDiscover: Boolean get() = contact != null && contact.isRelay
}

data class CloudNode(
    val pubkey: String,
    val name: String,
    val type: Int,
    val lat: Double?,
    val lon: Double?,
    val lastAdvert: Long,
    val freqMhz: Double?,
    val bwKhz: Double?,
    val sf: Int?,
    val cr: Int?,
)

data class CloudStatus(
    val count: Int = 0,
    val updatedAt: Long = 0,
    val importing: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
)

fun NodeView.displayId(): String = shortId.uppercase()

fun NodeView.distanceLabel(): String = Fmt.coord(lat, lon)

/**
 * Relays (repeaters and room servers) heard within [windowMs], most recently heard first.
 * Used by the compact table on the Now screen.
 */
fun heardRelays(views: List<NodeView>, now: Long, windowMs: Long): List<NodeView> =
    views.filter { it.isRelay && now - it.stat.lastSeen <= windowMs }
        .sortedWith(compareByDescending<NodeView> { it.stat.lastSeen }.thenBy { it.name.lowercase() })
