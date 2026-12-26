// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import android.app.Application
import android.location.Location
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.realtime.AtmWait
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.realtime.TrainBoardEntry
import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import io.github.ljlies.trasportami.transit.DepartureRow
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap

/** Whether live data was had for a stop. */
enum class Live { NONE, LOADING, OK, FAILED }

data class StopView(
    val stop: Stop,
    /** NaN when the location isn't known (search results). */
    val distanceM: Double,
    val bearing: Double,
    val walkMin: Double,
    val rows: List<DepartureRow>,
    val live: Live,
    /** Train stations: Trenord's other notices for the lines here (see [Departures.stationNotices]). */
    val trainNotices: List<io.github.ljlies.trasportami.realtime.TrenordNotice> = emptyList(),
    /** The bus and tram lines one can get off here from (all but those that start here). */
    val reachedBy: Set<String> = emptySet(),
    /** Those that only end here: nobody boards them, so they have no departures to show. */
    val endingHere: List<io.github.ljlies.trasportami.transit.Line> = emptyList(),
) {
    /** Earliest departure reachable on foot, minutes from now. */
    val soonest: Double get() = rows.mapNotNull { it.catchable(walkMin)?.inMinutes }.minOrNull() ?: Double.MAX_VALUE
}

data class NearbyState(
    val location: Location? = null,
    val stops: List<StopView> = emptyList(),
    val sortBySoonest: Boolean = false,
    val updatedAt: Long = 0,
    /** Non-null while searching by name. */
    val query: String? = null,
    /** Lines found by the search. */
    val lines: List<io.github.ljlies.trasportami.transit.Line> = emptyList(),
    /** The distance list has reached its end. */
    val complete: Boolean = false,
    /** The metro lines' status, when known. */
    val metro: io.github.ljlies.trasportami.realtime.MetroReport? = null,
    /** ATM's notice board, when known. */
    val alerts: io.github.ljlies.trasportami.realtime.AlertBoard? = null,
    /** ATM's planned service changes, when known. */
    val changes: List<io.github.ljlies.trasportami.realtime.ServiceChange>? = null,
    /** Trenord's news, when known (only asked for with train stations around, or train lines starred). */
    val trenord: io.github.ljlies.trasportami.realtime.TrenordReport? = null,
)

/**
 * The nearby list. By distance it is endless: more stops are added as the list scrolls, and
 * live data is fetched only for the stops on screen. "Leaving soonest" ranks the stops within
 * a quarter of an hour's walk, the only ones that can win. Search lists stops by name.
 */
class NearbyViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val db by lazy { TransitDb.get(app) }
    private val _state = MutableStateFlow(NearbyState(sortBySoonest = settings.sortBySoonest))
    val state: StateFlow<NearbyState> = _state.asStateFlow()

    private var following: Job? = null
    private var refresher: Job? = null
    private var searchJob: Job? = null
    private var lastQueried: Location? = null

    /** Stops by distance from the last queried position, as far as loaded. */
    @Volatile private var byDistance: List<Stop> = emptyList()
    @Volatile private var shown = PAGE
    @Volatile private var searchResults: List<Stop>? = null
    /** Of the search results, those found through a line: only that line is shown there. */
    @Volatile private var searchedLines: Map<Long, Set<String>> = emptyMap()
    @Volatile private var visible: Set<Long> = emptySet()

    private val atm = ConcurrentHashMap<Long, List<AtmWait>>()
    private val boards = ConcurrentHashMap<Long, List<TrainBoardEntry>>()
    private val fetchedAt = ConcurrentHashMap<Long, Long>()
    /** When each stop's live waits last arrived (they count down from then). */
    private val liveAt = ConcurrentHashMap<Long, Long>()
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()
    private val failed = ConcurrentHashMap.newKeySet<Long>()

    private val live: Boolean get() = settings.liveTimes && settings.liveNoticeSeen

    /** Starts following the location (call when visible and permission is granted). */
    fun start() {
        if (following?.isActive == true) return
        following = viewModelScope.launch {
            Locations.updates(getApplication()).collect { loc ->
                _state.update { it.copy(location = loc) }
                val last = lastQueried
                if (last == null || last.distanceTo(loc) > 40) {
                    lastQueried = loc
                    reload()
                } else rebuild()
            }
        }
        refresher = viewModelScope.launch {
            fetchMetro()
            while (true) {
                delay(15_000)
                fetchLive(targets(), maxAgeMs = if (_state.value.sortBySoonest) 45_000 else 30_000)
                fetchMetro()
                rebuild()
            }
        }
    }

    fun stop() {
        following?.cancel()
        refresher?.cancel()
        following = null
        refresher = null
    }

    fun setSort(soonest: Boolean) {
        settings.sortBySoonest = soonest
        _state.update { it.copy(sortBySoonest = soonest) }
        rebuild()
        fetchLive(targets())
    }

    /** The list scrolled near its end: show more stops, up to [CLOSEST_MAX]. */
    fun loadMore() {
        if (_state.value.query != null || _state.value.sortBySoonest || shown >= CLOSEST_MAX) return
        shown = minOf(shown + PAGE, CLOSEST_MAX)
        reload()
    }

    /** Stops on screen, which get live data. */
    fun setVisible(ids: Set<Long>) {
        if (ids == visible) return
        visible = ids
        fetchLive(targets())
    }

    /** List order frozen until [frozenUntil] (scrolling, reading), as last shown. */
    @Volatile private var frozenUntil = 0L
    @Volatile private var frozenOrder: List<Long> = emptyList()

    /** Keep the list's order still for [ms] (the user is scrolling or reading). */
    fun hold(ms: Long = 8_000) {
        val until = System.currentTimeMillis() + ms
        if (until > frozenUntil) frozenUntil = until
    }

    /** Shows just [stopId], as a search result (opened from a notification). */
    fun showStop(stopId: Long) {
        viewModelScope.launch {
            val stop = withContext(Dispatchers.IO) { db.stop(stopId) } ?: return@launch
            searchJob?.cancel()
            _state.update { it.copy(query = stop.name, lines = emptyList()) }
            searchedLines = emptyMap()
            searchResults = listOf(stop)
            rebuild()
            fetchLive(listOf(stop), maxAgeMs = 0)
        }
    }

    fun search(query: String?) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query == null) {
            searchResults = null
            searchedLines = emptyMap()
            _state.update { it.copy(lines = emptyList()) }
            rebuild()
            return
        }
        searchJob = viewModelScope.launch {
            delay(250)
            val loc = _state.value.location
            val found = withContext(Dispatchers.IO) { db.find(query, loc?.latitude, loc?.longitude) }
            searchedLines = found.servedBy
            searchResults = found.stops
            _state.update { it.copy(lines = found.lines) }
            rebuild()
            fetchLive(targets())
            if (_state.value.trenord == null) fetchTrenord()
        }
    }

    /** The metro status from ATM's website, every two minutes at most (it's cached). */
    private fun fetchMetro() {
        if (!live) return
        viewModelScope.launch {
            val home = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.AtmHomepage.fetch() }
            val all = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.InfoTraffico.fetchIndex() }
            _state.update {
                it.copy(
                    metro = home?.metro ?: it.metro,
                    changes = if (home == null && all == null) it.changes
                    else io.github.ljlies.trasportami.realtime.InfoTraffico.merge(home?.changes, all),
                )
            }
            withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.AtmAlerts.fetch() }?.let { a ->
                _state.update { it.copy(alerts = a) }
            }
            rebuild()
            fetchTrenord()
        }
    }

    /**
     * Trenord's news (cached for a couple of minutes), when there's a train station in the list
     * or the user has train lines of their own.
     */
    private fun fetchTrenord() {
        if (!live) return
        val app = getApplication<Application>()
        val s = io.github.ljlies.trasportami.Settings(app)
        val mine = (io.github.ljlies.trasportami.news.NewsJob.watching(s) + s.favoriteLines)
            .filter { io.github.ljlies.trasportami.realtime.TrenordNews.isLine(it) }.map { it.uppercase() }.toSet()
        val stations = (searchResults ?: byDistance).any { it.mode and Mode.TRAIN != 0 }
        if (mine.isEmpty() && !stations) return
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.TrenordNews.fetch(cacheDir = app.cacheDir) } ?: return@launch
            if (r === _state.value.trenord) return@launch
            _state.update { it.copy(trenord = r) }
            rebuild()
        }
    }

    /** Reloads the stops around the current position. */
    private fun reload() {
        val loc = _state.value.location ?: return
        viewModelScope.launch {
            byDistance = withContext(Dispatchers.IO) { db.nearest(loc.latitude, loc.longitude, maxOf(shown, SOONEST_MAX) + 10) }
            rebuild()
            if (_state.value.trenord == null) fetchTrenord()
            fetchLive(targets())
        }
    }

    /** The stops the list is made of right now. */
    private fun sources(): List<Stop> {
        searchResults?.let { return it }
        val loc = _state.value.location ?: return emptyList()
        return if (_state.value.sortBySoonest) {
            byDistance.filter { walkMin(loc, it) <= SOONEST_WALK_MIN }.take(SOONEST_MAX)
        } else byDistance.take(shown)
    }

    /** Stops that should have fresh live data: everything ranked by time, else what's on screen. */
    private fun targets(): List<Stop> {
        val src = sources()
        return if (_state.value.sortBySoonest && searchResults == null) src
        else src.filter { it.id in visible }.ifEmpty { src.take(6) }
    }

    private fun walkMin(loc: Location, s: Stop) =
        Geo.walkMinutes(Geo.distance(loc.latitude, loc.longitude, s.lat, s.lon), settings.walkingKmh.toDouble())

    private fun fetchLive(stops: List<Stop>, maxAgeMs: Long = 25_000) {
        if (!live) return
        val now = System.currentTimeMillis()
        val app = getApplication<Application>()
        for (s in stops) {
            val code = s.code ?: continue
            val isTrain = s.mode and Mode.TRAIN != 0
            val isSurface = s.mode and (Mode.BUS or Mode.TRAM) != 0
            if (!isTrain && !isSurface) continue
            if (now - (fetchedAt[s.id] ?: 0) < maxAgeMs || !inFlight.add(s.id)) continue
            viewModelScope.launch {
                try {
                    if (isTrain) {
                        val b = ViaggiaTreno.departures(app, code)
                        if (b != null) { boards[s.id] = b; failed.remove(s.id) } else failed.add(s.id)
                    } else {
                        val w = GiroMilano.get(app).waits(code)
                        if (w != null) { atm[s.id] = w; liveAt[s.id] = System.currentTimeMillis(); failed.remove(s.id) } else failed.add(s.id)
                    }
                    fetchedAt[s.id] = System.currentTimeMillis()
                } finally {
                    inFlight.remove(s.id)
                }
                rebuild()
            }
        }
    }

    private fun rebuild() {
        val loc = _state.value.location
        val stops = sources()
        viewModelScope.launch {
            val now = ZonedDateTime.now()
            val kmh = settings.walkingKmh.toDouble()
            val views = withContext(Dispatchers.Default) {
                stops.map { s -> view(s, loc, now, kmh) }
                    .filter { it.rows.isNotEmpty() || it.live == Live.LOADING || searchResults != null }
            }
            var sorted = when {
                searchResults != null -> views
                _state.value.sortBySoonest -> views.sortedBy { it.soonest }
                else -> views.sortedBy { it.distanceM }
            }
            // While held, stops stay where they were (new ones go at the end)
            if (searchResults == null) {
                if (System.currentTimeMillis() < frozenUntil && frozenOrder.isNotEmpty()) {
                    val order = frozenOrder
                    sorted = sorted.sortedBy { v -> order.indexOf(v.stop.id).let { if (it < 0) Int.MAX_VALUE else it } }
                } else frozenOrder = sorted.map { it.stop.id }
            }
            _state.update { it.copy(stops = sorted, updatedAt = System.currentTimeMillis(), complete = shown >= CLOSEST_MAX) }
        }
    }

    private fun view(s: Stop, loc: Location?, now: ZonedDateTime, kmh: Double): StopView {
        val d = loc?.let { Geo.distance(it.latitude, it.longitude, s.lat, s.lon) } ?: Double.NaN
        val isTrain = s.mode and Mode.TRAIN != 0
        val sec = now.toLocalTime().toSecondOfDay()
        // With a live board the timetable only names the lines, so look a little wider
        val schedule = if (!isTrain) emptyList()
        else if (boards[s.id] == null) db.trainsFrom(s, now.toLocalDate(), sec, sec + Departures.TRAIN_WINDOW_MIN * 60)
        else db.trainsFrom(s, now.toLocalDate(), sec - 3600, sec + 3 * 3600)
        val liveState = when {
            s.mode and (Mode.BUS or Mode.TRAM or Mode.TRAIN) == 0 -> Live.NONE
            atm.containsKey(s.id) || boards.containsKey(s.id) -> Live.OK
            s.id in failed -> Live.FAILED
            live && s.code != null && s.id in inFlight -> Live.LOADING
            else -> Live.NONE
        }
        val lines = db.linesAt(s)
        val trenord = _state.value.trenord
        val rows = Departures.rows(s, lines, now, countDown(atm[s.id], liveAt[s.id]?.let { (System.currentTimeMillis() - it) / 60_000.0 } ?: 0.0), boards[s.id], schedule, _state.value.metro?.lines, _state.value.alerts, _state.value.changes, trenord)
        val only = searchedLines[s.id]
        val reaching = db.linesReaching(s).filter { only == null || it.short in only }
        return StopView(
            s, d,
            loc?.let { Geo.bearing(it.latitude, it.longitude, s.lat, s.lon) } ?: 0.0,
            if (d.isNaN()) 0.0 else Geo.walkMinutes(d, kmh),
            if (only == null) rows else rows.filter { it.line.short in only }, liveState,
            if (isTrain) Departures.stationNotices(lines, rows, trenord) else emptyList(),
            reaching.map { it.short }.toSet(),
            reaching.filter { r -> lines.none { it.line.short == r.short } },
        )
    }

    override fun onCleared() {
        GiroMilano.get(getApplication()).release()
    }

    companion object {
        const val PAGE = 15
        /** The distance list stops here (search finds anything further), to go easy on ATM. */
        const val CLOSEST_MAX = 40
        const val SOONEST_MAX = 25
        const val SOONEST_WALK_MIN = 15.0
        /** Live waits older than this aren't shown at all (the averages are, until fresh ones come). */
        const val STALE_MIN = 20.0

        /**
         * ATM's waits, counted down by the [elapsedMin] since they arrived: 10 minutes at 12:00
         * is 5 at 12:05. A bus that should have come by now gives way to the line's average until
         * fresh times arrive, as do all of a stop's waits once they're very old. (Trains' times
         * are clock times, and stay right by themselves.)
         */
        fun countDown(waits: List<AtmWait>?, elapsedMin: Double): List<AtmWait>? {
            if (waits == null || elapsedMin < 0.5) return waits
            if (elapsedMin > STALE_MIN) return null
            return waits.map { w ->
                val left = w.minutes?.let { it - elapsedMin }
                when {
                    w.cancelled -> w
                    w.arriving || left == null || left < 0 -> w.copy(minutes = null, arriving = false)
                    else -> w.copy(minutes = kotlin.math.round(left).toInt())
                }
            }
        }
    }
}
