// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.nearby.Departures
import io.github.ljlies.trasportami.news.NewsJob
import io.github.ljlies.trasportami.realtime.AlertBoard
import io.github.ljlies.trasportami.realtime.AtmAlerts
import io.github.ljlies.trasportami.realtime.AtmHomepage
import io.github.ljlies.trasportami.realtime.InfoTraffico
import io.github.ljlies.trasportami.realtime.MetroReport
import io.github.ljlies.trasportami.realtime.ServiceChange
import io.github.ljlies.trasportami.realtime.Severity
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The "My lines" pane: starred lines, the lines being travelled on now, and their news. */
data class LinesState(
    /** Starred lines, and the ones unstarred while on the pane (shown until leaving it). */
    val starred: List<Line> = emptyList(),
    /** Of those, the ones that are starred now. */
    val starredNow: Set<String> = starred.map { it.short }.toSet(),
    /** Lines of a ticket journey or a followed departure, checked often until [watchUntil]. */
    val watched: List<Line> = emptyList(),
    val watchUntil: Long = 0,
    val metro: MetroReport? = null,
    val alerts: AlertBoard? = null,
    val changes: List<ServiceChange>? = null,
    /** Trenord's news, when there are train lines here. */
    val trenord: io.github.ljlies.trasportami.realtime.TrenordReport? = null,
    /** Whether ATM's news could be asked for (the user has seen the live data notice). */
    val live: Boolean = true,
    val loaded: Boolean = false,
    /** Search text, or null when not searching. */
    val query: String? = null,
    val results: List<Line> = emptyList(),
)

class LinesViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val db by lazy { TransitDb.get(app) }
    private val _state = MutableStateFlow(LinesState())
    val state = _state.asStateFlow()

    /** Lines unstarred on the pane: they stay, with an empty star, until the pane is left. */
    private val unstarred = mutableSetOf<String>()

    private fun line(short: String): Line = db.line(short) ?: when {
        io.github.ljlies.trasportami.realtime.TrenordNews.isLine(short) -> Line(-1, Source.TRENORD, short.uppercase(), "", Mode.TRAIN, null)
        else -> Line(-1, Source.ATM, short, "", if (short.matches(Regex("M[1-5]"))) Mode.METRO else Mode.BUS, null)
    }

    /** The lines, from the settings. */
    fun reload() {
        viewModelScope.launch {
            val now = settings.favoriteLines
            val starred = withContext(Dispatchers.IO) { (now + unstarred).map(::line) }
            val watched = withContext(Dispatchers.IO) { NewsJob.watching(settings).map(::line) }
            _state.update {
                it.copy(
                    starred = starred.sortedBy { l -> TransitDb.lineOrder(l.short) },
                    starredNow = now,
                    watched = watched.sortedBy { l -> TransitDb.lineOrder(l.short) },
                    watchUntil = settings.watchUntil,
                    live = settings.liveTimes && settings.liveNoticeSeen,
                )
            }
        }
    }

    /** The lines and ATM's and Trenord's news (the sources are cached, so this is cheap when repeated). */
    fun refresh() {
        reload()
        if (!(settings.liveTimes && settings.liveNoticeSeen)) return
        val app = getApplication<Application>()
        val isTrain = io.github.ljlies.trasportami.realtime.TrenordNews::isLine
        val lines = settings.favoriteLines + NewsJob.watching(settings)
        if (lines.any(isTrain)) viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.TrenordNews.fetch(cacheDir = app.cacheDir) }
            _state.update { it.copy(trenord = r ?: it.trenord, loaded = it.loaded || !lines.any { l -> !isTrain(l) }) }
        }
        // ATM's sources only for ATM's lines
        if (lines.isNotEmpty() && lines.all(isTrain)) return
        viewModelScope.launch {
            val home = withContext(Dispatchers.IO) { AtmHomepage.fetch() }
            val all = withContext(Dispatchers.IO) { InfoTraffico.fetchIndex() }
            val board = withContext(Dispatchers.IO) { AtmAlerts.fetch() }
            _state.update {
                it.copy(
                    metro = home?.metro ?: it.metro,
                    changes = if (home == null && all == null) it.changes else InfoTraffico.merge(home?.changes, all),
                    alerts = board ?: it.alerts,
                    loaded = true,
                )
            }
        }
    }

    fun setStarred(short: String, on: Boolean) {
        settings.favoriteLines = if (on) settings.favoriteLines + short else settings.favoriteLines - short
        if (on) unstarred -= short else unstarred += short
        NewsJob.schedule(getApplication())
        reload()
    }

    /** Leaving the pane: the lines unstarred there go. */
    fun forgetUnstarred() {
        unstarred.clear()
        reload()
    }

    fun stopWatching() {
        settings.watchUntil = 0
        NewsJob.schedule(getApplication())
        reload()
    }

    fun query(q: String?) {
        val results = if (q.isNullOrBlank()) emptyList() else db.searchLines(q)
        _state.update { it.copy(query = q, results = results) }
    }
}

@Composable
fun LinesScreen(vm: LinesViewModel, onSettings: () -> Unit, insets: WindowInsets, onLine: (Line) -> Unit = {}) {
    val state by vm.state.collectAsState()
    // Fresh while on screen: the board changes by the minute
    // (only while seen: not with the app in the background or the screen off)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                vm.refresh()
                delay(120_000)
            }
        }
    }
    // An unstarred line stays (to star it again after a slip) until the pane is left
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.forgetUnstarred() } }
    LinesContent(
        state, insets, onSettings, vm::query,
        onStar = { line, on -> vm.setStarred(line.short, on) },
        onPick = { line ->
            // A train line has no stops to show: tapping it stars it and goes back to the list
            if (line.short !in state.starredNow) vm.setStarred(line.short, true)
            vm.query(null)
        },
        onStopWatching = vm::stopWatching, onLine = onLine,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinesContent(
    state: LinesState,
    insets: WindowInsets,
    onSettings: () -> Unit = {},
    onQuery: (String?) -> Unit = {},
    onStar: (Line, Boolean) -> Unit = { _, _ -> },
    onPick: (Line) -> Unit = {},
    onStopWatching: () -> Unit = {},
    /** Opens the line's stops (not for trains). */
    onLine: (Line) -> Unit = {},
) {
    val searching = state.query != null
    val starred = state.starredNow
    // The full boards, also without a notification to open them from
    var sources by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var menu by remember { androidx.compose.runtime.mutableStateOf(false) }
    when (sources) {
        "atm" -> BoardDialog { sources = null }
        "trenord" -> TrenordDialog { sources = null }
    }
    Scaffold(
        contentWindowInsets = insets,
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        OutlinedTextField(
                            value = state.query ?: "", onValueChange = { onQuery(it) }, singleLine = true,
                            placeholder = { Text(stringResource(R.string.lines_search_hint)) },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            shape = RoundedCornerShape(28.dp),
                        )
                        LaunchedEffect(Unit) { focus.requestFocus() }
                    } else Text(stringResource(R.string.tab_lines))
                },
                actions = {
                    if (searching) IconButton(onClick = { onQuery(null) }) { Icon(Icons.Filled.Close, stringResource(R.string.search_close)) }
                    else IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Search, stringResource(R.string.lines_search)) }
                    if (!searching) androidx.compose.foundation.layout.Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.Newspaper, stringResource(R.string.news_sources))
                        }
                        androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(stringResource(R.string.diag_board)) },
                                onClick = { menu = false; sources = "atm" },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(stringResource(R.string.trenord_news)) },
                                onClick = { menu = false; sources = "trenord" },
                            )
                        }
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                windowInsets = insets,
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (searching) {
                items(state.results, key = { "r" + it.short }) { line ->
                    SoftCard(Modifier.clickable { if (line.mode == Mode.TRAIN) onPick(line) else onLine(line) }) { LineHeader(line, state, line.short in starred, onStar) }
                }
                return@LazyColumn
            }
            if (state.watched.isNotEmpty()) item(key = "travelling") {
                SoftCard(container = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(stringResource(R.string.lines_travelling), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.settings_watching_until,
                            Instant.ofEpochMilli(state.watchUntil).atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")),
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    for (line in state.watched) LineNews(line, state, line.short in starred, onStar, onLine)
                    FilledTonalButton(onClick = onStopWatching) { Text(stringResource(R.string.settings_watching_stop)) }
                }
            }
            if (state.starred.isEmpty()) item(key = "empty") {
                SoftCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Star, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.lines_empty_title), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(stringResource(R.string.lines_empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (!state.live && state.starred.isNotEmpty()) item(key = "nolive") {
                Text(stringResource(R.string.lines_no_live), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // By kind of line, each kind under its icon
            for ((kind, label) in listOf(Mode.METRO to R.string.mode_metro, Mode.TRAM to R.string.mode_tram, Mode.BUS to R.string.mode_bus, Mode.TRAIN to R.string.mode_train)) {
                val group = state.starred.filter { kindOf(it) == kind }
                if (group.isEmpty()) continue
                item(key = "h$kind") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(modeIcon(kind), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
                items(group, key = { "s" + it.short }) { line -> SoftCard { LineNews(line, state, line.short in starred, onStar, onLine) } }
            }
        }
    }
}

/**
 * A route as "A - B": ATM's data sometimes has the dash spaced on one side only ("Lunigiana
 * -24 Maggio"). A dash within a word ("Sesto-Cinisello") stays as it is.
 */
fun routeName(long: String): String = long.replace(Regex("""\s+-\s*|\s*-\s+"""), " - ").trim()

private fun kindOf(line: Line): Int = when {
    line.mode and Mode.TRAIN != 0 -> Mode.TRAIN
    line.mode and Mode.METRO != 0 -> Mode.METRO
    line.mode and Mode.TRAM != 0 -> Mode.TRAM
    else -> Mode.BUS
}

/** A line's pill, route, metro status if it isn't running normally, and its star. */
@Composable
private fun LineHeader(line: Line, state: LinesState, starred: Boolean, onStar: (Line, Boolean) -> Unit, onLine: ((Line) -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().then(if (onLine != null && line.mode != Mode.TRAIN) Modifier.clickable { onLine(line) } else Modifier),
    ) {
        LineBadge(line)
        Spacer(Modifier.width(10.dp))
        Text(
            routeName(line.long).ifBlank { line.short }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
        )
        state.metro?.lines?.firstOrNull { it.line.equals(line.short, ignoreCase = true) }
            ?.directions?.maxByOrNull { it.severity }?.takeIf { it.severity != Severity.OK }?.let {
                Spacer(Modifier.width(6.dp))
                StatusPill(it.severity, statusText(it.text))
            }
        if (line.mode == Mode.TRAIN) state.trenord?.status(line.short)?.let {
            Spacer(Modifier.width(6.dp))
            StatusPill(it.severity, trainStatusText(it))
        }
        if (line.mode != Mode.TRAIN) Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.line_stops),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(onClick = { onStar(line, !starred) }) {
            Icon(
                if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                stringResource(if (starred) R.string.line_unstar_short else R.string.line_star),
                tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A line with its news: the board's notices, then the articles about it, unfolding in place. */
@Composable
private fun LineNews(line: Line, state: LinesState, starred: Boolean, onStar: (Line, Boolean) -> Unit, onLine: (Line) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LineHeader(line, state, starred, onStar, onLine)
        if (line.mode == Mode.TRAIN) {
            // Trenord's news for the line, wherever the trouble is
            val news = state.trenord?.forLine(line.short).orEmpty()
            if (news.isNotEmpty() && io.github.ljlies.trasportami.realtime.AppLanguage.english()) ItalianOnly(Modifier.padding(start = 50.dp))
            for (n in news) TrainNotice(n, Modifier.padding(start = 50.dp))
            if (news.isEmpty() && state.trenord != null) Text(
                stringResource(R.string.line_news_none_trenord), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 50.dp),
            )
            return@Column
        }
        val notices = Departures.notices(line.short, emptyList(), state.changes, state.alerts)
        for (n in notices) {
            if (n.board) BoardNote(n.body, Modifier.padding(start = 50.dp))
            else ArticleEntry(n, Modifier.padding(start = 50.dp))
        }
        if (notices.isEmpty() && state.loaded) Text(
            stringResource(R.string.line_news_none), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 50.dp),
        )
    }
}
