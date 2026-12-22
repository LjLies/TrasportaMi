// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.RidePath
import io.github.ljlies.trasportami.nearby.Arrival
import io.github.ljlies.trasportami.nearby.RideFollower
import io.github.ljlies.trasportami.nearby.TrackingService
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

    /** Stops 300 m apart going north, from the 5th to the 20th. */
    private fun trip() = RideWatch(listOf(RidePath(DoubleArray(22) { 45.0 + it * step }, DoubleArray(22) { 9.0 }, IntArray(21) { 90 }, 20, 1,
        List(22) { "S$it" }, board = 5)))

    /** Moves in a straight line between points given in stops along the line and metres to its side. */
    private fun RideWatch.go(from: Pair<Double, Double>, to: Pair<Double, Double>, metresPerSecond: Double, start: Long, gpsSpeed: Boolean = true): Pair<Alert?, Long> {
        val length = kotlin.math.hypot((to.first - from.first) * 300, to.second - from.second)
        var t = 0.0
        while (t * metresPerSecond <= length) {
            val f = t * metresPerSecond / length
            val alert = onFix(45.0 + (from.first + (to.first - from.first) * f) * step,
                9.0 + (from.second + (to.second - from.second) * f) / (111_195 * kotlin.math.cos(Math.toRadians(45.0))), 10.0,
                start + (t * 1000).toLong(), if (gpsSpeed) metresPerSecond else null)
            if (alert != null) return alert to start + (t * 1000).toLong()
            t += 4
        }
        return null to start + (t * 1000).toLong()
    }

    @Test
    fun aboardOnceTheTramTakesOneAlongTheLine() {
        for (gps in listOf(true, false)) {
            val w = trip()
            val (_, waited) = w.go(5.0 to 5.0, 5.0 to 0.0, 0.05, 0) // at the stop for a while
            assertTrue(w.waiting)
            val (_, now) = w.go(5.0 to 0.0, 6.0 to 0.0, 8.0, waited, gps)
            assertFalse("gps speed: $gps", w.waiting)
            assertEquals(Alert.PAST_PREVIOUS_STOP, w.go(6.0 to 0.0, 20.0 to 0.0, 8.0, now, gps).first)
        }
    }

    @Test
    fun walkingToTheStopIsNotBeingAboard() {
        // Across the line ahead of the stop, then back along it
        val w = trip()
        val (a, t1) = w.go(8.0 to -400.0, 8.0 to 300.0, 1.4, 0)
        val (b, t2) = w.go(8.0 to 300.0, 8.0 to 0.0, 1.4, t1)
        val (c, _) = w.go(8.0 to 0.0, 5.0 to 0.0, 1.4, t2)
        assertEquals(listOf(null, null, null), listOf(a, b, c))
        assertTrue(w.waiting)
        // Along it the way the tram goes, from before the stop
        val v = trip()
        v.go(2.0 to 0.0, 5.0 to 0.0, 1.4, 0)
        assertTrue(v.waiting)
        // Across it on another line
        val u = trip()
        u.go(9.0 to -900.0, 9.0 to 900.0, 10.0, 0)
        assertTrue(u.waiting)
        // Past the stop to get off at, on foot
        val x = trip()
        assertNull(x.go(19.8 to -300.0, 19.8 to 300.0, 1.4, 0).first)
    }

    @Test
    fun aWalkAcrossTheLineDoesNotRing() {
        val w = watch() // no stop to get on at given
        assertNull(w.go(19.4 to -600.0, 19.4 to 300.0, 1.4, 0).first)
        // The tram, later, does
        val v = watch()
        val (_, t) = v.go(10.0 to -300.0, 10.0 to 0.0, 1.4, 0)
        assertEquals(Alert.PAST_PREVIOUS_STOP, v.go(10.0 to 0.0, 20.0 to 0.0, 8.0, t).first)
    }

    @Test
    fun overOnceTheStopIsReached() {
        fun Arrival.at(metres: Int, seconds: Int) = onFix(45.0 + metres / 111_195.0, 9.0, 10.0, seconds * 1000L)
        val waiting = Arrival(45.0, 9.0)
        assertFalse(waiting.at(-250, 0))
        assertFalse(waiting.at(-250, 200)) // in a queue before it
        assertFalse(waiting.at(-20, 220))
        assertFalse(waiting.at(-5, 330)) // held just short of it
        assertTrue(waiting.at(-5, 340))
        val walkedOff = Arrival(45.0, 9.0)
        assertFalse(walkedOff.at(-10, 0))
        assertFalse(walkedOff.at(80, 15))
        assertTrue(walkedOff.at(160, 75))
        val skipped = Arrival(45.0, 9.0)
        assertFalse(skipped.at(-150, 0))
        assertTrue(skipped.at(300, 30))
    }

    @Test
    fun countsTheStopsLeft() {
        val w = trip()
        w.at(16.3, 0)
        assertEquals(4, w.stopsLeft)
        assertEquals("S17", w.nextStop)
        w.at(17.0, 1) // at the 17th: the next is the 18th
        assertEquals(3, w.stopsLeft)
        assertEquals("S18", w.nextStop)
        w.at(20.5, 2)
        assertNull(w.stopsLeft)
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
            val paths = RideFollower.paths(db, Ride(target.id, target.name, line.short))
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
            db.linesReaching(s).firstOrNull { l -> RideFollower.paths(db, Ride(s.id, s.name, l.short)).first().let { p -> p.target > 15 } }?.let { s to it }
        }
        val path = RideFollower.paths(db, Ride(stop.id, stop.name, line.short)).first()
        val service = Robolectric.buildService(
            TrackingService::class.java,
            Intent().putExtra("rideStopId", stop.id).putExtra("stopName", stop.name).putExtra("line", line.short),
        ).create().startCommand(0, 1)
        fun settle() = repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        fun at(provider: String, lat: Double, lon: Double) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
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
        assertEquals("alight_chime", alert.channelId)
        assertTrue(alert.extras.getString("android.title")!!.contains(stop.name))
        // It stays until the stop is reached and left, then goes with the notification
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        at(LocationManager.GPS_PROVIDER, path.lat[t], path.lon[t])
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        at(LocationManager.GPS_PROVIDER, path.lat[t] + 0.002, path.lon[t])
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        assertNull(nm.getNotification(6))
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
    }

    @Test
    fun oneNotificationForTheDepartureThenTheRide() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.POST_NOTIFICATIONS)
        val lm = shadowOf(app.getSystemService(LocationManager::class.java))
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val db = TransitDb.get(app)
        // Some tram with a dozen stops, got on at the third and off at the tenth
        val (line, pattern) = db.stopsNear(45.4642, 9.19, 5_000.0, limit = 2_000).filter { it.mode == Mode.TRAM }.firstNotNullOf { s ->
            db.linesReaching(s).firstNotNullOfOrNull { l -> db.patternsTo(s.id, l.short).firstOrNull { it.stops.size >= 12 }?.let { l.short to it } }
        }
        val stops = pattern.stops.map { db.stop(it)!! }
        val board = stops[2]
        val target = stops[9]
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun settle() = repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        fun ongoing() = nm.getNotification(3).extras.let { "${it.getString("android.title")} | ${it.getCharSequence("android.text")}" }
        fun departure(stop: io.github.ljlies.trasportami.transit.Stop) = Intent().putExtra("stopName", stop.name).putExtra("lat", stop.lat)
            .putExtra("lon", stop.lon).putExtra("line", line).putExtra("headsign", "Somewhere").putExtra("stopId", stop.id)
            .putExtra("departure", System.currentTimeMillis() + 300_000)
        fun ride(stop: io.github.ljlies.trasportami.transit.Stop) = Intent().putExtra("rideStopId", stop.id).putExtra("stopName", stop.name).putExtra("line", line)
        val controller = Robolectric.buildService(TrackingService::class.java, departure(board)).create().startCommand(0, 1)
        val service = controller.get()
        fun at(a: Int, b: Int, f: Double, metresPerSecond: Float) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
            // Aboard and far from the target, it's the network's that are asked for
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) lm.simulateLocation(Location(provider).apply {
                latitude = stops[a].lat + (stops[b].lat - stops[a].lat) * f
                longitude = stops[a].lon + (stops[b].lon - stops[a].lon) * f
                accuracy = 8f; speed = metresPerSecond
                time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            })
            shadowOf(Looper.getMainLooper()).idle()
        }
        settle()
        at(2, 3, 0.0, 0f)
        service.onStartCommand(ride(target), 0, 2)
        settle()
        assertTrue(ongoing(), ongoing().startsWith("Line $line → Somewhere") && ongoing().contains("get off at ${target.name}"))
        assertEquals("at the stop to get on", line, TrackingService.riding.value)
        for (i in 0..20) at(2, 3, i / 20.0, 8f)
        for (i in 0..10) at(3, 4, i / 20.0, 8f)
        assertTrue(ongoing(), ongoing().startsWith("6 stops left: ${target.name} | Line $line"))
        assertNull(nm.getNotification(4)) // no "hurry up" for a stop left behind
        assertNull(nm.getNotification(6))
        assertEquals(1, nm.allNotifications.size)

        // A departure that doesn't lead to that stop takes the ride's place, and the other way round
        service.onStartCommand(departure(stops[10]), 0, 3)
        settle()
        assertTrue(ongoing(), ongoing().startsWith("Line $line → Somewhere") && !ongoing().contains(target.name))
        service.onStartCommand(ride(target), 0, 4)
        settle()
        assertTrue(ongoing(), ongoing().contains(target.name) && !ongoing().contains("Somewhere"))
        controller.destroy()
    }

    @Test
    fun soundsAreKeptByName() {
        val app = RuntimeEnvironment.getApplication()
        TrackingService.createChannel(app)
        RideFollower.createChannels(app)
        val sounds = app.getSystemService(android.app.NotificationManager::class.java).notificationChannels
            .associate { it.id to it.sound?.lastPathSegment }
        assertEquals("hurry_toot", sounds["hurry_toot_toot"])
        assertEquals("alight_chime", sounds["alight_chime"])
        assertEquals("alight_chime", sounds["alight_chime_alarm"])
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
