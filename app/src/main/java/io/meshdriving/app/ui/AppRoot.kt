package io.meshdriving.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.data.Contact
import io.meshdriving.app.service.AppController
import io.meshdriving.app.service.MeshForegroundService
import io.meshdriving.app.ui.screens.LogScreen
import io.meshdriving.app.ui.screens.MapScreen
import io.meshdriving.app.ui.screens.NodeDetailScreen
import io.meshdriving.app.ui.screens.NodesScreen
import io.meshdriving.app.ui.screens.NowScreen
import io.meshdriving.app.ui.screens.SettingsScreen
import io.meshdriving.app.ui.sheets.ConnectSheet
import io.meshdriving.app.ui.sheets.TraceSheet
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import kotlinx.coroutines.launch

private enum class Tab(val label: String, val icon: ImageVector) {
    NOW("Now", Icons.Rounded.Sensors),
    NODES("Nodes", Icons.Rounded.CellTower),
    MAP("Map", Icons.Rounded.Map),
    LOG("Log", Icons.AutoMirrored.Rounded.ShowChart),
    SETTINGS("Settings", Icons.Rounded.Tune),
}

private data class TraceRequest(val id: Long, val contact: Contact, val createdAt: Long)

@Composable
fun AppRoot(controller: AppController) {
    var tab by rememberSaveable { mutableStateOf(Tab.NOW) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showConnect by remember { mutableStateOf(false) }
    var traceRequest by remember { mutableStateOf<TraceRequest?>(null) }
    var nextTraceId by remember { mutableLongStateOf(1L) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val toolMessage by controller.toolMessage.collectAsStateWithLifecycle()
    val shouldRunForeground by controller.shouldRunForeground.collectAsStateWithLifecycle()

    // Keep the process alive (and GPS running) while connected or recording.
    LaunchedEffect(shouldRunForeground) {
        if (shouldRunForeground) MeshForegroundService.start(context) else MeshForegroundService.stop(context)
    }

    // Global snackbar for controller messages.
    LaunchedEffect(toolMessage?.id) {
        val m = toolMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = m.text,
            withDismissAction = true,
            duration = if (m.isError) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        controller.consumeMessage(m.id)
    }

    // Run a trace whenever a new request is created.
    LaunchedEffect(traceRequest?.id) {
        val req = traceRequest ?: return@LaunchedEffect
        controller.traceTo(req.contact, "manual")
    }

    fun requestTrace(c: Contact) {
        controller.lastTrace.value = null
        controller.lastTraceError.value = null
        traceRequest = TraceRequest(nextTraceId++, c, System.currentTimeMillis())
    }

    BackHandler(enabled = detailKey == null && tab != Tab.NOW) { tab = Tab.NOW }
    BackHandler(enabled = detailKey != null) { detailKey = null }

    Scaffold(
        containerColor = Pal.Bg,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = Pal.Elevated,
                    contentColor = Pal.Text,
                    actionColor = Pal.Accent,
                    dismissActionContentColor = Pal.Muted,
                    shape = RoundedCornerShape(12.dp),
                )
            }
        },
        bottomBar = {
            if (detailKey == null) {
                BottomBar(current = tab, onSelect = { tab = it })
            }
        },
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
            val dk = detailKey
            if (dk != null) {
                NodeDetailScreen(
                    controller = controller,
                    nodeKey = dk,
                    onBack = { detailKey = null },
                    onTrace = { requestTrace(it) },
                )
            } else {
                when (tab) {
                    Tab.NOW -> NowScreen(
                        controller = controller,
                        onOpenConnect = { showConnect = true },
                        onOpenLog = { tab = Tab.LOG },
                        onOpenNode = { detailKey = it },
                        onTrace = { requestTrace(it) },
                    )
                    Tab.NODES -> NodesScreen(
                        controller = controller,
                        onOpenNode = { detailKey = it },
                        onTrace = { requestTrace(it) },
                        onOpenConnect = { showConnect = true },
                    )
                    Tab.MAP -> MapScreen(
                        controller = controller,
                        onOpenNode = { detailKey = it },
                        onTrace = { requestTrace(it) },
                    )
                    Tab.LOG -> LogScreen(controller)
                    Tab.SETTINGS -> SettingsScreen(controller, onOpenConnect = { showConnect = true })
                }
            }
        }
    }

    if (showConnect) {
        ConnectSheet(controller = controller, onDismiss = { showConnect = false })
    }

    val req = traceRequest
    if (req != null) {
        TraceSheet(
            controller = controller,
            contact = req.contact,
            notBefore = req.createdAt,
            onRetry = {
                controller.lastTrace.value = null
                controller.lastTraceError.value = null
                controller.scope.launch { controller.traceTo(req.contact, "manual") }
            },
            onDismiss = { traceRequest = null },
        )
    }
}

@Composable
private fun BottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().background(Pal.Surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.OutlineSoft))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tab.entries.forEach { t ->
                val selected = t == current
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(t) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (selected) Pal.Accent else Color.Transparent),
                    )
                    Spacer(Modifier.height(6.dp))
                    Icon(
                        imageVector = t.icon,
                        contentDescription = t.label,
                        tint = if (selected) Pal.Accent else Pal.Muted,
                        modifier = Modifier.size(21.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = t.label.uppercase(),
                        style = T.Label.copy(fontSize = 9.5.sp, letterSpacing = 1.0.sp, color = if (selected) Pal.Accent else Pal.Muted),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
