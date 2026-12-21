package io.meshdriving.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** App settings backed by SharedPreferences, exposed as StateFlows. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("meshdriving_settings", Context.MODE_PRIVATE)

    val lastDeviceAddress = MutableStateFlow(prefs.getString(KEY_DEVICE_ADDR, null))
    val lastDeviceName = MutableStateFlow(prefs.getString(KEY_DEVICE_NAME, null))

    val visibleWindowMin = MutableStateFlow(prefs.getInt(KEY_VISIBLE_WINDOW, 5))
    val refreshIntervalSec = MutableStateFlow(prefs.getInt(KEY_REFRESH_INTERVAL, 30))
    val uplinkWindowSec = MutableStateFlow(prefs.getInt(KEY_UPLINK_WINDOW, 120))
    val autoTraceSec = MutableStateFlow(prefs.getInt(KEY_AUTO_TRACE, 0))
    val autoRecord = MutableStateFlow(prefs.getBoolean(KEY_AUTO_RECORD, false))
    val autoLookup = MutableStateFlow(prefs.getBoolean(KEY_AUTO_LOOKUP, true))
    val retentionDays = MutableStateFlow(prefs.getInt(KEY_RETENTION_DAYS, 30))
    val mapFollow = MutableStateFlow(prefs.getBoolean(KEY_MAP_FOLLOW, true))
    val mapCenterLat = MutableStateFlow(prefs.getFloat(KEY_MAP_LAT, 0f).toDouble())
    val mapCenterLon = MutableStateFlow(prefs.getFloat(KEY_MAP_LON, 0f).toDouble())
    val mapZoom = MutableStateFlow(prefs.getFloat(KEY_MAP_ZOOM, 2f).toDouble())

    fun setLastDevice(address: String?, name: String?) {
        prefs.edit().putString(KEY_DEVICE_ADDR, address).putString(KEY_DEVICE_NAME, name).apply()
        lastDeviceAddress.value = address
        lastDeviceName.value = name
    }

    fun setVisibleWindowMin(v: Int) { prefs.edit().putInt(KEY_VISIBLE_WINDOW, v).apply(); visibleWindowMin.value = v }
    fun setRefreshIntervalSec(v: Int) { prefs.edit().putInt(KEY_REFRESH_INTERVAL, v).apply(); refreshIntervalSec.value = v }
    fun setUplinkWindowSec(v: Int) { prefs.edit().putInt(KEY_UPLINK_WINDOW, v).apply(); uplinkWindowSec.value = v }
    fun setAutoTraceSec(v: Int) { prefs.edit().putInt(KEY_AUTO_TRACE, v).apply(); autoTraceSec.value = v }
    fun setAutoRecord(v: Boolean) { prefs.edit().putBoolean(KEY_AUTO_RECORD, v).apply(); autoRecord.value = v }
    fun setAutoLookup(v: Boolean) { prefs.edit().putBoolean(KEY_AUTO_LOOKUP, v).apply(); autoLookup.value = v }
    fun setRetentionDays(v: Int) { prefs.edit().putInt(KEY_RETENTION_DAYS, v).apply(); retentionDays.value = v }
    fun setMapFollow(v: Boolean) { prefs.edit().putBoolean(KEY_MAP_FOLLOW, v).apply(); mapFollow.value = v }
    fun setMapCamera(lat: Double, lon: Double, zoom: Double) {
        prefs.edit().putFloat(KEY_MAP_LAT, lat.toFloat()).putFloat(KEY_MAP_LON, lon.toFloat()).putFloat(KEY_MAP_ZOOM, zoom.toFloat()).apply()
        mapCenterLat.value = lat
        mapCenterLon.value = lon
        mapZoom.value = zoom
    }

    companion object {
        private const val KEY_DEVICE_ADDR = "last_device_address"
        private const val KEY_DEVICE_NAME = "last_device_name"
        private const val KEY_VISIBLE_WINDOW = "visible_window_min"
        private const val KEY_REFRESH_INTERVAL = "refresh_interval_sec"
        private const val KEY_UPLINK_WINDOW = "uplink_window_sec"
        private const val KEY_AUTO_TRACE = "auto_trace_sec"
        private const val KEY_AUTO_RECORD = "auto_record"
        private const val KEY_AUTO_LOOKUP = "auto_lookup"
        private const val KEY_RETENTION_DAYS = "retention_days"
        private const val KEY_MAP_FOLLOW = "map_follow"
        private const val KEY_MAP_LAT = "map_center_lat"
        private const val KEY_MAP_LON = "map_center_lon"
        private const val KEY_MAP_ZOOM = "map_zoom"

        val VISIBLE_WINDOW_OPTIONS = listOf(2, 5, 15, 30, 60)
        val REFRESH_INTERVAL_OPTIONS = listOf(0, 10, 30, 60)
        val UPLINK_WINDOW_OPTIONS = listOf(60, 120, 300)
        val AUTO_TRACE_OPTIONS = listOf(0, 30, 60, 120)
        val RETENTION_OPTIONS = listOf(7, 30, 90, 365)
    }
}
