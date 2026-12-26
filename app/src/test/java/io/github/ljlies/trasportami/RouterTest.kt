// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.os.Looper
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Place
import io.github.ljlies.trasportami.routes.Problem
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.routes.Router
import io.github.ljlies.trasportami.routes.RoutesViewModel
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
class RouterTest {
    private val db by lazy { TransitDb.get(RuntimeEnvironment.getApplication()) }
    private val weekday = LocalDate.of(2027, 1, 20)

    private fun place(name: String) = db.search(name, 45.4642, 9.19, 1).first().let { s ->
        Place(s.lat, s.lon, db.network.stops.filter { it.name == s.name && Geo.distance(it.lat, it.lon, s.lat, s.lon) < 300 }.map { it.id }.toSet())
    }

    private fun router(hour: Int) = Router(db.network, db.trainsRunning(weekday, hour * 3600, hour * 3600 + 4 * 3600), 0, 4.5)

    private fun hm(s: Int) = "%02d:%02d".format(s / 3600 % 24, s / 60 % 60)

    private fun Route.tell() = "${seconds / 60} min, ${metres.toInt()} m on foot: " + legs.joinToString(" ") {
        when (it) {
            is Leg.Walk -> "walk ${it.seconds / 60}'"
            is Leg.Ride -> "[wait ${it.waitSeconds / 60}' ${it.lines.joinToString("/") { l -> l.first.short }}${it.train?.let { t -> " " + t.number + " " + hm(it.departure!!) } ?: ""} ${it.board.name} > ${it.alight.name} ${it.through.size + 1} st ${it.rideSeconds / 60}']"
        }
    }

    @Test
    fun knownTrips() {
        fun best(a: String, b: String, hour: Int) = router(hour).routes(place(a), place(b), hour * 3600 + 600).first()
        fun lines(r: Route) = r.rides.map { it.lines[0].first.short }
        assertEquals(listOf("M1"), lines(best("Duomo", "Loreto", 9)))
        assertEquals(listOf("M2", "M4"), lines(best("Famagosta", "Linate", 11)))
        assertEquals(listOf("M2", "M5"), lines(best("Lambrate", "San Siro", 15)))
        val train = best("Monza", "Cadorna", 10).rides.first()
        assertEquals("Monza", train.board.name)
        assertTrue(train.departure!! in 36_600..38_400)
        // At night the metro is closed: not at half past three
        val night = router(3).routes(place("Duomo"), place("Loreto"), 3 * 3600 + 1800)
        assertTrue(night.none { r -> r.rides.any { it.lines[0].first.mode == Mode.METRO && it.waitSeconds < 3600 } })
    }

    /** Between places all over the network, at any hour. */
    @Test
    fun tripsAreSound() {
        val random = kotlin.random.Random(7)
        val stops = db.network.stops
        var none = 0
        for (hour in listOf(1, 6, 8, 13, 18, 21, 23)) {
            val r = router(hour)
            repeat(25) {
                val a = stops.random(random)
                val b = stops.random(random)
                val start = hour * 3600 + random.nextInt(3600)
                val found = r.routes(Place(a.lat, a.lon, setOf(a.id)), Place(b.lat, b.lon, setOf(b.id)), start)
                if (found.isEmpty()) none++
                assertEquals(found.map { it.seconds }.sorted(), found.map { it.seconds })
                for (x in found) {
                    var at: Stop? = a
                    var clock = start
                    for (l in x.legs) {
                        assertTrue(x.tell(), l.seconds >= 0)
                        if (l is Leg.Walk) {
                            if (l.from != null) assertEquals(at, l.from)
                            at = l.to
                        } else if (l is Leg.Ride) {
                            // Got on where one was, or a change at the same place
                            if (at != null) assertTrue(x.tell(), at == l.board || l.board == a)
                            l.train?.let { assertTrue(x.tell(), clock + 120 <= l.departure!!) }
                            assertTrue(x.tell(), l.rideSeconds > 0 && l.waitSeconds >= 0 && l.lines.isNotEmpty())
                            at = l.alight
                        }
                        clock += l.seconds
                    }
                    assertEquals(clock, x.arrival)
                }
            }
        }
        // Only some, at night
        assertTrue("none for $none", none < 20)
    }

    @Test
    fun theFirstVehicleCaughtCounts() {
        val r = router(9).routes(place("Duomo"), place("Loreto"), 33_000).first()
        val ride = r.rides[0]
        assertEquals(33_000 + 240 + ride.rideSeconds, r.withFirstWait(240).arrival)
        // Gone before one gets there: the next
        val far = Route(0, listOf(Leg.Walk(null, ride.board, 400.0, 400)) + r.legs)
        assertEquals(300 + ride.headway!!.coerceAtLeast(60).let { h -> var t = 0; while (300 + t < 400) t += h; t } + ride.rideSeconds, far.withFirstWait(300).arrival)
    }

    /** From choosing the two ends to the cards, and back the other way. */
    @Test
    fun theScreenFindsThem() {
        val app = RuntimeEnvironment.getApplication()
        Settings(app).liveTimes = false
        val vm = RoutesViewModel(app)
        fun until(done: () -> Boolean) {
            val end = System.currentTimeMillis() + 20_000
            while (!done()) {
                assertTrue("timed out: ${vm.state.value}", System.currentTimeMillis() < end)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                Thread.sleep(5)
            }
        }
        fun choose(name: String): End.At {
            vm.query(name)
            until { vm.state.value.suggestions.any { it.name.contains(name) } }
            return vm.state.value.suggestions.first().also { vm.pick(it) }
        }
        val to = choose("Loreto")
        // The phone doesn't know where it is, and that isn't waited for
        until { vm.state.value.problem == Problem.NO_POSITION }
        vm.choose(true)
        val from = choose("Duomo")
        vm.leaveAt(LocalTime.of(10, 0))
        until { !vm.state.value.searching && vm.state.value.proposals.isNotEmpty() }
        assertEquals(from.name, vm.state.value.proposals[0].route.rides.first().board.name)
        vm.swap()
        until { !vm.state.value.searching && vm.state.value.proposals.firstOrNull()?.route?.rides?.last()?.alight?.name == from.name }
        assertEquals(to, vm.state.value.from)
        // Both are offered again
        vm.choose(false)
        until { vm.state.value.suggestions == listOf(from, to) }
        vm.forget(from)
        assertEquals(listOf(to), vm.state.value.suggestions)
        vm.choose(false)
        until { vm.state.value.suggestions == listOf(to) }
        assertEquals(listOf(to), RoutesViewModel(app).also { v -> until { v.state.value.suggestions.isNotEmpty() } }.state.value.suggestions)
        // From another screen: to that stop, from where one is, whatever was asked before
        val stop = db.search("Loreto", null, null, 1).first()
        vm.goTo(stop.id)
        until { vm.state.value.problem == Problem.NO_POSITION }
        assertEquals(stop.name, (vm.state.value.to as End.At).name)
        assertEquals(End.Here, vm.state.value.from)
    }
}
