package io.meshdriving.app.data

import io.meshdriving.app.core.Fmt
import io.meshdriving.app.core.Hex
import io.meshdriving.app.domain.Geo
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.protocol.ContactPayload
import io.meshdriving.app.protocol.Frames
import io.meshdriving.app.protocol.MeshPacket
import io.meshdriving.app.protocol.ParsedPacket
import io.meshdriving.app.protocol.PayloadType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class Repository(
    private val db: Db,
    val settings: Settings,
    appScope: CoroutineScope,
) {
    val cloud = CloudDirectory(db)

    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    val contacts: StateFlow<List<Contact>> = _contacts

    private val _contactsByPubkey = MutableStateFlow<Map<String, Contact>>(emptyMap())

    private val _nodes = MutableStateFlow<List<NodeStat>>(emptyList())
    val nodes: StateFlow<List<NodeStat>> = _nodes

    /** Newest first, capped in memory. Full history lives in SQLite. */
    private val _recentEvents = MutableStateFlow<List<RxEvent>>(emptyList())
    val recentEvents: StateFlow<List<RxEvent>> = _recentEvents

    private val _traces = MutableStateFlow<List<TraceRecord>>(emptyList())
    val traces: StateFlow<List<TraceRecord>> = _traces

    private val _drives = MutableStateFlow<List<DriveSession>>(emptyList())
    val drives: StateFlow<List<DriveSession>> = _drives

    private val _handovers = MutableStateFlow<List<HandoverRecord>>(emptyList())
    val handovers: StateFlow<List<HandoverRecord>> = _handovers

    private val _activeDrive = MutableStateFlow<DriveState?>(null)
    val activeDrive: StateFlow<DriveState?> = _activeDrive

    private val _cloudStatus = MutableStateFlow(CloudStatus())
    val cloudStatus: StateFlow<CloudStatus> = _cloudStatus

    /** Incremented whenever persisted RX events change so charts can reload. */
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion

    private var drivePersistCounter = 0

    val nodeViews: StateFlow<List<NodeView>> =
        combine(_nodes, _contactsByPubkey) { nodes, contacts ->
            nodes.map { n -> buildNodeView(n, contacts[n.pubkey ?: ""]) }
        }.stateIn(appScope, SharingStarted.Eagerly, emptyList())

    val contactsByPubkey: StateFlow<Map<String, Contact>> = _contactsByPubkey

    fun buildNodeView(stat: NodeStat, contact: Contact?): NodeView {
        val name = contact?.name?.takeIf { it.isNotBlank() }
            ?: stat.name?.takeIf { it.isNotBlank() }
        val resolvedName = name ?: "Unknown node"
        return NodeView(
            key = stat.key,
            pubkey = contact?.pubkey ?: stat.pubkey,
            name = resolvedName,
            hasRealName = name != null,
            type = contact?.type ?: stat.type,
            hashHex = stat.hashHex,
            shortId = contact?.pubkey?.take(8) ?: stat.hashHex,
            nameSource = contact?.source ?: "none",
            stat = stat,
            contact = contact,
            lat = contact?.lat,
            lon = contact?.lon,
        )
    }

    /** Loads persisted state. Call once at startup on an IO dispatcher. */
    suspend fun init() = withContext(Dispatchers.IO) {
        reloadContacts()
        _nodes.value = db.allNodes()
        _recentEvents.value = db.recentEvents(300)
        _traces.value = db.allTraces(300)
        _drives.value = db.allDrives(50)
        _handovers.value = db.allHandovers(300)
        db.activeDrive()?.let { d ->
            _activeDrive.value = DriveState(
                sessionId = d.id, startedAt = d.startedAt, distanceM = d.distanceM, points = d.points,
                maxSpeedMps = d.maxSpeedMps, lastLat = null, lastLon = null, lastSpeedMps = null, lastFixTs = null,
            )
        }
        _cloudStatus.value = cloud.status()
    }

    private fun reloadContacts() {
        val list = db.allContacts()
        _contacts.value = list
        _contactsByPubkey.value = list.associateBy { it.pubkey }
        remapRecentEventKeys()
    }

    /** Keeps the in-memory rolling window aligned with nodes migrated to resolved contact keys. */
    private fun remapRecentEventKeys() {
        val current = _recentEvents.value
        if (current.isEmpty()) return
        val mapped = remapUnresolvedEventKeys(current, _contactsByPubkey.value.values)
        if (mapped !== current) _recentEvents.value = mapped
    }

    private fun reloadNodes() {
        _nodes.value = db.allNodes()
    }

    private fun bumpData() {
        _dataVersion.value = _dataVersion.value + 1
    }

    // ---------------------------------------------------------------------
    // Contacts & adverts
    // ---------------------------------------------------------------------

    suspend fun applyContactSync(incoming: List<Contact>) = withContext(Dispatchers.IO) {
        db.replaceSyncedContacts(incoming)
        reloadContacts()
        reloadNodes()
    }

    /** Stores a route discovered via CMD_SEND_PATH_DISCOVERY_REQ. */
    suspend fun updateContactPath(pubkey: String, outPathLenByte: Int, outPath: String) = withContext(Dispatchers.IO) {
        db.updateContactPath(pubkey, outPathLenByte, outPath)
        reloadContacts()
    }

    /** Handles PUSH_CODE_NEW_ADVERT (0x8A) or an advert parsed from the RX log. */
    suspend fun onAdvertContact(p: ContactPayload) = withContext(Dispatchers.IO) {
        onAdvertContactInternal(p)
    }

    private fun onAdvertContactInternal(p: ContactPayload) {
        if (p.pubkey.length != 64) return
        db.upsertAdvertContact(p)
        reloadContacts()
        // An advert can migrate an unresolved "h:<hash>" node onto this pubkey.
        reloadNodes()
    }

    /** Unique relay contact whose public key starts with [hashHex], or null. */
    fun resolveContact(hashHex: String): Contact? =
        resolveContactByHash(_contactsByPubkey.value.values, hashHex)

    private fun resolveOrLearn(hashHex: String): Contact? {
        val existing = resolveContact(hashHex)
        if (existing != null) return existing
        if (!settings.autoLookup.value) return null
        val node = cloud.resolveHash(hashHex) ?: return null
        val contact = db.upsertCloudContact(node)
        reloadContacts()
        return contact
    }

    // ---------------------------------------------------------------------
    // RX events
    // ---------------------------------------------------------------------

    /**
     * Records one received radio packet (PUSH_CODE_LOG_RX_DATA).
     * Flooded packets are attributed to the repeater that delivered them (last path hash).
     * Zero-hop adverts are attributed to the advertising node itself.
     */
    suspend fun recordRx(
        ts: Long, snr: Double, rssi: Int, packet: ParsedPacket,
        lat: Double?, lon: Double?, speed: Float?,
    ): RxEvent? = withContext(Dispatchers.IO) {
        val advert = if (packet.payloadType == PayloadType.ADVERT) MeshPacket.advertOf(packet) else null
        if (advert != null && advert.type in 1..4 && advert.pubkey.length == 64) {
            val cp = ContactPayload(
                pubkey = advert.pubkey,
                type = advert.type,
                flags = 0,
                outPathLenByte = 0xFF,
                outPath = "",
                name = advert.name,
                lastAdvert = advert.timestamp,
                lat = advert.lat,
                lon = advert.lon,
                lastModified = ts / 1000,
            )
            val existing = _contactsByPubkey.value[advert.pubkey]
            // Do not let an over-the-air advert erase a route stored by the companion.
            if (existing == null || existing.source != "contact") onAdvertContactInternal(cp)
        }

        val hashHex: String
        val contact: Contact?
        if (packet.hopCount > 0) {
            hashHex = packet.lastHopHash ?: return@withContext null
            contact = resolveOrLearn(hashHex)
        } else if (advert != null && (advert.type == AdvType.REPEATER || advert.type == AdvType.ROOM)) {
            // Direct (zero-hop) advert from a relay: it is the node itself, not a forwarding hop.
            contact = _contactsByPubkey.value[advert.pubkey]
            hashHex = advert.pubkey.take(packet.hashSize * 2)
        } else {
            return@withContext null
        }

        val nodeKey = contact?.pubkey ?: "h:$hashHex"
        val packetLen = packet.payload.size + 1 + packet.hopCount * packet.hashSize
        val id = db.recordRx(
            ts = ts, nodeKey = nodeKey, pubkey = contact?.pubkey, hashHex = hashHex,
            contactName = contact?.name, contactType = contact?.type ?: -1,
            snr = snr, rssi = rssi, routeType = packet.routeType, payloadType = packet.payloadType,
            hops = packet.hopCount, hashSize = packet.hashSize, pathHex = packet.pathHashes.joinToString(""),
            packetLen = packetLen,
            lat = lat, lon = lon, speed = speed,
        )
        val event = RxEvent(
            id = id, ts = ts, nodeKey = nodeKey, hashHex = hashHex, snr = snr, rssi = rssi,
            routeType = packet.routeType, payloadType = packet.payloadType, hops = packet.hopCount,
            hashSize = packet.hashSize, pathHex = packet.pathHashes.joinToString(""), packetLen = packetLen,
            lat = lat, lon = lon, speedMps = speed,
        )
        _recentEvents.value = (listOf(event) + _recentEvents.value).take(300)
        reloadNodes()
        bumpData()
        event
    }

    suspend fun eventsForNode(nodeKey: String, sinceTs: Long, limit: Int = 2000): List<RxEvent> =
        withContext(Dispatchers.IO) { db.eventsForNode(nodeKey, sinceTs, limit) }

    suspend fun eventsSince(sinceTs: Long, limit: Int = 5000): List<RxEvent> =
        withContext(Dispatchers.IO) { db.eventsSince(sinceTs, limit) }

    suspend fun countEvents(): Int = withContext(Dispatchers.IO) { db.countEvents() }

    suspend fun pruneOldEvents(): Int = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - settings.retentionDays.value * 86_400_000L
        db.pruneEvents(cutoff)
    }

    suspend fun clearRxHistory() = withContext(Dispatchers.IO) {
        db.clearRxHistory()
        _recentEvents.value = emptyList()
        _nodes.value = emptyList()
        bumpData()
    }

    // ---------------------------------------------------------------------
    // Traces
    // ---------------------------------------------------------------------

    suspend fun addTrace(record: TraceRecord): TraceRecord = withContext(Dispatchers.IO) {
        val id = db.insertTrace(record)
        val saved = record.copy(id = id)
        _traces.value = (listOf(saved) + _traces.value).take(300)
        saved
    }

    suspend fun tracesForTarget(targetKey: String, sinceTs: Long): List<TraceRecord> =
        withContext(Dispatchers.IO) { db.tracesForTarget(targetKey, sinceTs) }

    suspend fun deleteTrace(id: Long) = withContext(Dispatchers.IO) {
        db.deleteTrace(id)
        _traces.value = _traces.value.filterNot { it.id == id }
    }

    suspend fun clearTraces() = withContext(Dispatchers.IO) {
        db.clearTraces()
        _traces.value = emptyList()
    }

    // ---------------------------------------------------------------------
    // Drives / GPS
    // ---------------------------------------------------------------------

    suspend fun startDrive(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        if (_activeDrive.value != null) return@withContext
        val id = db.startDrive(now, null)
        _activeDrive.value = DriveState(id, now, 0.0, 0, 0f, null, null, null, null)
        _drives.value = db.allDrives(50)
    }

    /** Feeds a GPS fix into the active drive session (no-op when not recording). */
    suspend fun onLocationFix(ts: Long, lat: Double, lon: Double, speedMps: Float?) = withContext(Dispatchers.IO) {
        val cur = _activeDrive.value ?: return@withContext
        if (!Geo.isValid(lat, lon)) return@withContext
        var dist = cur.distanceM
        var points = cur.points
        val prevLat = cur.lastLat
        val prevLon = cur.lastLon
        if (prevLat != null && prevLon != null) {
            val d = Geo.haversineMeters(prevLat, prevLon, lat, lon)
            // Ignore jitter under 2 m and implausible jumps over 1.5 km between fixes.
            if (d in 2.0..1500.0) {
                dist += d
                points += 1
            }
        } else {
            points += 1
        }
        val spd = speedMps?.takeIf { it >= 0f } ?: cur.lastSpeedMps ?: 0f
        val next = cur.copy(
            distanceM = dist, points = points, maxSpeedMps = maxOf(cur.maxSpeedMps, spd),
            lastLat = lat, lastLon = lon, lastSpeedMps = speedMps?.takeIf { it >= 0f }, lastFixTs = ts,
        )
        _activeDrive.value = next
        drivePersistCounter++
        if (drivePersistCounter >= 8) {
            drivePersistCounter = 0
            db.updateDrive(next.sessionId, next.distanceM, next.points, next.maxSpeedMps)
        }
    }

    suspend fun stopDrive(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val cur = _activeDrive.value ?: return@withContext
        db.endDrive(cur.sessionId, now, cur.distanceM, cur.points, cur.maxSpeedMps)
        _activeDrive.value = null
        _drives.value = db.allDrives(50)
    }

    // ---------------------------------------------------------------------
    // Roaming / handovers
    // ---------------------------------------------------------------------

    suspend fun addHandover(record: HandoverRecord): HandoverRecord = withContext(Dispatchers.IO) {
        val id = db.insertHandover(record)
        val saved = record.copy(id = id)
        _handovers.value = (listOf(saved) + _handovers.value).take(300)
        saved
    }

    suspend fun clearHandovers() = withContext(Dispatchers.IO) {
        db.clearHandovers()
        _handovers.value = emptyList()
    }

    // ---------------------------------------------------------------------
    // Cloud directory
    // ---------------------------------------------------------------------

    suspend fun refreshCloud() = withContext(Dispatchers.IO) {
        if (_cloudStatus.value.importing) return@withContext
        _cloudStatus.value = _cloudStatus.value.copy(importing = true, progress = 0f, message = "Downloading directory…")
        val result = cloud.refresh { count ->
            _cloudStatus.value = _cloudStatus.value.copy(message = "Downloading… ${"%,d".format(Locale.US, count)} nodes")
        }
        result.fold(
            onSuccess = { count ->
                val resolved = mergeUnknownNodesWithCloud()
                _cloudStatus.value = cloud.status().copy(
                    importing = false,
                    message = if (resolved > 0) "Imported ${"%,d".format(Locale.US, count)} nodes · resolved $resolved unknown nodes" else "Imported ${"%,d".format(Locale.US, count)} nodes",
                )
                reloadContacts()
                reloadNodes()
            },
            onFailure = { e ->
                _cloudStatus.value = cloud.status().copy(importing = false, message = "Update failed: ${e.message ?: "network error"}")
            },
        )
    }

    /** Companions (chat nodes) from the cached directory inside a map viewport. */
    suspend fun cloudCompanionsInBounds(
        south: Double, west: Double, north: Double, east: Double, limit: Int = 160,
    ): List<CloudNode> = withContext(Dispatchers.IO) {
        db.cloudNodesInBounds(listOf(AdvType.CHAT), south, west, north, east, limit)
    }

    /** Resolves already-seen unknown nodes ("h:<hash>") against the directory. */
    private fun mergeUnknownNodesWithCloud(): Int {
        var resolved = 0
        val unknown = _nodes.value.filter { it.key.startsWith("h:") }
        for (n in unknown) {
            val node = cloud.resolveHash(n.hashHex) ?: continue
            db.upsertCloudContact(node)
            resolved++
        }
        if (resolved > 0) reloadContacts()
        return resolved
    }

    suspend fun clearCloud() = withContext(Dispatchers.IO) {
        db.clearCloud()
        db.setMeta(CloudDirectory.META_UPDATED_AT, "0")
        db.setMeta(CloudDirectory.META_COUNT, "0")
        _cloudStatus.value = CloudStatus()
    }

    // ---------------------------------------------------------------------
    // Export / wipe
    // ---------------------------------------------------------------------

    suspend fun buildEventsCsv(sinceTs: Long = 0): String = withContext(Dispatchers.IO) {
        val views = nodeViews.value.associateBy { it.key }
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append("timestamp_iso,epoch_ms,node_name,node_key,path_hash,snr_db,rssi_dbm,route,payload,hops,path_hex,packet_len,lat,lon,speed_kmh\n")
        for (e in db.eventsSince(sinceTs, 1_000_000)) {
            val v = views[e.nodeKey]
            sb.append(csv(iso.format(Date(e.ts)))).append(',')
                .append(e.ts).append(',')
                .append(csv(v?.name ?: "")).append(',')
                .append(csv(e.nodeKey)).append(',')
                .append(e.hashHex).append(',')
                .append(Fmt.snrShort(e.snr)).append(',')
                .append(e.rssi).append(',')
                .append(e.routeType).append(',')
                .append(PayloadType.short(e.payloadType)).append(',')
                .append(e.hops).append(',')
                .append(e.pathHex).append(',')
                .append(e.packetLen).append(',')
                .append(e.lat ?: "").append(',')
                .append(e.lon ?: "").append(',')
                .append(e.speedMps?.let { String.format(Locale.US, "%.1f", it * 3.6f) } ?: "").append('\n')
        }
        sb.toString()
    }

    suspend fun buildTracesCsv(): String = withContext(Dispatchers.IO) {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append("timestamp_iso,epoch_ms,target_name,target_key,target_hash,success,leg,hop_index,hop_hash,snr_db,final_snr_db,lat,lon,note\n")
        for (t in db.allTraces(100_000)) {
            for (i in t.entries.indices) {
                val leg = if (i <= t.targetIndex) "outbound" else "return"
                val snr = t.snrs.getOrNull(i)
                sb.append(csv(iso.format(Date(t.ts)))).append(',')
                    .append(t.ts).append(',')
                    .append(csv(t.targetName ?: "")).append(',')
                    .append(csv(t.targetKey)).append(',')
                    .append(t.targetHash).append(',')
                    .append(if (t.success) 1 else 0).append(',')
                    .append(leg).append(',')
                    .append(i).append(',')
                    .append(t.entries[i]).append(',')
                    .append(snr?.let { Fmt.snrShort(it) } ?: "").append(',')
                    .append(Fmt.snrShort(t.finalSnr)).append(',')
                    .append(t.lat ?: "").append(',')
                    .append(t.lon ?: "").append(',')
                    .append(csv(t.note ?: "")).append('\n')
            }
        }
        sb.toString()
    }

    suspend fun buildHandoversCsv(): String = withContext(Dispatchers.IO) {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.append("timestamp_iso,epoch_ms,from_name,from_key,from_snr_db,from_share,to_name,to_key,to_snr_db,to_share,lat,lon,speed_kmh\n")
        for (h in db.allHandovers(100_000)) {
            sb.append(csv(iso.format(Date(h.ts)))).append(',')
                .append(h.ts).append(',')
                .append(csv(h.fromName ?: "")).append(',')
                .append(csv(h.fromKey)).append(',')
                .append(h.fromSnr?.let { Fmt.snrShort(it) } ?: "").append(',')
                .append(h.fromShare?.let { String.format(Locale.US, "%.3f", it) } ?: "").append(',')
                .append(csv(h.toName ?: "")).append(',')
                .append(csv(h.toKey)).append(',')
                .append(h.toSnr?.let { Fmt.snrShort(it) } ?: "").append(',')
                .append(h.toShare?.let { String.format(Locale.US, "%.3f", it) } ?: "").append(',')
                .append(h.lat ?: "").append(',')
                .append(h.lon ?: "").append(',')
                .append(h.speedMps?.let { String.format(Locale.US, "%.1f", it * 3.6f) } ?: "").append('\n')
        }
        sb.toString()
    }

    private fun csv(s: String): String {
        val needsQuote = s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    suspend fun wipeAll() = withContext(Dispatchers.IO) {
        db.wipeAll()
        _contacts.value = emptyList()
        _contactsByPubkey.value = emptyMap()
        _nodes.value = emptyList()
        _recentEvents.value = emptyList()
        _traces.value = emptyList()
        _drives.value = emptyList()
        _handovers.value = emptyList()
        _activeDrive.value = null
        _cloudStatus.value = CloudStatus()
        bumpData()
    }
}
