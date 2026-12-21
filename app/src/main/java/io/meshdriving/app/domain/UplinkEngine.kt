package io.meshdriving.app.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Estimates which repeater is currently carrying mesh traffic for the companion.
 *
 * Passive method: for flooded packets, every forwarding repeater appends its
 * path hash, so the LAST hash in a received flooded packet is the repeater that
 * delivered that packet to our companion. We aggregate those observations in a
 * rolling window, weighting recent packets and de-prioritising adverts/control
 * traffic. This is an inference, not a protocol-level association.
 */
data class CarrierObservation(
    val ts: Long,
    val key: String,
    val weight: Double,
    val snr: Double,
    val rssi: Int,
)

data class UplinkCandidate(
    val key: String,
    val score: Double,
    val share: Double,
    val lastTs: Long,
    val count: Int,
    val lastSnr: Double,
    val lastRssi: Int,
    val maxSnr: Double,
    val avgSnr: Double,
)

data class UplinkEvaluation(
    val current: UplinkCandidate?,
    val alternatives: List<UplinkCandidate>,
    val totalEvents: Int,
    val lastEventTs: Long?,
    val windowMs: Long,
) {
    val confidenceLabel: String
        get() = when {
            current == null -> "No data"
            current.share >= 0.65 -> "High confidence"
            current.share >= 0.40 -> "Medium confidence"
            else -> "Low confidence"
        }
}

object UplinkEngine {
    const val PAYLOAD_ADVERT = 4
    const val PAYLOAD_TRACE = 9
    const val PAYLOAD_CONTROL = 11

    fun weightFor(payloadType: Int): Double = when (payloadType) {
        PAYLOAD_TRACE -> 0.0
        PAYLOAD_CONTROL -> 0.30
        PAYLOAD_ADVERT -> 0.55
        else -> 1.0
    }

    fun evaluate(
        observations: List<CarrierObservation>,
        now: Long,
        windowSec: Int,
        maxAlternatives: Int = 4,
    ): UplinkEvaluation {
        val windowMs = windowSec.coerceAtLeast(10) * 1000L
        val inWindow = observations.filter { it.weight > 0.0 && it.ts <= now + 5_000 && now - it.ts <= windowMs }
        if (inWindow.isEmpty()) return UplinkEvaluation(null, emptyList(), 0, null, windowMs)

        // Half-life is one third of the window: old packets fade, recent packets dominate.
        val halfLife = windowMs / 3.0
        data class Acc(
            var score: Double = 0.0,
            var lastTs: Long = 0,
            var count: Int = 0,
            var lastSnr: Double = 0.0,
            var lastRssi: Int = 0,
            var maxSnr: Double = Double.NEGATIVE_INFINITY,
            var snrSum: Double = 0.0,
        )

        val acc = HashMap<String, Acc>()
        for (o in inWindow) {
            val a = acc.getOrPut(o.key) { Acc() }
            val age = (now - o.ts).coerceAtLeast(0).toDouble()
            val decay = 0.5.pow(age / halfLife)
            a.score += o.weight * (0.15 + 0.85 * decay)
            a.count += 1
            a.snrSum += o.snr
            if (o.snr > a.maxSnr) a.maxSnr = o.snr
            if (o.ts >= a.lastTs) {
                a.lastTs = o.ts
                a.lastSnr = o.snr
                a.lastRssi = o.rssi
            }
        }
        val totalScore = acc.values.sumOf { it.score }.coerceAtLeast(1e-9)
        val candidates = acc.map { (key, a) ->
            UplinkCandidate(
                key = key,
                score = a.score,
                share = a.score / totalScore,
                lastTs = a.lastTs,
                count = a.count,
                lastSnr = a.lastSnr,
                lastRssi = a.lastRssi,
                maxSnr = a.maxSnr,
                avgSnr = a.snrSum / a.count,
            )
        }.sortedWith(compareByDescending<UplinkCandidate> { it.score }.thenByDescending { it.lastTs })

        return UplinkEvaluation(
            current = candidates.firstOrNull(),
            alternatives = candidates.drop(1).take(maxAlternatives),
            totalEvents = inWindow.size,
            lastEventTs = inWindow.maxOf { it.ts },
            windowMs = windowMs,
        )
    }
}

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun isValid(lat: Double?, lon: Double?): Boolean {
        if (lat == null || lon == null) return false
        if (lat.isNaN() || lon.isNaN()) return false
        if (lat == 0.0 && lon == 0.0) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }
}
