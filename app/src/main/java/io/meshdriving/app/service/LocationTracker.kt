package io.meshdriving.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class LocationFix(
    val ts: Long,
    val lat: Double,
    val lon: Double,
    val speedMps: Float?,
    val accuracyM: Float?,
    val provider: String,
)

/** GPS/network location source used for drive logging and geo-tagging RF observations. */
class LocationTracker(private val context: Context) {

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _fix = MutableStateFlow<LocationFix?>(null)
    val fix: StateFlow<LocationFix?> = _fix

    private val _gpsEnabled = MutableStateFlow(false)
    val gpsEnabled: StateFlow<Boolean> = _gpsEnabled

    private var listener: LocationListener? = null
    private var running = false
    private var onFix: ((LocationFix) -> Unit)? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun refreshEnabled() {
        _gpsEnabled.value = try {
            manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        } catch (e: Exception) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun start(onFix: (LocationFix) -> Unit) {
        this.onFix = onFix
        refreshEnabled()
        if (running || !hasPermission()) return
        val lm = manager ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handle(location)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { }

            override fun onProviderEnabled(provider: String) { refreshEnabled() }
            override fun onProviderDisabled(provider: String) { refreshEnabled() }
        }
        listener = l
        try {
            val providers = ArrayList<String>()
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) providers.add(LocationManager.GPS_PROVIDER)
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) providers.add(LocationManager.NETWORK_PROVIDER)
            for (p in providers) lm.requestLocationUpdates(p, 1_000L, 0f, l, Looper.getMainLooper())
            running = providers.isNotEmpty()
            // Seed with the freshest last-known fix so the first observation is geo-tagged immediately.
            val candidates = providers.mapNotNull {
                try { lm.getLastKnownLocation(it) } catch (e: Exception) { null }
            }
            candidates.maxByOrNull { it.time }?.let { loc ->
                if (System.currentTimeMillis() - loc.time < 10 * 60_000L) handle(loc)
            }
        } catch (e: SecurityException) {
            running = false
        } catch (e: Exception) {
            running = false
        }
    }

    fun stop() {
        val l = listener
        listener = null
        if (l != null) {
            try { manager?.removeUpdates(l) } catch (_: Exception) { }
        }
        running = false
    }

    private fun handle(location: Location) {
        if (location.latitude == 0.0 && location.longitude == 0.0) return
        val fix = LocationFix(
            ts = if (location.time > 0) location.time else System.currentTimeMillis(),
            lat = location.latitude,
            lon = location.longitude,
            speedMps = if (location.hasSpeed()) location.speed else null,
            accuracyM = if (location.hasAccuracy()) location.accuracy else null,
            provider = location.provider ?: "unknown",
        )
        _fix.value = fix
        onFix?.invoke(fix)
    }
}
