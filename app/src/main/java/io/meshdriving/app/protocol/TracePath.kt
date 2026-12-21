package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex

/**
 * A ready-to-send trace route.
 *
 * MeshCore trace packets are source-routed round trips. The path in
 * CMD_SEND_TRACE_PATH lists every hop hash in order:
 *
 *   [first hop ... last hop] [target] [last hop ... first hop]
 *
 * Every repeater that receives the packet, finds its own hash at the current
 * cursor and appends its measured SNR (quarter-dB) to the packet's path array
 * before forwarding. When the packet returns to the companion, the firmware
 * pushes PUSH_CODE_TRACE_DATA with one SNR per entry plus the final SNR at
 * which the companion heard the returning packet.
 */
data class TracePlan(
    val flags: Int,
    val hashLen: Int,
    val entries: List<String>,
    val targetIndex: Int,
    val targetHash: String,
    val outHops: Int,
    val pathBytes: ByteArray,
) {
    val pathHex: String get() = Hex.encode(pathBytes)
    val isDirect: Boolean get() = outHops == 0
}

object TracePath {
    const val MAX_TRACE_PATH_BYTES = 150
    const val MAX_ENTRIES = 64

    /** Hash width (bytes) used for a stored contact path, from the encoded out_path_len byte. */
    fun storedHashLen(outPathLenByte: Int): Int = ((outPathLenByte ushr 6) and 0x03) + 1
    fun storedHopCount(outPathLenByte: Int): Int = outPathLenByte and 0x3F
    fun hasStoredPath(outPathLenByte: Int): Boolean = outPathLenByte != 0xFF && storedHopCount(outPathLenByte) > 0

    fun storedHops(outPathLenByte: Int, outPathHex: String): List<String> {
        if (!hasStoredPath(outPathLenByte)) return emptyList()
        val hl = storedHashLen(outPathLenByte)
        val count = storedHopCount(outPathLenByte)
        return Hex.chunks(outPathHex, hl, count)
    }

    /** Trace flags for a hash width: 1->0, 2->1, 4->2. (3-byte hashes are truncated to 2.) */
    fun traceHashLen(preferred: Int): Int = when {
        preferred <= 1 -> 1
        preferred == 4 -> 4
        else -> 2
    }

    fun flagsForHashLen(hashLen: Int): Int = when (hashLen) {
        1 -> 0
        2 -> 1
        4 -> 2
        else -> throw IllegalArgumentException("Unsupported trace hash length $hashLen")
    }

    /**
     * Builds a trace plan for a contact.
     *
     * @param pubkeyHex target public key (64 hex chars)
     * @param outPathLenByte raw out_path_len byte from the companion contact
     * @param outPathHex stored out-path bytes (used prefix only)
     * @param devicePathHashMode companion's path hash mode (0 = 1-byte, 1 = 2-byte, 2 = 3-byte)
     */
    fun plan(pubkeyHex: String, outPathLenByte: Int, outPathHex: String, devicePathHashMode: Int): Result<TracePlan> {
        val pubkey = Hex.decodeOrNull(pubkeyHex) ?: return Result.failure(IllegalArgumentException("Invalid public key"))
        if (pubkey.size != 32) return Result.failure(IllegalArgumentException("Public key must be 32 bytes"))

        if (!hasStoredPath(outPathLenByte)) {
            // No stored route: trace directly to the target using the widest hash the companion supports.
            val hashLen = if (devicePathHashMode >= 1) 2 else 1
            return directPlan(pubkeyHex, hashLen)
        }

        val hops = storedHopCount(outPathLenByte)
        val storedHl = storedHashLen(outPathLenByte)
        val usedBytes = hops * storedHl
        if (outPathHex.length < usedBytes * 2) {
            return Result.failure(IllegalArgumentException("Stored path is shorter than its length byte"))
        }
        val useHl = traceHashLen(storedHl)
        val flags = flagsForHashLen(useHl)
        val outHops = ArrayList<String>(hops)
        for (i in 0 until hops) {
            val chunk = outPathHex.substring(i * storedHl * 2, (i + 1) * storedHl * 2)
            outHops.add(chunk.substring(0, useHl * 2))
        }
        val targetHash = pubkeyHex.lowercase().substring(0, useHl * 2)
        val entries = ArrayList<String>(hops * 2 + 1)
        entries.addAll(outHops)
        entries.add(targetHash)
        for (i in outHops.indices.reversed()) entries.add(outHops[i])

        if (entries.size > MAX_ENTRIES) {
            return Result.failure(IllegalArgumentException("Route has too many hops for a trace (${entries.size} entries)"))
        }
        val bytes = entriesToBytes(entries)
        if (bytes.size > MAX_TRACE_PATH_BYTES) {
            return Result.failure(IllegalArgumentException("Route is too long for a trace (${bytes.size} bytes)"))
        }
        return Result.success(TracePlan(flags, useHl, entries, hops, targetHash, hops, bytes))
    }

    /** Zero-intermediate-hop trace straight to the target (it forwards the packet back to us). */
    fun directPlan(pubkeyHex: String, hashLen: Int = 2): Result<TracePlan> {
        val hl = traceHashLen(hashLen)
        val targetHash = pubkeyHex.lowercase().let { if (it.length < hl * 2) return Result.failure(IllegalArgumentException("Bad public key")) else it.substring(0, hl * 2) }
        val entries = listOf(targetHash)
        return Result.success(
            TracePlan(flagsForHashLen(hl), hl, entries, 0, targetHash, 0, entriesToBytes(entries))
        )
    }

    fun entriesToBytes(entries: List<String>): ByteArray {
        val out = ByteArray(entries.sumOf { it.length / 2 })
        var off = 0
        for (e in entries) {
            val b = Hex.decode(e)
            System.arraycopy(b, 0, out, off, b.size)
            off += b.size
        }
        return out
    }

    /** Decodes the entries of a stored contact path for display. */
    fun describeStoredPath(outPathLenByte: Int, outPathHex: String): List<String> =
        storedHops(outPathLenByte, outPathHex)
}
