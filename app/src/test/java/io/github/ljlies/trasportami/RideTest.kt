// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.RidePath
import io.github.ljlies.trasportami.nearby.RideService
import io.github.ljlies.trasportami.nearby.RideWatch
import io.github.ljlies.trasportami.nearby.RideWatch.Alert
import io.github.ljlies.trasportami.nearby.RideWatch.Source
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.TransitDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RideTest {
    /** Stops due north, 300 m and 90 seconds apart; getting off at the 20th of 22. */
    private val step = 300 / 111_195.0
    private fun watch() = RideWatch(listOf(RidePath(DoubleArray(22) { 45.0 + it * step }, DoubleArray(22) { 9.0 }, IntArray(21) { 90 }, 20, 1)))

    private fun RideWatch.at(stops: Double, now: Long, accuracy: Double = 10.0) = onFix(45.0 + stops * step, 9.0, accuracy, now)

    @Test
    fun ringsPastTheStopBefore() {
        val w = watch()
        assertNull(w.at(10.0, 0))
        assertNull(w.at(18.5, 1))
        assertNull(w.at(19.0, 2)) // standing at the stop before
        assertEquals(Alert.PAST_PREVIOUS_STOP, w.at(19.2, 3))
    }

    @Test
    fun ringsFromTheOtherDirectionToo() {
        val w = watch()
        assertNull(w.at(21.0, 0))
        assertEquals(Alert.PAST_PREVIOUS_STOP, w.at(20.8, 1))
    }

    @Test
    fun gpsOnlyWhenTheStopCouldBeNear() {
        val w = watch()
        assertNull(w.at(2.0, 0, accuracy = 50.0)) // 5.4 km
        assertEquals(Source.NETWORK, w.source)
        // As far, but with an error radius that reaches where GPS would be on anyway
        assertNull(w.at(2.0, 30_000, accuracy = 4_200.0))
        assertEquals(Source.GPS_NEAR, w.source)
        // Once on it stays on, less often while far
        assertNull(w.at(2.0, 32_000))
        assertEquals(Source.GPS_FAR, w.source)
        assertNull(w.at(17.0, 90_000))
        assertEquals(Source.GPS_NEAR, w.source)
    }

    @Test
    fun gpsWhenTheNetworkSaysNothing() {
        val w = watch()
        assertNull(w.onTick(0))
        assertEquals(Source.NETWORK, w.source)
        assertTrue(w.nextTick(0) <= RideWatch.LOST_MS)
        assertNull(w.onTick(RideWatch.LOST_MS))
        assertEquals(Source.GPS_NEAR, w.source)
        assertTrue(w.lost(RideWatch.LOST_MS))
    }

    @Test
    fun timetableStandsInForAMissingPosition() {
        val w = watch()
        assertNull(w.at(15.0, 0)) // four stops before the previous one: 6 minutes
        assertNull(w.onTick(300_000))
        assertEquals(Alert.ESTIMATED, w.onTick(361_000))
        // While positions come, it's they that count
        val late = watch()
        assertNull(late.at(15.0, 0))
        assertNull(late.at(15.0, 355_000))
        assertNull(late.onTick(361_000))
        // Never a position: nothing to go by
        assertNull(watch().apply { onTick(0) }.onTick(3_600_000))
    }

    /** Riding every line's every variant to each of its stops, on the real timetable's data. */
    @Test
    fun ringsBetweenTheLastTwoStopsOnEveryLine() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val near = db.stopsNear(45.4642, 9.19, 60_000.0, limit = 10_000).filter { it.mode and (Mode.BUS or Mode.TRAM) != 0 }.associateBy { it.id }
        var rides = 0
        val early = mutableListOf<String>()
        val missed = mutableListOf<String>()
        for (target in near.values.filter { it.id % 7 == 0L }) for (line in db.linesReaching(target)) {
            val paths = RideService.paths(db, Ride(target.id, target.name, line.short))
            assertTrue(paths.isNotEmpty())
            val p = paths.first()
            rides++
            val w = RideWatch(paths)
            var rang: Pair<Int, Double>? = null
            var now = 0L
            ride@ for (i in maxOf(0, p.target - 8) until p.target) for (f in 0..19) {
                now += 3_000
                val lat = p.lat[i] + (p.lat[i + 1] - p.lat[i]) * f / 20
                val lon = p.lon[i] + (p.lon[i + 1] - p.lon[i]) * f / 20
                if (w.onFix(lat, lon, 10.0, now) != null) { rang = i to f / 20.0; break@ride }
            }
            if (rang == null) missed += "${line.short} ${target.name}"
            else if (rang.first < p.target - 1) early += "${line.short} ${target.name} ${p.target - rang.first}"
        }
        println("rides $rides, missed ${missed.size}, early ${early.size}: ${early.take(15)}")
        assertTrue(rides > 500)
        assertEquals(emptyList<String>(), missed)
        // Where a line doubles back near its stop it can ring a stop early, never late
        assertTrue("early: ${early.size} of $rides $early", early.size <= rides * 0.02)
    }

    /** The service itself: network positions while far, GPS once near, then the alert and the end. */
    @Test
    fun followsTheRideAndRings() {
        val app = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(app)
        shadow.grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.POST_NOTIFICATIONS)
        val lm = shadowOf(app.getSystemService(LocationManager::class.java))
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val db = TransitDb.get(app)
        val (stop, line) = db.stopsNear(45.4642, 9.19, 10_000.0, limit = 5_000).firstNotNullOf { s ->
            db.linesReaching(s).firstOrNull { l -> RideService.paths(db, Ride(s.id, s.name, l.short)).first().let { p -> p.target > 15 } }?.let { s to it }
        }
        val path = RideService.paths(db, Ride(stop.id, stop.name, line.short)).first()
        val service = Robolectric.buildService(
            RideService::class.java,
            Intent().putExtra("stopId", stop.id).putExtra("stopName", stop.name).putExtra("line", line.short),
        ).create().startCommand(0, 1)
        fun settle() = repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        fun at(provider: String, lat: Double, lon: Double) {
            lm.simulateLocation(Location(provider).apply {
                latitude = lat; longitude = lon; accuracy = 20f
                time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            })
            shadowOf(Looper.getMainLooper()).idle()
        }
        settle()
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertTrue(lm.getLocationRequests(LocationManager.NETWORK_PROVIDER).isNotEmpty())
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
        at(LocationManager.NETWORK_PROVIDER, path.lat[path.target - 2], path.lon[path.target - 2])
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isNotEmpty())
        assertNull(nm.getNotification(6))
        val t = path.target
        at(LocationManager.GPS_PROVIDER, (path.lat[t - 1] + path.lat[t]) / 2, (path.lon[t - 1] + path.lon[t]) / 2)
        val alert = nm.getNotification(6)
        assertEquals("alight", alert.channelId)
        assertTrue(alert.extras.getString("android.title")!!.contains(stop.name))
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
    }

    @Test
    fun lastStopsAreThere() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val all = db.stopsNear(45.4642, 9.19, 60_000.0, limit = 10_000)
        val ending = all.filter { s -> db.linesReaching(s).any { l -> db.linesAt(s).none { it.line.short == l.short } } }
        assertTrue(ending.isNotEmpty())
        // The metro and trains aren't for this yet
        assertFalse(all.filter { it.mode == Mode.METRO || it.mode == Mode.TRAIN }.any { db.linesReaching(it).isNotEmpty() })
    }
}
