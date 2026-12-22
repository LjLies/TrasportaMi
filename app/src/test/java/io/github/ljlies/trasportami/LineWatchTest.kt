// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import io.github.ljlies.trasportami.nearby.LinePath
import io.github.ljlies.trasportami.nearby.LineWatch
import io.github.ljlies.trasportami.nearby.TrackingService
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
class LineWatchTest {
    private val step = 300 / 111_195.0

    /** Stops 300 m apart: way 0 going north, way 1 back south. */
    private fun watch() = LineWatch(listOf(
        LinePath(DoubleArray(21) { 45.0 + it * step }, DoubleArray(21) { 9.0 }, 100),
        LinePath(DoubleArray(21) { 45.0 + (20 - it) * step }, DoubleArray(21) { 9.0 }, 100),
    ))

    /** Goes from one point to another, in stops north and metres east, with a position every 10 s. Whether it ended. */
    private fun LineWatch.go(fromN: Double, fromE: Double, toN: Double, toE: Double, speed: Double, start: Long): Pair<Boolean, Long> {
        val length = kotlin.math.hypot((toN - fromN) * 300, toE - fromE)
        var t = start
        while ((t - start) / 1000 * speed <= length) {
            val f = (t - start) / 1000 * speed / length
            if (onFix(45.0 + (fromN + (toN - fromN) * f) * step, 9.0 + (fromE + (toE - fromE) * f) / 78_626, 15.0, t)) return true to t
            t += 10_000
        }
        return false to t
    }

    @Test
    fun directionComesFromTheMovement() {
        val north = watch()
        north.onFix(45.0 + 5.1 * step, 9.0, 15.0, 0)
        assertNull(north.next)
        north.go(5.1, 0.0, 6.5, 0.0, 6.0, 10_000)
        assertEquals(0 to 7, north.next)
        // It turns round at the end of the line, and one stays aboard
        val south = watch()
        val (_, t) = south.go(9.0, 0.0, 6.5, 0.0, 6.0, 0)
        assertEquals(1 to 14, south.next)
        south.go(6.5, 0.0, 9.5, 0.0, 6.0, t)
        assertEquals(0 to 10, south.next)
    }

    @Test
    fun endsOnlyOnceClearlyOffTheLine() {
        // A diversion two streets away, and a long queue
        val w = watch()
        var (over, t) = w.go(3.0, 0.0, 6.0, 0.0, 6.0, 0)
        for ((a, b) in listOf((6.0 to 0.0) to (6.0 to 250.0), (6.0 to 250.0) to (9.0 to 250.0), (9.0 to 250.0) to (9.0 to 0.0), (9.0 to 0.0) to (9.3 to 0.0))) {
            val r = w.go(a.first, a.second, b.first, b.second, if (a.first == b.first || a.first < 9) 5.0 else 0.2, t)
            over = over || r.first
            t = r.second
        }
        assertFalse(over)
        // Walking off to the side
        val (left, at) = w.go(9.3, 0.0, 9.3, 1500.0, 1.4, t)
        assertTrue(left)
        assertTrue("after ${(at - t) / 1000} s", at - t in 120_000..480_000)
        // Not on the line at all
        assertTrue(watch().onFix(45.0, 9.1, 15.0, 0))
        // Sitting somewhere by the line
        val still = watch()
        assertFalse((0..100).any { still.onFix(45.0 + 5 * step, 9.0, 15.0, it * 10_000L) })
        assertTrue((101..130).any { still.onFix(45.0 + 5 * step, 9.0, 15.0, it * 10_000L) })
    }

    /** Every line's most usual ways, at 6 m/s with a position every 60 m. */
    @Test
    fun saysTheNextStopOnEveryLine() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val lines = db.stopsNear(45.4642, 9.19, 60_000.0, limit = 10_000).filter { it.mode == Mode.BUS || it.mode == Mode.TRAM }
            .flatMap { s -> db.linesReaching(s).map { it.short } }.distinct()
        var asked = 0
        var right = 0
        var unknown = 0
        val bad = mutableListOf<String>()
        for (short in lines) {
            val patterns = db.patternsOf(short)
            val stops = patterns.flatMap { it.stops.toList() }.distinct().associateWith { db.stop(it)!! }
            val paths = patterns.map { p -> LinePath(DoubleArray(p.stops.size) { stops[p.stops[it]]!!.lat }, DoubleArray(p.stops.size) { stops[p.stops[it]]!!.lon }, p.trips) }
            for (p in patterns.take(2)) {
                val w = LineWatch(paths)
                var t = 0L
                var made = 0.0
                var ok = 0
                var n = 0
                for (i in 0 until p.stops.size - 1) {
                    val a = stops[p.stops[i]]!!
                    val b = stops[p.stops[i + 1]]!!
                    val length = io.github.ljlies.trasportami.transit.Geo.distance(a.lat, a.lon, b.lat, b.lon)
                    var d = 0.0
                    while (d < length - 30) {
                        val over = w.onFix(a.lat + (b.lat - a.lat) * d / length, a.lon + (b.lon - a.lon) * d / length, 20.0, t)
                        assertFalse("line $short ends early", over)
                        if (made > 200) {
                            n++
                            val said = w.next?.let { (q, k) -> patterns[q].stops[k] }
                            if (said == null) unknown++
                            // The same place may be another stop's in a variant of the line
                            if (said == p.stops[i + 1]) ok++
                        }
                        d += 60
                        made += 60
                        t += 10_000
                    }
                }
                asked += n
                right += ok
                if (n > 0 && ok < n * 0.9) bad += "$short ${ok * 100 / n}%"
            }
        }
        println("NEXT asked $asked right $right unknown $unknown bad ${bad.size}: $bad")
        assertTrue("$right of $asked", right > asked * 0.95)
    }

    @Test
    fun followsTheTicketsLine() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.POST_NOTIFICATIONS)
        val lm = shadowOf(app.getSystemService(LocationManager::class.java))
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val db = TransitDb.get(app)
        val short = db.stopsNear(45.4642, 9.19, 5_000.0, limit = 2_000).filter { it.mode == Mode.TRAM }
            .firstNotNullOf { s -> db.linesReaching(s).firstOrNull()?.short }
        val pattern = db.patternsOf(short).first()
        val stops = pattern.stops.map { db.stop(it)!! }
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun settle() = repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        fun title() = nm.getNotification(3).extras.getString("android.title")
        val now = System.currentTimeMillis()
        fun aboard(line: String, since: Long) = Intent().putExtra("aboardLine", line).putExtra("since", since)
        val controller = Robolectric.buildService(TrackingService::class.java, aboard(short, now)).create().startCommand(0, 1)
        settle()
        assertEquals("Line $short", title())
        assertEquals(short, TrackingService.riding.value)
        val quiet = { nm.getNotification(3).flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0 }
        val popUps = mutableListOf<String?>()
        var seen = nm.getNotification(3)
        for (i in 4..5) for (f in 0..9) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(11))
            lm.simulateLocation(Location(LocationManager.NETWORK_PROVIDER).apply {
                latitude = stops[i].lat + (stops[i + 1].lat - stops[i].lat) * f / 10
                longitude = stops[i].lon + (stops[i + 1].lon - stops[i].lon) * f / 10
                accuracy = 20f
                time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            })
            shadowOf(Looper.getMainLooper()).idle()
            if (nm.getNotification(3) !== seen && !quiet()) popUps += title()
            seen = nm.getNotification(3)
        }
        // Without a sound, once for each stop
        assertEquals(listOf("Next stop: ${stops[5].name}", "Next stop: ${stops[6].name}"), popUps)
        val channel = app.getSystemService(android.app.NotificationManager::class.java).getNotificationChannel(nm.getNotification(3).channelId)
        assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNull(channel.sound)
        assertEquals("Next stop: ${stops[6].name}", title())
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
        val opens = shadowOf(nm.getNotification(3).contentIntent).savedIntent
        assertEquals(short, opens.getStringExtra(MainActivity.EXTRA_LINE))
        assertEquals(stops[6].id, opens.getLongExtra(MainActivity.EXTRA_NEXT_STOP, -1))

        // Choosing a stop turns it into the ride; the same line's validation, read again, leaves that alone
        val target = stops[10]
        controller.get().onStartCommand(Intent().putExtra("rideStopId", target.id).putExtra("stopName", target.name).putExtra("line", short), 0, 2)
        settle()
        assertTrue(title()!!, title()!!.contains(target.name))
        controller.get().onStartCommand(aboard(short, now), 0, 3)
        controller.get().onStartCommand(aboard("other", now - 60_000), 0, 4)
        settle()
        assertTrue(title()!!, title()!!.contains(target.name))
        assertEquals(short, TrackingService.riding.value)
        controller.destroy()
        assertNull(TrackingService.riding.value)
        assertTrue(lm.getLocationRequests(LocationManager.NETWORK_PROVIDER).isEmpty())
    }
}
