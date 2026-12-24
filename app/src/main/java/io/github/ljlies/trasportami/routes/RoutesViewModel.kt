// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.routes

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.nearby.Locations
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Schedules
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** One end of a trip: a stop or station, all its poles together, or where the user is. */
sealed class End {
    data object Here : End()
    data class At(val name: String, val lat: Double, val lon: Double, val mode: Int) : End()
}

enum class Problem { NO_POSITION, NONE_FOUND }

/** A way to go, with whether its first wait is ATM's live one. */
data class Proposal(val route: Route, val live: Boolean = false)

data class RoutesState(
    val from: End = End.Here,
    val to: End? = null,
    /** When to leave; null for now. */
    val leaveAt: LocalTime? = null,
    /** Which end is being chosen: true the start, false the destination, null none. */
    val choosing: Boolean? = false,
    val query: String = "",
    val suggestions: List<End.At> = emptyList(),
    val searching: Boolean = false,
    val proposals: List<Proposal> = emptyList(),
    val problem: Problem? = null,
    /** Bumped with each search, so the cards start again from the first. */
    val searches: Int = 0,
    /** The moment the routes start from. */
    val base: Instant = Instant.EPOCH,
    /** Choosing where to go: the route being followed doesn't take the place of that. */
    val browsing: Boolean = false,
    /** These routes aren't to be followed without being asked again. */
    val declined: Boolean = false,
)

class RoutesViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val db by lazy { TransitDb.get(app) }
    private val _state = MutableStateFlow(RoutesState())
    val state: StateFlow<RoutesState> = _state.asStateFlow()
    private var job: Job? = null
    private var suggesting: Job? = null

    /** The places searched for, latest first: only on this phone, not in its backups. */
    private val recentFile = File(app.noBackupFilesDir, "recent_places")
    private var recent: List<End.At>
        get() = try { recentFile.readLines().mapNotNull(::parse) } catch (_: IOException) { emptyList() }
        set(v) = try { recentFile.writeText(v.joinToString("\n", transform = ::write)) } catch (_: IOException) {}

    init {
        suggest()
    }

    /** Opens the choice of the start or of the destination, or closes it with null. */
    fun choose(start: Boolean?) {
        _state.update { it.copy(choosing = start, query = "", browsing = it.browsing || start != null) }
        if (start != null) suggest()
    }

    fun query(text: String) {
        _state.update { it.copy(query = text) }
        suggest()
    }

    /** Places by the name typed; with none, those searched for lately. */
    private fun suggest() {
        suggesting?.cancel()
        suggesting = viewModelScope.launch {
            val text = _state.value.query
            if (text.isNotBlank()) delay(200)
            val found = withContext(Dispatchers.IO) {
                if (text.isBlank()) recent
                else here().let { places(db.search(text, it?.first, it?.second, 60)) }
            }
            _state.update { if (it.query == text) it.copy(suggestions = found) else it }
        }
    }

    fun pick(end: End) {
        if (end != asked) preferred = null
        if (end is End.At) recent = (listOf(end) + recent).distinct().take(MAX_RECENT)
        _state.update { s ->
            // The same place at both ends: the other one is asked for again
            if (s.choosing == true) s.copy(from = end, to = s.to?.takeIf { it != end }, choosing = null)
            else s.copy(to = end, from = if (s.from == end) End.Here else s.from, choosing = null)
        }
        if (_state.value.to == null) choose(false) else search()
    }

    /** Takes a place off the ones searched for lately. */
    fun forget(place: End.At) {
        recent -= place
        _state.update { it.copy(suggestions = it.suggestions - place) }
    }

    /** Ways to a stop from where the user is, leaving now, those that end with [line] first: asked for from another screen. */
    fun goTo(stopId: Long, line: String? = null) {
        job?.cancel()
        preferred = line
        _state.update { RoutesState(choosing = null, searching = true, searches = it.searches, browsing = true) }
        viewModelScope.launch {
            val stop = withContext(Dispatchers.IO) { db.stop(stopId) }
            _state.update { it.copy(choosing = false) }
            if (stop != null) pick(End.At(stop.name, stop.lat, stop.lon, stop.mode).also { asked = it }) else _state.update { it.copy(searching = false) }
        }
    }

    /** The line to get off of, if that's how the routes were asked for. */
    private var preferred: String? = null
    private var asked: End? = null

    /** Goes to the route being followed: among those found, if it goes to the same place. */
    fun showFollowed() {
        val to = TrackingService.following.value?.trip?.to
        val s = _state.value
        if (to == null) _state.update { it.copy(choosing = if (it.to != null) null else it.choosing) }
        // The new search number brings its page up
        else if (s.to is End.At && s.to.name == to) _state.update { it.copy(choosing = null, searches = it.searches + 1) }
        else {
            job?.cancel()
            _state.value = RoutesState(searches = s.searches + 1)
            suggest()
        }
    }

    /** Not to be followed again just because the app is left. */
    fun decline() = _state.update { it.copy(declined = true) }

    fun swap() {
        val s = _state.value
        val to = s.to ?: return
        _state.update { it.copy(from = to, to = s.from, choosing = null) }
        search()
    }

    fun leaveAt(time: LocalTime?) {
        _state.update { it.copy(leaveAt = time) }
        search()
    }

    fun search() {
        val s = _state.value
        val to = s.to ?: return
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(searching = true, problem = null, proposals = emptyList(), browsing = true, declined = false) }
            val now = ZonedDateTime.now(ZoneId.of("Europe/Rome"))
            // A time already past today is tomorrow's
            val leave = s.leaveAt?.let { t -> now.with(t).let { if (it.isBefore(now.minusMinutes(5))) it.plusDays(1) else it } } ?: now
            val routes = withContext(Dispatchers.Default) {
                val a = place(s.from) ?: return@withContext null
                val b = place(to) ?: return@withContext null
                val start = leave.toLocalTime().toSecondOfDay()
                val trains = db.trainsRunning(leave.toLocalDate(), start, start + TRAINS_AHEAD_S)
                val found = Router(db.network, trains, Schedules.dayType(leave.toLocalDate()), settings.walkingKmh.toDouble()).routes(a, b, start)
                preferred?.let { l -> found.sortedByDescending { it.endsWith(l, to.let { e -> (e as? End.At)?.name.orEmpty() }) } } ?: found
            }
            _state.update {
                it.copy(
                    base = leave.toInstant(), searching = false, proposals = routes.orEmpty().map { r -> Proposal(r) }, searches = it.searches + 1,
                    problem = if (routes == null) Problem.NO_POSITION else if (routes.isEmpty()) Problem.NONE_FOUND else null,
                )
            }
            if (s.leaveAt == null && routes != null && settings.liveTimes && settings.liveNoticeSeen) goLive(routes)
        }
    }

    /**
     * Puts ATM's live waits in place of the average ones, for the first vehicle only: the others
     * are too far ahead for them. One request for each stop to leave from, and the order stays.
     */
    private suspend fun goLive(routes: List<Route>) = coroutineScope {
        val asked = System.currentTimeMillis()
        val stops = routes.mapNotNull { it.rides.firstOrNull()?.board }.filter { it.source == Source.ATM && it.code != null }.distinctBy { it.id }
        val waits = stops.map { stop -> stop.id to async { GiroMilano.get(getApplication()).waits(stop.code!!) } }.associate { (id, w) -> id to w.await() }
        // The search was for that moment: what has passed since counts
        val passed = ((System.currentTimeMillis() - asked) / 1000).toInt()
        _state.update { s ->
            s.copy(proposals = routes.map { r ->
                val ride = r.rides.firstOrNull() ?: return@map Proposal(r)
                val times = waits[ride.board.id].orEmpty()
                    .filter { w -> !w.cancelled && ride.lines.any { it.first.short.equals(w.line, ignoreCase = true) } }
                    .mapNotNull { w -> if (w.arriving) 30 else w.minutes?.let { it * 60 } }.map { it + passed }
                val there = r.legs.takeWhile { it !is Leg.Ride }.sumOf { it.seconds }
                val caught = times.filter { it >= there }.minOrNull()
                when {
                    caught != null -> Proposal(r.withFirstWait(caught), live = true)
                    // Gone before one gets there: the one after it, by how often they run
                    times.isNotEmpty() -> Proposal(r.withFirstWait(times.max()))
                    else -> Proposal(r)
                }
            })
        }
    }

    /** Where the phone already knows it is: no waiting for a fix. */
    private fun here(): Pair<Double, Double>? = Locations.lastKnown(getApplication())?.let { it.latitude to it.longitude }

    private fun place(end: End): Place? = when (end) {
        is End.Here -> here()?.let { Place(it.first, it.second) }
        is End.At -> Place(end.lat, end.lon, db.network.stops.filter { it.name == end.name && Geo.distance(it.lat, it.lon, end.lat, end.lon) <= SAME_PLACE_M }.map { it.id }.toSet())
    }

    // Kept by name and position: the timetable data's own numbers change with each update
    private fun write(e: End.At) = "${e.lat};${e.lon};${e.mode};${e.name}"

    private fun parse(s: String): End.At? {
        val p = s.split(';', limit = 4)
        return End.At(p.getOrNull(3) ?: return null, p[0].toDoubleOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toIntOrNull() ?: 0)
    }

    companion object {
        private const val MAX_RECENT = 8
        private const val TRAINS_AHEAD_S = 5 * 3600
        private const val SAME_PLACE_M = 300.0

        /** Stops of the same name close to each other are one place. */
        fun places(stops: List<Stop>, limit: Int = 15): List<End.At> {
            val out = mutableListOf<End.At>()
            for (s in stops) {
                val i = out.indexOfFirst { it.name == s.name && Geo.distance(it.lat, it.lon, s.lat, s.lon) <= SAME_PLACE_M }
                if (i >= 0) out[i] = out[i].copy(mode = out[i].mode or s.mode)
                else if (out.size < limit) out += End.At(s.name, s.lat, s.lon, s.mode)
            }
            return out
        }
    }
}
