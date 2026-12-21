package io.meshdriving.app.data

import io.meshdriving.app.protocol.AdvType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeTableTest {

    private val now = 1_700_000_000_000L

    private fun view(
        key: String,
        name: String,
        type: Int,
        lastSeen: Long,
        lastSnr: Double = 1.0,
        lastRssi: Int = -90,
        hashHex: String = key.take(4),
    ): NodeView {
        val stat = NodeStat(
            key = key, pubkey = key, hashHex = hashHex, name = name, type = type,
            firstSeen = lastSeen, lastSeen = lastSeen, lastSnr = lastSnr, maxSnr = 2.0, minSnr = 0.0,
            lastRssi = lastRssi, maxRssi = -80, rxCount = 1, lastHops = 1, lastPayloadType = 4, lastRouteType = 1,
        )
        return NodeView(
            key = key, pubkey = key, name = name, hasRealName = true, type = type, hashHex = hashHex,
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

    @Test
    fun sortsRelaysByEveryColumnInBothDirections() {
        val alpha = view("a", "alpha", AdvType.REPEATER, now - 10_000L, lastSnr = -5.0, lastRssi = -100)
        val bravo = view("b", "Bravo", AdvType.REPEATER, now - 30_000L, lastSnr = 3.0, lastRssi = -80)
        val charlie = view("c", "charlie", AdvType.ROOM, now - 20_000L, lastSnr = 3.0, lastRssi = -90)
        val rows = listOf(alpha, bravo, charlie)

        // Name: case-insensitive; ties in numeric columns fall back to name A-Z.
        assertEquals(listOf("a", "b", "c"), sortRelays(rows, RelaySort.NAME, ascending = true).map { it.key })
        assertEquals(listOf("c", "b", "a"), sortRelays(rows, RelaySort.NAME, ascending = false).map { it.key })

        // SNR: descending = strongest first, Bravo/Charlie tie broken by name.
        assertEquals(listOf("b", "c", "a"), sortRelays(rows, RelaySort.SNR, ascending = false).map { it.key })
        assertEquals(listOf("a", "b", "c"), sortRelays(rows, RelaySort.SNR, ascending = true).map { it.key })

        // RSSI: descending = least negative first.
        assertEquals(listOf("b", "c", "a"), sortRelays(rows, RelaySort.RSSI, ascending = false).map { it.key })
        assertEquals(listOf("a", "c", "b"), sortRelays(rows, RelaySort.RSSI, ascending = true).map { it.key })

        // Seen: descending = most recent first (table default).
        assertEquals(listOf("a", "c", "b"), sortRelays(rows, RelaySort.SEEN, ascending = false).map { it.key })
        assertEquals(listOf("b", "c", "a"), sortRelays(rows, RelaySort.SEEN, ascending = true).map { it.key })

        assertTrue(RelaySort.NAME.defaultAscending)
        assertTrue(!RelaySort.SNR.defaultAscending && !RelaySort.RSSI.defaultAscending && !RelaySort.SEEN.defaultAscending)
    }

    @Test
    fun remapsUnresolvedEventsOnceContactIsKnown() {
        val relayKey = "a1b2c3d4" + "0".repeat(56)
        val contact = Contact(
            pubkey = relayKey, type = AdvType.REPEATER, flags = 0, outPathLenByte = 0xFF, outPath = "",
            name = "Hilltop", lastAdvert = 0, lat = null, lon = null, lastModified = 0, source = "contact",
        )
        val event = RxEvent(
            id = 1, ts = now, nodeKey = "h:a1b2", hashHex = "a1b2", snr = 1.0, rssi = -90,
            routeType = 1, payloadType = 2, hops = 2, hashSize = 2, pathHex = "ffffa1b2", packetLen = 20,
            lat = null, lon = null, speedMps = null,
        )
        val mapped = remapUnresolvedEventKeys(listOf(event), listOf(contact))
        assertEquals(relayKey, mapped.single().nodeKey)
        // Unrelated hashes and already-resolved keys are left untouched (same list instance).
        val other = event.copy(nodeKey = "h:ffff", hashHex = "ffff")
        val resolved = event.copy(nodeKey = relayKey)
        val unchanged = listOf(other, resolved)
        assertSame(unchanged, remapUnresolvedEventKeys(unchanged, listOf(contact)))
    }

    @Test
    fun resolvesUplinkCandidateWithLegacyUnresolvedKey() {
        val relay = view("a1b2c3d4" + "0".repeat(56), "Hilltop", AdvType.REPEATER, now, hashHex = "a1b2")
        val other = view("ffff0000" + "0".repeat(56), "Other", AdvType.REPEATER, now, hashHex = "ffff")
        val views = listOf(relay, other)

        assertEquals(relay, resolveUplinkNode(relay.key, views))
        assertEquals(relay, resolveUplinkNode("h:a1b2", views))
        assertEquals(other, resolveUplinkNode("h:ffff", views))
        assertNull(resolveUplinkNode("h:1234", views))
        assertNull(resolveUplinkNode(null, views))
        val twin = view("a1b2eeee" + "0".repeat(56), "Twin", AdvType.REPEATER, now, hashHex = "a1b2")
        assertNull(resolveUplinkNode("h:a1b2", listOf(relay, twin)))
    }
}
