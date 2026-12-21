package io.meshdriving.app.domain

import io.meshdriving.app.data.RxEvent
import kotlin.math.ceil
import kotlin.math.max

/**
 * LoRa time-on-air estimates for the radio parameters reported by the companion.
 * Uses the standard Semtech formula with an 8-symbol preamble, explicit header and CRC on.
 */
object Airtime {
    /**
     * @param payloadBytes payload length in bytes
     * @param sf spreading factor (5..12)
     * @param bwHz bandwidth in Hz (e.g. 125000)
     * @param codingRate MeshCore/SelfInfo coding rate: either 1..4 (CR numerator style)
     *        or 5..8 (coding-rate denominator, e.g. 5 = 4/5)
     */
    fun timeOnAirMs(
        payloadBytes: Int,
        sf: Int,
        bwHz: Long,
        codingRate: Int,
        preambleSymbols: Int = 8,
        crc: Boolean = true,
    ): Double {
        if (sf !in 5..12 || bwHz <= 0L || payloadBytes < 0) return 0.0
        val crDenominator = if (codingRate in 5..8) codingRate else (codingRate.coerceIn(1, 4) + 4)
        val symbolMs = (1L shl sf).toDouble() / bwHz.toDouble() * 1000.0
        // Low-data-rate optimisation is recommended when a symbol lasts longer than 16 ms.
        val de = if (symbolMs > 16.0) 1 else 0
        val numerator = 8.0 * payloadBytes - 4.0 * sf + 28.0 + (if (crc) 16.0 else 0.0)
        val denominator = 4.0 * (sf - 2 * de)
        val payloadSymbols = 8.0 + max(ceil(numerator / denominator) * crDenominator, 0.0)
        val totalSymbols = preambleSymbols + 4.25 + payloadSymbols
        return totalSymbols * symbolMs
    }
}

data class ChannelLoad(
    val utilizationPct: Double,
    val airtimeMs: Double,
    val packets: Int,
    val windowSec: Int,
) {
    val label: String
        get() = when {
            utilizationPct < 2.0 -> "Quiet"
            utilizationPct < 10.0 -> "Normal"
            utilizationPct < 25.0 -> "Busy"
            else -> "Congested"
        }
}

object ChannelLoadEngine {
    /** Estimated share of the last [windowSec] seconds the companion's radio channel was busy. */
    fun evaluate(
        events: List<RxEvent>,
        now: Long,
        windowSec: Int,
        sf: Int,
        bwHz: Long,
        codingRate: Int,
    ): ChannelLoad? {
        if (windowSec <= 0 || sf !in 5..12 || bwHz <= 0L) return null
        val windowMs = windowSec * 1000L
        val since = now - windowMs
        var airtime = 0.0
        var count = 0
        for (e in events) {
            if (e.ts < since || e.ts > now + 5_000L) continue
            airtime += Airtime.timeOnAirMs(e.packetLen.coerceAtLeast(0), sf, bwHz, codingRate)
            count++
        }
        val pct = (airtime / windowMs.toDouble() * 100.0).coerceAtLeast(0.0)
        return ChannelLoad(utilizationPct = pct, airtimeMs = airtime, packets = count, windowSec = windowSec)
    }
}
