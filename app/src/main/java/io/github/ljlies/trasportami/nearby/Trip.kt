// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Mode
import java.time.Instant

/** Buses and trams: the rides whose stops the phone's position can tell apart. */
val Leg.Ride.onSurface: Boolean get() = lines[0].first.mode.let { it == Mode.BUS || it == Mode.TRAM }
val Leg.Ride.byMetro: Boolean get() = lines[0].first.mode == Mode.METRO

/**
 * A route being followed to the place [to]. It has two steps for each ride: getting to the stop
 * and on board, then getting off.
 */
class Trip(
    val route: Route,
    val to: String,
    /** The moment the route's start stands for. */
    val base: Instant,
    /** Started by itself, on leaving the app: it may not be the way taken, or nobody may be leaving. */
    val auto: Boolean = false,
) {
    val steps: Int = route.rides.size * 2
    val firstDeparture: Instant = route.rides.firstOrNull()?.let { departure(it, base, start = true) } ?: base

    /** The legs from after ride [i] to the end, in seconds. */
    fun secondsAfter(i: Int): Int = route.legs.dropWhile { it !== route.rides[i] }.drop(1).sumOf { it.seconds }

    /** When [ride] should leave, if its stop is headed for at [from]. */
    fun departure(ride: Leg.Ride, from: Instant, start: Boolean = false): Instant {
        ride.departure?.let { return base.plusSeconds((it - route.start).toLong()) }
        val before = route.legs.takeWhile { it !== ride }
        val walk = if (start) before else before.takeLastWhile { it is Leg.Walk }
        return from.plusSeconds((walk.sumOf { it.seconds } + ride.waitSeconds).toLong())
    }
}

/** How far a [trip] has got. */
data class TripState(
    val trip: Trip,
    /** Even: to the stop of ride step / 2; odd: aboard it. */
    val step: Int,
    val stopsLeft: Int?,
    /** When the vehicle to take leaves, before getting on it. */
    val departure: Instant?,
    val arrival: Instant,
)

/**
 * Tells the end of a metro or train ride, where there may be no position until one is out again:
 * by being at the station to get off at, or at the next stop to go to, not before some of the
 * ride's time has passed.
 */
class RailWatch(private val alight: Pair<Double, Double>, private val next: Pair<Double, Double>?, private val rideSeconds: Int) {
    fun over(lat: Double, lon: Double, accuracy: Double, elapsedSeconds: Long): Boolean {
        if (elapsedSeconds < rideSeconds * 0.4 || accuracy > MAX_ERROR_M) return false
        fun at(p: Pair<Double, Double>, metres: Double) = Geo.distance(lat, lon, p.first, p.second) <= metres
        return at(alight, STATION_M) || next != null && at(next, NEXT_STOP_M)
    }

    private companion object {
        const val MAX_ERROR_M = 150.0

        /** Stations are long, and their exits can be far apart. */
        const val STATION_M = 200.0
        const val NEXT_STOP_M = 80.0
    }
}
