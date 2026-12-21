package io.meshdriving.app.ui.sheets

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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.Contact
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.ActionButton
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.TraceRouteView
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TraceSheet(
    controller: AppController,
    contact: Contact,
    notBefore: Long,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val running by controller.traceRunning.collectAsStateWithLifecycle()
    val lastTrace by controller.lastTrace.collectAsStateWithLifecycle()
    val lastError by controller.lastTraceError.collectAsStateWithLifecycle()

    val result = lastTrace?.takeIf { it.targetKey == contact.pubkey && it.ts >= notBefore }
    val error = lastError
    val isRunning = running != null && result == null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Pal.Surface,
        contentColor = Pal.Text,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
        ) {
            SectionLabel("ACTIVE TRACE", color = Pal.Accent)
            Spacer(Modifier.height(4.dp))
            Text(contact.name, style = T.Title.copy(fontSize = 22.sp))
            Spacer(Modifier.height(2.dp))
            Text(
                "${contact.typeLabel} · #${contact.shortId.uppercase()}",
                style = T.MonoSmall.copy(fontSize = 12.sp, color = Pal.Muted),
            )
            Spacer(Modifier.height(16.dp))

            when {
                result != null -> {
                    Panel(color = Pal.Elevated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Pill("ROUTE CAPTURED", Pal.Good)
                            Spacer(Modifier.weight(1f))
                            Text(Fmt.clock(result.ts), style = T.MonoSmall.copy(fontSize = 12.sp, color = Pal.Muted))
                        }
                        Spacer(Modifier.height(12.dp))
                        TraceRouteView(
                            record = result,
                            resolveName = { h -> controller.repo.resolveContact(h)?.name },
                            targetNameOverride = contact.name,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButton(
                            text = "Trace again",
                            onClick = onRetry,
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Refresh,
                        )
                        ActionButton("Done", onClick = onDismiss, modifier = Modifier.weight(1f), primary = true)
                    }
                }

                isRunning -> {
                    Panel(color = Pal.Elevated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Tracing route…", style = T.Heading)
                                Text(running?.step ?: "", style = T.Caption, color = Pal.Accent)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "The trace packet walks the stored route to the target and back. Every repeater it passes records the SNR at which it heard the packet. This usually takes a few seconds and can take up to ~15 s on long routes.",
                            style = T.Caption,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    ActionButton("Hide", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                }

                error != null -> {
                    Panel(color = Pal.Poor.copy(alpha = 0.10f), borderColor = Pal.Poor.copy(alpha = 0.4f)) {
                        SectionLabel("TRACE FAILED", color = Pal.Poor)
                        Spacer(Modifier.height(6.dp))
                        Text(error, style = T.Body.copy(color = Pal.Text))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Check that the companion is still connected and that the target has a route. If the stored route is stale, run Discover path from the node's details.",
                            style = T.Caption,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButton(
                            text = "Try again",
                            onClick = onRetry,
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Refresh,
                        )
                        ActionButton("Close", onClick = onDismiss, modifier = Modifier.weight(1f), primary = true)
                    }
                }

                else -> {
                    Panel(color = Pal.Elevated) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Pal.Accent)
                            Spacer(Modifier.width(14.dp))
                            Text("Preparing trace…", style = T.Heading)
                        }
                    }
                }
            }
        }
    }
}
