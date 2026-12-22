// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import io.github.ljlies.trasportami.nearby.Locations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LocationsTest {
    /** Before Android 11 the system calls LocationListener methods that have no default there. */
    @Test
    @Config(sdk = [26, 29, 30])
    fun survivesGpsBeingSwitchedOffAndOn() {
        val context = RuntimeEnvironment.getApplication() as Application
        shadowOf(context).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        val lm = shadowOf(context.getSystemService(LocationManager::class.java))
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val received = mutableListOf<Location>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { Locations.updates(context).collect { received += it } }
        try {
            lm.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
            shadowOf(Looper.getMainLooper()).idle()
            lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
            shadowOf(Looper.getMainLooper()).idle()
            lm.simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 45.0
                longitude = 9.0
                accuracy = 10f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = 1
            })
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, received.size)
        } finally {
            scope.cancel()
        }
    }
}
