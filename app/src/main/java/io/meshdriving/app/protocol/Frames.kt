package io.meshdriving.app.protocol

import io.meshdriving.app.core.Hex

/** Parsed frames coming from the companion. */
sealed class Incoming {
    data class Ok(val code: Int = Resp.OK) : Incoming()
    data class Error(val code: Int, val message: String) : Incoming()
    data class ContactsStart(val count: Int?) : Incoming()
    data class Contact(val payload: ContactPayload) : Incoming()
    data class EndOfContacts(val mostRecentLastmod: Long) : Incoming()
    data class SelfInfo(val info: SelfInfoPayload) : Incoming()
    data class DeviceInfo(val info: DeviceInfoPayload) : Incoming()
    data class Battery(val info: BatteryPayload) : Incoming()
    data class Sent(val tag: Long, val timeoutMs: Long) : Incoming()
    data class Trace(val trace: TracePayload) : Incoming()
    data class PathDiscovery(val discovery: PathDiscoveryPayload) : Incoming()
    data class RxLog(val snr: Double, val rssi: Int, val raw: ByteArray) : Incoming()
    data class NewAdvert(val contact: ContactPayload) : Incoming()
    data class Raw(val code: Int, val body: ByteArray) : Incoming()
}

data class ContactPayload(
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
)

data class DeviceInfoPayload(
    val firmwareVersion: Int,
    val maxContacts: Int,
    val maxChannels: Int,
    val blePin: Long,
    val buildDate: String,
    val model: String,
    val firmwareVersionStr: String,
    val repeatEnabled: Boolean,
    val pathHashMode: Int,
)

data class SelfInfoPayload(
    val advertType: Int,
    val txPower: Int,
    val maxTxPower: Int,
    val publicKey: String,
    val lat: Double?,
    val lon: Double?,
    val multiAcks: Int,
    val advertLocPolicy: Int,
    val radioFreqKhz: Long,
    val radioBandwidthHz: Long,
    val spreadFactor: Int,
    val codingRate: Int,
    val name: String,
)

data class BatteryPayload(val milliVolts: Int, val usedKb: Long, val totalKb: Long)

data class TracePayload(
    val pathLenBytes: Int,
    val flags: Int,
    val hashLen: Int,
    val tag: Long,
    val authCode: Long,
    val hashes: List<String>,
    val snrs: List<Double>,
    val finalSnr: Double,
)

data class PathDiscoveryPayload(
    val prefixHex: String,
    val outPathLenByte: Int,
    val outPath: String,
    val inPathLenByte: Int,
    val inPath: String,
)

/** Builders for app -> companion commands. */
object Frames {
    private const val MAX_FRAME = 176

    fun appStart(appName: String): ByteArray {
        val name = appName.toByteArray(Charsets.UTF_8)
        val out = ByteArray(8 + name.size)
        out[0] = Cmd.APP_START.toByte()
        System.arraycopy(name, 0, out, 8, name.size)
        return out
    }

    fun deviceQuery(): ByteArray = byteArrayOf(Cmd.DEVICE_QUERY.toByte(), 0x03)

    fun setDeviceTime(epochSeconds: Long): ByteArray {
        val out = ByteArray(5)
        out[0] = Cmd.SET_DEVICE_TIME.toByte()
        Hex.putU32le(out, 1, epochSeconds)
        return out
    }

    fun getContacts(): ByteArray = byteArrayOf(Cmd.GET_CONTACTS.toByte())

    fun getChannel(idx: Int): ByteArray = byteArrayOf(Cmd.GET_CHANNEL.toByte(), idx.toByte())

    fun getBattAndStorage(): ByteArray = byteArrayOf(Cmd.GET_BATT_AND_STORAGE.toByte())

    fun syncNextMessage(): ByteArray = byteArrayOf(Cmd.SYNC_NEXT_MESSAGE.toByte())

    fun resetPath(pubkey: ByteArray): ByteArray {
        require(pubkey.size == 32)
        return byteArrayOf(Cmd.RESET_PATH.toByte()) + pubkey
    }

    fun sendSelfAdvert(flood: Boolean): ByteArray =
        byteArrayOf(Cmd.SEND_SELF_ADVERT.toByte(), if (flood) 1 else 0)

    /**
     * CMD_SEND_TRACE_PATH: tag u32, auth u32, flags u8, path bytes.
     * flags & 3 = path hash size shift (hashLen = 1 shl (flags & 3)).
     */
    fun sendTracePath(tag: Long, auth: Long, flags: Int, path: ByteArray): ByteArray {
        val out = ByteArray(10 + path.size)
        out[0] = Cmd.SEND_TRACE_PATH.toByte()
        Hex.putU32le(out, 1, tag)
        Hex.putU32le(out, 5, auth)
        out[9] = flags.toByte()
        System.arraycopy(path, 0, out, 10, path.size)
        // Firmware requires len > 10; an empty path is padded with one zero byte.
        if (path.isEmpty()) return out + byteArrayOf(0)
        return out
    }

    /** CMD_SEND_PATH_DISCOVERY_REQ: 0x34, 0x00, pubkey[32]. */
    fun sendPathDiscovery(pubkey: ByteArray): ByteArray {
        require(pubkey.size == 32)
        val out = ByteArray(34)
        out[0] = Cmd.SEND_PATH_DISCOVERY_REQ.toByte()
        out[1] = 0
        System.arraycopy(pubkey, 0, out, 2, 32)
        return out
    }

    fun pathHashLenFromByte(b: Int): Int = ((b ushr 6) and 0x03) + 1
    fun pathHopCountFromByte(b: Int): Int = b and 0x3F
    fun pathByteLen(b: Int): Int = pathHopCountFromByte(b) * pathHashLenFromByte(b)

    fun isWriteableFrame(frame: ByteArray): Boolean = frame.isNotEmpty() && frame.size <= MAX_FRAME

    // ---------------------------------------------------------------------
    // Incoming parsing
    // ---------------------------------------------------------------------

    fun parse(frame: ByteArray): Incoming {
        if (frame.isEmpty()) return Incoming.Raw(-1, frame)
        val code = frame[0].toInt() and 0xFF
        val body = if (frame.size > 1) frame.copyOfRange(1, frame.size) else ByteArray(0)
        return when (code) {
            Resp.OK -> Incoming.Ok()
            Resp.ERR -> Incoming.Error(if (body.isNotEmpty()) body[0].toInt() and 0xFF else 0, "")
            Resp.CONTACTS_START -> Incoming.ContactsStart(if (body.size >= 4) Hex.u32le(body, 0).toInt() else null)
            Resp.CONTACT -> parseContactBody(body)?.let { Incoming.Contact(it) } ?: Incoming.Raw(code, body)
            Resp.END_OF_CONTACTS -> Incoming.EndOfContacts(if (body.size >= 4) Hex.u32le(body, 0) else 0)
            Resp.SELF_INFO -> parseSelfInfo(body)?.let { Incoming.SelfInfo(it) } ?: Incoming.Raw(code, body)
            Resp.DEVICE_INFO -> parseDeviceInfo(body)?.let { Incoming.DeviceInfo(it) } ?: Incoming.Raw(code, body)
            Resp.BATT_AND_STORAGE -> parseBattery(body)?.let { Incoming.Battery(it) } ?: Incoming.Raw(code, body)
            Resp.SENT -> if (body.size >= 8) Incoming.Sent(Hex.u32le(body, 0), Hex.u32le(body, 4)) else Incoming.Raw(code, body)
            Push.LOG_RX_DATA -> parseRxLog(body) ?: Incoming.Raw(code, body)
            Push.TRACE_DATA -> parseTrace(frame)?.let { Incoming.Trace(it) } ?: Incoming.Raw(code, body)
            Push.PATH_DISCOVERY_RESPONSE -> parsePathDiscovery(body)?.let { Incoming.PathDiscovery(it) } ?: Incoming.Raw(code, body)
            Push.NEW_ADVERT -> parseContactBody(body)?.let { Incoming.NewAdvert(it) } ?: Incoming.Raw(code, body)
            else -> Incoming.Raw(code, body)
        }
    }

    fun parseContactBody(body: ByteArray): ContactPayload? {
        if (body.size < 147) return null
        val pubkey = Hex.encode(body, 0, 32)
        val type = body[32].toInt() and 0xFF
        val flags = body[33].toInt() and 0xFF
        val outPathLenByte = body[34].toInt() and 0xFF
        val used = if (outPathLenByte == 0xFF) 0 else minOf(64, pathByteLen(outPathLenByte))
        val outPath = if (used > 0) Hex.encode(body, 35, used) else ""
        val name = readCString(body, 99, 32)
        val lastAdvert = Hex.u32le(body, 131)
        val latRaw = Hex.i32le(body, 135)
        val lonRaw = Hex.i32le(body, 139)
        val lastModified = Hex.u32le(body, 143)
        val hasLoc = !(latRaw == 0 && lonRaw == 0)
        return ContactPayload(
            pubkey = pubkey,
            type = type,
            flags = flags,
            outPathLenByte = outPathLenByte,
            outPath = outPath,
            name = name,
            lastAdvert = lastAdvert,
            lat = if (hasLoc) latRaw / 1_000_000.0 else null,
            lon = if (hasLoc) lonRaw / 1_000_000.0 else null,
            lastModified = lastModified,
        )
    }

    fun parseDeviceInfo(body: ByteArray): DeviceInfoPayload? {
        if (body.isEmpty()) return null
        val ver = body[0].toInt() and 0xFF
        if (ver < 3 || body.size < 19) {
            return DeviceInfoPayload(ver, 0, 0, 0, "", "", "", false, 0)
        }
        val maxContacts = (body[1].toInt() and 0xFF) * 2
        val maxChannels = body[2].toInt() and 0xFF
        val pin = Hex.u32le(body, 3)
        val buildDate = readCString(body, 7, 12)
        val model = readCString(body, 19, minOf(40, body.size - 19))
        val versionStr = if (body.size > 59) readCString(body, 59, minOf(20, body.size - 59)) else ""
        val repeat = if (body.size > 79) body[79].toInt() != 0 else false
        val hashMode = if (body.size > 80) body[80].toInt() and 0xFF else 0
        return DeviceInfoPayload(ver, maxContacts, maxChannels, pin, buildDate, model, versionStr, repeat, hashMode)
    }

    fun parseSelfInfo(body: ByteArray): SelfInfoPayload? {
        if (body.size < 57) return null
        val advType = body[0].toInt() and 0xFF
        val txPower = body[1].toInt()
        val maxTx = body[2].toInt()
        val pubkey = Hex.encode(body, 3, 32)
        val latRaw = Hex.i32le(body, 35)
        val lonRaw = Hex.i32le(body, 39)
        val hasLoc = !(latRaw == 0 && lonRaw == 0)
        val multiAcks = body[43].toInt() and 0xFF
        val locPolicy = body[44].toInt() and 0xFF
        val freq = Hex.u32le(body, 47)
        val bw = Hex.u32le(body, 51)
        val sf = body[55].toInt() and 0xFF
        val cr = body[56].toInt() and 0xFF
        val name = readCString(body, 57, body.size - 57)
        return SelfInfoPayload(
            advertType = advType,
            txPower = txPower,
            maxTxPower = maxTx,
            publicKey = pubkey,
            lat = if (hasLoc) latRaw / 1_000_000.0 else null,
            lon = if (hasLoc) lonRaw / 1_000_000.0 else null,
            multiAcks = multiAcks,
            advertLocPolicy = locPolicy,
            radioFreqKhz = freq,
            radioBandwidthHz = bw,
            spreadFactor = sf,
            codingRate = cr,
            name = name,
        )
    }

    fun parseBattery(body: ByteArray): BatteryPayload? {
        if (body.size < 2) return null
        val mv = Hex.u16le(body, 0)
        val used = if (body.size >= 6) Hex.u32le(body, 2) else 0
        val total = if (body.size >= 10) Hex.u32le(body, 6) else 0
        return BatteryPayload(mv, used, total)
    }

    /** body = bytes after push code: [snr int8][rssi int8][raw packet...] */
    fun parseRxLog(body: ByteArray): Incoming.RxLog? {
        if (body.size < 3) return null
        val snr = body[0].toInt() / 4.0
        val rssi = body[1].toInt()
        return Incoming.RxLog(snr, rssi, body.copyOfRange(2, body.size))
    }

    /** frame = full frame starting with 0x89. */
    fun parseTrace(frame: ByteArray): TracePayload? {
        if (frame.size < 12) return null
        val pathLen = frame[2].toInt() and 0xFF
        val flags = frame[3].toInt() and 0xFF
        val hashLen = 1 shl (flags and 0x03)
        val snrLen = pathLen / hashLen
        val need = 12 + pathLen + snrLen + 1
        if (frame.size < need) return null
        val tag = Hex.u32le(frame, 4)
        val auth = Hex.u32le(frame, 8)
        val hashes = ArrayList<String>(snrLen)
        var idx = 12
        for (i in 0 until snrLen) {
            hashes.add(Hex.encode(frame, idx, hashLen))
            idx += hashLen
        }
        val snrs = ArrayList<Double>(snrLen)
        for (i in 0 until snrLen) {
            snrs.add(frame[idx].toInt() / 4.0)
            idx++
        }
        val finalSnr = frame[idx].toInt() / 4.0
        return TracePayload(pathLen, flags, hashLen, tag, auth, hashes, snrs, finalSnr)
    }

    /** body = bytes after 0x8D: [reserved][prefix 6][outLen][outPath][inLen][inPath] */
    fun parsePathDiscovery(body: ByteArray): PathDiscoveryPayload? {
        if (body.size < 9) return null
        val prefix = Hex.encode(body, 1, 6)
        val outLenByte = body[7].toInt() and 0xFF
        var idx = 8
        val outBytes = pathByteLen(outLenByte)
        if (body.size < idx + outBytes + 1) return null
        val outPath = if (outBytes > 0) Hex.encode(body, idx, outBytes) else ""
        idx += outBytes
        val inLenByte = body[idx].toInt() and 0xFF
        idx++
        val inBytes = pathByteLen(inLenByte)
        if (body.size < idx + inBytes) return null
        val inPath = if (inBytes > 0) Hex.encode(body, idx, inBytes) else ""
        return PathDiscoveryPayload(prefix, outLenByte, outPath, inLenByte, inPath)
    }

    fun readCString(b: ByteArray, off: Int, len: Int): String {
        val end = minOf(b.size, off + len)
        var n = 0
        while (off + n < end && b[off + n].toInt() != 0) n++
        return String(b, off, n, Charsets.UTF_8).trim()
    }
}
