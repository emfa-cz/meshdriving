package io.meshdriving.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import io.meshdriving.app.protocol.BleUuids
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

sealed class BleConnectionState {
    data object Disconnected : BleConnectionState()
    data class Connecting(val address: String, val name: String?, val step: String) : BleConnectionState()
    data class Connected(val address: String, val name: String?, val mtu: Int) : BleConnectionState()
    data class Failed(val message: String) : BleConnectionState()

    val isConnected: Boolean get() = this is Connected
}

/**
 * Minimal native BLE GATT client for the MeshCore companion UART service.
 *
 * The companion firmware treats every BLE write as one complete frame and every
 * notification as one complete frame, so frames are never split or concatenated.
 * GATT operations are sequenced one at a time (connect -> bond -> discover ->
 * subscribe -> MTU) and writes are serialized through a mutex.
 */
@SuppressLint("MissingPermission")
class MeshCoreGatt(private val context: Context, scope: CoroutineScope) {

    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
    val state: StateFlow<BleConnectionState> = _state

    private val _frames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val frames: SharedFlow<ByteArray> = _frames

    private val _linkRssi = MutableStateFlow<Int?>(null)
    val linkRssi: StateFlow<Int?> = _linkRssi

    private val handler = Handler(Looper.getMainLooper())
    private val writeMutex = Mutex()
    private val lock = Any()

    private var gatt: BluetoothGatt? = null
    private var rxChar: BluetoothGattCharacteristic? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    private var mtu: Int = 23
    private var targetAddress: String? = null
    private var targetName: String? = null
    private var manualDisconnect = false
    private var setupStarted = false
    private var ready = false
    private var bondReceiverRegistered = false
    private var pendingAfterBond: (() -> Unit)? = null
    private var writeDeferred: CompletableDeferred<Boolean>? = null
    private var rssiPolling = false

    @Volatile
    var lastWriteError: String? = null
        private set

    private val serviceUuid: UUID = UUID.fromString(BleUuids.SERVICE)
    private val rxUuid: UUID = UUID.fromString(BleUuids.RX_WRITE)
    private val txUuid: UUID = UUID.fromString(BleUuids.TX_NOTIFY)
    private val cccdUuid: UUID = UUID.fromString(BleUuids.CCCD)

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            @Suppress("DEPRECATION")
            val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
            if (device == null || device.address != targetAddress) return
            handler.post {
                if (gatt == null) return@post
                when (bond) {
                    BluetoothDevice.BOND_BONDED -> {
                        val pending = pendingAfterBond
                        pendingAfterBond = null
                        if (pending != null) pending() else if (!setupStarted) discoverServices()
                    }
                    BluetoothDevice.BOND_NONE -> {
                        val pending = pendingAfterBond
                        pendingAfterBond = null
                        if (pending != null) {
                            fail("Pairing was declined or failed. Accept the Bluetooth pairing prompt to use this companion.")
                        } else if (!setupStarted) {
                            // Pairing was declined or not required; try the setup anyway.
                            discoverServices()
                        }
                    }
                }
            }
        }
    }

    private val rssiRunnable = object : Runnable {
        override fun run() {
            if (!rssiPolling) return
            try { gatt?.readRemoteRssi() } catch (_: Exception) { }
            handler.postDelayed(this, 15_000)
        }
    }

    private val discoverTimeout = Runnable {
        if (!ready && gatt != null && txChar == null) fail("Timed out while setting up the companion")
    }

    private val mtuTimeout = Runnable {
        if (!ready && gatt != null) finishReady()
    }

    private val cccdTimeout = Runnable {
        if (!ready && gatt != null && pendingAfterBond == null) fail("Timed out subscribing to companion notifications")
    }

    fun connect(address: String, name: String?) {
        handler.post {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                _state.value = BleConnectionState.Failed("Bluetooth is turned off")
                return@post
            }
            closeGatt()
            manualDisconnect = false
            setupStarted = false
            ready = false
            targetAddress = address
            targetName = name
            _linkRssi.value = null
            lastWriteError = null
            _state.value = BleConnectionState.Connecting(address, name, "Connecting…")
            val device = try { adapter.getRemoteDevice(address) } catch (e: Exception) {
                _state.value = BleConnectionState.Failed("Invalid device address")
                return@post
            }
            registerBondReceiver()
            gatt = try {
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } catch (e: Exception) {
                null
            }
            if (gatt == null) {
                unregisterBondReceiver()
                _state.value = BleConnectionState.Failed("Could not start the BLE connection")
            }
        }
    }

    fun disconnect() {
        handler.post {
            manualDisconnect = true
            closeGatt()
            _state.value = BleConnectionState.Disconnected
        }
    }

    /** Sends one complete companion frame. Returns true when the write completed. */
    suspend fun write(frame: ByteArray): Boolean = writeMutex.withLock {
        val g = gatt
        val c = rxChar
        if (g == null || c == null || !ready) {
            lastWriteError = "Not connected"
            return@withLock false
        }
        val effectiveMtu = mtu
        if (frame.size > effectiveMtu - 3) {
            lastWriteError = "Frame of ${frame.size} bytes exceeds BLE MTU $effectiveMtu"
            return@withLock false
        }
        val deferred = CompletableDeferred<Boolean>()
        synchronized(lock) { writeDeferred = deferred }
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, frame, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = writeType
                @Suppress("DEPRECATION")
                c.value = frame
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        } catch (e: Exception) {
            false
        }
        if (!started) {
            synchronized(lock) { writeDeferred = null }
            lastWriteError = "BLE write could not be started"
            return@withLock false
        }
        val ok = withTimeoutOrNull(4_000) { deferred.await() } ?: false
        synchronized(lock) { if (writeDeferred === deferred) writeDeferred = null }
        if (!ok) lastWriteError = "BLE write timed out"
        ok
    }

    fun readRssiNow() {
        handler.post { try { gatt?.readRemoteRssi() } catch (_: Exception) { } }
    }

    // ---------------------------------------------------------------------
    // Setup state machine (runs on main thread)
    // ---------------------------------------------------------------------

    private fun ensureBondThenSetup() {
        val g = gatt ?: return
        if (setupStarted) return
        val device = g.device
        val addr = targetAddress ?: return
        when (device.bondState) {
            BluetoothDevice.BOND_BONDED -> discoverServices()
            BluetoothDevice.BOND_BONDING -> _state.value = BleConnectionState.Connecting(addr, targetName, "Pairing…")
            else -> {
                val started = try { device.createBond() } catch (e: Exception) { false }
                if (started) {
                    _state.value = BleConnectionState.Connecting(addr, targetName, "Pairing…")
                } else {
                    discoverServices()
                }
            }
        }
    }

    private fun discoverServices() {
        val g = gatt ?: return
        if (setupStarted) return
        setupStarted = true
        val addr = targetAddress ?: return
        _state.value = BleConnectionState.Connecting(addr, targetName, "Discovering services…")
        val ok = try { g.discoverServices() } catch (e: Exception) { false }
        if (!ok) {
            fail("Service discovery could not be started")
        } else {
            handler.removeCallbacks(discoverTimeout)
            handler.postDelayed(discoverTimeout, 12_000)
        }
    }

    private fun resolveCharacteristics() {
        val g = gatt ?: return
        val service = g.getService(serviceUuid)
        val rx = service?.getCharacteristic(rxUuid)
        val tx = service?.getCharacteristic(txUuid)
        if (service == null || rx == null || tx == null) {
            fail("This device does not expose the MeshCore companion service")
            return
        }
        rxChar = rx
        txChar = tx
        writeType = if (rx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        enableNotifications()
    }

    private fun enableNotifications() {
        val g = gatt ?: return
        val tx = txChar ?: return
        val addr = targetAddress ?: return
        try {
            g.setCharacteristicNotification(tx, true)
        } catch (e: Exception) {
            fail("Could not enable notifications")
            return
        }
        val cccd = tx.getDescriptor(cccdUuid)
        if (cccd == null) {
            requestMtu()
            return
        }
        _state.value = BleConnectionState.Connecting(addr, targetName, "Subscribing…")
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        } catch (e: Exception) {
            false
        }
        if (!started) {
            fail("Could not subscribe to companion notifications")
        } else {
            handler.removeCallbacks(cccdTimeout)
            handler.postDelayed(cccdTimeout, 10_000)
        }
    }

    private fun requestMtu() {
        val g = gatt ?: return
        val addr = targetAddress ?: return
        _state.value = BleConnectionState.Connecting(addr, targetName, "Negotiating MTU…")
        val started = try { g.requestMtu(247) } catch (e: Exception) { false }
        if (!started) {
            finishReady()
        } else {
            // If onMtuChanged never arrives, continue with the default MTU.
            handler.removeCallbacks(mtuTimeout)
            handler.postDelayed(mtuTimeout, 3_000)
        }
    }

    private fun finishReady() {
        if (ready) return
        val g = gatt ?: return
        ready = true
        handler.removeCallbacks(mtuTimeout)
        handler.removeCallbacks(discoverTimeout)
        handler.removeCallbacks(cccdTimeout)
        val addr = targetAddress ?: return
        _state.value = BleConnectionState.Connected(addr, targetName, mtu)
        try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) } catch (_: Exception) { }
        rssiPolling = true
        handler.removeCallbacks(rssiRunnable)
        handler.postDelayed(rssiRunnable, 1_500)
    }

    private fun fail(message: String) {
        if (manualDisconnect) return
        closeGatt()
        _state.value = BleConnectionState.Failed(message)
    }

    private fun handleDisconnected(status: Int) {
        if (manualDisconnect) {
            closeGatt()
            _state.value = BleConnectionState.Disconnected
            return
        }
        val wasReady = ready
        closeGatt()
        _state.value = BleConnectionState.Failed(
            when {
                status == 0 || status == 8 -> "Companion disconnected"
                status == 5 || status == 15 -> "Pairing failed or was declined. Accept the Bluetooth pairing prompt and reconnect."
                !wasReady -> "Could not connect (GATT status $status)"
                else -> "Connection lost (GATT status $status)"
            }
        )
    }

    private fun closeGatt() {
        rssiPolling = false
        handler.removeCallbacks(rssiRunnable)
        handler.removeCallbacks(discoverTimeout)
        handler.removeCallbacks(mtuTimeout)
        handler.removeCallbacks(cccdTimeout)
        ready = false
        setupStarted = false
        pendingAfterBond = null
        synchronized(lock) {
            writeDeferred?.complete(false)
            writeDeferred = null
        }
        val g = gatt
        gatt = null
        rxChar = null
        txChar = null
        mtu = 23
        unregisterBondReceiver()
        if (g != null) {
            try { g.disconnect() } catch (_: Exception) { }
            try { g.close() } catch (_: Exception) { }
        }
    }

    private fun registerBondReceiver() {
        if (bondReceiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                context, bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            bondReceiverRegistered = true
        } catch (_: Exception) { }
    }

    private fun unregisterBondReceiver() {
        if (!bondReceiverRegistered) return
        try { context.unregisterReceiver(bondReceiver) } catch (_: Exception) { }
        bondReceiverRegistered = false
    }

    // ---------------------------------------------------------------------
    // GATT callbacks
    // ---------------------------------------------------------------------

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (g !== gatt) return@post
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> if (status == BluetoothGatt.GATT_SUCCESS) {
                        ensureBondThenSetup()
                    } else {
                        handleDisconnected(status)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> handleDisconnected(status)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (g !== gatt) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    resolveCharacteristics()
                } else if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION || status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION) {
                    // Retry once after bonding.
                    val device = g.device
                    if (device.bondState != BluetoothDevice.BOND_BONDED) {
                        pendingAfterBond = { setupStarted = false; discoverServices() }
                        try { device.createBond() } catch (_: Exception) { }
                        _state.value = BleConnectionState.Connecting(targetAddress ?: "", targetName, "Pairing…")
                    } else {
                        fail("Access denied by the companion (GATT status $status)")
                    }
                } else {
                    fail("Service discovery failed (GATT status $status)")
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid != cccdUuid) return
            handler.post {
                if (g !== gatt) return@post
                when (status) {
                    BluetoothGatt.GATT_SUCCESS -> requestMtu()
                    BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION -> {
                        val device = g.device
                        if (device.bondState != BluetoothDevice.BOND_BONDED) {
                            pendingAfterBond = { enableNotifications() }
                            try { device.createBond() } catch (_: Exception) { }
                            _state.value = BleConnectionState.Connecting(targetAddress ?: "", targetName, "Pairing…")
                        } else {
                            fail("Notifications were rejected by the companion (GATT status $status)")
                        }
                    }
                    else -> fail("Could not subscribe to companion notifications (GATT status $status)")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            handler.post {
                if (g !== gatt) return@post
                mtu = if (status == BluetoothGatt.GATT_SUCCESS) newMtu else 23
                finishReady()
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (characteristic.uuid != rxUuid) return
            synchronized(lock) {
                writeDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
                writeDeferred = null
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid != txUuid) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            _frames.tryEmit(value.copyOf())
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid != txUuid) return
            _frames.tryEmit(value.copyOf())
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) _linkRssi.value = rssi
        }
    }
}
