// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One way a line gets to the stop to get off at: its stops' positions, and the seconds between them. */
class RidePath(val lat: DoubleArray, val lon: DoubleArray, val hops: IntArray, val target: Int, val trips: Int) {
    init {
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
    fun onFix(lat: Double, lon: Double, accuracy: Double, now: Long): Alert? {
        if (startedAt == null) startedAt = now
        fixAt = now
        val d = toTarget(lat, lon)
        distance = d
        chooseSource(d, accuracy)
        if (accuracy > ROUGH_M) return null

        // The way that fits best and, among those that fit about as well, the most usual
        val matches = paths.map { match(it, lat, lon) }
        val nearest = matches.minOf { it.off }
        val m = matches.filter { it.off <= nearest + 20 }.maxBy { it.path.trips }
        val onRoute = m.off <= max(150.0, m.length * 0.6)
        // Standing at the stop before isn't being past it
        val margin = min(40.0, m.length / 3)
        val t = m.path.target
        val before = toTarget(m.path.lat[t - 1], m.path.lon[t - 1])
        val near = d <= min(150.0, before * 0.8) && (!onRoute || m.stop >= t - 2) ||
            onRoute && (m.stop == t - 1 && m.along >= margin || m.stop == t && m.along <= m.length - margin)
        if (near) return if (accuracy <= GOOD_M) Alert.PAST_PREVIOUS_STOP else Alert.ESTIMATED

        if (onRoute && m.stop < t) {
            val done = if (m.length == 0.0) 0.0 else m.along / m.length * m.path.hops[m.stop]
            val left = (m.stop until t - 1).sumOf { m.path.hops[it] } - (if (m.stop < t - 1) done else 0.0)
            dueFrom = now
            dueAt = now + (max(0.0, left) * 1000).toLong()
        } else dueAt = null
        return null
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
        private const val ESTIMATE_AFTER_MS = 60_000L
    }
}
