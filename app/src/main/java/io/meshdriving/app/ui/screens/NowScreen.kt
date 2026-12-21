package io.meshdriving.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.ble.BlePermissions
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.Contact
import io.meshdriving.app.data.DriveState
import io.meshdriving.app.data.HandoverRecord
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.data.RelaySort
import io.meshdriving.app.data.heardRelays
import io.meshdriving.app.data.sortRelays
import io.meshdriving.app.domain.ChannelLoad
import io.meshdriving.app.domain.LinkHealth
import io.meshdriving.app.domain.UplinkEvaluation
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.protocol.PayloadType
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.LiveDot
import io.meshdriving.app.ui.components.MetricCell
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.PulseDot
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.ShareBar
import io.meshdriving.app.ui.components.SnrBadge
import io.meshdriving.app.ui.components.TypeBadge
import io.meshdriving.app.ui.components.rssiColor
import io.meshdriving.app.ui.components.snrColor
import io.meshdriving.app.ui.components.typeColor
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun NowScreen(
    controller: AppController,
    onOpenConnect: () -> Unit,
    onOpenLog: () -> Unit,
    onOpenNode: (String) -> Unit,
    onTrace: (Contact) -> Unit,
) {
    val bleState by controller.bleState.collectAsStateWithLifecycle()
    val linkRssi by controller.linkRssi.collectAsStateWithLifecycle()
    val battery by controller.battery.collectAsStateWithLifecycle()
    val selfInfo by controller.selfInfo.collectAsStateWithLifecycle()
    val deviceInfo by controller.deviceInfo.collectAsStateWithLifecycle()
    val ready by controller.ready.collectAsStateWithLifecycle()
    val initStep by controller.initStep.collectAsStateWithLifecycle()
    val lastError by controller.lastError.collectAsStateWithLifecycle()
    val lastRxTs by controller.lastRxTs.collectAsStateWithLifecycle()
    val sessionPackets by controller.sessionPackets.collectAsStateWithLifecycle()
    val uplink by controller.uplink.collectAsStateWithLifecycle()
    val currentNode by controller.currentUplinkNode.collectAsStateWithLifecycle()
    val linkHealth by controller.linkHealth.collectAsStateWithLifecycle()
    val channelLoad by controller.channelLoad.collectAsStateWithLifecycle()
    val clock by controller.clock.collectAsStateWithLifecycle()
    val nodeViews by controller.repo.nodeViews.collectAsStateWithLifecycle()
    val recentEvents by controller.repo.recentEvents.collectAsStateWithLifecycle()
    val contacts by controller.repo.contacts.collectAsStateWithLifecycle()
    val handovers by controller.repo.handovers.collectAsStateWithLifecycle()
    val activeDrive by controller.repo.activeDrive.collectAsStateWithLifecycle()
    val lastSyncAt by controller.lastSyncAt.collectAsStateWithLifecycle()
    val lastRefreshAt by controller.lastRefreshAt.collectAsStateWithLifecycle()
    val traceRunning by controller.traceRunning.collectAsStateWithLifecycle()
    val discoveryRunning by controller.discoveryRunning.collectAsStateWithLifecycle()
    val uplinkWindow by controller.settings.uplinkWindowSec.collectAsStateWithLifecycle()
    val visibleWindowMin by controller.settings.visibleWindowMin.collectAsStateWithLifecycle()
    val autoTraceSec by controller.settings.autoTraceSec.collectAsStateWithLifecycle()
    val lastDeviceName by controller.settings.lastDeviceName.collectAsStateWithLifecycle()
    val lastDeviceAddr by controller.settings.lastDeviceAddress.collectAsStateWithLifecycle()
    val fix by controller.location.fix.collectAsStateWithLifecycle()
    val gpsEnabled by controller.location.gpsEnabled.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var locationDenied by remember { mutableStateOf(false) }

    val locationPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (BlePermissions.hasLocationPermission(context)) {
            locationDenied = false
            controller.ensureLocation()
            controller.startDrive()
        } else {
            locationDenied = true
            controller.postMessage("Location permission is required to record a drive", true)
        }
    }

    fun startDrive() {
        if (!BlePermissions.hasLocationPermission(context)) {
            locationPermLauncher.launch(BlePermissions.locationPermissions())
        } else {
            controller.ensureLocation()
            controller.startDrive()
        }
    }

    val viewsByKey = remember(nodeViews) { nodeViews.associateBy { it.key } }
    val relayWindowText = if (visibleWindowMin >= 60 && visibleWindowMin % 60 == 0) "${visibleWindowMin / 60} h" else "$visibleWindowMin min"
    val heardRelayViews = remember(nodeViews, clock, visibleWindowMin) {
        heardRelays(nodeViews, clock, visibleWindowMin * 60_000L)
    }
    val connected = bleState is BleConnectionState.Connected
    val live = lastRxTs > 0 && clock - lastRxTs < 8_000

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ------------------------------------------------------------ Header
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("MESHDRIVING · FIELD LINK", color = Pal.Accent)
                    Spacer(Modifier.height(3.dp))
                    Text("Now", style = T.Title)
                }
                ConnectionPill(bleState, linkRssi, lastDeviceName, onClick = onOpenConnect)
            }
        }

        // ---------------------------------------------------- Not connected
        if (!connected) {
            item(key = "disconnected") {
                when (val st = bleState) {
                    is BleConnectionState.Connecting -> Panel(color = Pal.Elevated, borderColor = Pal.Accent.copy(alpha = 0.35f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name ?: "MeshCore companion", style = T.Heading)
                                Text(st.step, style = T.Caption, color = Pal.Accent)
                                Text(st.address, style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
                            }
                            ActionButton("Cancel", onClick = { controller.disconnect() })
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("If Android asks to pair, accept the prompt. Setup takes a few seconds after pairing.", style = T.Caption)
                    }

                    else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Panel(color = Pal.Elevated, borderColor = Pal.Accent.copy(alpha = 0.28f), padding = 18.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(CircleShape).background(Pal.Accent.copy(alpha = 0.12f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = Pal.Accent, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("No companion linked", style = T.Heading)
                                    Spacer(Modifier.height(2.dp))
                                    Text("Connect your MeshCore BLE companion to read mesh traffic and see which repeater delivered the latest flooded packets.", style = T.Caption)
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ActionButton(
                                    text = "Connect companion",
                                    onClick = onOpenConnect,
                                    modifier = Modifier.weight(1f),
                                    primary = true,
                                    icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                                )
                                if (lastDeviceAddr != null) {
                                    ActionButton(
                                        text = "Reconnect",
                                        onClick = { controller.reconnectLast() },
                                        modifier = Modifier.weight(1f),
                                        icon = Icons.Rounded.Refresh,
                                    )
                                }
                            }
                            if (lastDeviceAddr != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Last companion: ${lastDeviceName ?: "MeshCore"} · ${lastDeviceAddr}",
                                    style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (bleState is BleConnectionState.Failed) {
                            Panel(color = Pal.Poor.copy(alpha = 0.10f), borderColor = Pal.Poor.copy(alpha = 0.4f)) {
                                SectionLabel("CONNECTION FAILED", color = Pal.Poor)
                                Spacer(Modifier.height(5.dp))
                                Text((bleState as BleConnectionState.Failed).message, style = T.Body.copy(color = Pal.Text))
                                Spacer(Modifier.height(10.dp))
                                ActionButton("Open connection panel", onClick = onOpenConnect)
                            }
                        }
                    }
                }
            }
        }

        // ------------------------------------------ Likely last-hop repeater
        if (connected) {
            item(key = "uplink") {
                LastHopHero(
                    uplink = uplink,
                    node = currentNode,
                    windowSec = uplinkWindow,
                    now = clock,
                    live = live,
                    ready = ready,
                    initStep = initStep,
                    lastError = lastError,
                    traceBusy = traceRunning != null || discoveryRunning != null,
                    refreshing = refreshing,
                    autoTraceSec = autoTraceSec,
                    onTrace = { currentNode?.contact?.let(onTrace) },
                    onRefresh = {
                        if (!refreshing) {
                            refreshing = true
                            scope.launch {
                                controller.refreshContacts(manual = true)
                                refreshing = false
                            }
                        }
                    },
                )
            }

            // Composite link health + LoRa channel airtime monitor
            item(key = "health") {
                LinkHealthPanel(
                    health = linkHealth,
                    channelLoad = channelLoad,
                    lastHandover = handovers.firstOrNull(),
                    clock = clock,
                )
            }

            // Compact table of repeaters the companion currently hears
            item(key = "repeaters") {
                HeardRepeatersPanel(
                    relays = heardRelayViews,
                    lastHopKey = currentNode?.key ?: uplink.current?.key,
                    windowText = relayWindowText,
                    clock = clock,
                    onOpenNode = onOpenNode,
                )
            }

            // Companion / session strip
            item(key = "strip") {
                Panel(padding = 14.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MetricCell(
                            "SESSION PACKETS", sessionPackets.toString(), Modifier.weight(1f),
                            valueColor = if (sessionPackets > 0) Pal.Text else Pal.Dim, valueSize = 18.sp,
                        )
                        MetricCell(
                            "CONTACTS", contacts.size.toString(), Modifier.weight(1f),
                            valueSize = 18.sp,
                        )
                        MetricCell(
                            "COMPANION", Fmt.battery(battery?.milliVolts) ?: "—", Modifier.weight(1f),
                            valueColor = Pal.Text, valueSize = 18.sp,
                            sub = deviceInfo?.let { d -> d.firmwareVersionStr.ifBlank { "fw ${d.firmwareVersion}" } },
                        )
                    }
                    val si = selfInfo
                    val radio = si?.let {
                        String.format(
                            java.util.Locale.US, "%s · %.3f MHz · %.0f kHz · SF%d · CR%d",
                            it.name.ifBlank { "Companion" },
                            it.radioFreqKhz / 1000.0,
                            it.radioBandwidthHz / 1000.0,
                            it.spreadFactor, it.codingRate,
                        )
                    }
                    if (radio != null) {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                        Spacer(Modifier.height(8.dp))
                        Text(radio, style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val sync = if (lastRefreshAt > 0) lastRefreshAt else lastSyncAt
                    if (sync > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Contacts synced ${Fmt.relative(sync, clock)} · session started ${if (ready) "and ready" else "…"}",
                            style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------------- Drive
        item(key = "drive") {
            DrivePanel(
                drive = activeDrive,
                clock = clock,
                gpsEnabled = gpsEnabled,
                fixAgeMs = fix?.let { clock - it.ts },
                locationDenied = locationDenied,
                onStart = { startDrive() },
                onStop = { controller.stopDrive() },
                onOpenLocationSettings = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) { }
                },
            )
        }

        // ------------------------------------------------------ Recent packets
        if (connected && recentEvents.isNotEmpty()) {
            item(key = "recent") {
                Panel(padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("LATEST PACKETS", modifier = Modifier.weight(1f))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenLog() }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("VIEW LOG", style = T.Label.copy(fontSize = 10.5.sp, color = Pal.Accent))
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Pal.Accent, modifier = Modifier.size(15.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val views = viewsByKey
                    recentEvents.take(3).forEachIndexed { i, e ->
                        if (i > 0) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                            Spacer(Modifier.height(8.dp))
                        }
                        val v = views[e.nodeKey]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Fmt.clock(e.ts), style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Dim))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    v?.name ?: if (e.nodeKey.startsWith("h:")) "Unknown ${e.hashHex.uppercase()}" else e.nodeKey.take(8).uppercase(),
                                    style = T.Body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${PayloadType.label(e.payloadType)} · ${e.hops} hop${if (e.hops == 1) "" else "s"}",
                                    style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Muted),
                                    maxLines = 1,
                                )
                            }
                            SnrBadge(e.snr)
                            Spacer(Modifier.width(6.dp))
                            Text(Fmt.rssi(e.rssi), style = T.MonoSmall.copy(fontSize = 11.5.sp, color = rssiColor(e.rssi)))
                        }
                        if (i < 2) Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        // First-run hint when connected but no contacts yet
        if (connected && ready && contacts.isEmpty() && recentEvents.isEmpty()) {
            item(key = "hint") {
                Panel(color = Pal.Elevated, borderColor = Pal.OutlineSoft) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Timeline, contentDescription = null, tint = Pal.Muted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Companion is ready. Repeaters and nodes will appear as the radio hears packets. Make sure the companion is running the same MeshCore region and channel as nearby nodes.",
                            style = T.Caption,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionPill(state: BleConnectionState, linkRssi: Int?, deviceName: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val (color, label) = when (state) {
        is BleConnectionState.Connected -> Pal.Good to "Connected"
        is BleConnectionState.Connecting -> Pal.Accent to "Linking"
        is BleConnectionState.Failed -> Pal.Poor to "Retry"
        else -> Pal.Dim to "Offline"
    }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(Pal.Elevated)
            .border(1.dp, if (state.isConnected) Pal.Good.copy(alpha = 0.4f) else Pal.Outline, shape)
            .clickable { onClick() }
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulseDot(color, active = state is BleConnectionState.Connecting || state is BleConnectionState.Connected, size = 8.dp)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = T.Body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text))
            val sub = when (state) {
                is BleConnectionState.Connected -> linkRssi?.let { Fmt.rssi(it) } ?: (state.name ?: "Companion")
                is BleConnectionState.Connecting -> state.step
                is BleConnectionState.Failed -> "Tap to fix"
                else -> "Tap to connect"
            }
            Text(sub, style = T.MonoSmall.copy(fontSize = 10.sp, color = if (state is BleConnectionState.Connected) rssiColor(linkRssi) else Pal.Muted), maxLines = 1)
        }
    }
}

@Composable
private fun LastHopHero(
    uplink: UplinkEvaluation,
    node: NodeView?,
    windowSec: Int,
    now: Long,
    live: Boolean,
    ready: Boolean,
    initStep: String?,
    lastError: String?,
    traceBusy: Boolean,
    refreshing: Boolean,
    autoTraceSec: Int,
    onTrace: () -> Unit,
    onRefresh: () -> Unit,
) {
    val current = uplink.current
    val windowLabel = when {
        windowSec % 60 == 0 -> "${windowSec / 60} min"
        else -> "$windowSec s"
    }
    Panel(
        color = Pal.Surface,
        borderColor = if (current != null) Pal.Accent.copy(alpha = 0.38f) else Pal.Outline,
        padding = 18.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("LIKELY LAST-HOP REPEATER", color = Pal.Accent, modifier = Modifier.weight(1f))
            LiveDot(active = live)
            Spacer(Modifier.width(6.dp))
            Text(
                if (live) "LIVE" else if (uplink.current != null) "IDLE" else "LISTENING",
                style = T.Label.copy(fontSize = 10.sp, color = if (live) Pal.Good else Pal.Dim),
            )
        }
        Spacer(Modifier.height(12.dp))

        if (!ready) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Preparing companion…", style = T.Heading)
                    Text(initStep ?: "Syncing contacts", style = T.Caption, color = Pal.Accent)
                }
            }
            return@Panel
        }

        if (current == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(Pal.Elevated),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Sensors, contentDescription = null, tint = Pal.Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Listening for flooded traffic", style = T.Heading.copy(fontSize = 18.sp))
                    Text("No relayed packets in the last $windowLabel", style = T.Caption, color = Pal.Accent)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "The last-hop repeater is inferred from flooded packets relayed by repeaters. Adverts and messages count; direct packets do not. Keep the companion powered and within range of active repeaters.",
                style = T.Caption,
            )
            if (lastError != null) {
                Spacer(Modifier.height(10.dp))
                Text(lastError, style = T.Caption.copy(color = Pal.Poor))
            }
            Spacer(Modifier.height(14.dp))
            ActionButton(
                text = "Refresh nodes",
                onClick = onRefresh,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Refresh,
                loading = refreshing,
            )
            return@Panel
        }

        val lastHopName = node?.name ?: if (current.key.startsWith("h:")) "Unresolved repeater" else "Node ${current.key.take(8).uppercase()}"
        val lastHopType = node?.type ?: -1
        val idText = node?.shortId?.uppercase() ?: current.key.removePrefix("h:").uppercase()
        Text(lastHopName, style = T.Title.copy(fontSize = 26.sp, lineHeight = 31.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lastHopType >= 0) TypeBadge(lastHopType)
            Text("#$idText", style = T.MonoSmall.copy(fontSize = 12.5.sp, color = Pal.Muted))
            if (node?.nameSource == "cloud") Pill("DIRECTORY", Pal.Info)
            if (node?.nameSource == "advert") Pill("ADVERT", Pal.Dim)
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Confidence", style = T.Caption, modifier = Modifier.weight(1f))
            Text(
                "${Fmt.percent(current.share)} · ${uplink.confidenceLabel}",
                style = T.MonoSmall.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Pal.Accent),
            )
        }
        Spacer(Modifier.height(6.dp))
        ShareBar(current.share.toFloat(), Pal.Accent, height = 8.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Inferred from ${uplink.totalEvents} flooded packet${if (uplink.totalEvents == 1) "" else "s"} in the last $windowLabel · last heard ${Fmt.relative(current.lastTs, now)}",
            style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
        )

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCell("LAST SNR", Fmt.snr(current.lastSnr), Modifier.weight(1f), valueColor = snrColor(current.lastSnr), valueSize = 17.sp)
            MetricCell("MAX SNR", Fmt.snr(current.maxSnr), Modifier.weight(1f), valueColor = snrColor(current.maxSnr), valueSize = 17.sp)
            MetricCell("LAST RSSI", "${current.lastRssi}", Modifier.weight(1f), valueColor = rssiColor(current.lastRssi), sub = "dBm", valueSize = 17.sp)
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton(
                text = if (traceBusy) "Tracing…" else "Trace last hop",
                onClick = onTrace,
                modifier = Modifier.weight(1f),
                primary = true,
                enabled = node?.canTrace == true && !traceBusy,
                loading = traceBusy,
            )
            ActionButton(
                text = "Refresh",
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Refresh,
                loading = refreshing,
            )
        }
        if (node?.canTrace != true) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (node?.contact == null) "This repeater is not a synced contact yet. Refresh contacts or import the directory to trace it."
                else "Tracing is available for repeaters and room servers.",
                style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
            )
        } else if (autoTraceSec > 0) {
            Spacer(Modifier.height(8.dp))
            Text("Auto-trace of the likely last-hop repeater runs every ${autoTraceSec}s.", style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim))
        }
    }
}

private fun healthColor(score: Int): Color = when {
    score >= 80 -> Pal.Good
    score >= 55 -> Pal.Accent
    score >= 30 -> Pal.Info
    else -> Pal.Poor
}

private fun loadColor(label: String): Color = when (label) {
    "Quiet" -> Pal.Dim
    "Normal" -> Pal.Good
    "Busy" -> Pal.Accent
    else -> Pal.Poor
}

@Composable
private fun LinkHealthPanel(
    health: LinkHealth,
    channelLoad: ChannelLoad?,
    lastHandover: HandoverRecord?,
    clock: Long,
) {
    val hc = healthColor(health.score)
    Panel(padding = 15.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("LINK HEALTH", color = Pal.Accent, modifier = Modifier.weight(1f))
            Pill(if (health.hasData) health.label else "NO DATA", if (health.hasData) hc else Pal.Dim)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (health.hasData) health.score.toString() else "—",
                style = T.Title.copy(fontSize = 34.sp, lineHeight = 36.sp),
                color = if (health.hasData) hc else Pal.Dim,
            )
            Text(
                if (health.hasData) " / 100" else "",
                style = T.MonoSmall.copy(fontSize = 13.sp, color = Pal.Dim),
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Spacer(Modifier.weight(1f))
            if (health.hasData) {
                Column(horizontalAlignment = Alignment.End) {
                    health.avgSnr?.let {
                        Text("avg SNR ${Fmt.snr(it)}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = snrColor(it)))
                    }
                    val margin = health.marginDb
                    Text(
                        if (margin == null) "sole leader" else "lead ${Fmt.snr(margin)}",
                        style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ShareBar(if (health.hasData) health.fraction else 0f, hc, height = 8.dp)
        if (health.hasData) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Signal ${health.signalPts}/40 · Confidence ${health.confidencePts}/20 · Fresh ${health.freshnessPts}/20 · Margin ${health.marginPts}/20",
                style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
            )
        } else {
            Spacer(Modifier.height(8.dp))
            Text(
                "Appears once flooded traffic is heard. Combines signal strength, uplink confidence, freshness and SNR lead over other repeaters.",
                style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
            )
        }

        if (channelLoad != null) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
            Spacer(Modifier.height(10.dp))
            val lc = loadColor(channelLoad.label)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("CHANNEL AIRTIME · ${channelLoad.windowSec}s", color = Pal.Muted, modifier = Modifier.weight(1f))
                Text(
                    String.format(java.util.Locale.US, "%.1f%% · %s", channelLoad.utilizationPct, channelLoad.label),
                    style = T.MonoSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = lc),
                )
            }
            Spacer(Modifier.height(6.dp))
            ShareBar((channelLoad.utilizationPct / 100.0).toFloat(), lc, height = 6.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                "${channelLoad.packets} received packet${if (channelLoad.packets == 1) "" else "s"} · ${channelLoad.airtimeMs.roundToInt()} ms estimated on air · LoRa time-on-air from SF/BW/CR",
                style = T.Caption.copy(fontSize = 11.sp, color = Pal.Dim),
            )
        }

        if (lastHandover != null) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
            Spacer(Modifier.height(8.dp))
            Text(
                "Last roam: ${lastHandover.fromName ?: "Unknown"} → ${lastHandover.toName ?: "Unknown"} · ${Fmt.relative(lastHandover.ts, clock)}",
                style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Muted),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HeardRepeatersPanel(
    relays: List<NodeView>,
    lastHopKey: String?,
    windowText: String,
    clock: Long,
    onOpenNode: (String) -> Unit,
) {
    var sortColumn by rememberSaveable { mutableStateOf(RelaySort.SEEN) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }
    val sortedRelays = remember(relays, sortColumn, sortAscending) {
        sortRelays(relays, sortColumn, sortAscending)
    }
    val onSort: (RelaySort) -> Unit = { column ->
        if (sortColumn == column) {
            sortAscending = !sortAscending
        } else {
            sortColumn = column
            sortAscending = column.defaultAscending
        }
    }
    Panel(padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("REPEATERS HEARD", color = Pal.Accent, modifier = Modifier.weight(1f))
            Text(
                if (relays.isEmpty()) "last $windowText" else "${relays.size} · last $windowText",
                style = T.MonoSmall.copy(fontSize = 10.5.sp, color = Pal.Dim),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (relays.isEmpty()) {
            Text(
                "No repeaters or room servers heard in the last $windowText. They appear here as soon as the companion receives their advert or a relayed packet.",
                style = T.Caption.copy(fontSize = 12.sp),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 2.dp)) {
                Spacer(Modifier.width(16.dp))
                SortHeader("NAME", RelaySort.NAME, sortColumn, sortAscending, Modifier.weight(1f)) { onSort(RelaySort.NAME) }
                SortHeader("SNR", RelaySort.SNR, sortColumn, sortAscending, Modifier.width(46.dp), alignEnd = true) { onSort(RelaySort.SNR) }
                SortHeader("RSSI", RelaySort.RSSI, sortColumn, sortAscending, Modifier.width(46.dp), alignEnd = true) { onSort(RelaySort.RSSI) }
                SortHeader("SEEN", RelaySort.SEEN, sortColumn, sortAscending, Modifier.width(40.dp), alignEnd = true) { onSort(RelaySort.SEEN) }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
            sortedRelays.forEachIndexed { i, v ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
                HeardRepeaterRow(
                    v = v,
                    isLastHop = v.key == lastHopKey,
                    clock = clock,
                    onClick = { onOpenNode(v.key) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("Tap a column header to sort. Tap a repeater for details, RF history and trace.", style = T.Caption.copy(fontSize = 11.sp, color = Pal.Dim))
        }
    }
}

@Composable
private fun SortHeader(
    label: String,
    column: RelaySort,
    activeColumn: RelaySort,
    ascending: Boolean,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    onClick: () -> Unit,
) {
    val active = column == activeColumn
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
    ) {
        Text(
            label,
            style = T.Label.copy(fontSize = 9.sp, letterSpacing = 0.7.sp, color = if (active) Pal.Accent else Pal.Dim),
            maxLines = 1,
        )
        if (active) {
            Spacer(Modifier.width(2.dp))
            Text(
                if (ascending) "↑" else "↓",
                style = T.Label.copy(fontSize = 9.sp, color = Pal.Accent),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HeardRepeaterRow(v: NodeView, isLastHop: Boolean, clock: Long, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .rotate(45f)
                .background(typeColor(v.type), RoundedCornerShape(1.5.dp)),
        )
        Spacer(Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                v.name,
                style = T.Body.copy(
                    fontSize = 13.5.sp,
                    fontWeight = if (isLastHop) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isLastHop) Pal.Accent else Pal.Text,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = when {
                isLastHop -> "LAST HOP"
                v.type == AdvType.ROOM -> "ROOM SERVER"
                else -> "#${v.shortId.uppercase()}"
            }
            Text(
                sub,
                style = T.Label.copy(fontSize = 8.5.sp, letterSpacing = 0.9.sp, color = if (isLastHop) Pal.Accent else Pal.Dim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            Fmt.snrShort(v.stat.lastSnr),
            style = T.MonoSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = snrColor(v.stat.lastSnr)),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(46.dp),
        )
        Text(
            "${v.stat.lastRssi}",
            style = T.MonoSmall.copy(fontSize = 12.sp, color = rssiColor(v.stat.lastRssi)),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(46.dp),
        )
        Text(
            Fmt.ageShort(v.stat.lastSeen, clock),
            style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted),
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(40.dp),
        )
    }
}

@Composable
private fun DrivePanel(
    drive: DriveState?,
    clock: Long,
    gpsEnabled: Boolean,
    fixAgeMs: Long?,
    locationDenied: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenLocationSettings: () -> Unit,
) {
    if (drive != null) {
        Panel(color = Pal.Elevated, borderColor = Pal.Good.copy(alpha = 0.3f), padding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveDot(active = true)
                Spacer(Modifier.width(8.dp))
                SectionLabel("DRIVE RECORDING", color = Pal.Good, modifier = Modifier.weight(1f))
                Text(
                    when {
                        !gpsEnabled -> "GPS OFF"
                        fixAgeMs == null -> "WAITING FOR FIX"
                        fixAgeMs > 15_000 -> "STALE FIX"
                        else -> "GPS ${Fmt.relativeShort(clock - fixAgeMs, clock).let { if (it == "—") "now" else "$it ago" }}"
                    },
                    style = T.MonoSmall.copy(fontSize = 10.5.sp, color = if (gpsEnabled && fixAgeMs != null && fixAgeMs <= 15_000) Pal.Good else Pal.Accent),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCell("ELAPSED", Fmt.duration(clock - drive.startedAt), Modifier.weight(1.1f), valueSize = 21.sp)
                MetricCell("DISTANCE", Fmt.distance(drive.distanceM), Modifier.weight(1f), valueSize = 21.sp, valueColor = Pal.Good)
                MetricCell("MAX SPEED", "${(drive.maxSpeedMps * 3.6f + 0.5f).toInt()}", Modifier.weight(0.9f), sub = "km/h", valueSize = 21.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(
                    text = "Stop drive",
                    onClick = onStop,
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Stop,
                )
                Text("${drive.points} GPS fixes", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
            }
            if (!gpsEnabled) {
                Spacer(Modifier.height(8.dp))
                Text("GPS is off. Turn on location so packets and traces get geo-tagged.", style = T.Caption.copy(color = Pal.Accent))
            }
        }
    } else {
        Panel(padding = 15.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("DRIVE LOG", color = Pal.Dim)
                    Spacer(Modifier.height(4.dp))
                    Text("Record a drive", style = T.Heading.copy(fontSize = 16.sp))
                    Spacer(Modifier.height(2.dp))
                    Text("Geo-tag packets and traces, measure distance and speed.", style = T.Caption.copy(fontSize = 12.sp))
                }
                Spacer(Modifier.width(10.dp))
                ActionButton("Start", onClick = onStart, primary = true, icon = Icons.Rounded.PlayArrow)
            }
            if (locationDenied) {
                Spacer(Modifier.height(10.dp))
                Text("Location permission is required to record a drive. Grant it in system settings and try again.", style = T.Caption.copy(color = Pal.Poor))
            } else if (!gpsEnabled) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Location is off on this phone.", style = T.Caption.copy(color = Pal.Accent), modifier = Modifier.weight(1f))
                    Text(
                        "LOCATION SETTINGS",
                        style = T.Label.copy(fontSize = 10.5.sp, color = Pal.Accent),
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onOpenLocationSettings() }.padding(6.dp),
                    )
                }
            }
        }
    }
}
