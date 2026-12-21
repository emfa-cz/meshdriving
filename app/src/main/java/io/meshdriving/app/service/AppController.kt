package io.meshdriving.app.service

import android.app.Application
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.ble.BlePermissions
import io.meshdriving.app.ble.BleScanner
import io.meshdriving.app.ble.MeshCoreGatt
import io.meshdriving.app.ble.ScannedDevice
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.core.Hex
import io.meshdriving.app.data.Contact
import io.meshdriving.app.data.Db
import io.meshdriving.app.data.HandoverRecord
import io.meshdriving.app.data.NodeView
import io.meshdriving.app.data.Repository
import io.meshdriving.app.data.Settings
import io.meshdriving.app.data.resolveUplinkNode
import io.meshdriving.app.domain.CarrierObservation
import io.meshdriving.app.domain.ChannelLoad
import io.meshdriving.app.domain.ChannelLoadEngine
import io.meshdriving.app.domain.HandoverDetector
import io.meshdriving.app.domain.LinkHealth
import io.meshdriving.app.domain.LinkHealthEngine
import io.meshdriving.app.domain.UplinkEngine
import io.meshdriving.app.domain.UplinkEvaluation
import io.meshdriving.app.protocol.BatteryPayload
import io.meshdriving.app.protocol.ContactPayload
import io.meshdriving.app.protocol.DeviceInfoPayload
import io.meshdriving.app.protocol.ErrCode
import io.meshdriving.app.protocol.Frames
import io.meshdriving.app.protocol.Incoming
import io.meshdriving.app.protocol.MeshPacket
import io.meshdriving.app.protocol.PayloadType
import io.meshdriving.app.protocol.RouteType
import io.meshdriving.app.protocol.SelfInfoPayload
import io.meshdriving.app.protocol.TracePath
import io.meshdriving.app.protocol.TracePayload
import io.meshdriving.app.protocol.PathDiscoveryPayload
import io.meshdriving.app.data.TraceRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.random.Random

data class TraceRun(val targetKey: String, val targetName: String, val step: String)

data class ToolMessage(val id: Long, val text: String, val isError: Boolean)

/**
 * Application-scoped orchestrator: BLE session, companion protocol state machine,
 * RX processing, uplink inference, active tools (trace / path discovery) and GPS.
 */
class AppController(private val app: Application) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app)
    val db = Db(app)
    val repo = Repository(db, settings, scope)
    val gatt = MeshCoreGatt(app, scope)
    val scanner = BleScanner(app)
    val location = LocationTracker(app)

    // ---- BLE state -------------------------------------------------------
    val bleState: StateFlow<BleConnectionState> = gatt.state
    val linkRssi: StateFlow<Int?> = gatt.linkRssi

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _scanResults = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val scanResults: StateFlow<List<ScannedDevice>> = _scanResults
    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError
    private var scanJob: Job? = null

    // ---- Companion info --------------------------------------------------
    val selfInfo = MutableStateFlow<SelfInfoPayload?>(null)
    val deviceInfo = MutableStateFlow<DeviceInfoPayload?>(null)
    val battery = MutableStateFlow<BatteryPayload?>(null)
    val initStep = MutableStateFlow<String?>(null)
    val ready = MutableStateFlow(false)
    val lastSyncAt = MutableStateFlow(0L)
    val lastRefreshAt = MutableStateFlow(0L)
    val lastError = MutableStateFlow<String?>(null)

    // ---- Live RF ---------------------------------------------------------
    val clock = MutableStateFlow(System.currentTimeMillis())
    private val _lastRxTs = MutableStateFlow(0L)
    val lastRxTs: StateFlow<Long> = _lastRxTs
    private val _sessionPackets = MutableStateFlow(0)
    val sessionPackets: StateFlow<Int> = _sessionPackets

    val uplink: StateFlow<UplinkEvaluation> =
        combine(repo.recentEvents, settings.uplinkWindowSec, clock) { events, window, now ->
            val observations = ArrayList<CarrierObservation>(events.size)
            for (e in events) {
                // Only flooded packets with at least one hop carry a delivering repeater.
                if (e.hops < 1 || !RouteType.isFlood(e.routeType) || e.payloadType == PayloadType.TRACE) continue
                val w = UplinkEngine.weightFor(e.payloadType)
                if (w <= 0.0) continue
                observations.add(CarrierObservation(e.ts, e.nodeKey, w, e.snr, e.rssi))
            }
            UplinkEngine.evaluate(observations, now, window)
        }.stateIn(scope, SharingStarted.Eagerly, UplinkEvaluation(null, emptyList(), 0, null, 120_000))

    val currentUplinkNode: StateFlow<NodeView?> =
        combine(uplink, repo.nodeViews) { u, views -> resolveUplinkNode(u.current?.key, views) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    val linkHealth: StateFlow<LinkHealth> =
        combine(uplink, clock) { u, now -> LinkHealthEngine.evaluate(u, now) }
            .stateIn(scope, SharingStarted.Eagerly, LinkHealthEngine.evaluate(UplinkEvaluation(null, emptyList(), 0, null, 120_000), 0L))

    val channelLoad: StateFlow<ChannelLoad?> =
        combine(repo.recentEvents, selfInfo, clock) { events, si, now ->
            if (si == null) null
            else ChannelLoadEngine.evaluate(events, now, 60, si.spreadFactor, si.radioBandwidthHz, si.codingRate)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private val handoverDetector = HandoverDetector(minStableMs = 5_000L)

    // ---- Tools -----------------------------------------------------------
    val traceRunning = MutableStateFlow<TraceRun?>(null)
    val discoveryRunning = MutableStateFlow<TraceRun?>(null)
    val lastTrace = MutableStateFlow<TraceRecord?>(null)
    val lastTraceError = MutableStateFlow<String?>(null)
    private val _toolMessage = MutableStateFlow<ToolMessage?>(null)
    val toolMessage: StateFlow<ToolMessage?> = _toolMessage
    private var messageCounter = 0L
    private val _lastAutoTraceAt = MutableStateFlow(0L)
    val lastAutoTraceAt: StateFlow<Long> = _lastAutoTraceAt

    private val pendingTraces = HashMap<Long, CompletableDeferred<TracePayload>>()
    private var pendingAck: CompletableDeferred<Incoming>? = null
    private var pendingContacts: CompletableDeferred<Boolean>? = null
    private var pendingDiscovery: CompletableDeferred<PathDiscoveryPayload>? = null
    private var pendingDiscoveryPubkey: String? = null
    private var tempContacts = ArrayList<Contact>()
    private val protocolMutex = Mutex()

    private var autoTraceJob: Job? = null
    private var refreshJob: Job? = null
    private var batteryJob: Job? = null
    private var locationStarted = false
    private var started = false

    val shouldRunForeground: StateFlow<Boolean> =
        combine(bleState, repo.activeDrive) { s, d -> s is BleConnectionState.Connected || d != null }
            .stateIn(scope, SharingStarted.Eagerly, false)

    // ---------------------------------------------------------------------
    // Startup
    // ---------------------------------------------------------------------

    fun start() {
        if (started) return
        started = true
        scope.launch {
            repo.init()
            ensureLocation()
        }
        // Tick on Default so UI age labels stay fresh even if the main thread is busy.
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                clock.value = System.currentTimeMillis()
                delay(1_000)
            }
        }
        scope.launch {
            gatt.frames.collect { frame ->
                try {
                    processFrame(frame)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // One bad frame or storage hiccup must not kill live RX processing.
                    lastError.value = "Frame processing error: ${e.message ?: "unknown"}"
                }
            }
        }
        scope.launch {
            gatt.state.collect { st ->
                when (st) {
                    is BleConnectionState.Connected -> {
                        lastError.value = null
                        launchInit()
                    }
                    is BleConnectionState.Failed -> {
                        ready.value = false
                        initStep.value = null
                        lastError.value = st.message
                        pendingContacts?.complete(false)
                        pendingContacts = null
                    }
                    else -> {
                        if (st is BleConnectionState.Disconnected) {
                            ready.value = false
                            initStep.value = null
                            pendingContacts?.complete(false)
                            pendingContacts = null
                        }
                    }
                }
            }
        }
        scope.launch { settings.autoTraceSec.collect { restartAutoTraceLoop() } }
        scope.launch { settings.refreshIntervalSec.collect { restartRefreshLoop() } }
        scope.launch {
            combine(uplink, repo.nodeViews, clock) { u, views, now -> Triple(u, views, now) }
                .collect { (u, views, now) -> trackHandover(u, views, now) }
        }
        batteryJob = scope.launch {
            while (isActive) {
                delay(60_000)
                if (bleState.value is BleConnectionState.Connected && ready.value && protocolMutex.tryLock()) {
                    try {
                        gatt.write(Frames.getBattAndStorage())
                        gatt.readRssiNow()
                    } finally {
                        protocolMutex.unlock()
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // BLE scan & connect
    // ---------------------------------------------------------------------

    fun startScan() {
        if (!BlePermissions.hasBlePermissions(app)) {
            _scanError.value = "Bluetooth permission is required to scan"
            return
        }
        if (_scanning.value) return
        _scanResults.value = emptyList()
        _scanError.value = null
        _scanning.value = true
        scanJob?.cancel()
        scanJob = scope.launch {
            try {
                scanner.scan().collect { _scanResults.value = it }
            } catch (e: Exception) {
                _scanError.value = e.message ?: "Scan failed"
            } finally {
                _scanning.value = false
            }
        }
        scope.launch {
            delay(15_000)
            if (_scanning.value) stopScan()
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        _scanning.value = false
    }

    fun connect(address: String, name: String?) {
        stopScan()
        settings.setLastDevice(address, name)
        lastError.value = null
        gatt.connect(address, name)
    }

    fun reconnectLast() {
        val address = settings.lastDeviceAddress.value ?: return
        connect(address, settings.lastDeviceName.value)
    }

    fun disconnect() {
        gatt.disconnect()
    }

    // ---------------------------------------------------------------------
    // Frame processing
    // ---------------------------------------------------------------------

    private suspend fun processFrame(frame: ByteArray) {
        when (val msg = Frames.parse(frame)) {
            is Incoming.Ok -> {
                pendingAck?.complete(msg)
                pendingAck = null
            }
            is Incoming.Error -> {
                val text = ErrCode.name(msg.code)
                lastError.value = text
                pendingAck?.complete(msg)
                pendingAck = null
            }
            is Incoming.ContactsStart -> tempContacts = ArrayList()
            is Incoming.Contact -> tempContacts.add(msg.payload.toSyncedContact())
            is Incoming.EndOfContacts -> {
                val list = tempContacts
                tempContacts = ArrayList()
                repo.applyContactSync(list)
                lastSyncAt.value = System.currentTimeMillis()
                lastRefreshAt.value = lastSyncAt.value
                pendingContacts?.complete(true)
                pendingContacts = null
            }
            is Incoming.SelfInfo -> selfInfo.value = msg.info
            is Incoming.DeviceInfo -> deviceInfo.value = msg.info
            is Incoming.Battery -> battery.value = msg.info
            is Incoming.Sent -> {
                pendingAck?.complete(msg)
                pendingAck = null
            }
            is Incoming.Trace -> {
                pendingTraces.remove(msg.trace.tag)?.complete(msg.trace)
            }
            is Incoming.PathDiscovery -> {
                val expected = pendingDiscoveryPubkey
                val pending = pendingDiscovery
                if (pending != null && expected != null && expected.startsWith(msg.discovery.prefixHex, ignoreCase = true)) {
                    pendingDiscovery = null
                    pendingDiscoveryPubkey = null
                    pending.complete(msg.discovery)
                }
            }
            is Incoming.NewAdvert -> repo.onAdvertContact(msg.contact)
            is Incoming.RxLog -> handleRxLog(msg)
            is Incoming.Raw -> Unit
        }
    }

    private suspend fun handleRxLog(msg: Incoming.RxLog) {
        val now = System.currentTimeMillis()
        _lastRxTs.value = now
        val packet = MeshPacket.parse(msg.raw) ?: return
        _sessionPackets.value = _sessionPackets.value + 1
        val fix = location.fix.value
        repo.recordRx(now, msg.snr, msg.rssi, packet, fix?.lat, fix?.lon, fix?.speedMps)
    }

    private fun ContactPayload.toSyncedContact(): Contact = Contact(
        pubkey = pubkey,
        type = type,
        flags = flags,
        outPathLenByte = outPathLenByte,
        outPath = outPath,
        name = name.ifBlank { "Node ${pubkey.take(4).uppercase(Locale.US)}" },
        lastAdvert = lastAdvert,
        lat = lat,
        lon = lon,
        lastModified = lastModified,
        source = "contact",
    )

    // ---------------------------------------------------------------------
    // Session initialization
    // ---------------------------------------------------------------------

    private fun launchInit() {
        scope.launch {
            protocolMutex.withLock { initLocked() }
        }
    }

    private suspend fun initLocked() {
        if (bleState.value !is BleConnectionState.Connected) return
        ready.value = false
        try {
            initStep.value = "Starting session…"
            gatt.write(Frames.appStart("MeshDriving"))
            delay(80)
            initStep.value = "Querying companion…"
            gatt.write(Frames.deviceQuery())
            delay(80)
            gatt.write(Frames.setDeviceTime(System.currentTimeMillis() / 1000))
            delay(50)
            gatt.write(Frames.getBattAndStorage())
            delay(50)
            initStep.value = "Syncing contacts…"
            syncContactsLocked()
            if (bleState.value !is BleConnectionState.Connected) return
            if (settings.autoRecord.value && repo.activeDrive.value == null) {
                repo.startDrive()
            }
            ready.value = true
            initStep.value = null
            repo.pruneOldEvents()
            gatt.readRssiNow()
        } catch (e: Exception) {
            initStep.value = null
            lastError.value = "Initialization error: ${e.message ?: "unknown"}"
        }
    }

    private suspend fun syncContactsLocked(): Boolean {
        if (bleState.value !is BleConnectionState.Connected) return false
        tempContacts = ArrayList()
        val deferred = CompletableDeferred<Boolean>()
        pendingContacts = deferred
        val ok = gatt.write(Frames.getContacts())
        if (!ok) {
            pendingContacts = null
            return false
        }
        val done = withTimeoutOrNull(45_000) { deferred.await() } ?: false
        if (pendingContacts === deferred) pendingContacts = null
        return done
    }

    /** Re-syncs contacts from the companion (the "Refresh" action and auto-refresh timer). */
    suspend fun refreshContacts(manual: Boolean = true): Boolean {
        if (bleState.value !is BleConnectionState.Connected || !ready.value) {
            if (manual) postMessage("Connect a companion first", true)
            return false
        }
        val ok = protocolMutex.withLock { syncContactsLocked() }
        if (ok) {
            lastRefreshAt.value = System.currentTimeMillis()
            if (manual) postMessage("Contacts refreshed from companion", false)
        } else if (manual) {
            postMessage("Contact refresh timed out", true)
        }
        return ok
    }

    // ---------------------------------------------------------------------
    // Roaming / handover tracking
    // ---------------------------------------------------------------------

    private suspend fun trackHandover(uplinkEval: UplinkEvaluation, views: List<NodeView>, now: Long) {
        val top = uplinkEval.current
        val toNode = resolveUplinkNode(top?.key, views)
        val toKey = toNode?.key ?: top?.key
        // If an unresolved hash became a known contact, keep the same identity without logging a roam.
        val active = handoverDetector.currentKey()
        if (active != null && active != toKey) {
            val resolvedActive = resolveUplinkNode(active, views)?.key
            if (resolvedActive != null && resolvedActive == toKey) {
                handoverDetector.rebind(active, toKey)
            }
        }
        val event = handoverDetector.observe(toKey, top?.lastSnr, top?.share, now) ?: return
        val fromNode = resolveUplinkNode(event.fromKey, views)
        val fromName = fromNode?.name ?: nameForHandover(event.fromKey, views)
        val toName = toNode?.name ?: nameForHandover(event.toKey, views)
        val fix = location.fix.value
        repo.addHandover(
            HandoverRecord(
                id = 0,
                ts = now,
                fromKey = event.fromKey,
                fromName = fromName,
                fromSnr = event.fromSnr,
                fromShare = event.fromShare,
                toKey = event.toKey,
                toName = toName,
                toSnr = event.toSnr,
                toShare = event.toShare,
                lat = fix?.lat,
                lon = fix?.lon,
                speedMps = fix?.speedMps,
            )
        )
    }

    private fun nameForHandover(key: String, views: List<NodeView>): String {
        views.firstOrNull { it.key == key }?.let { return it.name }
        val prefix = key.removePrefix("h:").uppercase(Locale.US)
        return "Unknown #${prefix.take(8)}"
    }

    // ---------------------------------------------------------------------
    // Active tools: trace & path discovery
    // ---------------------------------------------------------------------

    private fun newTag(): Long {
        val v = Random.nextLong(1L, 0x1_0000_0000L)
        return v and 0xFFFF_FFFFL
    }

    suspend fun traceTo(contact: Contact, trigger: String = "manual"): TraceRecord? {
        if (bleState.value !is BleConnectionState.Connected || !ready.value) {
            lastTrace.value = null
            lastTraceError.value = "Connect a companion first"
            postMessage("Connect a companion first", true)
            return null
        }
        return protocolMutex.withLock { traceLocked(contact, trigger) }
    }

    private suspend fun traceLocked(contact: Contact, trigger: String): TraceRecord? {
        if (bleState.value !is BleConnectionState.Connected) return null
        lastTrace.value = null
        lastTraceError.value = null
        val quiet = trigger == "auto"
        val fail: (String) -> TraceRecord? = { message ->
            lastTraceError.value = message
            if (!quiet) postMessage(message, true)
            null
        }
        val mode = deviceInfo.value?.pathHashMode ?: 0
        val plan = TracePath.plan(contact.pubkey, contact.outPathLenByte, contact.outPath, mode).getOrElse { e ->
            return fail("Cannot trace ${contact.name}: ${e.message}")
        }
        val tag = newTag()
        val auth = newTag()
        traceRunning.value = TraceRun(
            contact.pubkey, contact.name,
            if (plan.isDirect) "Direct trace" else "${plan.outHops} hop${if (plan.outHops == 1) "" else "s"} out · ${plan.entries.size} entries",
        )
        try {
            val traceDeferred = CompletableDeferred<TracePayload>()
            pendingTraces[tag] = traceDeferred
            val ackDeferred = CompletableDeferred<Incoming>()
            pendingAck = ackDeferred
            val sentOk = gatt.write(Frames.sendTracePath(tag, auth, plan.flags, plan.pathBytes))
            if (!sentOk) {
                pendingTraces.remove(tag)
                if (pendingAck === ackDeferred) pendingAck = null
                return fail("Send failed: ${gatt.lastWriteError ?: "BLE write error"}")
            }
            val ack = withTimeoutOrNull(3_000) { ackDeferred.await() }
            if (pendingAck === ackDeferred) pendingAck = null
            when (ack) {
                is Incoming.Error -> {
                    pendingTraces.remove(tag)
                    return fail("Companion rejected trace: ${ErrCode.name(ack.code)}")
                }
                null -> {
                    pendingTraces.remove(tag)
                    return fail("Companion did not acknowledge the trace command")
                }
                else -> Unit
            }
            val sent = ack as? Incoming.Sent
            val waitMs = (((sent?.timeoutMs ?: 6_000L) * 1.25).toLong() + 800L).coerceIn(3_000L, 40_000L)
            val payload = withTimeoutOrNull(waitMs) { traceDeferred.await() }
            pendingTraces.remove(tag)
            if (payload == null) {
                return fail("Trace to ${contact.name} timed out after ${waitMs / 1000}s — no route came back")
            }
            val fix = location.fix.value
            val targetIndex = plan.targetIndex.coerceIn(0, (payload.hashes.size - 1).coerceAtLeast(0))
            val record = TraceRecord(
                id = 0,
                ts = System.currentTimeMillis(),
                targetKey = contact.pubkey,
                targetName = contact.name,
                targetHash = plan.targetHash,
                flags = payload.flags,
                hashLen = payload.hashLen,
                entries = payload.hashes,
                snrs = payload.snrs,
                finalSnr = payload.finalSnr,
                targetIndex = targetIndex,
                success = true,
                note = trigger,
                lat = fix?.lat,
                lon = fix?.lon,
                speedMps = fix?.speedMps,
            )
            val saved = repo.addTrace(record)
            lastTrace.value = saved
            val targetSnr = saved.snrs.getOrNull(saved.targetIndex)
            if (!quiet) postMessage("Trace ${contact.name}: target ${Fmt.snr(targetSnr)} · back at companion ${Fmt.snr(saved.finalSnr)}", false)
            return saved
        } finally {
            traceRunning.value = null
        }
    }

    /**
     * Floods a path discovery request. On success the companion's returned out-path is
     * stored locally and, if [traceAfter] is set, a trace along the new route is run.
     */
    suspend fun discoverPath(contact: Contact, traceAfter: Boolean = true) {
        if (bleState.value !is BleConnectionState.Connected || !ready.value) {
            postMessage("Connect a companion first", true)
            return
        }
        var updated: Contact? = null
        protocolMutex.withLock {
            if (bleState.value !is BleConnectionState.Connected) return
            val pubkey = Hex.decodeOrNull(contact.pubkey)
            if (pubkey == null || pubkey.size != 32) {
                postMessage("Invalid public key for ${contact.name}", true)
                return
            }
            discoveryRunning.value = TraceRun(contact.pubkey, contact.name, "Flooding path discovery…")
            try {
                val deferred = CompletableDeferred<PathDiscoveryPayload>()
                pendingDiscovery = deferred
                pendingDiscoveryPubkey = contact.pubkey
                val ackDeferred = CompletableDeferred<Incoming>()
                pendingAck = ackDeferred
                val sentOk = gatt.write(Frames.sendPathDiscovery(pubkey))
                if (!sentOk) {
                    pendingDiscovery = null
                    pendingDiscoveryPubkey = null
                    if (pendingAck === ackDeferred) pendingAck = null
                    postMessage("Send failed: ${gatt.lastWriteError ?: "BLE write error"}", true)
                    return
                }
                val ack = withTimeoutOrNull(3_000) { ackDeferred.await() }
                if (pendingAck === ackDeferred) pendingAck = null
                if (ack is Incoming.Error) {
                    pendingDiscovery = null
                    pendingDiscoveryPubkey = null
                    postMessage("Companion rejected path discovery: ${ErrCode.name(ack.code)}", true)
                    return
                }
                val sent = ack as? Incoming.Sent
                val waitMs = (((sent?.timeoutMs ?: 10_000L) * 1.25).toLong() + 800L).coerceIn(4_000L, 45_000L)
                val result = withTimeoutOrNull(waitMs) { deferred.await() }
                if (pendingDiscovery === deferred) {
                    pendingDiscovery = null
                    pendingDiscoveryPubkey = null
                }
                if (result == null) {
                    postMessage("Path discovery to ${contact.name} timed out (no reply within ${waitMs / 1000}s)", true)
                    return
                }
                val hops = Frames.pathHopCountFromByte(result.outPathLenByte)
                repo.updateContactPath(contact.pubkey, result.outPathLenByte, result.outPath)
                updated = repo.contactsByPubkey.value[contact.pubkey]
                postMessage(
                    if (hops == 0) "Path to ${contact.name}: direct (no repeaters in between)"
                    else "Path to ${contact.name}: $hops hop${if (hops == 1) "" else "s"} discovered",
                    false,
                )
            } finally {
                discoveryRunning.value = null
            }
        }
        val c = updated
        if (traceAfter && c != null) {
            traceTo(c, trigger = "discovery")
        }
    }

    /** Clears the companion's stored route for a contact so it can be rediscovered. */
    suspend fun resetPath(contact: Contact) {
        if (bleState.value !is BleConnectionState.Connected || !ready.value) {
            postMessage("Connect a companion first", true)
            return
        }
        val pubkey = Hex.decodeOrNull(contact.pubkey) ?: return
        if (pubkey.size != 32) return
        protocolMutex.withLock {
            val ackDeferred = CompletableDeferred<Incoming>()
            pendingAck = ackDeferred
            val ok = gatt.write(Frames.resetPath(pubkey))
            if (!ok) {
                if (pendingAck === ackDeferred) pendingAck = null
                postMessage("Send failed: ${gatt.lastWriteError ?: "BLE write error"}", true)
                return
            }
            val ack = withTimeoutOrNull(3_000) { ackDeferred.await() }
            if (pendingAck === ackDeferred) pendingAck = null
            when (ack) {
                is Incoming.Ok -> {
                    repo.updateContactPath(contact.pubkey, 0xFF, "")
                    postMessage("Stored route to ${contact.name} cleared", false)
                }
                is Incoming.Error -> postMessage("Companion rejected reset: ${ErrCode.name(ack.code)}", true)
                else -> postMessage("No reply from companion", true)
            }
        }
    }

    private fun restartAutoTraceLoop() {
        autoTraceJob?.cancel()
        autoTraceJob = null
        val sec = settings.autoTraceSec.value
        if (sec <= 0) return
        autoTraceJob = scope.launch {
            while (isActive) {
                delay(sec * 1000L)
                if (bleState.value !is BleConnectionState.Connected || !ready.value) continue
                if (traceRunning.value != null || discoveryRunning.value != null) continue
                val node = currentUplinkNode.value ?: continue
                val contact = node.contact ?: continue
                if (!contact.isRelay) continue
                _lastAutoTraceAt.value = System.currentTimeMillis()
                traceTo(contact, trigger = "auto")
            }
        }
    }

    private fun restartRefreshLoop() {
        refreshJob?.cancel()
        refreshJob = null
        val sec = settings.refreshIntervalSec.value
        if (sec <= 0) return
        refreshJob = scope.launch {
            while (isActive) {
                delay(sec * 1000L)
                if (bleState.value is BleConnectionState.Connected && ready.value) {
                    refreshContacts(manual = false)
                    if (protocolMutex.tryLock()) {
                        try {
                            if (bleState.value is BleConnectionState.Connected && ready.value) {
                                gatt.write(Frames.getBattAndStorage())
                                gatt.readRssiNow()
                            }
                        } finally {
                            protocolMutex.unlock()
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // GPS & drive recording
    // ---------------------------------------------------------------------

    fun ensureLocation() {
        location.refreshEnabled()
        if (!location.hasPermission()) return
        locationStarted = true
        location.start { fix ->
            scope.launch { repo.onLocationFix(fix.ts, fix.lat, fix.lon, fix.speedMps) }
        }
    }

    fun startDrive() {
        ensureLocation()
        scope.launch {
            repo.startDrive()
            postMessage("Drive recording started", false)
        }
    }

    fun stopDrive() {
        scope.launch {
            repo.stopDrive()
            postMessage("Drive recording stopped", false)
        }
    }

    // ---------------------------------------------------------------------
    // Messages
    // ---------------------------------------------------------------------

    fun postMessage(text: String, isError: Boolean) {
        messageCounter++
        _toolMessage.value = ToolMessage(messageCounter, text, isError)
    }

    fun consumeMessage(id: Long) {
        if (_toolMessage.value?.id == id) _toolMessage.value = null
    }
}
