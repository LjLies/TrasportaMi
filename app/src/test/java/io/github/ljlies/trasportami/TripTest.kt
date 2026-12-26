// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import io.github.ljlies.trasportami.nearby.RailWatch
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.RideFollower
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.nearby.Trip
import io.github.ljlies.trasportami.nearby.byMetro
import io.github.ljlies.trasportami.nearby.onSurface
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Place
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.routes.Router
import io.github.ljlies.trasportami.transit.TransitDb
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/** Following a whole route, one step after the other. */
@RunWith(RobolectricTestRunner::class)
class TripTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db by lazy { TransitDb.get(app) }
    private val lm by lazy { shadowOf(app.getSystemService(LocationManager::class.java)) }
    private val nm by lazy { shadowOf(app.getSystemService(NotificationManager::class.java)) }
    private val looper get() = shadowOf(Looper.getMainLooper())
    private var service: ServiceController<TrackingService>? = null
    private val step get() = TrackingService.following.value?.step

    /** Trips between places all over the network, on a weekday morning. */
    private fun routes(count: Int, seed: Int): Sequence<Route> {
        val router = Router(db.network, emptyList(), 0, 4.5)
        val random = Random(seed)
        return (0 until count).asSequence().flatMap {
            val (a, b) = List(2) { db.network.stops.random(random) }
            router.routes(Place(a.lat, a.lon, setOf(a.id)), Place(b.lat, b.lon, setOf(b.id)), 10 * 3600)
        }
    }

    private fun settle() = repeat(60) {
        looper.idle()
        Thread.sleep(5)
    }

    private fun begin(trip: Trip, from: Int = 0) {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) lm.setProviderEnabled(p, true)
        TrackingService.start(app, trip, from)
        service = Robolectric.buildService(TrackingService::class.java, Intent().putExtra("trip", true)).create().startCommand(0, 1)
        settle()
    }

    private fun at(lat: Double, lon: Double, metresPerSecond: Float = 0f, after: Long = 4) {
        looper.idleFor(Duration.ofSeconds(after))
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) lm.simulateLocation(Location(provider).apply {
            latitude = lat; longitude = lon; accuracy = 8f; speed = metresPerSecond
            time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        looper.idle()
    }

    private fun title() = nm.getNotification(3).extras.getCharSequence("android.title").toString()
    private fun over() = shadowOf(service!!.get()).isStoppedBySelf

    @After
    fun close() {
        service?.destroy()
        assertNull(TrackingService.following.value)
    }

    @Test
    fun goesFromOneStepToTheNext() {
        val route = routes(400, 3).first { r ->
            r.rides.size == 2 && r.rides[0].onSurface && r.rides[1].byMetro && r.rides[0].through.size in 4..12 && r.rides[0].lines.size == 1 &&
                r.legs.zipWithNext().any { (a, b) -> a is Leg.Walk && a.metres > 60 && b === r.rides[1] }
        }
        val (tram, metro) = route.rides
        begin(Trip(route, "Somewhere", Instant.now()))
        assertEquals(0, step)
        assertTrue(title(), title().contains(tram.lines[0].first.short))
        assertEquals("its own steps, not a stop asked for", null, TrackingService.alighting.value)

        // On foot to the stop, and away on the tram
        at(tram.board.lat + 0.003, tram.board.lon)
        at(tram.board.lat, tram.board.lon)
        assertEquals("waiting at the stop", 0, step)
        val stops = listOf(tram.board) + tram.through + tram.alight
        for ((a, b) in stops.zipWithNext()) {
            for (i in 1..8) at(a.lat + (b.lat - a.lat) * i / 8, a.lon + (b.lon - a.lon) * i / 8, 9f)
            if (b === stops[3]) assertEquals("aboard", 1, step)
        }
        assertNotNull("told to get off", nm.getNotification(6))
        assertFalse(over())

        // Off, and to the metro
        repeat(16) { at(tram.alight.lat, tram.alight.lon) }
        assertNull(nm.getNotification(6))
        assertTrue("on the way to the metro or there: $step", step!! >= 2)
        at(metro.board.lat, metro.board.lon)
        assertEquals("the stops to count", 3, step)
        assertTrue(title(), title().endsWith("get off at ${metro.alight.name}"))

        // Nothing to be known underground, whatever the positions before the ride's time
        at(metro.board.lat, metro.board.lon, after = 30)
        assertFalse(over())
        at(metro.alight.lat, metro.alight.lon, after = metro.rideSeconds.toLong())
        assertTrue(over())
    }

    @Test
    fun skipsWhenTold() {
        val route = routes(200, 5).first { it.rides.size == 2 && it.rides.all { r -> r.onSurface } }
        begin(Trip(route, "Somewhere", Instant.now()))
        for (s in 1..3) {
            service!!.get().onStartCommand(Intent().setAction("io.github.ljlies.trasportami.NEXT_STEP"), 0, s + 1)
            settle()
            assertEquals(s, step)
            assertFalse(over())
        }
        service!!.get().onStartCommand(Intent().setAction("io.github.ljlies.trasportami.NEXT_STEP"), 0, 5)
        assertTrue(over())
    }

    @Test
    fun goesBackWhenTold() {
        fun tell(what: String) {
            service!!.get().onStartCommand(Intent().setAction("io.github.ljlies.trasportami.$what"), 0, 2)
            settle()
        }
        fun actions() = nm.getNotification(3).actions.map { it.title.toString() }
        val route = routes(400, 3).first { it.rides.size == 2 && it.rides[0].byMetro && it.rides[1].onSurface }
        val metro = route.rides[0]
        begin(Trip(route, "Somewhere", Instant.now()))
        assertEquals(listOf("Stop", "Next step"), actions())
        tell("PREVIOUS_STEP")
        assertEquals("nothing before the first", 0, step)
        for (s in 1..3) tell("NEXT_STEP")
        assertEquals(3, step)
        assertEquals("nothing after the last", listOf("Stop", "Back"), actions())
        for (s in 2 downTo 0) {
            tell("PREVIOUS_STEP")
            assertEquals(s, step)
        }
        // Being at the station is what had made it go on: not again right away
        at(metro.board.lat, metro.board.lon)
        assertEquals(0, step)
        at(metro.board.lat, metro.board.lon, after = 130)
        at(metro.board.lat, metro.board.lon)
        assertEquals(1, step)
        assertFalse(over())
    }

    @Test
    fun goesOnFromWhereItWasStopped() {
        val route = routes(200, 5).first { it.rides.size == 2 && it.rides.all { r -> r.onSurface } }
        for (s in 1..3) {
            begin(Trip(route, "Somewhere", Instant.now()), s)
            assertEquals(s, step)
            service!!.destroy()
        }
        service = null
    }

    @Test
    fun givesUpIfNobodyLeaves() {
        val route = routes(200, 5).first { it.rides.size == 1 && it.rides[0].onSurface && it.legs[0] is Leg.Walk }
        val home = route.rides[0].board.let { it.lat + 0.004 to it.lon }
        // Its first departure went by long ago, by the time the phone looks again
        begin(Trip(route, "Somewhere", Instant.now().minusSeconds(route.legs[0].seconds + route.rides[0].waitSeconds + 46 * 60L)))
        repeat(20) { at(home.first, home.second) }
        assertTrue(over())
    }

    @Test
    fun waitsForTheNextOne() {
        val route = routes(200, 5).first { it.rides.size == 1 && it.rides[0].onSurface && it.legs[0] is Leg.Walk }
        val home = route.rides[0].board.let { it.lat + 0.004 to it.lon }
        begin(Trip(route, "Somewhere", Instant.now().minusSeconds(route.legs[0].seconds + route.rides[0].waitSeconds + 300L)))
        repeat(20) { at(home.first, home.second) }
        assertFalse(over())
        assertEquals("missed: the next one", 0, step)
        assertTrue(TrackingService.following.value!!.departure!!.isAfter(Instant.now().minusSeconds(60)))

        // Anything else asked for takes its place
        val r = route.rides[0]
        service!!.get().onStartCommand(Intent().putExtra("rideStopId", r.alight.id).putExtra("stopName", r.alight.name).putExtra("line", r.lines[0].first.short), 0, 2)
        settle()
        assertNull(TrackingService.following.value)
        assertEquals(r.alight.id, TrackingService.alighting.value?.stopId)
    }

    /** Boarding is told by the way from the stop to get on at: every ride must have one. */
    @Test
    fun ridesCanBeFollowed() {
        var rides = 0
        for (route in routes(120, 11)) for (r in route.rides.filter { it.onSurface }) {
            val lines = r.lines.map { it.first.short }
            val paths = RideFollower.paths(db, Ride(r.alight.id, r.alight.name, lines[0], lines.drop(1).distinct()), r.board.id)
            assertTrue("$lines ${r.board.name} > ${r.alight.name}", paths.any { it.board != null })
            rides++
        }
        assertTrue(rides > 100)
    }

    @Test
    fun railRidesEndAtTheirStation() {
        val w = RailWatch(45.0 to 9.0, 45.01 to 9.0, 600)
        assertFalse("too soon", w.over(45.0, 9.0, 20.0, 100))
        assertTrue(w.over(45.001, 9.0, 20.0, 500))
        assertFalse("still elsewhere", w.over(45.005, 9.0, 20.0, 500))
        assertTrue("already at the next stop", w.over(45.01, 9.0, 20.0, 900))
        assertFalse("too rough", w.over(45.0, 9.0, 800.0, 900))
    }
}
