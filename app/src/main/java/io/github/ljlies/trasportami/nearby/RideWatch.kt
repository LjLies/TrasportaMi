// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import io.github.ljlies.trasportami.transit.Geo
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * One way a line gets to the stop to get off at: its stops' positions, and the seconds between
 * them. [board] is the stop to get on at, when that's known.
 */
class RidePath(
    val lat: DoubleArray, val lon: DoubleArray, val hops: IntArray, val target: Int, val trips: Int,
    val names: List<String> = emptyList(), val board: Int? = null,
) {
    init {
        require(board == null || board in 0 until target)
        require(target in 1 until lat.size && lat.size == lon.size && hops.size == lat.size - 1)
    }
}

/**
 * Tells when to get off: once past the stop before the target or, for someone going the other way
 * by mistake, past the one after it. Knows nothing of Android: it's given positions and times (in
 * milliseconds, from any clock that doesn't jump).
 *
 * The position is matched to the straight lines between stops, which a tram's rails follow closely
 * and a bus's streets less so, hence the wide tolerance.
 *
 * With a stop to get on at ([RidePath.board]) it starts by [waiting], and never rings, until the
 * way made shows one is aboard: forward along the line from that stop on, as fast as only a
 * vehicle goes. Crossing the line on foot, walking along it, or crossing it on another line isn't that.
 */
class RideWatch(private val paths: List<RidePath>) {
    enum class Source {
        /** Network positions, now and then: the stop is still far. */
        NETWORK,

        /** GPS, but not often: only because the network's position says too little. */
        GPS_FAR,

        GPS_NEAR,
    }

    enum class Alert { PAST_PREVIOUS_STOP, ESTIMATED }

    private val latT = paths[0].lat[paths[0].target]
    private val lonT = paths[0].lon[paths[0].target]
    private val kx = 111_195 * cos(Math.toRadians(latT))

    /** Metres from the target within which GPS is wanted: about three stops, wherever stops are sparse. */
    private val gpsRadius = max(MIN_GPS_RADIUS_M, paths.maxOf { p -> (max(0, p.target - 3) until p.target).maxOf { toTarget(p.lat[it], p.lon[it]) } })

    var source = Source.NETWORK
        private set

    /** Metres to the target, as the crow flies, at the last position. */
    var distance: Double? = null
        private set

    private var fixAt: Long? = null

    /** When, by the timetable, the stop before the target is reached, and the time of the position that says so. */
    private var dueAt: Long? = null
    private var dueFrom = 0L
    private var startedAt: Long? = null

    private val motion = Motion()

    /** Not aboard yet, as far as can be told. */
    var waiting = paths.any { it.board != null }
        private set

    /** The user is known to be aboard, by other means than the position. */
    fun board() {
        waiting = false
    }

    /** Has been where one gets on. */
    var wasAtBoard = false
    private var runPath: RidePath? = null
    private var runFrom = 0.0

    /** How many stops are left, the one to get off at included; null when that can't be told. */
    var stopsLeft: Int? = null
        private set

    /** The name of the next stop. */
    var nextStop: String? = null
        private set

    /** Whether the timetable could stand in for a position now. */
    val canEstimate: Boolean get() = dueAt != null

    fun lost(now: Long): Boolean = fixAt.let { it == null || now - it > LOST_MS }

    private fun toTarget(lat: Double, lon: Double) = hypot((lon - lonT) * kx, (lat - latT) * 111_195)

    /** The nearest point of a path: the stop before it, metres past that stop, and metres off the path. */
    private class Match(val path: RidePath, val stop: Int, val along: Double, val length: Double, val off: Double)

    private fun match(p: RidePath, lat: Double, lon: Double): Match {
        var best: Match? = null
        for (i in 0 until p.lat.size - 1) {
            val dx = (p.lon[i + 1] - p.lon[i]) * kx
            val dy = (p.lat[i + 1] - p.lat[i]) * 111_195
            val x = (lon - p.lon[i]) * kx
            val y = (lat - p.lat[i]) * 111_195
            val length = hypot(dx, dy)
            val f = if (length == 0.0) 0.0 else ((x * dx + y * dy) / (length * length)).coerceIn(0.0, 1.0)
            val off = hypot(x - f * dx, y - f * dy)
            if (best == null || off < best.off) best = Match(p, i, f * length, length, off)
        }
        return best!!
    }

    /** A new position; [accuracy] is its error radius in metres. */
    fun onFix(lat: Double, lon: Double, accuracy: Double, now: Long, speed: Double? = null): Alert? {
        if (startedAt == null) startedAt = now
        fixAt = now
        val d = toTarget(lat, lon)
        distance = d
        chooseSource(d, accuracy)
        motion.onFix(lat, lon, accuracy, speed, now)
        if (accuracy > ROUGH_M) return null

        // The way that fits best and, among those that fit about as well, the most usual
        val matches = paths.map { match(it, lat, lon) }
        val nearest = matches.minOf { it.off }
        val m = matches.filter { it.off <= nearest + 20 }.maxBy { it.path.trips }
        val onRoute = m.off <= max(150.0, m.length * 0.6)
        // Standing at the stop before isn't being past it
        val margin = min(40.0, m.length / 3)
        val t = m.path.target
        if (accuracy <= GOOD_M) count(m, onRoute)
        if (waiting) {
            if (accuracy <= GOOD_M) checkBoarded(m, lat, lon, accuracy, now)
            if (waiting) return null
        }
        val before = toTarget(m.path.lat[t - 1], m.path.lon[t - 1])
        val near = d <= min(150.0, before * 0.8) && (!onRoute || m.stop >= t - 2) ||
            onRoute && (m.stop == t - 1 && m.along >= margin || m.stop == t && m.along <= m.length - margin)
        // Someone walking past isn't getting off: silent, unless they're so close that it can't harm
        if (near && motion.onFoot(now) && d > 100) {
            dueAt = null
            return null
        }
        if (near) return if (accuracy <= GOOD_M) Alert.PAST_PREVIOUS_STOP else Alert.ESTIMATED

        if (onRoute && m.stop < t) {
            val done = if (m.length == 0.0) 0.0 else m.along / m.length * m.path.hops[m.stop]
            val left = (m.stop until t - 1).sumOf { m.path.hops[it] } - (if (m.stop < t - 1) done else 0.0)
            dueFrom = now
            dueAt = now + (max(0.0, left) * 1000).toLong()
        } else dueAt = null
        return null
    }

    private fun count(m: Match, onRoute: Boolean) {
        if (!onRoute || m.stop >= m.path.target) {
            stopsLeft = null
            nextStop = null
            return
        }
        // At a stop, the next one is the one after it
        val next = if (m.length - m.along < 25 && m.stop + 1 < m.path.target) m.stop + 2 else m.stop + 1
        stopsLeft = m.path.target - next + 1
        nextStop = m.path.names.getOrNull(next)
    }

    /** Metres along a path from its first stop. */
    private fun Match.position(): Double = path.lengthTo(stop) + along

    private fun RidePath.lengthTo(stop: Int): Double =
        (0 until stop).sumOf { hypot((lon[it + 1] - lon[it]) * kx, (lat[it + 1] - lat[it]) * 111_195) }

    private fun checkBoarded(m: Match, lat: Double, lon: Double, accuracy: Double, now: Long) {
        val p = m.path
        val b = p.board ?: return
        if (hypot((lon - p.lon[b]) * kx, (lat - p.lat[b]) * 111_195) <= max(60.0, accuracy)) wasAtBoard = true
        // Along the line, not just across it
        if (m.off > max(60.0, m.length * 0.3)) {
            runPath = null
            return
        }
        val here = m.position()
        if (runPath !== p || here < runFrom) {
            runPath = p
            runFrom = here
        }
        val made = here - max(runFrom, p.lengthTo(b))
        // Two stops on from there is a ride even if no speed was ever seen
        if (made >= BOARDED_M && motion.inVehicle(now) || wasAtBoard && m.stop >= b + 2) waiting = false
    }

    /** Once on, GPS stays on; it's only asked for more or less often. */
    private fun chooseSource(d: Double, accuracy: Double) {
        // The nearest the target could be by the time of the next position
        fun soon(everyMs: Long) = d - accuracy - MAX_SPEED * everyMs / 1000 <= gpsRadius
        source = when {
            soon(if (source == Source.NETWORK) NETWORK_EVERY_MS else GPS_FAR_EVERY_MS) -> Source.GPS_NEAR
            source == Source.NETWORK -> Source.NETWORK
            else -> Source.GPS_FAR
        }
    }

    /** To be called now and then, positions or not (see [nextTick]). */
    fun onTick(now: Long): Alert? {
        val start = startedAt ?: now.also { startedAt = it }
        if (source == Source.NETWORK && now - (fixAt ?: start) >= LOST_MS) source = Source.GPS_NEAR
        if (waiting) return null
        val due = dueAt ?: return null
        return if (now >= due && now - dueFrom >= ESTIMATE_AFTER_MS) Alert.ESTIMATED else null
    }

    /** The network can't be used on this phone, or is switched off. */
    fun networkUnavailable() {
        if (source == Source.NETWORK) source = Source.GPS_NEAR
    }

    /** When [onTick] next has something to say, unless a position comes first. */
    fun nextTick(now: Long): Long {
        val gps = if (source == Source.NETWORK) (fixAt ?: startedAt ?: now) + LOST_MS else Long.MAX_VALUE
        val due = dueAt?.let { max(it, dueFrom + ESTIMATE_AFTER_MS) } ?: Long.MAX_VALUE
        return max(now + 1_000, min(min(gps, due), now + 5 * 60_000L))
    }

    companion object {
        const val NETWORK_EVERY_MS = 30_000L
        const val GPS_FAR_EVERY_MS = 10_000L
        const val GPS_NEAR_EVERY_MS = 2_000L
        const val MIN_GPS_RADIUS_M = 900.0

        /** Metres a second: 50 km/h. */
        private const val MAX_SPEED = 14.0

        /** Positions this good tell where along the line one is; up to [ROUGH_M], more or less. */
        private const val GOOD_M = 100.0
        private const val ROUGH_M = 300.0
        const val LOST_MS = 75_000L

        /** How far along the line from the stop to get on at shows one is aboard. */
        private const val BOARDED_M = 150.0
        private const val ESTIMATE_AFTER_MS = 60_000L
    }
}

/** After the alert: tells when the stop at [lat], [lon] has been reached and left behind, and there's nothing more to say. */
class Arrival(private val lat: Double, private val lon: Double, private val atStopMs: Long = AT_STOP_MS) {
    private var reachedAt: Long? = null
    private var nearest = Double.MAX_VALUE

    /**
     * Whether the ride is over: a while after getting to the stop, or once well away from it. Never
     * by speed: a tram can crawl, or be held just short of the stop.
     */
    fun onFix(lat: Double, lon: Double, accuracy: Double, now: Long): Boolean {
        val d = Geo.distance(lat, lon, this.lat, this.lon)
        if (accuracy <= 100) {
            nearest = minOf(nearest, d)
            if (reachedAt == null && d <= accuracy.coerceIn(40.0, 60.0)) reachedAt = now
        }
        val reached = reachedAt
        return if (reached != null) now - reached >= atStopMs || accuracy <= 100 && d > accuracy + LEFT_M
        // The positions skipped the stop itself, but the way is now away from it
        else nearest < 200 && accuracy <= 100 && d > nearest + accuracy + 100
    }

    companion object {
        private const val AT_STOP_MS = 2 * 60_000L

        /** With more to come after this ride: what comes next can be shown sooner. */
        const val AT_CHANGE_MS = 40_000L
        private const val LEFT_M = 140

        /** With no position to tell, this long after the alert. */
        const val ENDS_AFTER_MS = 5 * 60_000L
    }
}
