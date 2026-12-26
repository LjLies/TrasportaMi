// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import io.github.ljlies.trasportami.transit.Geo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One of the ways a line runs: its stops' positions, and how many trips a week go that way. */
class LinePath(val lat: DoubleArray, val lon: DoubleArray, val trips: Int)

/**
 * Tells the next stop of the line one is riding, without knowing where one is going. A ticket says
 * the line but not the direction, and the two directions mostly share their streets: the
 * direction is the one along which the positions advance.
 */
class LineWatch(private val paths: List<LinePath>) {
    private val kx = 111_195 * cos(Math.toRadians(paths[0].lat[0]))

    private inner class Way(val path: LinePath) {
        /** Metres from the first stop to each. */
        val at = DoubleArray(path.lat.size).also { a ->
            for (i in 1 until a.size) a[i] = a[i - 1] + hypot((path.lon[i] - path.lon[i - 1]) * kx, (path.lat[i] - path.lat[i - 1]) * 111_195)
        }
        var position = Double.NaN
        var off = Double.MAX_VALUE

        /** Metres made forward lately; negative when going the other way. */
        var run = 0.0

        /** The nearest point of the way, or the one nearer to where it was if it passes twice. */
        fun move(lat: Double, lon: Double, reach: Double) {
            var best = Double.MAX_VALUE
            var bestAt = 0.0
            var bestOff = 0.0
            for (i in 0 until at.size - 1) {
                val dx = (path.lon[i + 1] - path.lon[i]) * kx
                val dy = (path.lat[i + 1] - path.lat[i]) * 111_195
                val x = (lon - path.lon[i]) * kx
                val y = (lat - path.lat[i]) * 111_195
                val length = at[i + 1] - at[i]
                val f = if (length == 0.0) 0.0 else ((x * dx + y * dy) / (length * length)).coerceIn(0.0, 1.0)
                val d = hypot(x - f * dx, y - f * dy)
                val p = at[i] + f * length
                val cost = d + if (position.isNaN()) 0.0 else min(80.0, max(0.0, abs(p - position) - reach) * 0.2)
                if (cost < best) {
                    best = cost
                    bestAt = p
                    bestOff = d
                }
            }
            if (!position.isNaN()) {
                val made = bestAt - position
                // Further than one can have gone: it's another passage of the line, not progress
                run = if (abs(made) > reach) 0.0 else (run + made).coerceIn(-RUN_M, RUN_M)
            }
            position = bestAt
            off = bestOff
        }
    }

    private val ways = paths.map { Way(it) }
    private val motion = Motion()
    private var way: Way? = null
    private var lastAt: Long? = null
    private var fixAt: Long? = null
    private var roughSince: Long? = null
    private var offSince: Long? = null
    private var footSince: Long? = null
    private var stillFrom: Triple<Double, Double, Long>? = null

    /** The way it's going (an index in the paths) and the next stop (an index in that); null while unknown. */
    var next: Pair<Int, Int>? = null
        private set

    /** Metres to the next stop, as the crow flies. */
    var distance: Double? = null
        private set

    /** The network's positions are missing, or too rough to tell a stop from the next. */
    fun needsGps(now: Long): Boolean = lost(now) || roughSince.let { it != null && now - it >= 45_000 }

    fun lost(now: Long): Boolean = fixAt.let { it == null || now - it > RideWatch.LOST_MS }

    /** A new position. Returns whether the user has clearly left the line. */
    fun onFix(lat: Double, lon: Double, accuracy: Double, now: Long, speed: Double? = null): Boolean {
        if (accuracy > 100) {
            if (roughSince == null) roughSince = now
            // Even a rough one can say it's far
            return if (accuracy <= 1_000) left(lat, lon, accuracy, now) else false
        }
        roughSince = null
        motion.onFix(lat, lon, accuracy, speed, now)
        val reach = lastAt.let { if (it == null) 0.0 else MAX_SPEED * (now - it) / 1000 + accuracy + 100 }
        lastAt = now
        fixAt = now
        for (w in ways) w.move(lat, lon, reach)
        choose(lat, lon, accuracy)
        return left(lat, lon, accuracy, now)
    }

    private fun choose(lat: Double, lon: Double, accuracy: Double) {
        val nearest = ways.minOf { it.off }
        val here = ways.filter { it.off <= max(ON_ROUTE_M, accuracy) && it.off <= nearest + 40 && it.run >= DIRECTION_M }
        // Kept while it holds; otherwise the most usual of the ways that advance
        val w = way?.takeIf { it in here } ?: here.maxWithOrNull(compareBy({ it.run >= RUN_M * 0.9 }, { it.path.trips }))
        // Stopped, or a bit off the line: still going that way, unless it went back
        val kept = w ?: way?.takeIf { it.run > 0 && it.off <= ON_ROUTE_M }
        way = kept
        if (kept == null) {
            next = null
            distance = null
            return
        }
        // At a stop, the next one is the one after it
        val i = kept.at.indices.firstOrNull { kept.at[it] > kept.position + AT_STOP_M } ?: kept.at.lastIndex
        next = ways.indexOf(kept) to i
        distance = Geo.distance(lat, lon, kept.path.lat[i], kept.path.lon[i])
    }

    /**
     * Whether the line has been left. Slowly on purpose: lines get diverted, and trams stand in
     * queues. Far from it for some minutes, walking for some minutes, or long in one place.
     */
    private fun left(lat: Double, lon: Double, accuracy: Double, now: Long): Boolean {
        val off = ways.minOf { w -> w.path.lat.indices.minOf { Geo.distance(lat, lon, w.path.lat[it], w.path.lon[it]) } }
            .let { if (accuracy <= 100) min(it, ways.minOf { w -> w.off }) else it }
        offSince = if (off - accuracy > LEFT_M) offSince ?: now else null
        footSince = if (motion.onFoot(now)) footSince ?: now else null
        val still = stillFrom
        if (still == null || Geo.distance(lat, lon, still.first, still.second) > max(STILL_M, accuracy)) stillFrom = Triple(lat, lon, now)
        // Nowhere near the line to begin with: not on it
        if (next == null && off - accuracy > 1_000) return true
        return offSince.let { it != null && now - it >= OFF_MS } || footSince.let { it != null && now - it >= FOOT_MS } ||
            now - stillFrom!!.third >= STILL_MS
    }

    companion object {
        private const val MAX_SPEED = 20.0
        private const val RUN_M = 300.0

        /** Progress that tells the direction. */
        private const val DIRECTION_M = 80.0
        private const val AT_STOP_M = 25.0

        /** The way between stops is drawn straight here, the streets aren't. */
        private const val ON_ROUTE_M = 200.0
        private const val LEFT_M = 300.0
        private const val OFF_MS = 3 * 60_000L

        /** After the two minutes [Motion] takes to be sure. */
        private const val FOOT_MS = 2 * 60_000L
        private const val STILL_M = 100.0
        private const val STILL_MS = 20 * 60_000L
    }
}
