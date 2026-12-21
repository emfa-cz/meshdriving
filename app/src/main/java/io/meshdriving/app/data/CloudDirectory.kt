package io.meshdriving.app.data

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Optional online directory of MeshCore nodes (map.meshcore.io public API).
 * The endpoint returns every known node as one large JSON array; we stream it
 * with JsonReader and keep repeaters, room servers and companions (chat nodes)
 * in SQLite. Path-hash lookups only resolve to relays.
 */
class CloudDirectory(private val db: Db) {

    /**
     * Downloads the directory and replaces the cached rows.
     * @param onCount called periodically with the number of nodes parsed so far
     * @return number of nodes imported
     */
    suspend fun refresh(onCount: (Int) -> Unit): Result<Int> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 45_000
            conn.setRequestProperty("User-Agent", "MeshDriving/1.0 (Android)")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("Directory server returned HTTP $code"))
            val parsed = ArrayList<CloudNode>(20_000)
            conn.inputStream.use { input ->
                parseStream(input) { node ->
                    parsed.add(node)
                    if (parsed.size % 500 == 0) onCount(parsed.size)
                }
            }
            onCount(parsed.size)
            // Replace cache only after a complete, successful parse.
            db.clearCloud()
            parsed.chunked(400).forEach { db.insertCloudBatch(it) }
            val now = System.currentTimeMillis()
            db.setMeta(META_UPDATED_AT, now.toString())
            db.setMeta(META_COUNT, parsed.size.toString())
            Result.success(parsed.size)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseStream(input: InputStream, onNode: (CloudNode) -> Unit) {
        val reader = JsonReader(InputStreamReader(input, Charsets.UTF_8))
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val isoShort = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        reader.beginArray()
        while (reader.hasNext()) {
            var pk: String? = null
            var type = -1
            var name = ""
            var lat: Double? = null
            var lon: Double? = null
            var lastAdvert = 0L
            var freq: Double? = null
            var bw: Double? = null
            var sf: Int? = null
            var cr: Int? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "public_key" -> pk = nextString(reader)
                    "type" -> type = nextInt(reader, -1)
                    "adv_name" -> name = nextString(reader) ?: ""
                    "last_advert" -> lastAdvert = parseTime(nextString(reader), iso, isoShort)
                    "adv_lat" -> lat = nextDouble(reader)
                    "adv_lon" -> lon = nextDouble(reader)
                    "params" -> {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "freq" -> freq = nextDouble(reader)
                                    "bw" -> bw = nextDouble(reader)
                                    "sf" -> sf = nextInt(reader, -1).takeIf { it > 0 }
                                    "cr" -> cr = nextInt(reader, -1).takeIf { it > 0 }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (pk != null && pk.length == 64 && (type == 1 || type == 2 || type == 3)) {
                if (lat == 0.0 && lon == 0.0) { lat = null; lon = null }
                onNode(
                    CloudNode(
                        pubkey = pk.lowercase(Locale.US),
                        name = name.trim(),
                        type = type,
                        lat = lat,
                        lon = lon,
                        lastAdvert = lastAdvert,
                        freqMhz = freq,
                        bwKhz = bw,
                        sf = sf,
                        cr = cr,
                    )
                )
            }
        }
        reader.endArray()
    }

    private fun nextString(r: JsonReader): String? = try {
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextString()
    } catch (e: Exception) {
        r.skipValue(); null
    }

    private fun nextDouble(r: JsonReader): Double? = try {
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextDouble()
    } catch (e: Exception) {
        if (r.peek() == JsonToken.STRING) r.nextString().toDoubleOrNull() else { r.skipValue(); null }
    }

    private fun nextInt(r: JsonReader, def: Int): Int = try {
        when (r.peek()) {
            JsonToken.NULL -> { r.nextNull(); def }
            JsonToken.STRING -> r.nextString().toIntOrNull() ?: def
            else -> r.nextInt()
        }
    } catch (e: Exception) {
        r.skipValue(); def
    }

    private fun parseTime(s: String?, iso: SimpleDateFormat, isoShort: SimpleDateFormat): Long {
        if (s.isNullOrBlank()) return 0L
        return try {
            (iso.parse(s) ?: isoShort.parse(s))?.time ?: 0L
        } catch (e: Exception) {
            try { isoShort.parse(s)?.time ?: 0L } catch (e2: Exception) { 0L }
        }
    }

    fun status(): CloudStatus {
        val count = db.cloudCount()
        val updated = db.getMeta(META_UPDATED_AT)?.toLongOrNull() ?: 0L
        return CloudStatus(count = count, updatedAt = updated)
    }

    /**
     * Resolves a path hash against cached relay nodes. Returns the best relay match
     * (preferring repeaters, then newest advert) or null. Companions are never
     * used to resolve path hashes because they do not forward flooded packets.
     */
    fun resolveHash(hashHex: String): CloudNode? {
        val h = hashHex.lowercase(Locale.US)
        if (h.length < 2) return null
        val candidates = db.lookupCloud(h).filter { it.pubkey.startsWith(h) && (it.type == 2 || it.type == 3) }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(
            compareByDescending<CloudNode> { it.type == 2 }.thenByDescending { it.lastAdvert }
        ).firstOrNull()
    }

    companion object {
        const val ENDPOINT = "https://map.meshcore.io/api/v1/nodes?region=all"
        const val META_UPDATED_AT = "cloud_updated_at"
        const val META_COUNT = "cloud_count"
    }
}
