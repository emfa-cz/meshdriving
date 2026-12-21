package io.meshdriving.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.data.CloudNode
import io.meshdriving.app.data.Contact
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.data.RxEvent
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.service.AppController
import io.meshdriving.app.ui.components.Panel
import io.meshdriving.app.ui.components.Pill
import io.meshdriving.app.ui.components.SectionLabel
import io.meshdriving.app.ui.components.TypeBadge
import io.meshdriving.app.ui.components.rssiColor
import io.meshdriving.app.ui.components.snrColor
import io.meshdriving.app.ui.components.typeColor
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private data class RxCluster(val lat: Double, val lon: Double, val count: Int, val avgSnr: Double)

private class MapHolder {
    var map: MapView? = null
    var onCameraMoved: (() -> Unit)? = null
}

@Composable
fun MapScreen(
    controller: AppController,
    onOpenNode: (String) -> Unit,
    onTrace: (Contact) -> Unit,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val contacts by controller.repo.contacts.collectAsStateWithLifecycle()
    val nodeViews by controller.repo.nodeViews.collectAsStateWithLifecycle()
    val recentEvents by controller.repo.recentEvents.collectAsStateWithLifecycle()
    val currentNode by controller.currentUplinkNode.collectAsStateWithLifecycle()
    val uplink by controller.uplink.collectAsStateWithLifecycle()
    val fix by controller.location.fix.collectAsStateWithLifecycle()
    val gpsEnabled by controller.location.gpsEnabled.collectAsStateWithLifecycle()
    val clock by controller.clock.collectAsStateWithLifecycle()
    val mapFollow by controller.settings.mapFollow.collectAsStateWithLifecycle()
    val cloudStatus by controller.repo.cloudStatus.collectAsStateWithLifecycle()

    val holder = remember { MapHolder() }
    var mapReady by remember { mutableStateOf(false) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var selectedCloudKey by remember { mutableStateOf<String?>(null) }
    var cloudCompanions by remember { mutableStateOf<List<CloudNode>>(emptyList()) }
    var cameraReloadKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val debounceJob = remember { arrayOfNulls<Job>(1) }
    val onCameraMoved: () -> Unit = remember {
        {
            debounceJob[0]?.cancel()
            debounceJob[0] = scope.launch {
                delay(300)
                cameraReloadKey++
            }
        }
    }

    // One-time osmdroid configuration (tile cache in app storage; no external permissions).
    remember {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "MeshDriving/1.0 (Android)"
        cfg.osmdroidBasePath = File(ctx.filesDir, "osmdroid")
        cfg.osmdroidTileCache = File(ctx.cacheDir, "osmdroid-tiles")
        true
    }

    val uplinkPubkey = currentNode?.pubkey ?: uplink.current?.key
    val viewsByKey = remember(nodeViews) { nodeViews.associateBy { it.key } }
    val locatedContacts = remember(contacts) { contacts.filter { it.lat != null && it.lon != null } }
    val contactPubkeys = remember(contacts) { contacts.map { it.pubkey }.toHashSet() }

    // Aggregate geo-tagged observations into small clusters so the map stays readable.
    val clusters = remember(recentEvents) {
        recentEvents.filter { it.lat != null && it.lon != null }
            .groupBy { Pair((it.lat!! * 500).roundToInt(), (it.lon!! * 500).roundToInt()) }
            .map { (_, list) ->
                RxCluster(
                    lat = list.map { it.lat!! }.average(),
                    lon = list.map { it.lon!! }.average(),
                    count = list.size,
                    avgSnr = list.map { it.snr }.average(),
                )
            }
            .sortedByDescending { it.count }
            .take(140)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                val mv = MapView(c)
                mv.setTileSource(TileSourceFactory.MAPNIK)
                mv.setMultiTouchControls(true)
                mv.setTilesScaledToDpi(true)
                mv.zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                mv.minZoomLevel = 2.0
                mv.maxZoomLevel = 19.0
                val savedLat = controller.settings.mapCenterLat.value
                val savedLon = controller.settings.mapCenterLon.value
                val savedZoom = controller.settings.mapZoom.value
                val f = controller.location.fix.value
                val mapController = mv.controller
                if (savedZoom > 2.5 && !(savedLat == 0.0 && savedLon == 0.0)) {
                    mapController.setZoom(savedZoom)
                    mapController.setCenter(GeoPoint(savedLat, savedLon))
                } else if (f != null) {
                    mapController.setZoom(14.0)
                    mapController.setCenter(GeoPoint(f.lat, f.lon))
                } else {
                    mapController.setZoom(2.5)
                    mapController.setCenter(GeoPoint(20.0, 0.0))
                }
                holder.map = mv
                mv.addMapListener(object : MapListener {
                    override fun onScroll(event: ScrollEvent?): Boolean {
                        holder.onCameraMoved?.invoke()
                        return false
                    }

                    override fun onZoom(event: ZoomEvent?): Boolean {
                        holder.onCameraMoved?.invoke()
                        return false
                    }
                })
                holder.onCameraMoved = onCameraMoved
                mapReady = true
                mv
            },
        )

        // Load companion (chat node) entries from the cached online directory that fall inside the viewport.
        LaunchedEffect(mapReady, cloudStatus.count, cameraReloadKey) {
            val map = holder.map
            if (!mapReady || map == null || cloudStatus.count <= 0) {
                cloudCompanions = emptyList()
                return@LaunchedEffect
            }
            val bb = map.boundingBox ?: return@LaunchedEffect
            cloudCompanions = withContext(Dispatchers.IO) {
                controller.repo.cloudCompanionsInBounds(bb.latSouth, bb.lonWest, bb.latNorth, bb.lonEast, 160)
            }
        }

        // Draw overlays whenever the underlying data changes.
        LaunchedEffect(mapReady, locatedContacts, viewsByKey, uplinkPubkey, fix?.lat, fix?.lon, clusters, selectedKey, cloudCompanions, selectedCloudKey, contactPubkeys) {
            val map = holder.map ?: return@LaunchedEffect
            if (!mapReady) return@LaunchedEffect
            val overlays = map.overlays
            overlays.clear()

            // 1. Geo-tagged RF observations (small dots, coloured by SNR)
            clusters.forEach { c ->
                val m = Marker(map)
                m.position = GeoPoint(c.lat, c.lon)
                m.icon = dotIcon(ctx, snrColor(c.avgSnr).copy(alpha = 0.72f).toArgb(), if (c.count > 3) 11 else 8)
                m.setAnchor(0.5f, 0.5f)
                m.id = "rx"
                m.setOnMarkerClickListener { _, _ -> true }
                overlays.add(m)
            }

            // 2. Located contacts (repeaters, rooms, chat, sensors)
            locatedContacts.forEach { c ->
                val lat = c.lat ?: return@forEach
                val lon = c.lon ?: return@forEach
                val isUplink = c.pubkey == uplinkPubkey
                val isSelected = c.pubkey == selectedKey
                val seen = viewsByKey[c.pubkey] != null || viewsByKey.values.any { it.pubkey == c.pubkey }
                val m = Marker(map)
                m.position = GeoPoint(lat, lon)
                val base = typeColor(c.type)
                val fill = if (seen || c.isRelay) base else base.copy(alpha = 0.55f)
                val diamond = c.type == AdvType.REPEATER || c.type == AdvType.ROOM
                val ring: Color? = when {
                    isSelected -> Pal.Text
                    isUplink -> Pal.Accent
                    else -> Pal.Bg
                }
                val ringWidth = if (isSelected || isUplink) 3.5f else 2f
                val size = when {
                    isUplink -> 21
                    isSelected -> 19
                    c.isRelay -> 16
                    else -> 12
                }
                m.icon = shapeIcon(ctx, fill.toArgb(), diamond, size, ring?.toArgb(), ringWidth)
                m.setAnchor(0.5f, 0.5f)
                m.id = c.pubkey
                m.title = c.name
                m.setOnMarkerClickListener { marker, _ ->
                    selectedKey = marker.id
                    selectedCloudKey = null
                    true
                }
                overlays.add(m)
            }

            // 3. Companions (chat nodes) known from the optional online directory, limited to the viewport
            cloudCompanions.forEach { cn ->
                if (cn.pubkey in contactPubkeys) return@forEach
                val lat = cn.lat ?: return@forEach
                val lon = cn.lon ?: return@forEach
                val isSelected = selectedCloudKey == cn.pubkey
                val m = Marker(map)
                m.position = GeoPoint(lat, lon)
                val ring = if (isSelected) Pal.Text else Pal.Bg
                m.icon = shapeIcon(
                    ctx,
                    Pal.Good.copy(alpha = if (isSelected) 0.9f else 0.55f).toArgb(),
                    diamond = false,
                    sizeDp = if (isSelected) 14 else 10,
                    ring = ring.toArgb(),
                    ringWidthDp = if (isSelected) 3f else 1.5f,
                )
                m.setAnchor(0.5f, 0.5f)
                m.id = "cloud:${cn.pubkey}"
                m.title = cn.name
                m.setOnMarkerClickListener { marker, _ ->
                    selectedCloudKey = marker.id.removePrefix("cloud:")
                    selectedKey = null
                    true
                }
                overlays.add(m)
            }

            // 4. My position
            val f = fix
            if (f != null) {
                val m = Marker(map)
                m.position = GeoPoint(f.lat, f.lon)
                m.icon = shapeIcon(ctx, Pal.Info.toArgb(), false, 15, AColor.WHITE, 3.5f)
                m.setAnchor(0.5f, 0.5f)
                m.id = "me"
                m.setOnMarkerClickListener { _, _ -> true }
                overlays.add(m)
            }
            map.invalidate()
        }

        // Follow mode camera
        LaunchedEffect(fix?.lat, fix?.lon, mapFollow) {
            val map = holder.map ?: return@LaunchedEffect
            val f = fix
            if (mapFollow && f != null) {
                if (map.zoomLevelDouble < 12.0) map.controller.setZoom(15.0)
                map.controller.animateTo(GeoPoint(f.lat, f.lon))
            }
        }

        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> holder.map?.onResume()
                    Lifecycle.Event.ON_PAUSE -> {
                        holder.map?.onPause()
                        holder.map?.let { m ->
                            val c = m.mapCenter
                            controller.settings.setMapCamera(c.latitude, c.longitude, m.zoomLevelDouble)
                        }
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                holder.map?.onDetach()
                holder.map = null
            }
        }

        // ------------------------------------------------------ Top overlays
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Panel(padding = 10.dp, color = Pal.Surface.copy(alpha = 0.94f)) {
                SectionLabel("MAP LAYERS", color = Pal.Dim)
                Spacer(Modifier.height(6.dp))
                LegendRow(Pal.Accent, "Repeater")
                LegendRow(Pal.Info, "Room server")
                LegendRow(Pal.Good, "Companion / chat node")
                LegendRow(Pal.Good.copy(alpha = 0.55f), "Companion (directory)", dot = true)
                LegendRow(Pal.Poor, "Weak observation", dot = true)
                LegendRow(Pal.Good, "Strong observation", dot = true)
                LegendRow(Pal.Info, "You", ring = true)
            }
            val locatedCount = locatedContacts.size
            val noGeo = locatedCount == 0 && fix == null && cloudCompanions.isEmpty()
            if (noGeo) {
                Panel(padding = 12.dp, color = Pal.Elevated, borderColor = Pal.OutlineSoft, modifier = Modifier.width(236.dp)) {
                    Text("No located nodes yet", style = T.Heading.copy(fontSize = 14.sp))
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Repeaters, room servers and companions with GPS coordinates in their adverts — or from the online directory — appear here as diamonds and circles. Start a drive to plot observations.",
                        style = T.Caption.copy(fontSize = 11.5.sp),
                    )
                }
            } else if (!gpsEnabled && fix == null) {
                Panel(padding = 10.dp, color = Pal.Accent.copy(alpha = 0.10f), borderColor = Pal.Accent.copy(alpha = 0.35f), modifier = Modifier.width(210.dp)) {
                    Text("Turn on phone location to see your position and plot observations.", style = T.Caption.copy(color = Pal.Text, fontSize = 11.5.sp))
                }
            }
        }

        // Right-side map controls
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapControlButton(
                icon = Icons.Rounded.MyLocation,
                active = mapFollow,
                contentDescription = "Follow my position",
                onClick = {
                    val next = !mapFollow
                    controller.settings.setMapFollow(next)
                    if (next) {
                        val f = controller.location.fix.value
                        if (f != null) holder.map?.controller?.animateTo(GeoPoint(f.lat, f.lon))
                    }
                },
            )
            MapControlButton(
                icon = Icons.Rounded.ZoomOutMap,
                active = false,
                contentDescription = "Fit all nodes",
                onClick = {
                    val map = holder.map ?: return@MapControlButton
                    val pts = ArrayList<GeoPoint>()
                    locatedContacts.forEach { c -> c.lat?.let { la -> c.lon?.let { lo -> pts.add(GeoPoint(la, lo)) } } }
                    fix?.let { pts.add(GeoPoint(it.lat, it.lon)) }
                    if (pts.size == 1) {
                        map.controller.setZoom(15.0)
                        map.controller.setCenter(pts[0])
                    } else if (pts.size > 1) {
                        var north = -90.0
                        var south = 90.0
                        var east = -180.0
                        var west = 180.0
                        pts.forEach { p ->
                            if (p.latitude > north) north = p.latitude
                            if (p.latitude < south) south = p.latitude
                            if (p.longitude > east) east = p.longitude
                            if (p.longitude < west) west = p.longitude
                        }
                        val bb = BoundingBox(north + 0.002, east + 0.002, south - 0.002, west - 0.002)
                        map.zoomToBoundingBox(bb, true)
                    }
                },
            )
            val upContact = locatedContacts.firstOrNull { it.pubkey == uplinkPubkey }
            if (upContact != null) {
                MapControlButton(
                    icon = Icons.Rounded.CellTower,
                    active = true,
                    contentDescription = "Center on likely last-hop repeater",
                    onClick = {
                        val map = holder.map ?: return@MapControlButton
                        upContact.lat?.let { la ->
                            upContact.lon?.let { lo ->
                                if (map.zoomLevelDouble < 11.0) map.controller.setZoom(14.0)
                                map.controller.animateTo(GeoPoint(la, lo))
                            }
                        }
                    },
                )
            }
        }

        // Attribution
        Text(
            "© OpenStreetMap contributors",
            style = T.MonoSmall.copy(fontSize = 9.5.sp, color = Pal.Muted),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Pal.Bg.copy(alpha = 0.7f))
                .padding(horizontal = 5.dp, vertical = 2.dp),
        )

        // Selected node card
        val sel = selectedKey
        if (sel != null) {
            val contact = locatedContacts.firstOrNull { it.pubkey == sel }
            val view = viewsByKey[sel] ?: viewsByKey.values.firstOrNull { it.pubkey == sel }
            if (contact != null) {
                SelectedNodeCard(
                    contact = contact,
                    view = view,
                    clock = clock,
                    isLastHop = contact.pubkey == uplinkPubkey,
                    onClose = { selectedKey = null },
                    onDetails = { view?.let { onOpenNode(it.key) } },
                    onTrace = { onTrace(contact) },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                )
            }
        }
        val selCloud = selectedCloudKey
        if (selCloud != null && sel == null) {
            val cn = cloudCompanions.firstOrNull { it.pubkey == selCloud }
            if (cn != null) {
                SelectedCloudCard(
                    node = cn,
                    clock = clock,
                    onClose = { selectedCloudKey = null },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun LegendRow(color: Color, label: String, dot: Boolean = false, ring: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.5.dp)) {
        if (ring) {
            Box(
                modifier = Modifier.size(10.dp).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            }
        } else if (dot) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(color.copy(alpha = 0.8f)))
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(color),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(label, style = T.Caption.copy(fontSize = 11.sp, color = Pal.Text))
    }
}

@Composable
private fun MapControlButton(icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, contentDescription: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .background(if (active) Pal.Accent else Pal.Surface.copy(alpha = 0.95f))
            .border(1.dp, if (active) Pal.Accent else Pal.Outline, shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = if (active) Pal.OnAccent else Pal.Text, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SelectedNodeCard(
    contact: Contact,
    view: NodeView?,
    clock: Long,
    isLastHop: Boolean,
    onClose: () -> Unit,
    onDetails: () -> Unit,
    onTrace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier = modifier.fillMaxWidth(), color = Pal.Elevated, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(contact.type)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(contact.name, style = T.Heading.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("#${contact.pubkey.take(8).uppercase()} · ${Fmt.coord(contact.lat, contact.lon)}", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Muted), maxLines = 1)
            }
            if (isLastHop) Pill("LAST HOP", Pal.Accent)
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier.size(30.dp).clip(CircleShape).clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) { Text("✕", style = T.Body.copy(color = Pal.Muted, fontSize = 14.sp)) }
        }
        Spacer(Modifier.height(8.dp))
        if (view != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SNR ${Fmt.snr(view.stat.lastSnr)}", style = T.MonoSmall.copy(fontSize = 12.sp, color = snrColor(view.stat.lastSnr), fontWeight = FontWeight.SemiBold))
                Text("RSSI ${view.stat.lastRssi} dBm", style = T.MonoSmall.copy(fontSize = 12.sp, color = rssiColor(view.stat.lastRssi), fontWeight = FontWeight.SemiBold))
                Text("last seen ${Fmt.relative(view.stat.lastSeen, clock)}", style = T.MonoSmall.copy(fontSize = 11.5.sp, color = Pal.Muted))
            }
        } else {
            Text("Not heard yet in this session — location comes from its advert or the directory.", style = T.Caption.copy(fontSize = 12.sp))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (view != null) MiniAction("DETAILS", Pal.Text, onClick = onDetails)
            if (contact.isRelay) MiniAction("TRACE", Pal.Accent, onClick = onTrace)
        }
    }
}

@Composable
private fun SelectedCloudCard(
    node: CloudNode,
    clock: Long,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier = modifier.fillMaxWidth(), color = Pal.Elevated, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(node.type)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(node.name.ifBlank { "Unnamed companion" }, style = T.Heading.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("#${node.pubkey.take(8).uppercase()} · ${Fmt.coord(node.lat, node.lon)}", style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Muted), maxLines = 1)
            }
            Box(
                modifier = Modifier.size(30.dp).clip(CircleShape).clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) { Text("✕", style = T.Body.copy(color = Pal.Muted, fontSize = 14.sp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (node.lastAdvert > 0) "Companion from the online directory · last advert ${Fmt.relative(node.lastAdvert, clock)} · not heard by this companion yet."
            else "Companion from the online directory · not heard by this companion yet.",
            style = T.Caption.copy(fontSize = 12.sp),
        )
    }
}

// ---------------------------------------------------------------------------
// Marker icons (bitmaps drawn at runtime; no asset files needed)
// ---------------------------------------------------------------------------

private fun shapeIcon(ctx: Context, fill: Int, diamond: Boolean, sizeDp: Int, ring: Int?, ringWidthDp: Float): Drawable {
    val d = ctx.resources.displayMetrics.density
    val r = sizeDp * d / 2f
    val ringPad = if (ring != null) (ringWidthDp + 1.5f) * d else 1.5f * d
    val total = ((r + ringPad) * 2f).toInt().coerceAtLeast(8)
    val bmp = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = total / 2f
    val cy = total / 2f
    fun path(radius: Float): Path = Path().apply {
        if (diamond) {
            moveTo(cx, cy - radius)
            lineTo(cx + radius, cy)
            lineTo(cx, cy + radius)
            lineTo(cx - radius, cy)
            close()
        } else {
            addCircle(cx, cy, radius, Path.Direction.CW)
        }
    }
    if (ring != null) {
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ring; style = Paint.Style.FILL }
        c.drawPath(path(r + ringWidthDp * d), ringPaint)
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
    c.drawPath(path(r), fillPaint)
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC0B1014.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * d
    }
    c.drawPath(path((r - 0.7f * d).coerceAtLeast(1f)), strokePaint)
    return BitmapDrawable(ctx.resources, bmp)
}

private fun dotIcon(ctx: Context, fill: Int, sizeDp: Int): Drawable {
    val d = ctx.resources.displayMetrics.density
    val r = sizeDp * d / 2f
    val total = (r * 2f).toInt().coerceAtLeast(6)
    val bmp = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
    c.drawCircle(total / 2f, total / 2f, r - 0.5f * d, paint)
    return BitmapDrawable(ctx.resources, bmp)
}
