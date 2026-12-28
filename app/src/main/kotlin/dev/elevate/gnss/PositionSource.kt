package dev.elevate.gnss

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.*
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.*
import dev.elevate.*
import kotlinx.coroutines.*

data class Satellite(val constellation: Int, val id: Int, val used: Boolean, val cn0: Float)

class PositionSource(private val context: Context, private val receive: (Fix) -> Unit) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var scope: CoroutineScope? = null
    private var fused: FusedLocationProviderClient? = null
    private val converter by lazy { if (Build.VERSION.SDK_INT >= 34) AltitudeConverter() else null }
    var sky = emptyList<Satellite>()
        private set
    private var skyTime = 0L
    private val status = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            skyTime = SystemClock.elapsedRealtimeNanos()
            sky = (0 until status.satelliteCount).map {
                Satellite(status.getConstellationType(it), status.getSvid(it),
                    status.usedInFix(it), status.getCn0DbHz(it))
            }
        }
        override fun onStopped() { sky = emptyList() }
    }
    private fun process(location: Location, provider: String) {
        val copy = Location(location)
        val sats = sky.takeIf { it.isNotEmpty() && SystemClock.elapsedRealtimeNanos().since(skyTime) < 8 }
            ?.filter { it.used }
        scope?.launch {
            if (Build.VERSION.SDK_INT >= 34 && copy.hasAltitude() && !copy.hasMslAltitude()) {
                withContext(Dispatchers.IO) { runCatching { converter?.addMslAltitudeToLocation(context, copy) } }
            }
            fun Float.valid() = toDouble().takeIf { it.isFinite() }
            if (!copy.latitude.isFinite() || !copy.longitude.isFinite()) return@launch
            receive(Fix(copy.elapsedRealtimeNanos, copy.time, provider, copy.latitude, copy.longitude,
                copy.altitude.takeIf { copy.hasAltitude() && it.isFinite() },
                if (copy.hasAccuracy()) copy.accuracy.valid() else null,
                if (copy.hasVerticalAccuracy()) copy.verticalAccuracyMeters.valid() else null,
                if (copy.hasSpeed()) copy.speed.valid() else null,
                if (copy.hasBearing()) copy.bearing.valid() else null,
                if (Build.VERSION.SDK_INT >= 34 && copy.hasMslAltitude()) copy.mslAltitudeMeters.takeIf { it.isFinite() } else null,
                if (Build.VERSION.SDK_INT >= 34 && copy.hasMslAltitudeAccuracy()) copy.mslAltitudeAccuracyMeters.valid() else null,
                sats?.size, sats?.takeIf { it.isNotEmpty() }?.map { it.cn0.toDouble() }?.average()?.takeIf { it.isFinite() }))
        }
    }
    private val gps = object : LocationListener {
        override fun onLocationChanged(location: Location) = process(location, "gps")
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) { sky = emptyList() }
        @Deprecated("Required on Android 8 and 9")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.locations.forEach { process(it, "fused") } }
    }
    fun permitted() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    @SuppressLint("MissingPermission")
    fun start(ms: Long) {
        stop()
        if (!permitted()) return
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) manager.registerGnssStatusCallback(context.mainExecutor, status)
            else {
                @Suppress("DEPRECATION")
                manager.registerGnssStatusCallback(status, Handler(Looper.getMainLooper()))
            }
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, ms, 0f, gps, Looper.getMainLooper())
        }
        runCatching {
            if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS) {
                fused = LocationServices.getFusedLocationProviderClient(context)
                fused?.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
                    .setMaxUpdateAgeMillis(0L).build(), callback, Looper.getMainLooper())
            }
        }
    }
    fun stop() {
        scope?.cancel()
        scope = null
        runCatching { manager.removeUpdates(gps) }
        runCatching { manager.unregisterGnssStatusCallback(status) }
        runCatching { fused?.removeLocationUpdates(callback) }
        fused = null
        sky = emptyList()
    }
}
