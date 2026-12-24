// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.routes

import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Stop
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A sequence of [stops] (positions in [Network.stops]) that a bus, tram or metro line runs through. */
class Run(
    val line: Line, val headsign: String, val stops: IntArray,
    /** Seconds from the first stop to each. */
    val at: IntArray,
    /** Trips leaving the first stop in each hour of a weekday, a Saturday and a Sunday (72 values). */
    val starts: ByteArray,
) {
    /** Trips an hour passing the [i]th stop at [second] of a day of type [dayType]. */
    fun rate(i: Int, dayType: Int, second: Int): Int = starts[dayType * 24 + Math.floorMod(second - at[i], DAY) / 3600].toInt() and 0xff
}

/** One train on the day searched, with the time (seconds from that day's midnight) at each stop. */
class Train(val line: Line, val headsign: String, val number: String, val stops: IntArray, val times: IntArray)

private const val DAY = 86_400

/** All the stops and lines, ready to be searched. */
class Network(val stops: List<Stop>, val runs: List<Run>) {
    private val byLat = stops.indices.sortedBy { stops[it].lat }.toIntArray()
    private val lats = DoubleArray(byLat.size) { stops[byLat[it]].lat }
    val index: Map<Long, Int> = stops.indices.associateBy { stops[it].id }

    /** For each run and stop: the runs of the same line that go on to the same next stop, as (run, position) pairs. */
    internal val together: Array<Array<IntArray?>>

    init {
        val groups = HashMap<Triple<Long, Int, Int>, MutableList<Int>>()
        for ((r, run) in runs.withIndex()) for (i in 0 until run.stops.size - 1)
            groups.getOrPut(Triple(run.line.id, run.stops[i], run.stops[i + 1])) { mutableListOf() }.let { it += r; it += i }
        val arrays = groups.mapValues { it.value.toIntArray() }
        together = Array(runs.size) { r ->
            val run = runs[r]
            Array(run.stops.size) { i -> if (i == run.stops.size - 1) null else arrays[Triple(run.line.id, run.stops[i], run.stops[i + 1])] }
        }
    }

    /** Stops within [metres] of a place, with their distance. */
    fun near(lat: Double, lon: Double, metres: Double): List<Pair<Int, Double>> {
        val d = metres / 111_195
        var i = lats.binarySearch(lat - d).let { if (it < 0) -it - 1 else it }
        val out = ArrayList<Pair<Int, Double>>()
        while (i < lats.size && lats[i] <= lat + d) {
            val s = stops[byLat[i]]
            if (kotlin.math.abs(s.lon - lon) <= d * 1.6) {
                val m = Geo.distance(lat, lon, s.lat, s.lon)
                if (m <= metres) out += byLat[i] to m
            }
            i++
        }
        return out
    }

    private val around = arrayOfNulls<List<Pair<Int, Double>>>(stops.size)

    /** The stops one can change to on foot from [stop]. */
    internal fun around(stop: Int): List<Pair<Int, Double>> =
        around[stop] ?: near(stops[stop].lat, stops[stop].lon, CHANGE_M).also { around[stop] = it }

    private companion object {
        const val CHANGE_M = 500.0
    }
}

sealed class Leg {
    abstract val seconds: Int

    /** On foot; from or to the start or the end of the trip when [from] or [to] is null. */
    class Walk(val from: Stop?, val to: Stop?, val metres: Double, override val seconds: Int) : Leg()

    class Ride(
        val board: Stop, val alight: Stop,
        /** What can be taken, the most frequent first: often several lines do. */
        val lines: List<Pair<Line, String>>,
        /** The stops in between. */
        val through: List<Stop>,
        val waitSeconds: Int, val rideSeconds: Int,
        /** Seconds between departures, unless it's a scheduled train. */
        val headway: Int?,
        val train: Train? = null, val departure: Int? = null,
    ) : Leg() {
        override val seconds get() = waitSeconds + rideSeconds
    }
}

/** A way to get there; [start] is in seconds from midnight. */
class Route(val start: Int, val legs: List<Leg>) {
    val seconds: Int = legs.sumOf { it.seconds }
    val rides: List<Leg.Ride> = legs.filterIsInstance<Leg.Ride>()
    val metres: Double = legs.sumOf { (it as? Leg.Walk)?.metres ?: 0.0 }
    val arrival: Int get() = start + seconds

    /** Whether it's the same way to go as [other], even if searched for or timed again. */
    fun sameWayAs(other: Route): Boolean {
        fun rides(r: Route) = r.rides.map { listOf(it.board.id, it.alight.id, it.lines[0].first.short, it.train?.number) }
        return rides(this) == rides(other)
    }

    /** Whether it ends by getting off [line] at the stop named [stop]. */
    fun endsWith(line: String, stop: String): Boolean =
        rides.lastOrNull()?.let { r -> r.alight.name == stop && r.lines.any { it.first.short.equals(line, ignoreCase = true) } } == true

    /** What makes it another way: the lines taken, and for trains, of which several often do, the stations. */
    internal val key: List<String> = rides.map { r -> if (r.train != null) "${r.board.name}>${r.alight.name}" else r.lines[0].first.short }

    /**
     * The same way when the first vehicle is known to pass in [wait] seconds from the start: that
     * one if it can be caught, otherwise the one after it.
     */
    fun withFirstWait(wait: Int): Route {
        val i = legs.indexOfFirst { it is Leg.Ride }
        val r = legs.getOrNull(i) as? Leg.Ride ?: return this
        val headway = r.headway ?: return this
        val there = legs.take(i).sumOf { it.seconds }
        var t = wait
        while (t < there) t += max(60, headway)
        return Route(start, legs.toMutableList().also {
            it[i] = Leg.Ride(r.board, r.alight, r.lines, r.through, t - there, r.rideSeconds, r.headway)
        })
    }
}

/** A place to start from or go to: a position, or a stop's poles (or stations) of the same name. */
class Place(val lat: Double, val lon: Double, val stops: Set<Long> = emptySet())

/**
 * Finds ways to get from a place to another by timetable: buses, trams and metro by how often they
 * run at that hour (the wait is half the time between two), trains at their times. It works in
 * rounds, one more vehicle each, keeping for each stop the best way to be there ("RAPTOR").
 */
class Router(private val net: Network, private val trains: List<Train>, private val dayType: Int, private val kmh: Double) {
    private class Taste(
        /** Each second on foot counts this much more. */
        val walk: Double = 0.4,
        /** Seconds each change counts for, besides the time it takes. */
        val change: Int = 150,
        val without: Set<Long> = emptySet(),
        val withoutTrains: Set<String> = emptySet(),
    )

    private val n = net.stops.size
    private fun walkSeconds(metres: Double) = (Geo.walkMinutes(metres, kmh) * 60).roundToInt()

    /** The best few ways, the quickest first; empty when there's no service. */
    fun routes(from: Place, to: Place, start: Int, limit: Int = 5): List<Route> {
        val direct = Geo.distance(from.lat, from.lon, to.lat, to.lon)
        val found = LinkedHashMap<List<String>, Route>()
        fun add(all: List<Route>) {
            for (r in all) found[r.key]?.let { if (it.seconds <= r.seconds) null else it }.let { old ->
                if (old != null || r.key !in found) found[r.key] = r
            }
        }
        add(search(from, to, start, Taste()))
        add(search(from, to, start, Taste(walk = 3.0)))
        add(search(from, to, start, Taste(change = 900)))
        // Other ways: doing without each of the lines of the best one
        found.values.minByOrNull { it.seconds }?.let { best ->
            for (r in best.rides.take(3)) {
                val t = r.train
                add(search(from, to, start, if (t != null) Taste(withoutTrains = setOf(t.line.short)) else Taste(without = r.lines.map { it.first.id }.toSet())))
            }
            val lines = best.rides.filter { it.train == null }.flatMap { r -> r.lines.map { it.first.id } }.toSet()
            if (best.rides.size > 1 && lines.isNotEmpty()) add(search(from, to, start, Taste(without = lines)))
        }
        val walk = walkSeconds(direct).let { Route(start, listOf(Leg.Walk(null, null, direct, it))) }
        val best = min(found.values.minOfOrNull { it.seconds } ?: Int.MAX_VALUE, walk.seconds)
        // Slower than walking there is no use
        val useful = found.values.filter { it.seconds < walk.seconds }.toMutableList()
        if (walk.seconds <= MAX_WALK_S && walk.seconds <= best + 900L) useful += walk
        val all = useful.sortedBy { it.seconds }
        // Not a quicker way with a needless change added
        val sorted = all.filter { r -> r.rides.isEmpty() || all.none { o -> o.seconds < r.seconds && o.rides.size in 1 until r.rides.size && r.key.containsAll(o.key) } }
        return sorted.filter { r ->
            r.seconds <= best + max(480, best / 3) ||
                // Slower, but with fewer changes or much less walking than all the quicker ones
                r.seconds <= best * 1.7 + 300 && sorted.none { o ->
                    o.seconds < r.seconds && (o.rides.size <= r.rides.size) && o.metres <= r.metres + 250
                }
        }.take(limit)
    }

    /** How long a line's vehicle is waited for at [t]: half the time between two, or until the service starts again. */
    private fun wait(rate: (Int) -> Int, t: Int): Int {
        val now = rate(t)
        if (now > 0) return 1800 / now
        for (ahead in 1..3) {
            // The hours are counted from the first stop, so this is approximate
            val later = rate(t + ahead * 3600)
            if (later > 0) return ahead * 3600 - 1800 + 1800 / later
        }
        return NEVER
    }

    private fun rate(group: IntArray, t: Int): Int {
        var sum = 0
        for (k in group.indices step 2) sum += net.runs[group[k]].rate(group[k + 1], dayType, t)
        return sum
    }

    /** Getting to the platform, and back out. */
    private fun entry(line: Line) = when (line.mode) { Mode.METRO -> 100; Mode.TRAIN -> 120; else -> 0 }
    private fun exit(line: Line) = when (line.mode) { Mode.METRO -> 60; Mode.TRAIN -> 60; else -> 0 }

    /** What's known of a stop after some vehicles: when one can be there, at what cost, and how. */
    private inner class Labels {
        val time = IntArray(n)
        val cost = IntArray(n) { NEVER }

        /** The run or train ridden (trains after the runs), and the positions of boarding and alighting in it. */
        val via = IntArray(n) { -1 }
        val boarded = IntArray(n)
        val alighted = IntArray(n)

        /** For labels after the walk: the stop walked from. */
        val from = IntArray(n) { -1 }
    }

    private fun search(from: Place, to: Place, start: Int, taste: Taste): List<Route> {
        val ends = IntArray(n) { -1 }
        val reach = max(ACCESS_M, 1.0)
        for ((s, m) in reachable(to, reach)) ends[s] = walkSeconds(m)
        val rode = ArrayList<Labels>()
        val there = ArrayList<Labels>()
        val first = Labels()
        val fresh = BooleanArray(n)
        for ((s, m) in reachable(from, reach)) {
            val w = walkSeconds(m)
            first.time[s] = start + w
            first.cost[s] = (w * (1 + taste.walk)).toInt()
            fresh[s] = true
        }
        rode += Labels()
        there += first
        val best = first.cost.copyOf()
        val bestRode = IntArray(n) { NEVER }
        var bound = NEVER
        val ways = ArrayList<Pair<Int, Int>>() // vehicles, last stop
        for (k in 1..MAX_VEHICLES) {
            val before = there[k - 1]
            val now = Labels()
            var any = false
            fun arrive(s: Int, t: Int, c: Int, via: Int, b: Int, a: Int) {
                if (c >= now.cost[s] || c >= bestRode[s] || c >= bound) return
                now.cost[s] = c
                now.time[s] = t
                now.via[s] = via
                now.boarded[s] = b
                now.alighted[s] = a
                bestRode[s] = c
                any = true
                if (ends[s] >= 0) bound = min(bound, c + (ends[s] * (1 + taste.walk)).toInt() + SLACK_S)
            }
            val penalty = if (k > 1) taste.change else 0
            for ((r, run) in net.runs.withIndex()) {
                if (run.line.id in taste.without) continue
                val at = run.at
                var on = -1
                var onCost = 0
                var onTime = 0
                for (i in run.stops.indices) {
                    val s = run.stops[i]
                    if (on >= 0) arrive(s, onTime + at[i] - at[on] + exit(run.line), onCost + at[i] - at[on] + exit(run.line), r, on, i)
                    if (!fresh[s] || i == run.stops.lastIndex) continue
                    val t = before.time[s] + entry(run.line)
                    // The line's other runs on the same way count, as long as this one runs at that hour too
                    val w = if (run.rate(i, dayType, t) > 0) 1800 / rate(net.together[r][i]!!, t) else wait({ run.rate(i, dayType, it) }, t)
                    if (w >= NEVER) continue
                    val c = before.cost[s] + entry(run.line) + w + penalty
                    if (on < 0 || c < onCost + at[i] - at[on]) {
                        on = i
                        onCost = c
                        onTime = t + w
                    }
                }
            }
            for ((r, train) in trains.withIndex()) {
                if (train.line.short in taste.withoutTrains) continue
                var on = -1
                var onCost = 0
                for (i in train.stops.indices) {
                    val s = train.stops[i]
                    if (on >= 0) arrive(s, train.times[i] + exit(train.line), onCost + train.times[i] - train.times[on] + exit(train.line), net.runs.size + r, on, i)
                    if (!fresh[s] || i == train.stops.lastIndex) continue
                    val ready = before.time[s] + entry(train.line)
                    if (ready > train.times[i]) continue
                    val c = before.cost[s] + train.times[i] - before.time[s] + penalty
                    if (on < 0 || c < onCost + train.times[i] - train.times[on]) {
                        on = i
                        onCost = c
                    }
                }
            }
            rode += now
            if (!any) break
            // The best way to end here
            var end = -1
            var endCost = NEVER
            for (s in 0 until n) if (ends[s] >= 0 && now.cost[s] < NEVER) {
                val c = now.cost[s] + (ends[s] * (1 + taste.walk)).toInt()
                if (c < endCost) {
                    endCost = c
                    end = s
                }
            }
            if (end >= 0) ways += k to end
            // Changes on foot
            val walked = Labels()
            fresh.fill(false)
            for (s in 0 until n) if (now.cost[s] < NEVER) for ((o, m) in net.around(s)) {
                val w = if (o == s) 0 else walkSeconds(m)
                val c = now.cost[s] + (w * (1 + taste.walk)).toInt()
                if (c < best[o] && c < walked.cost[o]) {
                    walked.cost[o] = c
                    walked.time[o] = now.time[s] + w
                    walked.from[o] = s
                }
            }
            for (s in 0 until n) if (walked.cost[s] < best[s]) {
                best[s] = walked.cost[s]
                fresh[s] = true
            }
            there += walked
        }
        return ways.mapNotNull { (k, s) -> build(from, to, start, rode, there, k, s) }
    }

    private fun reachable(p: Place, metres: Double): List<Pair<Int, Double>> {
        val own = p.stops.mapNotNull { net.index[it] }.map { it to 0.0 }
        var near = net.near(p.lat, p.lon, metres)
        // Out of town, the nearest stops can be further
        if (own.isEmpty() && near.size < 3) near = net.near(p.lat, p.lon, FAR_M)
        return own + near.filter { (s, _) -> own.none { it.first == s } }
    }

    private fun build(from: Place, to: Place, start: Int, rode: List<Labels>, there: List<Labels>, vehicles: Int, last: Int): Route? {
        class Hop(val via: Int, val b: Int, val a: Int)
        val hops = ArrayDeque<Hop>()
        var s = last
        for (k in vehicles downTo 1) {
            val l = rode[k]
            hops.addFirst(Hop(l.via[s], l.boarded[s], l.alighted[s]))
            val board = stopsOf(l.via[s])[l.boarded[s]]
            s = if (k > 1) there[k - 1].from[board] else board
        }
        val legs = ArrayList<Leg>()
        var t = start
        fun walk(a: Stop?, b: Stop?, m: Double) {
            if (m <= 0.0) return
            val w = walkSeconds(m)
            legs += Leg.Walk(a, b, m, w)
            t += w
        }
        var at: Stop? = null
        for (h in hops) {
            val seq = stopsOf(h.via)
            val board = net.stops[seq[h.b]]
            val alight = net.stops[seq[h.a]]
            walk(at, board, if (at == null) (if (board.id in from.stops) 0.0 else Geo.distance(from.lat, from.lon, board.lat, board.lon))
                else if (at.id == board.id) 0.0 else Geo.distance(at.lat, at.lon, board.lat, board.lon))
            val leg = if (h.via >= net.runs.size) {
                // With what comes before worked out in full, that train may be gone, or an earlier one do
                val c = nextTrain(seq[h.b], seq[h.a], t) ?: return null
                val (train, b, a) = c
                Leg.Ride(board, alight, listOf(train.line to train.headsign), between(train.stops, b, a), train.times[b] - t,
                    train.times[a] - train.times[b] + exit(train.line), null, train, train.times[b])
            } else ride(net.runs[h.via], h.b, h.a, t)
            legs += leg
            t += leg.seconds
            at = alight
        }
        val end = at!!
        walk(end, null, if (end.id in to.stops) 0.0 else Geo.distance(end.lat, end.lon, to.lat, to.lon))
        return Route(start, legs)
    }

    /** The train from [board] that one ready at [t] gets to [alight] first with, and where in it those are. */
    private fun nextTrain(board: Int, alight: Int, t: Int): Triple<Train, Int, Int>? = trains.mapNotNull { tr ->
        val a = tr.stops.lastIndexOf(alight)
        val b = tr.stops.indexOf(board)
        if (b < 0 || a <= b || tr.times[b] < t + entry(tr.line)) null else Triple(tr, b, a)
    }.minByOrNull { (tr, _, a) -> tr.times[a] }

    private fun between(seq: IntArray, b: Int, a: Int) = (b + 1 until a).map { net.stops[seq[it]] }

    private fun stopsOf(via: Int) = if (via < net.runs.size) net.runs[via].stops else trains[via - net.runs.size].stops

    private val calling: Map<Int, List<Int>> by lazy {
        val m = HashMap<Int, MutableList<Int>>()
        for ((r, run) in net.runs.withIndex()) for (s in run.stops.distinct()) m.getOrPut(s) { mutableListOf() } += r
        m
    }

    /** A ride from a stop to another, with every line that does it in about the same time. */
    private fun ride(run: Run, b: Int, a: Int, t: Int): Leg.Ride {
        val board = run.stops[b]
        val alight = run.stops[a]
        val usual = run.at[a] - run.at[b]
        class Option(val run: Run, val b: Int, val seconds: Int)
        val ready = t + entry(run.line)
        val options = calling[board].orEmpty().mapNotNull { r ->
            val o = net.runs[r]
            val j = o.stops.lastIndexOf(alight)
            val i = (j - 1 downTo 0).firstOrNull { o.stops[it] == board } ?: return@mapNotNull null
            if (o.line.mode != run.line.mode && Mode.METRO in listOf(o.line.mode, run.line.mode)) return@mapNotNull null
            Option(o, i, o.at[j] - o.at[i]).takeIf { it.seconds <= usual * 1.25 + 60 }
        }
        val w = wait({ x -> options.sumOf { it.run.rate(it.b, dayType, x) } }, ready).let { if (it >= NEVER) 3600 else it }
        val rates = options.map { it to it.run.rate(it.b, dayType, ready + if (w > 1800) w else 0) }
        val running = rates.filter { it.second > 0 }.ifEmpty { listOf(Option(run, b, usual) to 1) }
        val total = running.sumOf { it.second }
        val lines = running.groupBy { it.first.run.line.id }.values.sortedByDescending { g -> g.sumOf { it.second } }
            .map { g -> g.maxBy { it.second }.first.run.let { it.line to it.headsign } }
        return Leg.Ride(
            net.stops[board], net.stops[alight], lines, between(run.stops, b, a), w + entry(run.line),
            running.sumOf { it.first.seconds.toLong() * it.second }.div(total).toInt() + exit(run.line), 3600 / total,
        )
    }

    private companion object {
        const val NEVER = 1_000_000
        const val MAX_VEHICLES = 4
        const val ACCESS_M = 1_100.0
        const val FAR_M = 4_000.0
        const val MAX_WALK_S = 50 * 60

        /** Ways this much worse than the best are still looked at, for having fewer vehicles. */
        const val SLACK_S = 600
    }
}
