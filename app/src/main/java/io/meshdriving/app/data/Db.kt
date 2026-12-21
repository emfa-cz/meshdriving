package io.meshdriving.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.protocol.ContactPayload
import io.meshdriving.app.protocol.Frames

/**
 * Plain SQLite storage (no Room/KSP) for contacts, aggregated node stats,
 * RX packet events, trace runs, drive sessions and the optional node directory.
 */
class Db(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE contacts (
                pubkey TEXT PRIMARY KEY, type INTEGER NOT NULL, flags INTEGER NOT NULL,
                out_path_len INTEGER NOT NULL, out_path TEXT NOT NULL, name TEXT NOT NULL,
                last_advert INTEGER NOT NULL, lat REAL, lon REAL, last_modified INTEGER NOT NULL,
                source TEXT NOT NULL, updated_at INTEGER NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE nodes (
                key TEXT PRIMARY KEY, pubkey TEXT, hash_hex TEXT NOT NULL, name TEXT, type INTEGER NOT NULL,
                first_seen INTEGER NOT NULL, last_seen INTEGER NOT NULL,
                last_snr REAL NOT NULL, max_snr REAL NOT NULL, min_snr REAL NOT NULL,
                last_rssi INTEGER NOT NULL, max_rssi INTEGER NOT NULL,
                rx_count INTEGER NOT NULL, last_hops INTEGER NOT NULL,
                last_payload_type INTEGER NOT NULL, last_route_type INTEGER NOT NULL
            )"""
        )
        db.execSQL(
            """CREATE TABLE rx_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, node_key TEXT NOT NULL,
                hash_hex TEXT NOT NULL, snr REAL NOT NULL, rssi INTEGER NOT NULL,
                route_type INTEGER NOT NULL, payload_type INTEGER NOT NULL,
                hops INTEGER NOT NULL, hash_size INTEGER NOT NULL, path_hex TEXT NOT NULL,
                packet_len INTEGER NOT NULL, lat REAL, lon REAL, speed REAL
            )"""
        )
        db.execSQL("CREATE INDEX idx_rx_ts ON rx_events(ts)")
        db.execSQL("CREATE INDEX idx_rx_node_ts ON rx_events(node_key, ts)")
        db.execSQL(
            """CREATE TABLE traces (
                id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, target_key TEXT NOT NULL,
                target_name TEXT, target_hash TEXT NOT NULL, flags INTEGER NOT NULL, hash_len INTEGER NOT NULL,
                entries TEXT NOT NULL, snrs TEXT NOT NULL, final_snr INTEGER NOT NULL, target_index INTEGER NOT NULL,
                success INTEGER NOT NULL, note TEXT, lat REAL, lon REAL, speed REAL
            )"""
        )
        db.execSQL("CREATE INDEX idx_traces_ts ON traces(ts)")
        db.execSQL(
            """CREATE TABLE drives (
                id INTEGER PRIMARY KEY AUTOINCREMENT, started_at INTEGER NOT NULL, ended_at INTEGER,
                distance_m REAL NOT NULL, points INTEGER NOT NULL, max_speed REAL NOT NULL, label TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE cloud_nodes (
                pubkey TEXT PRIMARY KEY, p1 TEXT NOT NULL, p2 TEXT NOT NULL, p3 TEXT NOT NULL,
                name TEXT NOT NULL, type INTEGER NOT NULL, lat REAL, lon REAL,
                last_advert INTEGER NOT NULL, freq REAL, bw REAL, sf INTEGER, cr INTEGER
            )"""
        )
        db.execSQL("CREATE INDEX idx_cloud_p1 ON cloud_nodes(p1)")
        db.execSQL("CREATE INDEX idx_cloud_p2 ON cloud_nodes(p2)")
        db.execSQL("CREATE INDEX idx_cloud_p3 ON cloud_nodes(p3)")
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        createHandoversTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createHandoversTable(db)
    }

    private fun createHandoversTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS handovers (
                id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL,
                from_key TEXT NOT NULL, from_name TEXT, from_snr REAL, from_share REAL,
                to_key TEXT NOT NULL, to_name TEXT, to_snr REAL, to_share REAL,
                lat REAL, lon REAL, speed REAL
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_handovers_ts ON handovers(ts)")
    }

    // ---------------------------------------------------------------------
    // Contacts
    // ---------------------------------------------------------------------

    private fun contactValues(c: Contact, now: Long): ContentValues = ContentValues().apply {
        put("pubkey", c.pubkey)
        put("type", c.type)
        put("flags", c.flags)
        put("out_path_len", c.outPathLenByte)
        put("out_path", c.outPath)
        put("name", c.name)
        put("last_advert", c.lastAdvert)
        if (c.lat != null && c.lon != null) {
            put("lat", c.lat)
            put("lon", c.lon)
        } else {
            putNull("lat")
            putNull("lon")
        }
        put("last_modified", c.lastModified)
        put("source", c.source)
        put("updated_at", now)
    }

    private fun cursorToContact(c: Cursor): Contact {
        val latIdx = c.getColumnIndexOrThrow("lat")
        val lonIdx = c.getColumnIndexOrThrow("lon")
        return Contact(
            pubkey = c.getString(c.getColumnIndexOrThrow("pubkey")),
            type = c.getInt(c.getColumnIndexOrThrow("type")),
            flags = c.getInt(c.getColumnIndexOrThrow("flags")),
            outPathLenByte = c.getInt(c.getColumnIndexOrThrow("out_path_len")),
            outPath = c.getString(c.getColumnIndexOrThrow("out_path")),
            name = c.getString(c.getColumnIndexOrThrow("name")),
            lastAdvert = c.getLong(c.getColumnIndexOrThrow("last_advert")),
            lat = if (c.isNull(latIdx)) null else c.getDouble(latIdx),
            lon = if (c.isNull(lonIdx)) null else c.getDouble(lonIdx),
            lastModified = c.getLong(c.getColumnIndexOrThrow("last_modified")),
            source = c.getString(c.getColumnIndexOrThrow("source")),
        )
    }

    fun allContacts(): List<Contact> {
        val out = ArrayList<Contact>()
        readableDatabase.rawQuery("SELECT * FROM contacts ORDER BY name COLLATE NOCASE ASC", null).use { c ->
            while (c.moveToNext()) out.add(cursorToContact(c))
        }
        return out
    }

    fun contactByPubkey(pubkey: String): Contact? {
        readableDatabase.rawQuery("SELECT * FROM contacts WHERE pubkey = ?", arrayOf(pubkey)).use { c ->
            return if (c.moveToFirst()) cursorToContact(c) else null
        }
    }

    /** Replaces all companion-synced contacts with a fresh sync result. */
    fun replaceSyncedContacts(list: List<Contact>) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val keep = list.map { it.pubkey }.toSet()
            val existing = HashSet<String>()
            db.rawQuery("SELECT pubkey FROM contacts WHERE source = 'contact'", null).use { c ->
                while (c.moveToNext()) existing.add(c.getString(0))
            }
            for (pk in existing) {
                if (pk !in keep) db.delete("contacts", "pubkey = ? AND source = 'contact'", arrayOf(pk))
            }
            for (c in list) {
                db.insertWithOnConflict("contacts", null, contactValues(c, now), SQLiteDatabase.CONFLICT_REPLACE)
                mergeUnknownForPubkey(db, c.pubkey, c.name, c.type)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Adds or refreshes a contact learned from an advert push or a parsed advert. */
    fun upsertAdvertContact(p: ContactPayload): Contact {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val existing = contactByPubkey(p.pubkey)
        val row = when {
            existing == null -> Contact(
                p.pubkey, p.type, p.flags, p.outPathLenByte, p.outPath, p.name.ifBlank { shortName(p.pubkey) },
                p.lastAdvert, p.lat, p.lon, p.lastModified, "advert"
            )
            existing.source == "contact" -> existing.copy(
                type = p.type,
                flags = p.flags,
                lat = p.lat ?: existing.lat,
                lon = p.lon ?: existing.lon,
                lastAdvert = maxOf(existing.lastAdvert, p.lastAdvert),
            )
            p.lastAdvert >= existing.lastAdvert -> existing.copy(
                type = p.type,
                flags = p.flags,
                outPathLenByte = if (Frames.pathHopCountFromByte(p.outPathLenByte) > 0 || p.outPathLenByte == 0xFF) p.outPathLenByte else existing.outPathLenByte,
                outPath = if (p.outPath.isNotEmpty()) p.outPath else existing.outPath,
                name = p.name.ifBlank { existing.name },
                lastAdvert = p.lastAdvert,
                lat = p.lat ?: existing.lat,
                lon = p.lon ?: existing.lon,
                lastModified = p.lastModified,
            )
            else -> existing
        }
        db.beginTransaction()
        try {
            db.insertWithOnConflict("contacts", null, contactValues(row, now), SQLiteDatabase.CONFLICT_REPLACE)
            mergeUnknownForPubkey(db, row.pubkey, row.name, row.type)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return row
    }

    /** Stores a directory (cloud) node as a contact unless a better local record exists. */
    fun upsertCloudContact(node: CloudNode): Contact {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val existing = contactByPubkey(node.pubkey)
        val row = if (existing == null) {
            Contact(
                pubkey = node.pubkey,
                type = node.type,
                flags = 0,
                outPathLenByte = 0xFF,
                outPath = "",
                name = node.name.ifBlank { shortName(node.pubkey) },
                lastAdvert = node.lastAdvert,
                lat = node.lat,
                lon = node.lon,
                lastModified = node.lastAdvert,
                source = "cloud",
            )
        } else {
            existing.copy(
                name = if (existing.name.isBlank()) node.name else existing.name,
                lat = existing.lat ?: node.lat,
                lon = existing.lon ?: node.lon,
            )
        }
        db.beginTransaction()
        try {
            db.insertWithOnConflict("contacts", null, contactValues(row, now), SQLiteDatabase.CONFLICT_REPLACE)
            mergeUnknownForPubkey(db, row.pubkey, row.name, row.type)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return row
    }

    /** Updates the stored route after a path discovery response. */
    fun updateContactPath(pubkey: String, outPathLenByte: Int, outPath: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("out_path_len", outPathLenByte)
            put("out_path", outPath)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("contacts", cv, "pubkey = ?", arrayOf(pubkey))
    }

    /**
     * When a contact becomes known, migrate stats of unresolved nodes ("h:<hash>")
     * whose hash is a prefix of this public key onto the resolved node key.
     */
    private fun mergeUnknownForPubkey(db: SQLiteDatabase, pubkey: String, name: String?, type: Int) {
        val unknown = ArrayList<Pair<String, String>>()
        db.rawQuery("SELECT key, hash_hex FROM nodes WHERE key LIKE 'h:%'", null).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val hash = c.getString(1)
                if (hash.isNotEmpty() && pubkey.startsWith(hash, ignoreCase = true)) unknown.add(key to hash)
            }
        }
        for ((oldKey, _) in unknown) {
            val target = getNode(db, pubkey)
            val old = getNode(db, oldKey) ?: continue
            if (target == null) {
                val cv = ContentValues().apply {
                    put("key", pubkey)
                    put("pubkey", pubkey)
                    if (old.name == null && !name.isNullOrBlank()) put("name", name)
                    if (old.type < 0 && type >= 0) put("type", type)
                }
                db.update("nodes", cv, "key = ?", arrayOf(oldKey))
            } else {
                val newer = if (old.lastSeen > target.lastSeen) old else target
                val merged = target.copy(
                    rxCount = target.rxCount + old.rxCount,
                    firstSeen = minOf(target.firstSeen, old.firstSeen),
                    lastSeen = maxOf(target.lastSeen, old.lastSeen),
                    lastSnr = newer.lastSnr,
                    maxSnr = maxOf(target.maxSnr, old.maxSnr),
                    minSnr = minOf(target.minSnr, old.minSnr),
                    lastRssi = newer.lastRssi,
                    maxRssi = maxOf(target.maxRssi, old.maxRssi),
                    lastHops = newer.lastHops,
                    lastPayloadType = newer.lastPayloadType,
                    lastRouteType = newer.lastRouteType,
                    hashHex = newer.hashHex,
                    name = target.name ?: old.name ?: name,
                    type = if (target.type >= 0) target.type else if (old.type >= 0) old.type else type,
                )
                db.update("nodes", nodeValues(merged), "key = ?", arrayOf(pubkey))
                db.delete("nodes", "key = ?", arrayOf(oldKey))
            }
            db.execSQL("UPDATE rx_events SET node_key = ? WHERE node_key = ?", arrayOf(pubkey, oldKey))
        }
        val cv = ContentValues()
        if (!name.isNullOrBlank()) cv.put("name", name)
        if (type >= 0) cv.put("type", type)
        if (cv.size() > 0) db.update("nodes", cv, "key = ?", arrayOf(pubkey))
    }

    private fun shortName(pubkey: String): String = "Node ${pubkey.take(4).uppercase()}"

    // ---------------------------------------------------------------------
    // Nodes
    // ---------------------------------------------------------------------

    private fun nodeValues(n: NodeStat): ContentValues = ContentValues().apply {
        put("key", n.key)
        if (n.pubkey != null) put("pubkey", n.pubkey) else putNull("pubkey")
        put("hash_hex", n.hashHex)
        if (n.name != null) put("name", n.name) else putNull("name")
        put("type", n.type)
        put("first_seen", n.firstSeen)
        put("last_seen", n.lastSeen)
        put("last_snr", n.lastSnr)
        put("max_snr", n.maxSnr)
        put("min_snr", n.minSnr)
        put("last_rssi", n.lastRssi)
        put("max_rssi", n.maxRssi)
        put("rx_count", n.rxCount)
        put("last_hops", n.lastHops)
        put("last_payload_type", n.lastPayloadType)
        put("last_route_type", n.lastRouteType)
    }

    private fun cursorToNode(c: Cursor): NodeStat {
        val pubIdx = c.getColumnIndexOrThrow("pubkey")
        val nameIdx = c.getColumnIndexOrThrow("name")
        return NodeStat(
            key = c.getString(c.getColumnIndexOrThrow("key")),
            pubkey = if (c.isNull(pubIdx)) null else c.getString(pubIdx),
            hashHex = c.getString(c.getColumnIndexOrThrow("hash_hex")),
            name = if (c.isNull(nameIdx)) null else c.getString(nameIdx),
            type = c.getInt(c.getColumnIndexOrThrow("type")),
            firstSeen = c.getLong(c.getColumnIndexOrThrow("first_seen")),
            lastSeen = c.getLong(c.getColumnIndexOrThrow("last_seen")),
            lastSnr = c.getDouble(c.getColumnIndexOrThrow("last_snr")),
            maxSnr = c.getDouble(c.getColumnIndexOrThrow("max_snr")),
            minSnr = c.getDouble(c.getColumnIndexOrThrow("min_snr")),
            lastRssi = c.getInt(c.getColumnIndexOrThrow("last_rssi")),
            maxRssi = c.getInt(c.getColumnIndexOrThrow("max_rssi")),
            rxCount = c.getInt(c.getColumnIndexOrThrow("rx_count")),
            lastHops = c.getInt(c.getColumnIndexOrThrow("last_hops")),
            lastPayloadType = c.getInt(c.getColumnIndexOrThrow("last_payload_type")),
            lastRouteType = c.getInt(c.getColumnIndexOrThrow("last_route_type")),
        )
    }

    private fun getNode(db: SQLiteDatabase, key: String): NodeStat? {
        db.rawQuery("SELECT * FROM nodes WHERE key = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) cursorToNode(c) else null
        }
    }

    fun allNodes(): List<NodeStat> {
        val out = ArrayList<NodeStat>()
        readableDatabase.rawQuery("SELECT * FROM nodes ORDER BY last_seen DESC", null).use { c ->
            while (c.moveToNext()) out.add(cursorToNode(c))
        }
        return out
    }

    // ---------------------------------------------------------------------
    // RX events
    // ---------------------------------------------------------------------

    /** Inserts an RX event and updates aggregate node stats. Returns the new event id. */
    fun recordRx(
        ts: Long, nodeKey: String, pubkey: String?, hashHex: String, contactName: String?, contactType: Int,
        snr: Double, rssi: Int, routeType: Int, payloadType: Int, hops: Int, hashSize: Int, pathHex: String,
        packetLen: Int, lat: Double?, lon: Double?, speed: Float?,
    ): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("ts", ts)
                put("node_key", nodeKey)
                put("hash_hex", hashHex)
                put("snr", snr)
                put("rssi", rssi)
                put("route_type", routeType)
                put("payload_type", payloadType)
                put("hops", hops)
                put("hash_size", hashSize)
                put("path_hex", pathHex)
                put("packet_len", packetLen)
                if (lat != null && lon != null) {
                    put("lat", lat); put("lon", lon)
                } else {
                    putNull("lat"); putNull("lon")
                }
                if (speed != null) put("speed", speed) else putNull("speed")
            }
            val id = db.insert("rx_events", null, cv)
            val existing = getNode(db, nodeKey)
            val updated = if (existing == null) {
                NodeStat(
                    key = nodeKey, pubkey = pubkey, hashHex = hashHex, name = contactName, type = contactType,
                    firstSeen = ts, lastSeen = ts, lastSnr = snr, maxSnr = snr, minSnr = snr,
                    lastRssi = rssi, maxRssi = rssi, rxCount = 1, lastHops = hops,
                    lastPayloadType = payloadType, lastRouteType = routeType,
                )
            } else {
                existing.copy(
                    pubkey = existing.pubkey ?: pubkey,
                    hashHex = hashHex,
                    name = existing.name ?: contactName,
                    type = if (existing.type >= 0) existing.type else contactType,
                    lastSeen = maxOf(existing.lastSeen, ts),
                    lastSnr = if (ts >= existing.lastSeen) snr else existing.lastSnr,
                    maxSnr = maxOf(existing.maxSnr, snr),
                    minSnr = minOf(existing.minSnr, snr),
                    lastRssi = if (ts >= existing.lastSeen) rssi else existing.lastRssi,
                    maxRssi = maxOf(existing.maxRssi, rssi),
                    rxCount = existing.rxCount + 1,
                    lastHops = if (ts >= existing.lastSeen) hops else existing.lastHops,
                    lastPayloadType = if (ts >= existing.lastSeen) payloadType else existing.lastPayloadType,
                    lastRouteType = if (ts >= existing.lastSeen) routeType else existing.lastRouteType,
                )
            }
            db.insertWithOnConflict("nodes", null, nodeValues(updated), SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    private fun cursorToEvent(c: Cursor): RxEvent {
        val latIdx = c.getColumnIndexOrThrow("lat")
        val lonIdx = c.getColumnIndexOrThrow("lon")
        val spdIdx = c.getColumnIndexOrThrow("speed")
        return RxEvent(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
            nodeKey = c.getString(c.getColumnIndexOrThrow("node_key")),
            hashHex = c.getString(c.getColumnIndexOrThrow("hash_hex")),
            snr = c.getDouble(c.getColumnIndexOrThrow("snr")),
            rssi = c.getInt(c.getColumnIndexOrThrow("rssi")),
            routeType = c.getInt(c.getColumnIndexOrThrow("route_type")),
            payloadType = c.getInt(c.getColumnIndexOrThrow("payload_type")),
            hops = c.getInt(c.getColumnIndexOrThrow("hops")),
            hashSize = c.getInt(c.getColumnIndexOrThrow("hash_size")),
            pathHex = c.getString(c.getColumnIndexOrThrow("path_hex")),
            packetLen = c.getInt(c.getColumnIndexOrThrow("packet_len")),
            lat = if (c.isNull(latIdx)) null else c.getDouble(latIdx),
            lon = if (c.isNull(lonIdx)) null else c.getDouble(lonIdx),
            speedMps = if (c.isNull(spdIdx)) null else c.getFloat(spdIdx),
        )
    }

    fun recentEvents(limit: Int = 300): List<RxEvent> {
        val out = ArrayList<RxEvent>()
        readableDatabase.rawQuery("SELECT * FROM rx_events ORDER BY ts DESC, id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(cursorToEvent(c))
        }
        return out
    }

    fun eventsForNode(nodeKey: String, sinceTs: Long, limit: Int = 2000): List<RxEvent> {
        val out = ArrayList<RxEvent>()
        readableDatabase.rawQuery(
            "SELECT * FROM rx_events WHERE node_key = ? AND ts >= ? ORDER BY ts ASC, id ASC LIMIT ?",
            arrayOf(nodeKey, sinceTs.toString(), limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(cursorToEvent(c)) }
        return out
    }

    fun eventsSince(sinceTs: Long, limit: Int = 5000): List<RxEvent> {
        val out = ArrayList<RxEvent>()
        readableDatabase.rawQuery(
            "SELECT * FROM rx_events WHERE ts >= ? ORDER BY ts ASC, id ASC LIMIT ?",
            arrayOf(sinceTs.toString(), limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(cursorToEvent(c)) }
        return out
    }

    fun countEvents(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM rx_events", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun pruneEvents(olderThan: Long): Int =
        writableDatabase.delete("rx_events", "ts < ?", arrayOf(olderThan.toString()))

    fun clearRxHistory() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("rx_events", null, null)
            db.delete("nodes", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------------------------------------------------------------
    // Traces
    // ---------------------------------------------------------------------

    fun insertTrace(r: TraceRecord): Long {
        val cv = ContentValues().apply {
            put("ts", r.ts)
            put("target_key", r.targetKey)
            if (r.targetName != null) put("target_name", r.targetName) else putNull("target_name")
            put("target_hash", r.targetHash)
            put("flags", r.flags)
            put("hash_len", r.hashLen)
            put("entries", r.entries.joinToString(","))
            put("snrs", r.snrs.joinToString(",") { (it * 4.0).toInt().toLong().toString() })
            put("final_snr", (r.finalSnr * 4.0).toInt())
            put("target_index", r.targetIndex)
            put("success", if (r.success) 1 else 0)
            if (r.note != null) put("note", r.note) else putNull("note")
            if (r.lat != null && r.lon != null) {
                put("lat", r.lat); put("lon", r.lon)
            } else {
                putNull("lat"); putNull("lon")
            }
            if (r.speedMps != null) put("speed", r.speedMps) else putNull("speed")
        }
        return writableDatabase.insert("traces", null, cv)
    }

    private fun cursorToTrace(c: Cursor): TraceRecord {
        val nameIdx = c.getColumnIndexOrThrow("target_name")
        val noteIdx = c.getColumnIndexOrThrow("note")
        val latIdx = c.getColumnIndexOrThrow("lat")
        val lonIdx = c.getColumnIndexOrThrow("lon")
        val spdIdx = c.getColumnIndexOrThrow("speed")
        val entries = c.getString(c.getColumnIndexOrThrow("entries")).split(",").filter { it.isNotEmpty() }
        val snrs = c.getString(c.getColumnIndexOrThrow("snrs")).split(",").filter { it.isNotEmpty() }.map { it.toInt() / 4.0 }
        return TraceRecord(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
            targetKey = c.getString(c.getColumnIndexOrThrow("target_key")),
            targetName = if (c.isNull(nameIdx)) null else c.getString(nameIdx),
            targetHash = c.getString(c.getColumnIndexOrThrow("target_hash")),
            flags = c.getInt(c.getColumnIndexOrThrow("flags")),
            hashLen = c.getInt(c.getColumnIndexOrThrow("hash_len")),
            entries = entries,
            snrs = snrs,
            finalSnr = c.getInt(c.getColumnIndexOrThrow("final_snr")) / 4.0,
            targetIndex = c.getInt(c.getColumnIndexOrThrow("target_index")),
            success = c.getInt(c.getColumnIndexOrThrow("success")) != 0,
            note = if (c.isNull(noteIdx)) null else c.getString(noteIdx),
            lat = if (c.isNull(latIdx)) null else c.getDouble(latIdx),
            lon = if (c.isNull(lonIdx)) null else c.getDouble(lonIdx),
            speedMps = if (c.isNull(spdIdx)) null else c.getFloat(spdIdx),
        )
    }

    fun allTraces(limit: Int = 300): List<TraceRecord> {
        val out = ArrayList<TraceRecord>()
        readableDatabase.rawQuery("SELECT * FROM traces ORDER BY ts DESC, id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(cursorToTrace(c))
        }
        return out
    }

    fun tracesForTarget(targetKey: String, sinceTs: Long, limit: Int = 500): List<TraceRecord> {
        val out = ArrayList<TraceRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM traces WHERE target_key = ? AND ts >= ? ORDER BY ts ASC, id ASC LIMIT ?",
            arrayOf(targetKey, sinceTs.toString(), limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(cursorToTrace(c)) }
        return out
    }

    fun deleteTrace(id: Long) = writableDatabase.delete("traces", "id = ?", arrayOf(id.toString()))

    fun clearTraces() = writableDatabase.delete("traces", null, null)

    // ---------------------------------------------------------------------
    // Drives
    // ---------------------------------------------------------------------

    fun startDrive(ts: Long, label: String?): Long {
        val cv = ContentValues().apply {
            put("started_at", ts)
            put("distance_m", 0.0)
            put("points", 0)
            put("max_speed", 0.0)
            if (label != null) put("label", label)
        }
        return writableDatabase.insert("drives", null, cv)
    }

    fun updateDrive(id: Long, distanceM: Double, points: Int, maxSpeed: Float) {
        val cv = ContentValues().apply {
            put("distance_m", distanceM)
            put("points", points)
            put("max_speed", maxSpeed.toDouble())
        }
        writableDatabase.update("drives", cv, "id = ?", arrayOf(id.toString()))
    }

    fun endDrive(id: Long, ts: Long, distanceM: Double, points: Int, maxSpeed: Float) {
        val cv = ContentValues().apply {
            put("ended_at", ts)
            put("distance_m", distanceM)
            put("points", points)
            put("max_speed", maxSpeed.toDouble())
        }
        writableDatabase.update("drives", cv, "id = ?", arrayOf(id.toString()))
    }

    fun activeDrive(): DriveSession? = queryDrives("ended_at IS NULL", 1).firstOrNull()

    fun allDrives(limit: Int = 50): List<DriveSession> = queryDrives(null, limit)

    private fun queryDrives(where: String?, limit: Int): List<DriveSession> {
        val out = ArrayList<DriveSession>()
        val sql = "SELECT * FROM drives" + (if (where != null) " WHERE $where" else "") + " ORDER BY started_at DESC LIMIT $limit"
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val endIdx = c.getColumnIndexOrThrow("ended_at")
                val labelIdx = c.getColumnIndexOrThrow("label")
                out.add(
                    DriveSession(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        startedAt = c.getLong(c.getColumnIndexOrThrow("started_at")),
                        endedAt = if (c.isNull(endIdx)) null else c.getLong(endIdx),
                        distanceM = c.getDouble(c.getColumnIndexOrThrow("distance_m")),
                        points = c.getInt(c.getColumnIndexOrThrow("points")),
                        maxSpeedMps = c.getFloat(c.getColumnIndexOrThrow("max_speed")),
                        label = if (c.isNull(labelIdx)) null else c.getString(labelIdx),
                    )
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------------
    // Roaming / handovers
    // ---------------------------------------------------------------------

    fun insertHandover(r: HandoverRecord): Long {
        val cv = ContentValues().apply {
            put("ts", r.ts)
            put("from_key", r.fromKey)
            if (r.fromName != null) put("from_name", r.fromName) else putNull("from_name")
            if (r.fromSnr != null) put("from_snr", r.fromSnr) else putNull("from_snr")
            if (r.fromShare != null) put("from_share", r.fromShare) else putNull("from_share")
            put("to_key", r.toKey)
            if (r.toName != null) put("to_name", r.toName) else putNull("to_name")
            if (r.toSnr != null) put("to_snr", r.toSnr) else putNull("to_snr")
            if (r.toShare != null) put("to_share", r.toShare) else putNull("to_share")
            if (r.lat != null && r.lon != null) {
                put("lat", r.lat); put("lon", r.lon)
            } else {
                putNull("lat"); putNull("lon")
            }
            if (r.speedMps != null) put("speed", r.speedMps) else putNull("speed")
        }
        return writableDatabase.insert("handovers", null, cv)
    }

    private fun cursorToHandover(c: Cursor): HandoverRecord {
        val fromNameIdx = c.getColumnIndexOrThrow("from_name")
        val fromSnrIdx = c.getColumnIndexOrThrow("from_snr")
        val fromShareIdx = c.getColumnIndexOrThrow("from_share")
        val toNameIdx = c.getColumnIndexOrThrow("to_name")
        val toSnrIdx = c.getColumnIndexOrThrow("to_snr")
        val toShareIdx = c.getColumnIndexOrThrow("to_share")
        val latIdx = c.getColumnIndexOrThrow("lat")
        val lonIdx = c.getColumnIndexOrThrow("lon")
        val spdIdx = c.getColumnIndexOrThrow("speed")
        return HandoverRecord(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
            fromKey = c.getString(c.getColumnIndexOrThrow("from_key")),
            fromName = if (c.isNull(fromNameIdx)) null else c.getString(fromNameIdx),
            fromSnr = if (c.isNull(fromSnrIdx)) null else c.getDouble(fromSnrIdx),
            fromShare = if (c.isNull(fromShareIdx)) null else c.getDouble(fromShareIdx),
            toKey = c.getString(c.getColumnIndexOrThrow("to_key")),
            toName = if (c.isNull(toNameIdx)) null else c.getString(toNameIdx),
            toSnr = if (c.isNull(toSnrIdx)) null else c.getDouble(toSnrIdx),
            toShare = if (c.isNull(toShareIdx)) null else c.getDouble(toShareIdx),
            lat = if (c.isNull(latIdx)) null else c.getDouble(latIdx),
            lon = if (c.isNull(lonIdx)) null else c.getDouble(lonIdx),
            speedMps = if (c.isNull(spdIdx)) null else c.getFloat(spdIdx),
        )
    }

    fun allHandovers(limit: Int = 300): List<HandoverRecord> {
        val out = ArrayList<HandoverRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM handovers ORDER BY ts DESC, id DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c -> while (c.moveToNext()) out.add(cursorToHandover(c)) }
        return out
    }

    fun clearHandovers() = writableDatabase.delete("handovers", null, null)

    // ---------------------------------------------------------------------
    // Cloud directory
    // ---------------------------------------------------------------------

    fun clearCloud() {
        writableDatabase.delete("cloud_nodes", null, null)
    }

    fun insertCloudBatch(nodes: List<CloudNode>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (n in nodes) {
                val pk = n.pubkey.lowercase()
                val cv = ContentValues().apply {
                    put("pubkey", pk)
                    put("p1", pk.substring(0, 2))
                    put("p2", pk.substring(0, 4))
                    put("p3", pk.substring(0, 6))
                    put("name", n.name)
                    put("type", n.type)
                    put("lat", n.lat)
                    put("lon", n.lon)
                    put("last_advert", n.lastAdvert)
                    put("freq", n.freqMhz)
                    put("bw", n.bwKhz)
                    put("sf", n.sf)
                    put("cr", n.cr)
                }
                db.insertWithOnConflict("cloud_nodes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun cloudCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM cloud_nodes", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /** Looks up directory nodes whose public key starts with [hashHex] (1-3 bytes). */
    fun lookupCloud(hashHex: String): List<CloudNode> {
        val h = hashHex.lowercase()
        if (h.length < 2) return emptyList()
        val col = when {
            h.length >= 6 -> "p3"
            h.length >= 4 -> "p2"
            else -> "p1"
        }
        val key = h.take(6)
        val out = ArrayList<CloudNode>()
        readableDatabase.rawQuery("SELECT * FROM cloud_nodes WHERE $col = ?", arrayOf(key)).use { c ->
            while (c.moveToNext()) out.add(cursorToCloud(c))
        }
        return out
    }

    private fun cursorToCloud(c: Cursor): CloudNode {
        val latIdx = c.getColumnIndexOrThrow("lat")
        val lonIdx = c.getColumnIndexOrThrow("lon")
        val freqIdx = c.getColumnIndexOrThrow("freq")
        val bwIdx = c.getColumnIndexOrThrow("bw")
        val sfIdx = c.getColumnIndexOrThrow("sf")
        val crIdx = c.getColumnIndexOrThrow("cr")
        return CloudNode(
            pubkey = c.getString(c.getColumnIndexOrThrow("pubkey")),
            name = c.getString(c.getColumnIndexOrThrow("name")),
            type = c.getInt(c.getColumnIndexOrThrow("type")),
            lat = if (c.isNull(latIdx)) null else c.getDouble(latIdx),
            lon = if (c.isNull(lonIdx)) null else c.getDouble(lonIdx),
            lastAdvert = c.getLong(c.getColumnIndexOrThrow("last_advert")),
            freqMhz = if (c.isNull(freqIdx)) null else c.getDouble(freqIdx),
            bwKhz = if (c.isNull(bwIdx)) null else c.getDouble(bwIdx),
            sf = if (c.isNull(sfIdx)) null else c.getInt(sfIdx),
            cr = if (c.isNull(crIdx)) null else c.getInt(crIdx),
        )
    }

    fun cloudNodeByPubkey(pubkey: String): CloudNode? {
        readableDatabase.rawQuery("SELECT * FROM cloud_nodes WHERE pubkey = ?", arrayOf(pubkey.lowercase())).use { c ->
            return if (c.moveToFirst()) cursorToCloud(c) else null
        }
    }

    /**
     * Directory nodes of the given [types] whose coordinates fall inside the map viewport,
     * newest advert first, capped at [limit]. Used for the companion layer on the map.
     */
    fun cloudNodesInBounds(
        types: List<Int>, south: Double, west: Double, north: Double, east: Double, limit: Int,
    ): List<CloudNode> {
        if (types.isEmpty()) return emptyList()
        val placeholders = types.joinToString(",") { "?" }
        val args = ArrayList<String>(types.size + 6)
        types.forEach { args.add(it.toString()) }
        args.add(south.toString())
        args.add(north.toString())
        val lonClause = if (west <= east) {
            args.add(west.toString())
            args.add(east.toString())
            "lon BETWEEN ? AND ?"
        } else {
            // Viewport crosses the antimeridian.
            args.add(west.toString())
            args.add(east.toString())
            "(lon >= ? OR lon <= ?)"
        }
        args.add(limit.toString())
        val out = ArrayList<CloudNode>()
        readableDatabase.rawQuery(
            "SELECT * FROM cloud_nodes WHERE type IN ($placeholders) AND lat BETWEEN ? AND ? AND $lonClause " +
                "AND lat IS NOT NULL AND lon IS NOT NULL ORDER BY last_advert DESC LIMIT ?",
            args.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) out.add(cursorToCloud(c))
        }
        return out
    }

    fun getMeta(key: String): String? {
        readableDatabase.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun setMeta(key: String, value: String) {
        val cv = ContentValues().apply { put("k", key); put("v", value) }
        writableDatabase.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun wipeAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in listOf("contacts", "nodes", "rx_events", "traces", "drives", "handovers", "cloud_nodes", "meta")) {
                db.delete(t, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        const val NAME = "meshdriving.db"
        const val VERSION = 2
        val RELAY_TYPES = setOf(AdvType.REPEATER, AdvType.ROOM)
    }
}
