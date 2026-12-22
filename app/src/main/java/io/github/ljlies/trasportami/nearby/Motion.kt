// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import io.github.ljlies.trasportami.transit.Geo

/**
 * Tells a ride from a walk by how fast the phone moves. A tram averages little more than a run,
 * stops and lights included, but between two stops it always goes faster than anyone walks.
 */
class Motion {
    private class Fix(val lat: Double, val lon: Double, val accuracy: Double, val at: Long)

    private var last: Fix? = null
    private var walkedFrom: Fix? = null
    private var walkedWindows = 0
    private var fastSince: Long? = null
    private var vehicleAt: Long? = null

    /** [speed] is the one the position came with (GPS's), in metres a second. Times in milliseconds. */
    fun onFix(lat: Double, lon: Double, accuracy: Double, speed: Double?, now: Long) {
        val fix = Fix(lat, lon, accuracy, now)
        // One fast reading can be a glitch: it must hold
        if (speed != null && accuracy <= 50 && speed >= VEHICLE_SPEED) {
            val since = fastSince ?: now.also { fastSince = it }
            if (now - since >= 3_000) vehicleAt = now
        } else fastSince = null
        // Without a speed, by the way made in a while, less what the error could account for
        val from = last ?: fix.also { last = it }
        val elapsed = now - from.at
        if (elapsed >= 20_000) {
            val made = Geo.distance(from.lat, from.lon, lat, lon) - maxOf(from.accuracy, accuracy)
            val fast = made / (elapsed / 1000.0) >= AVERAGE_SPEED
            if (fast) vehicleAt = now
            // Rough positions need a longer way to tell
            if (fast || elapsed >= 90_000) last = fix
        }
        // On foot only if it can't have been faster, whatever the error, and did move
        val walk = walkedFrom ?: fix.also { walkedFrom = it }
        val walked = now - walk.at
        if (walked >= 60_000) {
            val d = Geo.distance(walk.lat, walk.lon, lat, lon)
            val error = maxOf(walk.accuracy, accuracy)
            if ((d + error) / (walked / 1000.0) <= WALK_SPEED && d - error >= 40) walkedWindows++ else walkedWindows = 0
            walkedFrom = fix
        }
    }

    /** Going faster than on foot now, or shortly before (a vehicle stops often). */
    fun inVehicle(now: Long): Boolean = vehicleAt.let { it != null && now - it <= 90_000 }

    /** Has clearly been walking for some minutes. Never true of someone who hasn't moved: they may be aboard. */
    fun onFoot(now: Long): Boolean = !inVehicle(now) && walkedWindows >= 2

    private companion object {
        /** 16 km/h */
        const val VEHICLE_SPEED = 4.5

        /** 11 km/h */
        const val AVERAGE_SPEED = 3.0

        /** 7 km/h */
        const val WALK_SPEED = 2.0
    }
}
