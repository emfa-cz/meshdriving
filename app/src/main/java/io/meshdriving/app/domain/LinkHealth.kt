package io.meshdriving.app.domain

import kotlin.math.roundToInt

/**
 * Composite 0–100 "link health" score for the current mesh uplink.
 *
 * It condenses the passive last-hop inference into one field-instrument number:
 *  - Signal (40 pts): average SNR of the leading repeater, scaled from -20 dB to +10 dB.
 *  - Confidence (20 pts): the leader's share of the decayed uplink score.
 *  - Freshness (20 pts): how recently flooded traffic was heard inside the window.
 *  - Margin (20 pts): SNR lead over the strongest alternative repeater (8 dB = full marks).
 *
 * A high score means a strong, fresh, unambiguous uplink; a low score means weak,
 * old or contested traffic. It is an estimate, not a protocol-level link metric.
 */
data class LinkHealth(
    val score: Int,
    val label: String,
    val hasData: Boolean,
    val signalPts: Int,
    val confidencePts: Int,
    val freshnessPts: Int,
    val marginPts: Int,
    val avgSnr: Double?,
    val marginDb: Double?,
    val ageMs: Long?,
) {
    val fraction: Float get() = score / 100f
}

object LinkHealthEngine {
    fun evaluate(uplink: UplinkEvaluation, now: Long): LinkHealth {
        val current = uplink.current
        if (current == null) {
            return LinkHealth(
                score = 0, label = "No data", hasData = false,
                signalPts = 0, confidencePts = 0, freshnessPts = 0, marginPts = 0,
                avgSnr = null, marginDb = null, ageMs = null,
            )
        }
        val signal = (((current.avgSnr + 20.0) / 30.0).coerceIn(0.0, 1.0) * 40.0).roundToInt()
        val confidence = (current.share.coerceIn(0.0, 1.0) * 20.0).roundToInt()
        val age = (now - current.lastTs).coerceAtLeast(0L)
        val windowMs = uplink.windowMs.coerceAtLeast(1L)
        val freshness = ((1.0 - age.toDouble() / windowMs).coerceIn(0.0, 1.0) * 20.0).roundToInt()
        val runnerUp = uplink.alternatives.firstOrNull()
        val marginDb = if (runnerUp == null) null else current.avgSnr - runnerUp.avgSnr
        val margin = if (marginDb == null) 20 else ((marginDb / 8.0).coerceIn(0.0, 1.0) * 20.0).roundToInt()
        val score = (signal + confidence + freshness + margin).coerceIn(0, 100)
        return LinkHealth(
            score = score,
            label = grade(score),
            hasData = true,
            signalPts = signal,
            confidencePts = confidence,
            freshnessPts = freshness,
            marginPts = margin,
            avgSnr = current.avgSnr,
            marginDb = marginDb,
            ageMs = age,
        )
    }

    fun grade(score: Int): String = when {
        score >= 80 -> "Excellent"
        score >= 60 -> "Good"
        score >= 40 -> "Fair"
        score >= 20 -> "Weak"
        else -> "Poor"
    }
}
