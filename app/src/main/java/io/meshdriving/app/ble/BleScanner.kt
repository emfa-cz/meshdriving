package io.meshdriving.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import io.meshdriving.app.protocol.BleUuids
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale

/** Scans for BLE peripherals, highlighting devices that advertise the MeshCore UART service. */
class BleScanner(private val context: Context) {

    private val manager: BluetoothManager? = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val adapter: BluetoothAdapter? get() = manager?.adapter

    fun isSupported(): Boolean = adapter != null
    fun isEnabled(): Boolean = try { adapter?.isEnabled == true } catch (e: SecurityException) { false }

    @SuppressLint("MissingPermission")
    fun scan(): Flow<List<ScannedDevice>> = callbackFlow {
        val ad = adapter
        if (ad == null) {
            close(IllegalStateException("This phone has no Bluetooth adapter"))
            return@callbackFlow
        }
        if (!ad.isEnabled) {
            close(IllegalStateException("Bluetooth is turned off"))
            return@callbackFlow
        }
        val scanner = ad.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("BLE scanner is not available"))
            return@callbackFlow
        }
        val seen = LinkedHashMap<String, ScannedDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val address = try { device.address } catch (e: SecurityException) { return } ?: return
                val record = result.scanRecord
                val uuids: List<String> = try {
                    record?.serviceUuids?.map { it.uuid.toString().lowercase(Locale.US) } ?: emptyList()
                } catch (e: Exception) {
                    emptyList()
                }
                val hasMesh = uuids.any { it == BleUuids.SERVICE }
                val recName = try { record?.deviceName } catch (e: Exception) { null }
                val devName = try { device.name } catch (e: SecurityException) { null }
                val name = recName ?: devName ?: seen[address]?.name
                val bonded = try { device.bondState == BluetoothDevice.BOND_BONDED } catch (e: SecurityException) { false }
                seen[address] = ScannedDevice(address, name, result.rssi, hasMesh, bonded)
                trySend(
                    seen.values.sortedWith(
                        compareByDescending<ScannedDevice> { it.hasMeshCoreService }
                            .thenByDescending { !it.name.isNullOrBlank() }
                            .thenByDescending { it.rssi }
                    )
                )
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("BLE scan failed (code $errorCode)"))
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0)
            .build()
        try {
            scanner.startScan(null, settings, callback)
        } catch (e: Exception) {
            close(e)
            return@callbackFlow
        }
        awaitClose {
            try { scanner.stopScan(callback) } catch (_: Exception) { }
        }
    }
}
