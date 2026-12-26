// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.core.location.LocationListenerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Location updates from the platform's providers (no Google Play Services). */
object Locations {
    private fun better(new: Location, old: Location?): Boolean {
        if (old == null) return true
        val age = new.time - old.time
        if (age > 20_000) return true
        if (age < -20_000) return false
        return new.accuracy <= old.accuracy || age > 5_000 && new.accuracy < old.accuracy * 2
    }

    /**
     * The freshest position the phone already has (no more than [maxAgeMs] old), without asking
     * for permission or waiting for a fix: null if there's none.
     */
    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context, maxAgeMs: Long = 15 * 60_000L, now: Long = System.currentTimeMillis()): Location? {
        val granted = listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (!granted) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        var best: Location? = null
        for (p in lm.allProviders) {
            val loc = try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } ?: continue
            if (now - loc.time <= maxAgeMs && better(loc, best)) best = loc
        }
        return best
    }

    @SuppressLint("MissingPermission")
    fun updates(context: Context, intervalMs: Long = 3_000, minMetres: Float = 5f, gps: Boolean = true): Flow<Location> = callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        var best: Location? = null
        // Not the platform's LocationListener: before Android 11 its other methods have no default
        // body, so a lambda would crash when the system reports a provider switched off or on
        val listener = LocationListenerCompat { loc -> if (better(loc, best)) { best = loc; trySend(loc) } }
        val providers = buildList {
            if (gps && Build.VERSION.SDK_INT >= 31 && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) add(LocationManager.FUSED_PROVIDER)
            if (gps) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { lm.allProviders.contains(it) }
        for (p in providers) {
            try {
                lm.getLastKnownLocation(p)?.let { listener.onLocationChanged(it) }
                lm.requestLocationUpdates(p, intervalMs, minMetres, listener, Looper.getMainLooper())
            } catch (e: Exception) {
                // Provider disabled or permission withdrawn
            }
        }
        awaitClose { lm.removeUpdates(listener) }
    }
}

/** Which way the top of the phone points, degrees clockwise from magnetic north. */
object Compass {
    fun headings(context: Context): Flow<Float> = callbackFlow {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: run { close(); return@callbackFlow }
        val matrix = FloatArray(9)
        val remapped = FloatArray(9)
        val orientation = FloatArray(3)
        var smoothed: Float? = null
        @Suppress("DEPRECATION")
        val display = context.getSystemService(WindowManager::class.java).defaultDisplay
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(matrix, e.values)
                val (x, y) = when (display.rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(matrix, x, y, remapped)
                SensorManager.getOrientation(remapped, orientation)
                val azimuth = (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360) % 360
                // Low-pass across the 0/360 seam, so the arrows glide instead of jittering
                val s = smoothed
                smoothed = if (s == null) azimuth else {
                    val diff = ((azimuth - s + 540) % 360) - 180
                    (s + diff * 0.15f + 360) % 360
                }
                trySend(smoothed!!)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { sm.unregisterListener(listener) }
    }

    /** Magnetic north to true north near [location]. */
    fun declination(location: Location): Float =
        GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(), location.altitude.toFloat(), System.currentTimeMillis()).declination
}
