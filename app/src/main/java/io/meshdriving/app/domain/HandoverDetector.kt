package io.meshdriving.app.domain

/** A confirmed change of the likely last-hop repeater. */
data class HandoverEvent(
    val fromKey: String,
    val toKey: String,
    val fromSnr: Double?,
    val toSnr: Double?,
    val fromShare: Double?,
    val toShare: Double?,
)

/**
 * Debounces changes of the inferred last-hop repeater. A new leader must stay on top
 * for [minStableMs] before it is accepted, so two close repeaters do not produce a
 * storm of bogus handovers on every second tick. The first observation only sets
 * the baseline and never emits an event.
 */
class HandoverDetector(private val minStableMs: Long = 5_000L) {
    private var activeKey: String? = null
    private var activeSnr: Double? = null
    private var activeShare: Double? = null
    private var pendingKey: String? = null
    private var pendingSince: Long = 0L
    private var pendingSnr: Double? = null
    private var pendingShare: Double? = null

    fun currentKey(): String? = activeKey

    /**
     * Keeps the tracked identity aligned when an unresolved "h:<hash>" key is resolved
     * to a full public key, without treating it as a handover.
     */
    fun rebind(oldKey: String, newKey: String) {
        if (oldKey == newKey) return
        if (activeKey == oldKey) activeKey = newKey
        if (pendingKey == oldKey) pendingKey = newKey
    }

    fun reset() {
        activeKey = null
        activeSnr = null
        activeShare = null
        pendingKey = null
        pendingSince = 0L
        pendingSnr = null
        pendingShare = null
    }

    /**
     * Feeds one evaluation. Pass the leader's key, SNR and share (or null key when no
     * traffic is inside the window). Returns a [HandoverEvent] when a change is confirmed.
     */
    fun observe(key: String?, snr: Double? = null, share: Double? = null, now: Long): HandoverEvent? {
        if (key == null) {
            pendingKey = null
            pendingSnr = null
            pendingShare = null
            return null
        }
        if (key == activeKey) {
            pendingKey = null
            if (snr != null) activeSnr = snr
            if (share != null) activeShare = share
            return null
        }
        if (pendingKey != key) {
            // First ever leader: establish baseline immediately.
            if (activeKey == null) {
                activeKey = key
                activeSnr = snr
                activeShare = share
                pendingKey = null
                return null
            }
            pendingKey = key
            pendingSince = now
            pendingSnr = snr
            pendingShare = share
            return null
        }
        if (snr != null) pendingSnr = snr
        if (share != null) pendingShare = share
        if (now - pendingSince < minStableMs) return null

        val from = activeKey
        val fromSnr = activeSnr
        val fromShare = activeShare
        val toSnr = pendingSnr
        val toShare = pendingShare
        activeKey = key
        activeSnr = toSnr
        activeShare = toShare
        pendingKey = null
        if (from == null || from == key) return null
        return HandoverEvent(
            fromKey = from,
            toKey = key,
            fromSnr = fromSnr,
            toSnr = toSnr,
            fromShare = fromShare,
            toShare = toShare,
        )
    }
}
