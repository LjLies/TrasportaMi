// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.app.Application
import android.nfc.Tag
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the ticket screen shows. */
data class TicketState(
    val ticket: StibmTicket? = null,
    val journey: JourneyTimes? = null,
    val reading: Boolean = false,
    /** A read problem, shown once. */
    val error: ReadError? = null,
    /** Unknown station/sale point codes to ask about, one at a time. */
    val toAsk: List<UnknownCode> = emptyList(),
    /** Bumped on each successful scan, for a small animation. */
    val scanCount: Int = 0,
    val names: StationNames? = null,
    /** Tickets read before, newest first (the last read of each). */
    val history: List<HistoryEntry> = emptyList(),
    /** News for the lines of the journey in progress. */
    val lineNews: LineNews? = null,
)

data class HistoryEntry(val ticket: StibmTicket, val journey: JourneyTimes?)

/** What ATM says about the lines of the journey in progress. */
data class LineNews(
    val lines: List<String>,
    val metro: List<Pair<String, io.github.ljlies.trasportami.realtime.MetroDirection>>,
    val items: List<io.github.ljlies.trasportami.realtime.AlertItem>,
    val changes: List<io.github.ljlies.trasportami.realtime.ServiceChange> = emptyList(),
    /** Trenord: the journey's train lines not running normally, and strikes. */
    val trains: List<io.github.ljlies.trasportami.realtime.TrenordNotice> = emptyList(),
)

/** A ticket is worth showing straight away while valid, and for a while after it expires. */
const val SHOW_EXPIRED_MS = 10 * 60_000L

fun JourneyTimes.showable(now: java.time.Instant): Boolean =
    now.isBefore(end.toInstant().plusMillis(SHOW_EXPIRED_MS))

enum class ReadError { NOT_A_TICKET, READ_FAILED }

class TicketViewModel(app: Application) : AndroidViewModel(app) {
    private val store = TicketStore(app)
    private val settings = Settings(app)
    /** Whether the ticket screen is on view: the journey's news is only fetched then. */
    private val visible = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun setVisible(v: Boolean) { visible.value = v }

    private val _state = MutableStateFlow(TicketState())
    val state: StateFlow<TicketState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) { store.latest() }
            val names = withContext(Dispatchers.IO) { StationNames.load(app) }
            _state.update { it.copy(names = names) }
            loadHistory()
            // The last ticket only if its journey is still valid (or just expired)
            if (latest != null && StibmTicket.isStibm(latest)) {
                val t = StibmTicket(latest)
                val j = withContext(Dispatchers.IO) { store.journeyTimes(t, settings.validityMinutes) }
                if (j != null && j.showable(java.time.Instant.now())) show(t, fresh = false)
            }
        }
    }

    private suspend fun loadHistory() {
        val all = withContext(Dispatchers.IO) { store.all() }
        val entries = withContext(Dispatchers.Default) {
            all.filter { StibmTicket.isStibm(it) }.groupBy { it.uidHex }.values
                .map { scans -> scans.maxBy { it.scannedAt } }
                .sortedByDescending { it.scannedAt }
                .map { d -> StibmTicket(d).let { t -> HistoryEntry(t, store.journeyTimes(t, settings.validityMinutes, all)) } }
        }
        _state.update { it.copy(history = entries) }
    }

    /** Shows a ticket from the history. */
    fun open(entry: HistoryEntry) {
        viewModelScope.launch { show(entry.ticket, fresh = false) }
    }

    /** Back to the scan prompt and the history. */
    fun close() {
        newsJob?.cancel()
        _state.update { it.copy(ticket = null, journey = null, lineNews = null) }
        viewModelScope.launch { loadHistory() }
    }

    private var newsJob: kotlinx.coroutines.Job? = null

    /**
     * While the journey is valid: the lines it's on (from the stations of its taps, as far as
     * they're known), with ATM's news for them, refreshed every couple of minutes; also left
     * for the background news check.
     */
    private fun followJourneyNews(ticket: StibmTicket, journey: JourneyTimes?) {
        newsJob?.cancel()
        _state.update { it.copy(lineNews = null) }
        if (journey == null || !journey.isActive(java.time.Instant.now())) return
        val app = getApplication<Application>()
        newsJob = viewModelScope.launch {
            val lines = withContext(Dispatchers.IO) { journeyLines(app, ticket) }
            if (lines.isEmpty()) return@launch
            settings.watchLines = lines.toSet()
            settings.watchUntil = journey.end.toInstant().toEpochMilli()
            io.github.ljlies.trasportami.news.NewsJob.schedule(app)
            while (journey.isActive(java.time.Instant.now())) {
                visible.first { it }
                val home = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.AtmHomepage.fetch() }
                val metro = home?.metro
                val board = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.AtmAlerts.fetch() }
                val troubled = metro?.lines.orEmpty().filter { it.line in lines }
                    .flatMap { l -> l.directions.filter { it.severity != io.github.ljlies.trasportami.realtime.Severity.OK }.map { l.line to it } }
                val items = lines.flatMap { board?.forLine(it).orEmpty() }.distinctBy { it.text }
                val all = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.InfoTraffico.fetchIndex() }
                val changes = io.github.ljlies.trasportami.realtime.InfoTraffico.merge(home?.changes, all).filter { c -> lines.any { c.concerns(it) } }
                val trenord = if (lines.any { io.github.ljlies.trasportami.realtime.TrenordNews.isLine(it) })
                    withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.TrenordNews.fetch(cacheDir = app.cacheDir) } else null
                val trains = trenord?.notices.orEmpty().filter { n -> (n.disruption || n.strike) && n.lines.any { it in lines } }
                _state.update { it.copy(lineNews = LineNews(lines, troubled, items, changes, trains)) }
                kotlinx.coroutines.delay(120_000)
            }
        }
    }

    /** Metro and train lines at the stations of the journey's taps, by their (known) names. */
    private fun journeyLines(app: Application, ticket: StibmTicket): List<String> {
        val names = _state.value.names ?: return emptyList()
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(app)
        return ticket.lastJourneyTaps.filter { !it.isSurface }.mapNotNull { names.name(CodeKind.TAP, it.stationCode) }.flatMap { name ->
            // "Gioia M2": the line is in the name; otherwise every metro line at that station
            Regex("""\s+(M[1-5])$""").find(name)?.let { return@flatMap listOf(it.groupValues[1]) }
            val found = db.search(name, null, null, 5)
            val metro = found.filter { it.mode and io.github.ljlies.trasportami.transit.Mode.METRO != 0 }.take(1)
                .flatMap { st -> db.linesAt(st).map { it.line.short } }
            // A train station (Trenord's ticket machines): its named lines
            val trains = found.filter { it.mode and io.github.ljlies.trasportami.transit.Mode.TRAIN != 0 }.take(1)
                .flatMap { st -> db.linesAt(st).map { it.line.short }.filter { io.github.ljlies.trasportami.realtime.TrenordNews.isLine(it) } }
            metro + trains
        }.distinct().sorted()
    }

    fun onTag(tag: Tag) {
        _state.update { it.copy(reading = true, error = null) }
        viewModelScope.launch {
            val dump = withContext(Dispatchers.IO) {
                try {
                    TicketReader.read(tag)
                } catch (e: Exception) {
                    null
                }
            }?.let { d ->
                // Where the phone already knows it is, if it does: no waiting for a fix
                val loc = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.nearby.Locations.lastKnown(getApplication()) }
                d.withLocation(loc?.let { ScanLocation(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null, it.time) })
            }
            when {
                dump == null -> _state.update { it.copy(reading = false, error = ReadError.READ_FAILED) }
                !StibmTicket.isStibm(dump) -> {
                    // Kept anyway (not shown): it may be a kind of ticket worth studying
                    withContext(Dispatchers.IO) { store.add(dump) }
                    _state.update { it.copy(reading = false, error = ReadError.NOT_A_TICKET) }
                }
                else -> {
                    withContext(Dispatchers.IO) { store.add(dump) }
                    show(StibmTicket(dump), fresh = true)
                    withContext(Dispatchers.IO) { followLine(StibmTicket(dump)) }
                    loadHistory()
                }
            }
        }
    }

    /** Just validated on a bus or tram: its next stops, in a notification. */
    private fun followLine(ticket: StibmTicket) {
        val tap = ticket.lastTap ?: return
        val line = tap.line?.takeIf { it > 0 } ?: return
        // The tap has a time but no date: the journey says whether it's a recent one
        if (store.journeyTimes(ticket, settings.validityMinutes)?.isActive(java.time.Instant.now()) != true) return
        val scan = java.time.Instant.ofEpochMilli(ticket.dump.scannedAt).atZone(MILAN).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val minutesAgo = Math.floorMod(scan.hour * 60 + scan.minute - tap.minuteOfDay, 1440)
        val at = scan.minusMinutes(minutesAgo.toLong()).toInstant().toEpochMilli()
        io.github.ljlies.trasportami.nearby.LineFollower.afterScan(getApplication(), line.toString(), at)
    }

    private suspend fun show(ticket: StibmTicket, fresh: Boolean) {
        val app = getApplication<Application>()
        val journey = withContext(Dispatchers.IO) { store.journeyTimes(ticket, settings.validityMinutes) }
        val names = withContext(Dispatchers.IO) { StationNames.load(app) }
        val toAsk = if (fresh && settings.askStationNames) {
            val asked = settings.askedCodes
            ticket.unknownCodes(names).filter { it.kind.key(it.code) !in asked }
        } else emptyList()
        if (fresh) Reminders.update(app, journey)
        _state.update {
            it.copy(
                ticket = ticket, journey = journey, reading = false, error = null, toAsk = toAsk, names = names,
                scanCount = it.scanCount + if (fresh) 1 else 0,
            )
        }
        followJourneyNews(ticket, journey)
    }

    /** Re-dates the journey after a settings change (e.g. validity) and updates reminders. */
    fun refresh() {
        val t = _state.value.ticket ?: return
        viewModelScope.launch {
            show(t, fresh = false)
            Reminders.update(getApplication(), _state.value.journey)
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** The user answered (or skipped) the question about [code]. */
    fun answered(code: UnknownCode, name: String?) {
        settings.askedCodes = settings.askedCodes + code.kind.key(code.code)
        if (!name.isNullOrBlank()) settings.userNames = settings.userNames + (code.kind.key(code.code) to name.trim())
        val names = StationNames.load(getApplication())
        _state.update { s -> s.copy(toAsk = s.toAsk.filter { it != code }, names = names) }
    }

    fun neverAsk() {
        settings.askStationNames = false
        _state.update { it.copy(toAsk = emptyList()) }
    }

    /** Scans taken out by the last [remove], for [undoRemove]. */
    private var removed: List<TicketDump> = emptyList()

    /** Forgets a ticket from the history (all its scans). */
    fun remove(entry: HistoryEntry) {
        _state.update { s -> s.copy(history = s.history.filter { it.ticket.dump.uidHex != entry.ticket.dump.uidHex }) }
        // Its reminders go with it, if its journey is the one they're for
        if (entry.journey?.isActive(java.time.Instant.now()) == true) Reminders.cancel(getApplication())
        viewModelScope.launch {
            removed = withContext(Dispatchers.IO) { store.remove(entry.ticket.dump.uidHex) }
        }
    }

    fun undoRemove() {
        val back = removed.takeIf { it.isNotEmpty() } ?: return
        removed = emptyList()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.restore(back) }
            loadHistory()
        }
    }

    fun clearHistory() {
        store.clear()
        Reminders.cancel(getApplication())
        newsJob?.cancel()
        _state.update { TicketState(names = it.names) }
    }
}
