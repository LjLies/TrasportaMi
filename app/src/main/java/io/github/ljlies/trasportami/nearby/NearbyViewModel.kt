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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    val distanceM: Double,
    val bearing: Double,
    val walkMin: Double,
    val rows: List<DepartureRow>,
    val live: Live,
) {
    /** Earliest departure reachable on foot, minutes from now. */
    val soonest: Double get() = rows.mapNotNull { it.catchable(walkMin)?.inMinutes }.minOrNull() ?: Double.MAX_VALUE
}

data class NearbyState(
    val location: Location? = null,
    val stops: List<StopView> = emptyList(),
    val sortBySoonest: Boolean = false,
    val updatedAt: Long = 0,
)

class NearbyViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val _state = MutableStateFlow(NearbyState(sortBySoonest = settings.sortBySoonest))
    val state: StateFlow<NearbyState> = _state.asStateFlow()

    private var tracking: Job? = null
    private var refresher: Job? = null
    private var lastQueried: Location? = null
    private val atm = ConcurrentHashMap<Long, List<AtmWait>>()
    private val boards = ConcurrentHashMap<Long, List<TrainBoardEntry>>()
    private val failed = ConcurrentHashMap.newKeySet<Long>()

    /** Starts following the location (call when visible and permission is granted). */
    fun start() {
        if (tracking?.isActive == true) return
        tracking = viewModelScope.launch {
            Locations.updates(getApplication()).collect { loc ->
                _state.update { it.copy(location = loc) }
                val last = lastQueried
                if (last == null || last.distanceTo(loc) > 40) {
                    lastQueried = loc
                    refresh()
                } else rebuild()
            }
        }
        refresher = viewModelScope.launch {
            while (true) {
                delay(30_000)
                refresh()
            }
        }
    }

    fun stop() {
        tracking?.cancel()
        refresher?.cancel()
        tracking = null
        refresher = null
    }

    fun setSort(soonest: Boolean) {
        settings.sortBySoonest = soonest
        _state.update { it.copy(sortBySoonest = soonest) }
        rebuild()
    }

    private fun candidates(loc: Location): List<Stop> {
        val db = TransitDb.get(getApplication())
        val near = db.stopsNear(loc.latitude, loc.longitude, 2_500.0)
        fun d(s: Stop) = Geo.distance(loc.latitude, loc.longitude, s.lat, s.lon)
        val surface = near.filter { it.mode and (Mode.METRO or Mode.TRAIN) == 0 && d(it) <= 700 }.take(10)
        val metro = near.filter { it.mode and Mode.METRO != 0 && d(it) <= 1_500 }.take(4)
        val trains = near.filter { it.mode and Mode.TRAIN != 0 }.take(3)
        return (surface + metro + trains).distinctBy { it.id }
    }

    /** Recomputes the list and fetches live data for its stops. */
    fun refresh() {
        val loc = _state.value.location ?: return
        viewModelScope.launch {
            val stops = withContext(Dispatchers.IO) { candidates(loc) }
            current = stops
            rebuild(loading = true)
            if (!settings.liveTimes || !settings.liveNoticeSeen) return@launch
            val app = getApplication<Application>()
            stops.map { s ->
                async {
                    when {
                        s.mode and Mode.TRAIN != 0 && s.code != null -> {
                            val b = withContext(Dispatchers.IO) { ViaggiaTreno.departures(s.code) }
                            if (b != null) { boards[s.id] = b; failed.remove(s.id) } else failed.add(s.id)
                        }
                        s.mode and (Mode.BUS or Mode.TRAM) != 0 && s.code != null -> {
                            val w = GiroMilano.get(app).waits(s.code)
                            if (w != null) { atm[s.id] = w; failed.remove(s.id) } else failed.add(s.id)
                        }
                    }
                    rebuild()
                }
            }.awaitAll()
            rebuild()
        }
    }

    @Volatile private var current: List<Stop> = emptyList()
    private val loadingIds = ConcurrentHashMap.newKeySet<Long>()

    private fun rebuild(loading: Boolean = false) {
        val loc = _state.value.location ?: return
        val stops = current
        if (loading) { loadingIds.clear(); loadingIds.addAll(stops.map { it.id }) }
        viewModelScope.launch {
            val now = ZonedDateTime.now()
            val kmh = settings.walkingKmh.toDouble()
            val views = withContext(Dispatchers.IO) {
                val db = TransitDb.get(getApplication())
                stops.map { s ->
                    val d = Geo.distance(loc.latitude, loc.longitude, s.lat, s.lon)
                    val isTrain = s.mode and Mode.TRAIN != 0
                    val schedule = if (isTrain && boards[s.id] == null) {
                        val sec = now.toLocalTime().toSecondOfDay()
                        db.trainsFrom(s, now.toLocalDate(), sec, sec + Departures.TRAIN_WINDOW_MIN * 60)
                    } else if (isTrain) {
                        val sec = now.toLocalTime().toSecondOfDay()
                        db.trainsFrom(s, now.toLocalDate(), sec - 3600, sec + 3 * 3600) // for line names
                    } else emptyList()
                    val hasLive = atm.containsKey(s.id) || boards.containsKey(s.id)
                    val live = when {
                        s.mode and Mode.METRO != 0 && s.mode and (Mode.BUS or Mode.TRAM) == 0 -> Live.NONE
                        hasLive -> Live.OK
                        s.id in failed -> Live.FAILED
                        settings.liveTimes && settings.liveNoticeSeen && s.code != null -> Live.LOADING
                        else -> Live.NONE
                    }
                    StopView(
                        s, d, Geo.bearing(loc.latitude, loc.longitude, s.lat, s.lon), Geo.walkMinutes(d, kmh),
                        Departures.rows(s, db.linesAt(s), now, atm[s.id], boards[s.id], schedule), live,
                    )
                }.filter { it.rows.isNotEmpty() || it.live == Live.LOADING }
            }
            val sorted = if (_state.value.sortBySoonest) views.sortedBy { it.soonest } else views.sortedBy { it.distanceM }
            _state.update { it.copy(stops = sorted, updatedAt = System.currentTimeMillis()) }
        }
    }

    override fun onCleared() {
        GiroMilano.get(getApplication()).release()
    }
}
