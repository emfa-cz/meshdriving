package io.meshdriving.app.data

import io.meshdriving.app.protocol.AdvType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeTableTest {

    private val now = 1_700_000_000_000L

    private fun view(key: String, name: String, type: Int, lastSeen: Long): NodeView {
        val stat = NodeStat(
            key = key, pubkey = key, hashHex = key.take(4), name = name, type = type,
            firstSeen = lastSeen, lastSeen = lastSeen, lastSnr = 1.0, maxSnr = 2.0, minSnr = 0.0,
            lastRssi = -90, maxRssi = -80, rxCount = 1, lastHops = 1, lastPayloadType = 4, lastRouteType = 1,
        )
        return NodeView(
            key = key, pubkey = key, name = name, hasRealName = true, type = type, hashHex = key.take(4),
            shortId = key.take(8), nameSource = "advert", stat = stat, contact = null, lat = null, lon = null,
        )
    }

    @Test
    fun keepsOnlyRelaysInsideWindowSortedByLastSeen() {
        val views = listOf(
            view("rep-old", "Old repeater", AdvType.REPEATER, now - 6 * 60_000L),
            view("rep-a", "Alpha", AdvType.REPEATER, now - 30_000L),
            view("chat", "Companion", AdvType.CHAT, now - 5_000L),
            view("room", "Room", AdvType.ROOM, now - 10_000L),
            view("sensor", "Sensor", AdvType.SENSOR, now - 2_000L),
            view("unknown", "Unknown", -1, now - 1_000L),
            view("rep-b", "Beta", AdvType.REPEATER, now - 60_000L),
        )
        val out = heardRelays(views, now, 5 * 60_000L)
        assertEquals(listOf("room", "rep-a", "rep-b"), out.map { it.key })
    }

    @Test
    fun emptyWhenNothingInWindow() {
        val views = listOf(view("rep-old", "Old repeater", AdvType.REPEATER, now - 10 * 60_000L))
        assertTrue(heardRelays(views, now, 5 * 60_000L).isEmpty())
    }
}
