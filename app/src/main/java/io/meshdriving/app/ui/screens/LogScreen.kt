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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.HandoverRecord
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.data.RxEvent
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.protocol.PayloadType
import io.meshdriving.app.protocol.RouteType
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.BarChart
import io.meshdriving.app.ui.components.ChartPoint
import io.meshdriving.app.ui.components.EmptyState
import io.meshdriving.app.ui.components.LineChart
import io.meshdriving.app.ui.components.MetricCell
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.ShareBar
import io.meshdriving.app.ui.components.SnrBadge
import io.meshdriving.app.ui.components.rssiColor
import io.meshdriving.app.ui.components.snrColor
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private enum class LiveFilter(val label: String) {
    ALL("All"), FLOOD("Flood"), DIRECT("Direct"), ADVERT("Adverts")
}

private val TREND_RANGES = listOf(
    30 * 60L to "30m",
    2 * 3600L to "2h",
    12 * 3600L to "12h",
    24 * 3600L to "24h",
)

@Composable
fun LogScreen(controller: AppController) {
    val recentEvents by controller.repo.recentEvents.collectAsStateWithLifecycle()
    val traces by controller.repo.traces.collectAsStateWithLifecycle()
    val handovers by controller.repo.handovers.collectAsStateWithLifecycle()
    val nodeViews by controller.repo.nodeViews.collectAsStateWithLifecycle()
    val dataVersion by controller.repo.dataVersion.collectAsStateWithLifecycle()
    val clock by controller.clock.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) }
    var liveFilter by remember { mutableStateOf(LiveFilter.ALL) }
    var totalEvents by remember { mutableIntStateOf(0) }

    LaunchedEffect(dataVersion) { totalEvents = controller.repo.countEvents() }

    val viewsByKey = remember(nodeViews) { nodeViews.associateBy { it.key } }
    val resolver: (String) -> String? = remember(nodeViews) { { h -> controller.repo.resolveContact(h)?.name } }
    val filteredEvents = remember(recentEvents, liveFilter) {
        recentEvents.filter { e ->
            when (liveFilter) {
                LiveFilter.ALL -> true
                LiveFilter.FLOOD -> RouteType.isFlood(e.routeType)
                LiveFilter.DIRECT -> !RouteType.isFlood(e.routeType)
                LiveFilter.ADVERT -> e.payloadType == PayloadType.ADVERT
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            Column {
                SectionLabel("MESHDRIVING · HISTORY", color = Pal.Accent)
                Spacer(Modifier.height(3.dp))
                Text("Log", style = T.Title)
            }
        }
        item(key = "tabs") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Pal.Surface)
                    .border(1.dp, Pal.Outline, RoundedCornerShape(12.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf("Live", "Traces", "Roam", "Trends").forEachIndexed { i, label ->
                    val selected = tab == i
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) Pal.Accent else Color.Transparent)
                            .clickable { tab = i }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = T.Body.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Pal.OnAccent else Pal.Muted,
                            ),
                        )
                    }
                }
            }
        }

        // ================================================================ LIVE
        if (tab == 0) {
            val filtered = filteredEvents
            item(key = "live-filters") {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiveFilter.entries.forEach { f ->
                            LiveChip(f.label, liveFilter == f) { liveFilter = f }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Showing newest ${filtered.size} · $totalEvents packets stored",
                        style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                    )
                }
            }
            if (filtered.isEmpty()) {
                item(key = "live-empty") {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.ShowChart,
                        title = if (recentEvents.isEmpty()) "No packets yet" else "No packets match this filter",
                        body = if (recentEvents.isEmpty())
                            "Every packet the companion hears over the radio is logged here with SNR, RSSI, route and path. Connect a companion to start."
                        else "Try another packet type filter.",
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            }
            items(filtered.take(200), key = { "ev-${it.id}" }) { e ->
                LiveEventRow(e, viewsByKey[e.nodeKey], clock)
            }
        }

        // ============================================================== TRACES
        if (tab == 1) {
            if (traces.isEmpty()) {
                item(key = "traces-empty") {
                    EmptyState(
                        icon = Icons.Rounded.Route,
                        title = "No traces recorded",
                        body = "Trace a repeater from the Now screen, a node card or a node's details. Each trace shows every hop on the way out and back with the SNR measured at each one.",
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            } else {
                item(key = "traces-count") {
                    Text(
                        "${traces.size} saved trace${if (traces.size == 1) "" else "s"} · newest first",
                        style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                    )
                }
                items(traces, key = { "tr-${it.id}" }) { t ->
                    TraceHistoryCard(
                        t = t,
                        resolveName = resolver,
                        onDelete = { scope.launch { controller.repo.deleteTrace(t.id) } },
                        showTarget = true,
                    )
                }
            }
        }

        // ============================================================== ROAMING
        if (tab == 2) {
            if (handovers.isEmpty()) {
                item(key = "roam-empty") {
                    EmptyState(
                        icon = Icons.Rounded.SwapHoriz,
                        title = "No handovers recorded",
                        body = "MeshDriving watches the inferred last-hop repeater and logs every confirmed change. When you drive from one repeater's coverage into another's, the switch appears here with both SNR values and your GPS position.",
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            } else {
                item(key = "roam-count") {
                    Column {
                        Text(
                            "${handovers.size} handover${if (handovers.size == 1) "" else "s"} · newest first",
                            style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "A new repeater must lead for 5 s before a roam is logged. Unresolved hashes that later become contacts are not counted as roams.",
                            style = T.Caption.copy(fontSize = 11.sp, color = Pal.Dim),
                        )
                    }
                }
                items(handovers, key = { "roam-${it.id}" }) { h ->
                    HandoverCard(h, clock)
                }
            }
        }

        // ============================================================== TRENDS
        if (tab == 3) {
            item(key = "trends") {
                TrendsSection(controller, nodeViews, dataVersion, clock)
            }
        }
    }
}

@Composable
private fun LiveChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
            style = T.Body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Pal.OnAccent else Pal.Muted),
            maxLines = 1,
        )
    }
}

@Composable
private fun LiveEventRow(e: RxEvent, view: NodeView?, clock: Long) {
    Panel(padding = 12.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.width(58.dp)) {
                Text(Fmt.clock(e.ts), style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
                Text(Fmt.relativeShort(e.ts, clock) + " ago", style = T.MonoSmall.copy(fontSize = 10.sp, color = Pal.Dim), maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    view?.name ?: if (e.nodeKey.startsWith("h:")) "Unknown ${e.hashHex.uppercase()}" else e.nodeKey.take(8).uppercase(),
                    style = T.Body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(PayloadType.short(e.payloadType), payloadColor(e.payloadType))
                    Text(
                        "${RouteType.label(e.routeType)} · ${e.hops} hop${if (e.hops == 1) "" else "s"}",
                        style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (e.hops == 0) "direct · no path" else e.pathHex.chunked(e.hashSize * 2).joinToString(" › ") { it.uppercase() },
                    style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Muted),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (e.lat != null && e.lon != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "geo ${Fmt.coord(e.lat, e.lon)}" + (e.speedMps?.let { " · ${Fmt.kmh(it)}" } ?: ""),
                        style = T.MonoSmall.copy(fontSize = 10.sp, color = Pal.Dim),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                SnrBadge(e.snr)
                Spacer(Modifier.height(4.dp))
                Text("${e.rssi} dBm", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = rssiColor(e.rssi), fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(2.dp))
                Text("${e.packetLen} B", style = T.MonoSmall.copy(fontSize = 10.sp, color = Pal.Dim))
            }
        }
    }
}

@Composable
private fun HandoverCard(h: HandoverRecord, clock: Long) {
    Panel(padding = 13.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.clock(h.ts), style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
            Spacer(Modifier.width(8.dp))
            Text(Fmt.dateTime(h.ts), style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim))
            Spacer(Modifier.weight(1f))
            Text(Fmt.relative(h.ts, clock), style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("FROM", style = T.Label.copy(fontSize = 9.sp, letterSpacing = 1.2.sp, color = Pal.Dim))
                Spacer(Modifier.height(2.dp))
                Text(
                    h.fromName ?: "Unknown #${h.fromKey.removePrefix("h:").take(8).uppercase()}",
                    style = T.Body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SnrBadge(h.fromSnr)
                    h.fromShare?.let { Text(Fmt.percent(it), style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim)) }
                }
            }
            Text("→", style = T.Title.copy(fontSize = 20.sp, color = Pal.Accent))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("TO", style = T.Label.copy(fontSize = 9.sp, letterSpacing = 1.2.sp, color = Pal.Accent))
                Spacer(Modifier.height(2.dp))
                Text(
                    h.toName ?: "Unknown #${h.toKey.removePrefix("h:").take(8).uppercase()}",
                    style = T.Body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Pal.Accent),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SnrBadge(h.toSnr)
                    h.toShare?.let { Text(Fmt.percent(it), style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim)) }
                }
            }
        }
        if (h.lat != null && h.lon != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "geo ${Fmt.coord(h.lat, h.lon)}" + (h.speedMps?.let { " · ${Fmt.kmh(it)}" } ?: ""),
                style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
                maxLines = 1,
            )
        }
    }
}

private fun payloadColor(type: Int): Color = when (type) {
    PayloadType.ADVERT -> Pal.Info
    PayloadType.TXT_MSG, PayloadType.GRP_TXT -> Pal.Good
    PayloadType.TRACE -> Pal.Violet
    PayloadType.ACK -> Pal.Dim
    else -> Pal.Accent
}

@Composable
private fun TrendsSection(
    controller: AppController,
    nodeViews: List<NodeView>,
    dataVersion: Long,
    clock: Long,
) {
    var rangeSec by remember { mutableLongStateOf(2 * 3600L) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var events by remember { mutableStateOf<List<RxEvent>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    val topNodes = remember(nodeViews) {
        nodeViews.filter { it.stat.rxCount > 0 }.sortedByDescending { it.stat.rxCount }.take(10)
    }
    val viewsByKey = remember(nodeViews) { nodeViews.associateBy { it.key } }

    LaunchedEffect(selectedKey, rangeSec, dataVersion) {
        loading = true
        val since = System.currentTimeMillis() - rangeSec * 1000L
        events = if (selectedKey == null) controller.repo.eventsSince(since, 30_000)
        else controller.repo.eventsForNode(selectedKey!!, since, 8_000)
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Node selector
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiveChip("All traffic", selectedKey == null) { selectedKey = null }
            topNodes.forEach { v ->
                val label = if (v.name.length > 18) v.name.take(17) + "…" else v.name
                LiveChip(label, selectedKey == v.key) { selectedKey = v.key }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("RANGE", style = T.Label.copy(fontSize = 10.sp, color = Pal.Dim))
            TREND_RANGES.forEach { (sec, label) ->
                LiveChip(label, rangeSec == sec) { rangeSec = sec }
            }
        }

        val rangeLabel = TREND_RANGES.first { it.first == rangeSec }.second

        if (selectedKey == null) {
            // ---- All traffic: packet rate histogram + top last-hop repeaters
            val total = events.size
            val relayCount = remember(events) { events.map { it.nodeKey }.distinct().size }
            val avgSnr = if (events.isEmpty()) null else events.map { it.snr }.average()
            val maxSnr = if (events.isEmpty()) null else events.maxOf { it.snr }
            Panel(padding = 15.dp) {
                SectionLabel("NETWORK ACTIVITY · LAST $rangeLabel", color = Pal.Accent)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("PACKETS", total.toString(), Modifier.weight(1f), valueSize = 18.sp)
                    MetricCell("REPEATERS", relayCount.toString(), Modifier.weight(1f), valueSize = 18.sp)
                    MetricCell("AVG SNR", Fmt.snrShort(avgSnr), Modifier.weight(1f), valueColor = snrColor(avgSnr), sub = "dB", valueSize = 18.sp)
                    MetricCell("PEAK SNR", Fmt.snrShort(maxSnr), Modifier.weight(1f), valueColor = snrColor(maxSnr), sub = "dB", valueSize = 18.sp)
                }
            }
            Panel(padding = 15.dp) {
                SectionLabel("PACKETS OVER TIME", color = Pal.Muted)
                Spacer(Modifier.height(4.dp))
                if (loading) {
                    Text("Loading…", style = T.Caption)
                } else if (events.isEmpty()) {
                    Text("No packets in the last $rangeLabel. Widen the range or connect a companion.", style = T.Caption)
                } else {
                    val bucketCount = 24
                    val rangeMs = rangeSec * 1000L
                    val end = clock
                    val start = end - rangeMs
                    val bucketMs = rangeMs / bucketCount
                    val bars = remember(events, rangeSec, clock / 5000) {
                        val arr = FloatArray(bucketCount)
                        for (e in events) {
                            val idx = ((e.ts - start) / bucketMs).toInt().coerceIn(0, bucketCount - 1)
                            arr[idx] += 1f
                        }
                        arr.toList()
                    }
                    val labels = remember(rangeSec) {
                        List(bucketCount) { i -> Fmt.clockShort(start + i * bucketMs) }
                    }
                    BarChart(bars = bars, labels = labels, color = Pal.Accent, height = 150.dp)
                    Spacer(Modifier.height(4.dp))
                    val bucketLabel = when {
                        bucketMs >= 3_600_000 -> "${bucketMs / 3_600_000} h"
                        bucketMs >= 60_000 -> "${bucketMs / 60_000} min"
                        else -> "${bucketMs / 1000} s"
                    }
                    Text(
                        "24 buckets of $bucketLabel · peak ${bars.maxOrNull()?.roundToInt() ?: 0} packets",
                        style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
                    )
                }
            }
            if (events.isNotEmpty()) {
                val topRelays = remember(events) {
                    events.groupBy { it.nodeKey }.map { (key, list) ->
                        Triple(key, list.size, list.map { it.snr }.average())
                    }.sortedByDescending { it.second }.take(6)
                }
                Panel(padding = 15.dp) {
                    SectionLabel("TOP REPEATERS IN RANGE", color = Pal.Muted)
                    Spacer(Modifier.height(10.dp))
                    topRelays.forEachIndexed { i, (key, count, avg) ->
                        if (i > 0) Spacer(Modifier.height(10.dp))
                        val name = viewsByKey[key]?.name ?: if (key.startsWith("h:")) "Unknown ${key.removePrefix("h:").uppercase()}" else key.take(8).uppercase()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(name, style = T.Body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                ShareBar(count.toFloat() / events.size.coerceAtLeast(1), Pal.Accent, height = 4.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text("$count pkt${if (count == 1) "" else "s"}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Text, fontWeight = FontWeight.SemiBold))
                                Text("avg ${Fmt.snrShort(avg)} dB", style = T.MonoSmall.copy(fontSize = 10.5.sp, color = snrColor(avg)))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Attribution: flooded packets count for the repeater whose path hash is last (the one that delivered the packet), plus zero-hop adverts from relays.",
                        style = T.Caption.copy(fontSize = 11.sp, color = Pal.Dim),
                    )
                }
            }
        } else {
            // ---- Single node trends
            val v = viewsByKey[selectedKey]
            Panel(padding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("SNR HISTORY · LAST $rangeLabel", color = Pal.Accent, modifier = Modifier.weight(1f))
                    Text("${events.size} samples", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
                }
                Spacer(Modifier.height(10.dp))
                if (loading) {
                    Text("Loading…", style = T.Caption)
                } else if (events.size < 2) {
                    Text("Not enough samples in this range to draw a trend. Widen the range or pick another node.", style = T.Caption)
                } else {
                    val maxSnr = events.maxOf { it.snr }
                    val minSnr = events.minOf { it.snr }
                    val avgSnr = events.map { it.snr }.average()
                    Text(
                        "${v?.name ?: "Node"} · max ${Fmt.snrShort(maxSnr)} · avg ${Fmt.snrShort(avgSnr)} · min ${Fmt.snrShort(minSnr)} dB",
                        style = T.Caption.copy(fontSize = 12.sp),
                    )
                    Spacer(Modifier.height(6.dp))
                    LineChart(
                        points = events.map { ChartPoint(it.ts, it.snr) },
                        color = Pal.Accent,
                        height = 160.dp,
                        includeZero = true,
                        yFormatter = { Fmt.snrShort(it) },
                    )
                }
            }
            if (events.size >= 2) {
                Panel(padding = 15.dp) {
                    SectionLabel("RSSI HISTORY · LAST $rangeLabel", color = Pal.Info)
                    Spacer(Modifier.height(10.dp))
                    LineChart(
                        points = events.map { ChartPoint(it.ts, it.rssi.toDouble()) },
                        color = Pal.Info,
                        height = 150.dp,
                        yFormatter = { String.format(Locale.US, "%.0f", it) },
                    )
                }
            }
        }
    }
}
