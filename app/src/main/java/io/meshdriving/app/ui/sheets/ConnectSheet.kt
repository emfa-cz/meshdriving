package io.meshdriving.app.ui.sheets

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.ble.BlePermissions
import io.meshdriving.app.ble.ScannedDevice
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.PulseDot
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectSheet(controller: AppController, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bleState by controller.bleState.collectAsStateWithLifecycle()
    val scanning by controller.scanning.collectAsStateWithLifecycle()
    val results by controller.scanResults.collectAsStateWithLifecycle()
    val scanError by controller.scanError.collectAsStateWithLifecycle()
    val lastAddr by controller.settings.lastDeviceAddress.collectAsStateWithLifecycle()
    val lastName by controller.settings.lastDeviceName.collectAsStateWithLifecycle()
    val linkRssi by controller.linkRssi.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var permissionDenied by remember { mutableStateOf(false) }
    var btIssue by remember { mutableStateOf<String?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (BlePermissions.hasBlePermissions(context)) {
            permissionDenied = false
            controller.startScan()
        } else {
            permissionDenied = true
        }
    }

    fun beginScan() {
        btIssue = null
        when {
            !controller.scanner.isSupported() -> btIssue = "This phone does not report a Bluetooth LE adapter."
            !controller.scanner.isEnabled() -> btIssue = "Bluetooth is turned off. Turn it on, then scan again."
            !BlePermissions.hasBlePermissions(context) -> permLauncher.launch(BlePermissions.blePermissions())
            else -> controller.startScan()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { controller.stopScan(); onDismiss() },
        sheetState = sheetState,
        containerColor = Pal.Surface,
        contentColor = Pal.Text,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp, bottom = 20.dp)
                .navigationBarsPadding(),
        ) {
            // Sheet header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("COMPANION LINK", color = Pal.Accent)
                    Spacer(Modifier.height(4.dp))
                    Text("Bluetooth connection", style = T.Title.copy(fontSize = 22.sp))
                }
                IconButton(onClick = { controller.stopScan(); onDismiss() }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Pal.Muted)
                }
            }
            Spacer(Modifier.height(14.dp))

            when (val st = bleState) {
                is BleConnectionState.Connected -> {
                    Panel(color = Pal.Elevated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PulseDot(Pal.Good, active = true, size = 10.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name ?: "MeshCore companion", style = T.Heading)
                                Text(st.address, style = T.MonoSmall.copy(fontSize = 12.sp, color = Pal.Muted))
                            }
                            Pill("CONNECTED", Pal.Good)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                SectionLabel("LINK RSSI", color = Pal.Dim)
                                Text(Fmt.rssi(linkRssi), style = T.MonoValue.copy(fontSize = 17.sp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                SectionLabel("BLE MTU", color = Pal.Dim)
                                Text("${st.mtu} B", style = T.MonoValue.copy(fontSize = 17.sp))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ActionButton("Disconnect", onClick = { controller.disconnect() }, modifier = Modifier.weight(1f))
                            ActionButton("Done", onClick = onDismiss, modifier = Modifier.weight(1f), primary = true)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "MeshDriving keeps this link open in the background while you drive. You can close this sheet and keep scanning.",
                        style = T.Caption,
                    )
                }

                is BleConnectionState.Connecting -> {
                    Panel(color = Pal.Elevated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.name ?: "Companion", style = T.Heading)
                                Text(st.step, style = T.Caption, color = Pal.Accent)
                                Text(st.address, style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        ActionButton("Cancel", onClick = { controller.disconnect() }, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("If Android shows a pairing prompt, accept it to continue.", style = T.Caption)
                }

                else -> {
                    val failed = st as? BleConnectionState.Failed
                    if (failed != null) {
                        Panel(color = Pal.Poor.copy(alpha = 0.10f), borderColor = Pal.Poor.copy(alpha = 0.4f)) {
                            SectionLabel("CONNECTION FAILED", color = Pal.Poor)
                            Spacer(Modifier.height(5.dp))
                            Text(failed.message, style = T.Body.copy(color = Pal.Text))
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    // Last known companion quick reconnect
                    if (lastAddr != null) {
                        Panel(color = Pal.Elevated) {
                            SectionLabel("LAST COMPANION", color = Pal.Dim)
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(lastName ?: "MeshCore companion", style = T.Heading.copy(fontSize = 16.sp))
                                    Text(lastAddr ?: "", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
                                }
                                ActionButton(
                                    "Reconnect",
                                    onClick = { controller.connect(lastAddr!!, lastName) },
                                    icon = Icons.Rounded.Bluetooth,
                                    primary = true,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    // Scan controls
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ActionButton(
                            text = if (scanning) "Scanning…" else "Scan for companions",
                            onClick = { beginScan() },
                            modifier = Modifier.weight(1f),
                            primary = !scanning,
                            icon = if (scanning) null else Icons.AutoMirrored.Rounded.BluetoothSearching,
                            loading = scanning,
                        )
                        if (scanning) {
                            ActionButton("Stop", onClick = { controller.stopScan() }, modifier = Modifier.width(92.dp))
                        }
                    }

                    if (permissionDenied) {
                        Spacer(Modifier.height(10.dp))
                        Panel(color = Pal.Poor.copy(alpha = 0.10f), borderColor = Pal.Poor.copy(alpha = 0.4f)) {
                            Text("Bluetooth permission is required to scan for companions.", style = T.Body.copy(color = Pal.Text))
                            Spacer(Modifier.height(8.dp))
                            ActionButton("Open app settings", onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            })
                        }
                    }

                    btIssue?.let { issue ->
                        Spacer(Modifier.height(10.dp))
                        Panel(color = Pal.Accent.copy(alpha = 0.08f), borderColor = Pal.Accent.copy(alpha = 0.35f)) {
                            Text(issue, style = T.Body.copy(color = Pal.Text))
                            Spacer(Modifier.height(8.dp))
                            ActionButton("Bluetooth settings", onClick = {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Exception) { }
                            })
                        }
                    }

                    scanError?.let { err ->
                        Spacer(Modifier.height(10.dp))
                        Text(err, style = T.Caption.copy(color = Pal.Poor))
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("MESHCORE COMPANIONS", modifier = Modifier.weight(1f))
                        if (scanning) {
                            PulseDot(Pal.Accent, active = true, size = 7.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("SCANNING", style = T.Label.copy(fontSize = 10.sp, color = Pal.Accent))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Only BLE devices advertising the MeshCore UART service are listed.",
                        style = T.Caption.copy(fontSize = 11.5.sp, color = Pal.Dim),
                    )
                    Spacer(Modifier.height(8.dp))

                    if (results.isEmpty()) {
                        Panel(color = Pal.Elevated, borderColor = Pal.OutlineSoft) {
                            Text(
                                if (scanning) "Listening for MeshCore companions… They advertise the Nordic UART service and usually appear within a few seconds. Other Bluetooth devices are ignored."
                                else "No scan running. Put your MeshCore companion in range and tap Scan for companions.",
                                style = T.Caption,
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            results.forEach { dev ->
                                DeviceRow(dev, onConnect = { controller.connect(dev.address, dev.name) })
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        "MeshDriving connects to the MeshCore companion UART service. The app never writes configuration to your companion except time sync and the tools you trigger.",
                        style = T.Caption.copy(color = Pal.Dim, fontSize = 11.5.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(dev: ScannedDevice, onConnect: () -> Unit) {
    Panel(onClick = onConnect, padding = 13.dp, color = Pal.Elevated) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        dev.name?.takeIf { it.isNotBlank() } ?: "Unnamed MeshCore device",
                        style = T.Body.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (dev.bonded) {
                        Spacer(Modifier.width(6.dp))
                        Pill("PAIRED", Pal.Good)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(dev.address, style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(Fmt.rssi(dev.rssi), style = T.MonoSmall.copy(fontSize = 13.sp, color = Pal.Text, fontWeight = FontWeight.SemiBold))
                Text("tap to connect", style = T.Caption.copy(fontSize = 10.5.sp, color = Pal.Dim))
            }
        }
    }
}
