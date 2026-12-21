package io.meshdriving.app.ui.screens

import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.BuildConfig
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.Settings
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.ConfirmDialog
import io.meshdriving.app.ui.components.KeyValueRow
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.PulseDot
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun SettingsScreen(controller: AppController, onOpenConnect: () -> Unit) {
    val bleState by controller.bleState.collectAsStateWithLifecycle()
    val linkRssi by controller.linkRssi.collectAsStateWithLifecycle()
    val selfInfo by controller.selfInfo.collectAsStateWithLifecycle()
    val deviceInfo by controller.deviceInfo.collectAsStateWithLifecycle()
    val battery by controller.battery.collectAsStateWithLifecycle()
    val activeDrive by controller.repo.activeDrive.collectAsStateWithLifecycle()
    val cloudStatus by controller.repo.cloudStatus.collectAsStateWithLifecycle()

    val visibleWindowMin by controller.settings.visibleWindowMin.collectAsStateWithLifecycle()
    val refreshIntervalSec by controller.settings.refreshIntervalSec.collectAsStateWithLifecycle()
    val uplinkWindowSec by controller.settings.uplinkWindowSec.collectAsStateWithLifecycle()
    val autoTraceSec by controller.settings.autoTraceSec.collectAsStateWithLifecycle()
    val autoRecord by controller.settings.autoRecord.collectAsStateWithLifecycle()
    val autoLookup by controller.settings.autoLookup.collectAsStateWithLifecycle()
    val retentionDays by controller.settings.retentionDays.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf<String?>(null) }

    fun export(kind: String) {
        if (exporting != null) return
        exporting = kind
        scope.launch {
            try {
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())
                val (name, csv) = when (kind) {
                    "packets" -> "meshdriving_packets_$stamp.csv" to controller.repo.buildEventsCsv()
                    "traces" -> "meshdriving_traces_$stamp.csv" to controller.repo.buildTracesCsv()
                    else -> "meshdriving_roaming_$stamp.csv" to controller.repo.buildHandoversCsv()
                }
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                    val f = File(dir, name)
                    f.bufferedWriter(Charsets.UTF_8).use { it.write(csv) }
                    f
                }
                shareFile(context, file)
                controller.postMessage("Exported ${file.name}", false)
            } catch (e: Exception) {
                controller.postMessage("Export failed: ${e.message ?: "unknown error"}", true)
            } finally {
                exporting = null
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Column {
                SectionLabel("MESHDRIVING · CONFIGURATION", color = Pal.Accent)
                Spacer(Modifier.height(3.dp))
                Text("Settings", style = T.Title)
            }
        }

        // ========================================================== COMPANION
        item(key = "companion") {
            Panel(padding = 16.dp) {
                SectionLabel("COMPANION", color = Pal.Accent)
                Spacer(Modifier.height(12.dp))
                when (val st = bleState) {
                    is BleConnectionState.Connected -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PulseDot(Pal.Good, active = true, size = 9.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name ?: "MeshCore companion", style = T.Heading.copy(fontSize = 16.sp))
                                Text(st.address, style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
                            }
                            Pill("CONNECTED", Pal.Good)
                        }
                        Spacer(Modifier.height(10.dp))
                        KeyValueRow("BLE link", Fmt.rssi(linkRssi) + " · MTU ${st.mtu}", mono = true, valueColor = Pal.Text)
                        deviceInfo?.let { d ->
                            if (d.model.isNotBlank()) KeyValueRow("Model", d.model, mono = true)
                            val fw = d.firmwareVersionStr.ifBlank { "v${d.firmwareVersion}" }
                            KeyValueRow("Firmware", fw + if (d.buildDate.isNotBlank()) " · ${d.buildDate}" else "", mono = true)
                            KeyValueRow("Max contacts / channels", "${d.maxContacts} / ${d.maxChannels}", mono = true)
                        }
                        selfInfo?.let { si ->
                            KeyValueRow("Companion node", si.name.ifBlank { "Unnamed" } + " · #" + si.publicKey.take(8).uppercase(), mono = false)
                            val radio = String.format(
                                Locale.US, "%.3f MHz · %.0f kHz · SF%d · CR%d",
                                si.radioFreqKhz / 1000.0, si.radioBandwidthHz / 1000.0, si.spreadFactor, si.codingRate,
                            )
                            KeyValueRow("Radio", radio, mono = true)
                            KeyValueRow("TX power", "${si.txPower} dBm (max ${si.maxTxPower} dBm)", mono = true)
                        }
                        battery?.let { b ->
                            val v = Fmt.battery(b.milliVolts)
                            if (v != null) KeyValueRow("Battery", v, mono = true)
                            if (b.totalKb > 0) {
                                KeyValueRow("Storage", "${b.usedKb / 1024} / ${b.totalKb / 1024} kB used", mono = true)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ActionButton("Connection panel", onClick = onOpenConnect, modifier = Modifier.weight(1f))
                            ActionButton("Disconnect", onClick = { controller.disconnect() }, modifier = Modifier.weight(1f))
                        }
                    }
                    is BleConnectionState.Connecting -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name ?: "MeshCore companion", style = T.Heading.copy(fontSize = 16.sp))
                                Text(st.step, style = T.Caption, color = Pal.Accent)
                            }
                            ActionButton("Cancel", onClick = { controller.disconnect() })
                        }
                    }
                    else -> {
                        Text("No companion connected", style = T.Heading.copy(fontSize = 16.sp))
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "MeshDriving needs a MeshCore BLE companion (Nordic UART service). Connect one to sync contacts, hear radio traffic and run traces.",
                            style = T.Caption,
                        )
                        Spacer(Modifier.height(12.dp))
                        ActionButton("Open connection panel", onClick = onOpenConnect, primary = true)
                    }
                }
            }
        }

        // ========================================================= MONITORING
        item(key = "monitoring") {
            Panel(padding = 16.dp) {
                SectionLabel("MONITORING", color = Pal.Accent)
                Spacer(Modifier.height(6.dp))
                SelectorRow(
                    label = "Last-hop window",
                    description = "How far back flooded packets count when inferring the likely last-hop repeater.",
                    current = uplinkWindowSec,
                    options = Settings.UPLINK_WINDOW_OPTIONS,
                    optionLabel = { "${it / 60} min" },
                    onSelect = { controller.settings.setUplinkWindowSec(it) },
                )
                Divider()
                SelectorRow(
                    label = "Visible nodes window",
                    description = "Nodes heard within this window are shown by default in the Nodes tab.",
                    current = visibleWindowMin,
                    options = Settings.VISIBLE_WINDOW_OPTIONS,
                    optionLabel = { "$it min" },
                    onSelect = { controller.settings.setVisibleWindowMin(it) },
                )
                Divider()
                SelectorRow(
                    label = "Auto-refresh contacts",
                    description = "Re-syncs the companion contact list on an interval. Refresh is also available on demand.",
                    current = refreshIntervalSec,
                    options = Settings.REFRESH_INTERVAL_OPTIONS,
                    optionLabel = { if (it == 0) "Off" else "$it s" },
                    onSelect = { controller.settings.setRefreshIntervalSec(it) },
                )
                Divider()
                SelectorRow(
                    label = "Auto-trace likely last hop",
                    description = "Periodically traces the repeater currently delivering flooded traffic, if it is a synced relay contact.",
                    current = autoTraceSec,
                    options = Settings.AUTO_TRACE_OPTIONS,
                    optionLabel = { if (it == 0) "Off" else "$it s" },
                    onSelect = { controller.settings.setAutoTraceSec(it) },
                )
                Divider()
                SwitchRow(
                    label = "Record drives automatically",
                    description = "Starts a drive session whenever a companion connects.",
                    checked = autoRecord,
                    onChange = { v ->
                        controller.settings.setAutoRecord(v)
                        if (v && bleState is BleConnectionState.Connected && activeDrive == null) controller.startDrive()
                    },
                )
                Divider()
                SwitchRow(
                    label = "Resolve unknown hashes from directory",
                    description = "Looks up unseen path hashes in the cached online directory as packets arrive.",
                    checked = autoLookup,
                    onChange = { controller.settings.setAutoLookup(it) },
                )
            }
        }

        // ===================================================== NODE DIRECTORY
        item(key = "directory") {
            Panel(padding = 16.dp) {
                SectionLabel("NODE DIRECTORY", color = Pal.Accent)
                Spacer(Modifier.height(10.dp))
                if (cloudStatus.count > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${"%,d".format(Locale.US, cloudStatus.count)} nodes cached", style = T.Heading.copy(fontSize = 16.sp), modifier = Modifier.weight(1f))
                        Pill("READY", Pal.Good)
                    }
                    if (cloudStatus.updatedAt > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text("Updated ${Fmt.dateTime(cloudStatus.updatedAt)}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
                    }
                } else {
                    Text("No directory cached", style = T.Heading.copy(fontSize = 16.sp))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Optional download of the public MeshCore map directory (map.meshcore.io). Repeaters, room servers and companions (chat nodes) are kept with names and positions, so unknown path hashes can be named and companions can be shown on the map. The download is about 60 MB.",
                    style = T.Caption,
                )
                if (cloudStatus.importing) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Pal.Accent)
                        Spacer(Modifier.width(10.dp))
                        Text(cloudStatus.message ?: "Downloading…", style = T.Caption.copy(color = Pal.Accent))
                    }
                } else if (cloudStatus.message != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        cloudStatus.message ?: "",
                        style = T.Caption.copy(color = if (cloudStatus.message!!.startsWith("Update failed")) Pal.Poor else Pal.Good),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = if (cloudStatus.count > 0) "Update directory" else "Download directory",
                        onClick = { scope.launch { controller.repo.refreshCloud() } },
                        modifier = Modifier.weight(1f),
                        primary = cloudStatus.count == 0,
                        loading = cloudStatus.importing,
                    )
                    if (cloudStatus.count > 0) {
                        ActionButton(
                            text = "Clear",
                            onClick = { confirm = "cloud" },
                            modifier = Modifier.width(88.dp),
                            enabled = !cloudStatus.importing,
                        )
                    }
                }
            }
        }

        // ================================================================ DATA
        item(key = "data") {
            Panel(padding = 16.dp) {
                SectionLabel("DATA & EXPORT", color = Pal.Accent)
                Spacer(Modifier.height(6.dp))
                SelectorRow(
                    label = "Keep packet history",
                    description = "Older RX packets are pruned when a session starts.",
                    current = retentionDays,
                    options = Settings.RETENTION_OPTIONS,
                    optionLabel = { "$it days" },
                    onSelect = { controller.settings.setRetentionDays(it) },
                )
                Divider()
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Packets CSV",
                        onClick = { export("packets") },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Share,
                        loading = exporting == "packets",
                        enabled = exporting == null,
                    )
                    ActionButton(
                        text = "Traces CSV",
                        onClick = { export("traces") },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Share,
                        loading = exporting == "traces",
                        enabled = exporting == null,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ActionButton(
                    text = "Roaming CSV",
                    onClick = { export("handovers") },
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Share,
                    loading = exporting == "handovers",
                    enabled = exporting == null,
                )
                Spacer(Modifier.height(4.dp))
                Text("Exports are written to the app cache and handed to the Android share sheet. Roaming CSV lists every confirmed last-hop handover with both SNR values and position.", style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim))
                Spacer(Modifier.height(8.dp))
                Divider()
                DangerRow("Clear RX history and node stats", onClick = { confirm = "rx" })
                DangerRow("Clear saved traces", onClick = { confirm = "traces" })
                DangerRow("Clear roaming log", onClick = { confirm = "roam" })
                DangerRow("Erase all local data", onClick = { confirm = "all" })
            }
        }

        // =============================================================== ABOUT
        item(key = "about") {
            Panel(padding = 16.dp) {
                SectionLabel("ABOUT", color = Pal.Muted)
                Spacer(Modifier.height(8.dp))
                KeyValueRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", mono = true)
                KeyValueRow("Companion link", "BLE · Nordic UART service", mono = true)
                KeyValueRow("Last-hop estimate", "Last hash of flooded paths", mono = true)
                KeyValueRow("Link health", "Signal 40 · Confidence 20 · Fresh 20 · Margin 20", mono = true)
                KeyValueRow("Roaming", "Debounced 5 s before logging", mono = true)
                Spacer(Modifier.height(8.dp))
                Text(
                    "“Likely last-hop repeater” is an inference, not a protocol-level association: MeshCore does not keep a single active link to a repeater. MeshDriving scores the last repeater hash of flooded packets inside the chosen window, and can confirm a route with an active trace. Direct packets are never counted as evidence.",
                    style = T.Caption,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Map tiles © OpenStreetMap contributors. Node directory data © the MeshCore community map.",
                    style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
                )
            }
        }
    }

    when (confirm) {
        "rx" -> ConfirmDialog(
            title = "Clear RX history?",
            text = "Deletes every logged packet and all node statistics, including SNR and RSSI aggregates. Contacts synced from the companion are kept.",
            confirmLabel = "Clear history",
            onConfirm = {
                scope.launch {
                    controller.repo.clearRxHistory()
                    controller.postMessage("RX history cleared", false)
                }
            },
            onDismiss = { confirm = null },
        )
        "traces" -> ConfirmDialog(
            title = "Clear saved traces?",
            text = "Deletes every saved trace route and its per-hop SNR values.",
            confirmLabel = "Clear traces",
            onConfirm = {
                scope.launch {
                    controller.repo.clearTraces()
                    controller.postMessage("Saved traces cleared", false)
                }
            },
            onDismiss = { confirm = null },
        )
        "roam" -> ConfirmDialog(
            title = "Clear roaming log?",
            text = "Deletes every recorded last-hop handover and its GPS position.",
            confirmLabel = "Clear roaming log",
            onConfirm = {
                scope.launch {
                    controller.repo.clearHandovers()
                    controller.postMessage("Roaming log cleared", false)
                }
            },
            onDismiss = { confirm = null },
        )
        "all" -> ConfirmDialog(
            title = "Erase all local data?",
            text = "Deletes contacts, nodes, RX history, traces, drives, the roaming log and the cached node directory. Your companion's own contact list is not modified.",
            confirmLabel = "Erase everything",
            onConfirm = {
                scope.launch {
                    controller.repo.wipeAll()
                    controller.postMessage("All local data erased", false)
                }
            },
            onDismiss = { confirm = null },
        )
        "cloud" -> ConfirmDialog(
            title = "Clear node directory?",
            text = "Removes the cached directory from this phone. Contacts already imported from it stay in your contact list.",
            confirmLabel = "Clear directory",
            onConfirm = {
                scope.launch {
                    controller.repo.clearCloud()
                    controller.postMessage("Directory cache cleared", false)
                }
            },
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Pal.OutlineSoft))
}

@Composable
private fun <T> SelectorRow(
    label: String,
    description: String,
    current: T,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = T.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f))
                Text(optionLabel(current), style = T.MonoSmall.copy(fontSize = 12.5.sp, color = Pal.Accent, fontWeight = FontWeight.SemiBold))
                Text("  ▾", style = T.Body.copy(fontSize = 12.5.sp, color = Pal.Muted))
            }
            Spacer(Modifier.height(2.dp))
            Text(description, style = T.Caption.copy(fontSize = 12.sp, color = Pal.Muted))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = Pal.Elevated) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = {
                        Text(
                            optionLabel(opt),
                            style = T.Body.copy(fontSize = 14.sp, color = if (opt == current) Pal.Accent else Pal.Text),
                        )
                    },
                    onClick = { expanded = false; onSelect(opt) },
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = T.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(2.dp))
            Text(description, style = T.Caption.copy(fontSize = 12.sp, color = Pal.Muted))
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Pal.OnAccent,
                checkedTrackColor = Pal.Accent,
                checkedBorderColor = Pal.Accent,
                uncheckedThumbColor = Pal.Muted,
                uncheckedTrackColor = Pal.Elevated,
                uncheckedBorderColor = Pal.Outline,
            ),
        )
    }
}

@Composable
private fun DangerRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Pal.Poor, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(9.dp))
        Text(text, style = T.Body.copy(fontSize = 13.5.sp, color = Pal.Poor, fontWeight = FontWeight.Medium))
    }
}

private fun shareFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(intent, "Share ${file.name}").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(chooser)
}
