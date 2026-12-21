package io.meshdriving.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.Contact
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.protocol.PayloadType
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.EmptyState
import io.meshdriving.app.ui.components.MetricCell
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.TypeBadge
import io.meshdriving.app.ui.components.rssiColor
import io.meshdriving.app.ui.components.snrColor
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.launch

private enum class NodeFilter(val label: String) {
    RELAYS("Relays"), ALL("All"), CHAT("Chat"), SENSORS("Sensors"), UNKNOWN("Unknown")
}

private enum class NodeSort(val label: String) {
    RECENT("Last seen"), MAX_SNR("Max SNR"), RX_COUNT("Packets"), NAME("Name")
}

@Composable
fun NodesScreen(
    controller: AppController,
    onOpenNode: (String) -> Unit,
    onTrace: (Contact) -> Unit,
    onOpenConnect: () -> Unit,
) {
    val bleState by controller.bleState.collectAsStateWithLifecycle()
    val ready by controller.ready.collectAsStateWithLifecycle()
    val nodeViews by controller.repo.nodeViews.collectAsStateWithLifecycle()
    val contacts by controller.repo.contacts.collectAsStateWithLifecycle()
    val clock by controller.clock.collectAsStateWithLifecycle()
    val lastRefreshAt by controller.lastRefreshAt.collectAsStateWithLifecycle()
    val lastSyncAt by controller.lastSyncAt.collectAsStateWithLifecycle()
    val visibleWindowMin by controller.settings.visibleWindowMin.collectAsStateWithLifecycle()
    val refreshIntervalSec by controller.settings.refreshIntervalSec.collectAsStateWithLifecycle()
    val cloudStatus by controller.repo.cloudStatus.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(NodeFilter.RELAYS) }
    var sort by remember { mutableStateOf(NodeSort.RECENT) }
    var sortMenu by remember { mutableStateOf(false) }
    var showAllTime by remember { mutableStateOf(false) }

    val connected = bleState is BleConnectionState.Connected
    val windowMs = visibleWindowMin * 60_000L
    val windowText = if (visibleWindowMin >= 60 && visibleWindowMin % 60 == 0) "${visibleWindowMin / 60} h" else "$visibleWindowMin min"

    val inWindow = remember(nodeViews, clock, showAllTime, visibleWindowMin) {
        if (showAllTime) nodeViews else nodeViews.filter { clock - it.stat.lastSeen <= windowMs }
    }
    val counts = remember(inWindow) {
        mapOf(
            NodeFilter.RELAYS to inWindow.count { it.type == AdvType.REPEATER || it.type == AdvType.ROOM },
            NodeFilter.ALL to inWindow.size,
            NodeFilter.CHAT to inWindow.count { it.type == AdvType.CHAT },
            NodeFilter.SENSORS to inWindow.count { it.type == AdvType.SENSOR },
            NodeFilter.UNKNOWN to inWindow.count { it.type < 0 || !it.hasRealName },
        )
    }
    val filtered = remember(inWindow, filter, sort, query) {
        val q = query.trim()
        val base = inWindow.filter { v ->
            val matchesFilter = when (filter) {
                NodeFilter.RELAYS -> v.type == AdvType.REPEATER || v.type == AdvType.ROOM
                NodeFilter.ALL -> true
                NodeFilter.CHAT -> v.type == AdvType.CHAT
                NodeFilter.SENSORS -> v.type == AdvType.SENSOR
                NodeFilter.UNKNOWN -> v.type < 0 || !v.hasRealName
            }
            val matchesQuery = q.isEmpty() || v.name.contains(q, ignoreCase = true) ||
                v.shortId.contains(q, ignoreCase = true) || v.hashHex.contains(q, ignoreCase = true) ||
                (v.pubkey?.contains(q, ignoreCase = true) == true)
            matchesFilter && matchesQuery
        }
        when (sort) {
            NodeSort.RECENT -> base.sortedByDescending { it.stat.lastSeen }
            NodeSort.MAX_SNR -> base.sortedByDescending { it.stat.maxSnr }
            NodeSort.RX_COUNT -> base.sortedByDescending { it.stat.rxCount }
            NodeSort.NAME -> base.sortedBy { it.name.lowercase() }
        }
    }

    fun doRefresh() {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                controller.refreshContacts(manual = true)
                refreshing = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("MESHDRIVING · DIRECTORY", color = Pal.Accent)
                    Spacer(Modifier.height(3.dp))
                    Text("Nodes", style = T.Title)
                }
                ActionButton(
                    text = "Refresh",
                    onClick = { doRefresh() },
                    icon = Icons.Rounded.Refresh,
                    loading = refreshing,
                    enabled = connected && ready,
                )
            }
        }

        item(key = "status") {
            val syncTs = if (lastRefreshAt > 0) lastRefreshAt else lastSyncAt
            val parts = ArrayList<String>()
            parts.add("${counts[NodeFilter.RELAYS] ?: 0} relays · ${counts[NodeFilter.ALL] ?: 0} nodes ${if (showAllTime) "all time" else "within $windowText"}")
            if (syncTs > 0) parts.add("synced ${Fmt.relative(syncTs, clock)}")
            parts.add(if (refreshIntervalSec > 0) "auto every ${refreshIntervalSec}s" else "auto-refresh off")
            Text(parts.joinToString(" · "), style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
        }

        if (!connected && nodeViews.isEmpty()) {
            item(key = "empty-disconnected") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                        title = "No companion connected",
                        body = "Connect your MeshCore companion to sync its contact list and see repeaters as they are heard.",
                        modifier = Modifier.padding(top = 24.dp),
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ActionButton("Connect companion", onClick = onOpenConnect, primary = true)
                    }
                }
            }
            return@LazyColumn
        }

        item(key = "search") {
            val shape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Pal.Surface)
                    .border(1.dp, Pal.Outline, shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Pal.Dim, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(9.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Search name, ID or hash", style = T.Body.copy(color = Pal.Dim, fontSize = 14.sp))
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = T.Body.copy(fontSize = 14.sp),
                        cursorBrush = SolidColor(Pal.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Text(
                        "CLEAR",
                        style = T.Label.copy(fontSize = 10.sp, color = Pal.Accent),
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { query = "" }.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }

        item(key = "filters") {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NodeFilter.entries.forEach { f ->
                    FilterPill(
                        label = "${f.label} ${counts[f] ?: 0}",
                        selected = filter == f,
                        onClick = { filter = f },
                    )
                }
            }
        }

        item(key = "sort") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { sortMenu = true }
                            .padding(horizontal = 4.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("SORT", style = T.Label.copy(fontSize = 10.sp, color = Pal.Dim))
                        Spacer(Modifier.width(6.dp))
                        Text(sort.label, style = T.Body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Pal.Text))
                        Text("  ▾", style = T.Body.copy(fontSize = 12.5.sp, color = Pal.Muted))
                    }
                    DropdownMenu(
                        expanded = sortMenu,
                        onDismissRequest = { sortMenu = false },
                        containerColor = Pal.Elevated,
                    ) {
                        NodeSort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        s.label,
                                        style = T.Body.copy(fontSize = 14.sp, color = if (s == sort) Pal.Accent else Pal.Text),
                                    )
                                },
                                onClick = { sort = s; sortMenu = false },
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                FilterPill(
                    label = if (showAllTime) "All time" else "Last $windowText",
                    selected = !showAllTime,
                    onClick = { showAllTime = !showAllTime },
                )
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty-filter") {
                EmptyState(
                    icon = if (nodeViews.isEmpty()) Icons.Rounded.CellTower else Icons.Rounded.Search,
                    title = when {
                        nodeViews.isEmpty() -> "No nodes heard yet"
                        query.isNotBlank() -> "Nothing matches “$query”"
                        else -> "Nothing in this view"
                    },
                    body = when {
                        nodeViews.isEmpty() && !connected -> "Connect a companion to begin listening."
                        nodeViews.isEmpty() -> "The companion is listening. Nodes appear here once packets are heard. You can also widen the time window or download the online directory in Settings."
                        query.isNotBlank() -> "Try a shorter name, public key prefix or path hash."
                        filter == NodeFilter.RELAYS && !showAllTime -> "No relays heard in the last $windowText. Switch to All time or wait for more traffic."
                        else -> "Switch the filter or widen the time window."
                    },
                )
            }
        }

        items(filtered, key = { it.key }) { v ->
            NodeCard(
                v = v,
                clock = clock,
                onOpen = { onOpenNode(v.key) },
                onTrace = { v.contact?.let(onTrace) },
            )
        }

        if (filter == NodeFilter.RELAYS && (counts[NodeFilter.RELAYS] ?: 0) > 0 && cloudStatus.count == 0) {
            item(key = "cloud-hint") {
                Text(
                    "Unknown repeater hashes can be resolved with the optional online directory (Settings › Node directory).",
                    style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Pal.Accent else Pal.Surface)
            .border(1.dp, if (selected) Pal.Accent else Pal.Outline, shape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = T.Body.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) Pal.OnAccent else Pal.Muted,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun NodeCard(v: NodeView, clock: Long, onOpen: () -> Unit, onTrace: () -> Unit) {
    Panel(onClick = onOpen, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(v.type)
            Spacer(Modifier.width(8.dp))
            Text(
                text = v.name,
                style = T.Heading.copy(fontSize = 16.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(Fmt.relative(v.stat.lastSeen, clock), style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Muted))
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("#${v.shortId.uppercase()}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
            Text("· hash ${v.hashHex.uppercase()}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Dim), maxLines = 1)
            if (v.nameSource == "cloud") Pill("DIRECTORY", Pal.Info)
            if (v.nameSource == "advert") Pill("ADVERT", Pal.Dim)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCell("LAST SNR", Fmt.snrShort(v.stat.lastSnr), Modifier.weight(1f), valueColor = snrColor(v.stat.lastSnr), sub = "dB", valueSize = 16.sp)
            MetricCell("MAX SNR", Fmt.snrShort(v.stat.maxSnr), Modifier.weight(1f), valueColor = snrColor(v.stat.maxSnr), sub = "dB", valueSize = 16.sp)
            MetricCell("LAST RSSI", "${v.stat.lastRssi}", Modifier.weight(1f), valueColor = rssiColor(v.stat.lastRssi), sub = "dBm", valueSize = 16.sp)
            MetricCell("MAX RSSI", "${v.stat.maxRssi}", Modifier.weight(1f), valueColor = rssiColor(v.stat.maxRssi), sub = "dBm", valueSize = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${v.stat.rxCount} pkt${if (v.stat.rxCount == 1) "" else "s"} · ${v.stat.lastHops} hop${if (v.stat.lastHops == 1) "" else "s"} · ${PayloadType.short(v.stat.lastPayloadType)}",
                style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (v.canTrace) {
                MiniAction("TRACE", Pal.Accent, onClick = onTrace)
            }
            Spacer(Modifier.width(4.dp))
            Text("DETAILS ›", style = T.Label.copy(fontSize = 10.sp, color = Pal.Muted))
        }
    }
}

@Composable
fun MiniAction(text: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.4f), shape)
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text.uppercase(), style = T.Label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, color = color), maxLines = 1)
    }
}
