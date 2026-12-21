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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.data.RxEvent
import io.meshdriving.app.data.TraceRecord
import io.meshdriving.app.domain.Geo
import io.meshdriving.app.protocol.PayloadType
import io.meshdriving.app.protocol.TracePath
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.ChartPoint
import io.meshdriving.app.ui.components.EmptyState
import io.meshdriving.app.ui.components.KeyValueRow
import io.meshdriving.app.ui.components.LineChart
import io.meshdriving.app.ui.components.MetricCell
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.SnrBadge
import io.meshdriving.app.ui.components.TraceRouteView
import io.meshdriving.app.ui.components.TypeBadge
import io.meshdriving.app.ui.components.rssiColor
import io.meshdriving.app.ui.components.snrColor
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.launch
import java.util.Locale

private val DETAIL_RANGES = listOf(
    15 * 60L to "15m",
    60 * 60L to "1h",
    6 * 3600L to "6h",
    24 * 3600L to "24h",
    7 * 86400L to "7d",
)

@Composable
fun NodeDetailScreen(
    controller: AppController,
    nodeKey: String,
    onBack: () -> Unit,
    onTrace: (io.meshdriving.app.data.Contact) -> Unit,
) {
    val nodeViews by controller.repo.nodeViews.collectAsStateWithLifecycle()
    val traces by controller.repo.traces.collectAsStateWithLifecycle()
    val dataVersion by controller.repo.dataVersion.collectAsStateWithLifecycle()
    val clock by controller.clock.collectAsStateWithLifecycle()
    val fix by controller.location.fix.collectAsStateWithLifecycle()
    val traceRunning by controller.traceRunning.collectAsStateWithLifecycle()
    val discoveryRunning by controller.discoveryRunning.collectAsStateWithLifecycle()
    val bleConnected by controller.bleState.collectAsStateWithLifecycle()
    val node = nodeViews.firstOrNull { it.key == nodeKey }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var rangeSec by remember { mutableLongStateOf(3600L) }
    var events by remember { mutableStateOf<List<RxEvent>>(emptyList()) }

    LaunchedEffect(nodeKey, rangeSec, dataVersion) {
        val since = System.currentTimeMillis() - rangeSec * 1000L
        events = controller.repo.eventsForNode(nodeKey, since)
    }

    if (node == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            DetailTopBar(title = "Node", subtitle = "Not in current view", onBack = onBack)
            EmptyState(
                icon = Icons.Rounded.Route,
                title = "Node not available",
                body = "This node is no longer in the list. It may have been merged into a known contact after a directory update.",
                modifier = Modifier.padding(top = 32.dp),
            )
        }
        return
    }

    val contact = node.contact
    val connected = bleConnected is io.meshdriving.app.ble.BleConnectionState.Connected
    val nodeTraces = remember(traces, node) {
        traces.filter { it.targetKey == (contact?.pubkey ?: node.key) || it.targetKey == node.key }.take(12)
    }
    val cloud = remember(node.pubkey) { node.pubkey?.let { controller.db.cloudNodeByPubkey(it) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "top") {
            DetailTopBar(
                title = node.name,
                subtitle = "${node.typeLabel} · #${node.shortId.uppercase()}",
                onBack = onBack,
            )
        }

        // ---------------------------------------------------------- Identity
        item(key = "identity") {
            Panel(padding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TypeBadge(node.type)
                    if (node.nameSource == "contact") Pill("COMPANION CONTACT", Pal.Good)
                    if (node.nameSource == "advert") Pill("ADVERT", Pal.Accent)
                    if (node.nameSource == "cloud") Pill("DIRECTORY", Pal.Info)
                    if (node.stat.key.startsWith("h:")) Pill("UNRESOLVED", Pal.Poor)
                }
                Spacer(Modifier.height(10.dp))
                if (node.pubkey != null) {
                    SectionLabel("PUBLIC KEY", color = Pal.Dim)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        node.pubkey.chunked(16).joinToString("\n"),
                        style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Text, lineHeight = 17.sp),
                    )
                    Spacer(Modifier.height(8.dp))
                    MiniAction("COPY KEY", Pal.Accent, icon = Icons.Rounded.ContentCopy) {
                        clipboard.setText(AnnotatedString(node.pubkey))
                        controller.postMessage("Public key copied to clipboard", false)
                    }
                } else {
                    SectionLabel("PATH HASH", color = Pal.Dim)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "#${node.hashHex.uppercase()} (${node.hashHex.length / 2}-byte hash)",
                        style = T.MonoSmall.copy(fontSize = 12.5.sp, color = Pal.Text),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Only a short path hash has been seen so far. Sync contacts or import the online directory to resolve the full public key and name.",
                        style = T.Caption.copy(fontSize = 12.sp),
                    )
                }
                if (node.lat != null && node.lon != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                    Spacer(Modifier.height(10.dp))
                    SectionLabel("POSITION", color = Pal.Dim)
                    Spacer(Modifier.height(4.dp))
                    Text(Fmt.coord(node.lat, node.lon), style = T.MonoSmall.copy(fontSize = 12.5.sp, color = Pal.Text))
                    val f = fix
                    if (f != null && Geo.isValid(f.lat, f.lon)) {
                        val dist = Geo.haversineMeters(f.lat, f.lon, node.lat, node.lon)
                        Spacer(Modifier.height(2.dp))
                        Text("${Fmt.distance(dist)} from your position", style = T.Caption.copy(fontSize = 12.sp, color = Pal.Muted))
                    }
                }
                if (cloud != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                    Spacer(Modifier.height(10.dp))
                    SectionLabel("DIRECTORY RECORD", color = Pal.Dim)
                    Spacer(Modifier.height(4.dp))
                    val radio = buildString {
                        cloud.freqMhz?.let { append(String.format(Locale.US, "%.3f MHz", it)) }
                        cloud.bwKhz?.let { append(" · ${String.format(Locale.US, "%.0f", it)} kHz") }
                        cloud.sf?.let { append(" · SF$it") }
                        cloud.cr?.let { append(" · CR$it") }
                    }
                    if (radio.isNotBlank()) {
                        Text(radio, style = T.MonoSmall.copy(fontSize = 12.sp, color = Pal.Text))
                    }
                    if (cloud.lastAdvert > 0) {
                        Spacer(Modifier.height(3.dp))
                        Text("Last advert ${Fmt.dateTime(cloud.lastAdvert)}", style = T.Caption.copy(fontSize = 12.sp, color = Pal.Muted))
                    }
                }
            }
        }

        // ------------------------------------------------------------- Stats
        item(key = "stats") {
            Panel(padding = 15.dp) {
                SectionLabel("OBSERVED RF", color = Pal.Accent)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("LAST SNR", Fmt.snrShort(node.stat.lastSnr), Modifier.weight(1f), valueColor = snrColor(node.stat.lastSnr), sub = "dB", valueSize = 17.sp)
                    MetricCell("MAX SNR", Fmt.snrShort(node.stat.maxSnr), Modifier.weight(1f), valueColor = snrColor(node.stat.maxSnr), sub = "dB", valueSize = 17.sp)
                    MetricCell("MIN SNR", Fmt.snrShort(node.stat.minSnr), Modifier.weight(1f), valueColor = snrColor(node.stat.minSnr), sub = "dB", valueSize = 17.sp)
                    MetricCell("PACKETS", node.stat.rxCount.toString(), Modifier.weight(1f), valueSize = 17.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("LAST RSSI", "${node.stat.lastRssi}", Modifier.weight(1f), valueColor = rssiColor(node.stat.lastRssi), sub = "dBm", valueSize = 17.sp)
                    MetricCell("MAX RSSI", "${node.stat.maxRssi}", Modifier.weight(1f), valueColor = rssiColor(node.stat.maxRssi), sub = "dBm", valueSize = 17.sp)
                    MetricCell("LAST HOPS", node.stat.lastHops.toString(), Modifier.weight(1f), valueSize = 17.sp)
                    MetricCell("LAST TYPE", PayloadType.short(node.stat.lastPayloadType), Modifier.weight(1f), valueSize = 17.sp)
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                Spacer(Modifier.height(8.dp))
                KeyValueRow("First heard", Fmt.dateTime(node.stat.firstSeen) + " · " + Fmt.relative(node.stat.firstSeen, clock))
                KeyValueRow("Last heard", Fmt.dateTime(node.stat.lastSeen) + " · " + Fmt.relative(node.stat.lastSeen, clock))
            }
        }

        // ----------------------------------------------------------- Actions
        item(key = "actions") {
            Panel(padding = 15.dp) {
                SectionLabel("ACTIVE TOOLS", color = Pal.Accent)
                Spacer(Modifier.height(10.dp))
                if (contact == null) {
                    Text(
                        "This node has no known public key yet, so it cannot be addressed directly. Refresh contacts or update the node directory, then try again.",
                        style = T.Caption,
                    )
                } else if (!contact.isRelay) {
                    Text(
                        "Tracing and path discovery are available for repeaters and room servers. ${contact.typeLabel}s are not routed as relays.",
                        style = T.Caption,
                    )
                } else {
                    val tracingThis = traceRunning?.targetKey == contact.pubkey
                    val discoveringThis = discoveryRunning?.targetKey == contact.pubkey
                    val busy = traceRunning != null || discoveryRunning != null
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButton(
                            text = "Trace route",
                            onClick = { onTrace(contact) },
                            modifier = Modifier.weight(1f),
                            primary = true,
                            enabled = connected && !busy,
                            loading = tracingThis,
                        )
                        ActionButton(
                            text = "Discover path",
                            onClick = { scope.launch { controller.discoverPath(contact, traceAfter = true) } },
                            modifier = Modifier.weight(1f),
                            enabled = connected && !busy,
                            loading = discoveringThis,
                        )
                    }
                    if (TracePath.hasStoredPath(contact.outPathLenByte)) {
                        Spacer(Modifier.height(8.dp))
                        ActionButton(
                            text = "Reset stored route",
                            onClick = { scope.launch { controller.resetPath(contact) } },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected && !busy,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Trace follows the stored route out and back and records SNR at every hop. Discover path floods a request so the companion learns a fresh route (it then traces automatically).",
                        style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
                    )
                }
            }
        }

        // ------------------------------------------------------- Stored route
        if (contact != null) {
            item(key = "route") {
                Panel(padding = 15.dp) {
                    SectionLabel("COMPANION ROUTE", color = Pal.Muted)
                    Spacer(Modifier.height(10.dp))
                    if (TracePath.hasStoredPath(contact.outPathLenByte)) {
                        val hops = TracePath.storedHops(contact.outPathLenByte, contact.outPath)
                        val hashLen = TracePath.storedHashLen(contact.outPathLenByte)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            HopChip("YOU", Pal.Good)
                            hops.forEach { h ->
                                Text("›", style = T.Body.copy(color = Pal.Dim, fontSize = 15.sp))
                                HopChip(h.uppercase(), Pal.Accent)
                            }
                            Text("›", style = T.Body.copy(color = Pal.Dim, fontSize = 15.sp))
                            HopChip(contact.shortId.uppercase(), Pal.Text)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${hops.size} hop${if (hops.size == 1) "" else "s"} stored · ${hashLen}-byte hashes · out path len byte 0x${"%02X".format(contact.outPathLenByte)}",
                            style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                        )
                    } else {
                        Text(
                            "No stored route. The companion will flood packets to this node. Run Discover path to learn the current route.",
                            style = T.Caption,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (contact.lastAdvert > 0) {
                        KeyValueRow("Last advert", Fmt.dateTime(contact.lastAdvert * 1000))
                    }
                    KeyValueRow("Contact flags", "0x${"%02X".format(contact.flags)}")
                }
            }
        }

        // ------------------------------------------------------------ History
        item(key = "history") {
            Panel(padding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("RF HISTORY", color = Pal.Accent, modifier = Modifier.weight(1f))
                    Text("${events.size} sample${if (events.size == 1) "" else "s"}", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DETAIL_RANGES.forEach { (sec, label) ->
                        RangeChip(label, selected = rangeSec == sec) { rangeSec = sec }
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (events.size < 2) {
                    Text(
                        "Not enough samples in the last ${DETAIL_RANGES.first { it.first == rangeSec }.second} to draw a trend. Widen the range or wait for more packets.",
                        style = T.Caption,
                    )
                } else {
                    val snrPoints = events.map { ChartPoint(it.ts, it.snr) }
                    val rssiPoints = events.map { ChartPoint(it.ts, it.rssi.toDouble()) }
                    val maxSnr = events.maxOf { it.snr }
                    val minSnr = events.minOf { it.snr }
                    val avgSnr = events.sumOf { it.snr } / events.size
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SNR (dB)", style = T.Label.copy(fontSize = 10.sp, color = Pal.Muted), modifier = Modifier.weight(1f))
                        Text(
                            "max ${Fmt.snrShort(maxSnr)} · avg ${Fmt.snrShort(avgSnr)} · min ${Fmt.snrShort(minSnr)}",
                            style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LineChart(
                        points = snrPoints,
                        color = Pal.Accent,
                        height = 150.dp,
                        includeZero = true,
                        yFormatter = { Fmt.snrShort(it) },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("RSSI (dBm)", style = T.Label.copy(fontSize = 10.sp, color = Pal.Muted))
                    Spacer(Modifier.height(4.dp))
                    LineChart(
                        points = rssiPoints,
                        color = Pal.Info,
                        height = 140.dp,
                        yFormatter = { String.format(Locale.US, "%.0f", it) },
                    )
                }
            }
        }

        // ------------------------------------------------------- Trace history
        if (contact != null) {
            item(key = "traces-header") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp)) {
                    SectionLabel("TRACES TO ${node.name.uppercase()}", modifier = Modifier.weight(1f))
                    Text("${nodeTraces.size} saved", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
                }
            }
            if (nodeTraces.isEmpty()) {
                item(key = "traces-empty") {
                    Panel(color = Pal.Elevated, borderColor = Pal.OutlineSoft) {
                        Text(
                            "No traces yet for this node. Run Trace route to capture the round trip and per-hop SNR.",
                            style = T.Caption,
                        )
                    }
                }
            }
            nodeTraces.forEach { t ->
                item(key = "trace-${t.id}") {
                    TraceHistoryCard(
                        t = t,
                        resolveName = { h -> controller.repo.resolveContact(h)?.name },
                        onDelete = { scope.launch { controller.repo.deleteTrace(t.id) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailTopBar(title: String, subtitle: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Pal.Text)
        }
        Spacer(Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = T.Heading.copy(fontSize = 20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HopChip(text: String, color: androidx.compose.ui.graphics.Color) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(text, style = T.MonoSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = color), maxLines = 1)
    }
}

@Composable
private fun RangeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Pal.Accent else Pal.Surface)
            .border(1.dp, if (selected) Pal.Accent else Pal.Outline, shape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = T.MonoSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Pal.OnAccent else Pal.Muted),
        )
    }
}

@Composable
fun TraceHistoryCard(t: TraceRecord, resolveName: (String) -> String?, onDelete: (() -> Unit)? = null, showTarget: Boolean = false) {
    Panel(padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showTarget) {
                        Text(t.targetName ?: t.targetKey.take(8).uppercase(), style = T.Heading.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    }
                    SnrBadge(t.snrs.getOrNull(t.targetIndex.coerceIn(0, (t.snrs.size - 1).coerceAtLeast(0))), prefix = "target ")
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    Fmt.dateTime(t.ts) + " · " + Fmt.clock(t.ts) + (t.note?.let { " · $it" } ?: ""),
                    style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete trace", tint = Pal.Dim, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        TraceRouteView(
            record = t,
            resolveName = resolveName,
            targetNameOverride = t.targetName,
        )
    }
}
