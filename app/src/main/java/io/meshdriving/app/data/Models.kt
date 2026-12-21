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

/** One confirmed change of the likely last-hop repeater. */
data class HandoverRecord(
    val id: Long,
    val ts: Long,
    val fromKey: String,
    val fromName: String?,
    val fromSnr: Double?,
    val fromShare: Double?,
    val toKey: String,
    val toName: String?,
    val toSnr: Double?,
    val toShare: Double?,
    val lat: Double?,
    val lon: Double?,
    val speedMps: Float?,
)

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

/** Sortable columns of the "Repeaters heard" table on the Now screen. */
enum class RelaySort(val label: String, val defaultAscending: Boolean) {
    NAME("NAME", true),
    SNR("SNR", false),
    RSSI("RSSI", false),
    SEEN("SEEN", false),
}

/**
 * Sorts relay rows by [column]. Ties always fall back to name A–Z and node key,
 * so rows do not jump around between one-second clock ticks.
 */
fun sortRelays(relays: List<NodeView>, column: RelaySort, ascending: Boolean): List<NodeView> {
    val primary: Comparator<NodeView> = when (column) {
        RelaySort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        RelaySort.SNR -> compareBy { it.stat.lastSnr }
        RelaySort.RSSI -> compareBy { it.stat.lastRssi }
        RelaySort.SEEN -> compareBy { it.stat.lastSeen }
    }
    val ordered = if (ascending) primary else primary.reversed()
    return relays.sortedWith(ordered.thenBy { it.name.lowercase() }.thenBy { it.key })
}

/** Finds the relay contact whose public key starts with [hashHex], preferring unique relays. */
fun resolveContactByHash(contacts: Collection<Contact>, hashHex: String): Contact? {
    val h = hashHex.lowercase(java.util.Locale.US)
    if (h.isEmpty()) return null
    val matches = contacts.filter { it.pubkey.startsWith(h) }
    if (matches.isEmpty()) return null
    val relays = matches.filter { it.isRelay }
    val pool = relays.ifEmpty { matches }
    if (pool.size == 1) return pool[0]
    val repeaters = pool.filter { it.type == AdvType.REPEATER }
    if (repeaters.size == 1) return repeaters[0]
    return null
}

/**
 * Rewrites in-memory RX events that still carry an unresolved "h:<hash>" key once
 * a matching contact is known. Without this, a contact sync would split one
 * repeater into an old unknown candidate and a new resolved candidate.
 */
fun remapUnresolvedEventKeys(events: List<RxEvent>, contacts: Collection<Contact>): List<RxEvent> {
    if (events.isEmpty() || contacts.isEmpty()) return events
    var changed = false
    val out = ArrayList<RxEvent>(events.size)
    for (e in events) {
        if (e.nodeKey.startsWith("h:")) {
            val contact = resolveContactByHash(contacts, e.hashHex)
            if (contact != null) {
                out.add(e.copy(nodeKey = contact.pubkey))
                changed = true
                continue
            }
        }
        out.add(e)
    }
    return if (changed) out else events
}

/**
 * Finds the display row for an uplink candidate. Candidates observed before a
 * contact sync may still carry an unresolved "h:<hash>" key; match those to the
 * resolved relay whose public key starts with that hash.
 */
fun resolveUplinkNode(candidateKey: String?, views: List<NodeView>): NodeView? {
    if (candidateKey.isNullOrEmpty()) return null
    views.firstOrNull { it.key == candidateKey }?.let { return it }
    if (!candidateKey.startsWith("h:")) return null
    val hash = candidateKey.removePrefix("h:").lowercase(java.util.Locale.US)
    if (hash.isEmpty()) return null
    val matches = views.filter { it.pubkey?.startsWith(hash, ignoreCase = true) == true }
    if (matches.isEmpty()) return null
    val relays = matches.filter { it.isRelay }
    val pool = relays.ifEmpty { matches }
    if (pool.size == 1) return pool[0]
    val exact = pool.filter { it.stat.hashHex.equals(hash, ignoreCase = true) }
    if (exact.size == 1) return exact[0]
    val repeaters = pool.filter { it.type == AdvType.REPEATER }
    if (repeaters.size == 1) return repeaters[0]
    return null
}
