package io.meshdriving.app.core

/** Small hex / little-endian helpers shared by protocol, storage and tests. */
object Hex {
    private val DIGITS = "0123456789abcdef".toCharArray()

    fun encode(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
        val end = minOf(bytes.size, offset + length)
        val out = CharArray((end - offset) * 2)
        var j = 0
        for (i in offset until end) {
            val v = bytes[i].toInt() and 0xFF
            out[j++] = DIGITS[v ushr 4]
            out[j++] = DIGITS[v and 0x0F]
        }
        return String(out)
    }

    fun decodeOrNull(s: String): ByteArray? {
        val clean = s.trim()
        if (clean.length % 2 != 0) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun decode(s: String): ByteArray = decodeOrNull(s) ?: error("Invalid hex string")

    fun u8(b: Byte): Int = b.toInt() and 0xFF

    fun u16le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    fun u32le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    fun i32le(b: ByteArray, off: Int): Int = u32le(b, off).toInt()

    fun putU32le(out: ByteArray, off: Int, v: Long) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v ushr 8) and 0xFF).toByte()
        out[off + 2] = ((v ushr 16) and 0xFF).toByte()
        out[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    /** Splits a hex string into [count] chunks of [bytesPerChunk] bytes. */
    fun chunks(hex: String, bytesPerChunk: Int, count: Int): List<String> {
        val out = ArrayList<String>(count)
        for (i in 0 until count) {
            val from = i * bytesPerChunk * 2
            val to = minOf(hex.length, from + bytesPerChunk * 2)
            if (from >= hex.length) break
            out.add(hex.substring(from, to))
        }
        return out
    }
}

fun ByteArray.toHex(): String = Hex.encode(this)
fun ByteArray.toHex(offset: Int, length: Int): String = Hex.encode(this, offset, length)
