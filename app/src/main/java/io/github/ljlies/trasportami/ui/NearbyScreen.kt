// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subway
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Tram
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.nearby.Compass
import io.github.ljlies.trasportami.nearby.Live
import io.github.ljlies.trasportami.nearby.NearbyState
import io.github.ljlies.trasportami.nearby.NearbyViewModel
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.StopView
import io.github.ljlies.trasportami.nearby.Tracked
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.transit.DepartureRow
import io.github.ljlies.trasportami.transit.Estimate
import io.github.ljlies.trasportami.transit.Kind
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
fun NearbyScreen(vm: NearbyViewModel, onSettings: () -> Unit, insets: WindowInsets, onLine: (Line, StopView?) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var noticeSeen by remember { mutableStateOf(settings.liveNoticeSeen) }
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    var hasPermission by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { hasPermission = granted() }

    if (!noticeSeen) {
        LiveNotice(insets, onUnderstood = {
            settings.liveNoticeSeen = true
            noticeSeen = true
        }, onWithout = {
            settings.liveNoticeSeen = true
            settings.liveTimes = false
            noticeSeen = true
        })
        return
    }

    // Location, live times and the compass only while the screen is actually seen: a
    // composition outlives the app going to the background or the screen turning off
    androidx.lifecycle.compose.LifecycleStartEffect(hasPermission) {
        if (hasPermission) vm.start()
        onStopOrDispose { vm.stop() }
    }
    val state by vm.state.collectAsState()
    val heading by remember { Compass.headings(context) }.collectAsStateWithLifecycle(initialValue = null)
    val declination = remember(state.location?.latitude?.roundToInt(), state.location?.longitude?.roundToInt()) {
        state.location?.let { Compass.declination(it) } ?: 0f
    }
    var pendingFollow by remember { mutableStateOf<Tracked?>(null) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        io.github.ljlies.trasportami.news.NewsJob.schedule(context)
        // Follow anyway: without the permission the departure is still tracked, just quietly
        pendingFollow?.let { t -> TrackingService.start(context, t) }
        pendingFollow = null
    }
    val resources = androidx.compose.ui.platform.LocalResources.current
    fun follow(t: Tracked) {
        android.widget.Toast.makeText(context, resources.getString(R.string.track_started, t.line, t.headsign), android.widget.Toast.LENGTH_SHORT).show()
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingFollow = t
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else TrackingService.start(context, t)
    }
    val rides = rememberRideActions()
    val riding by TrackingService.riding.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        // Only cards that stay on screen for a moment get live data: a quick fling fetches nothing
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }.toSet() }
            .distinctUntilChanged().debounce(800).collect { vm.setVisible(it) }
    }
    // Keep the order still while the list is being scrolled
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) vm.hold() }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }.distinctUntilChanged().filter { it }.collect { vm.loadMore() }
    }

    NearbyScaffold(
        state = state, hasPermission = hasPermission, heading = heading?.let { it + declination },
        insets = insets, onSettings = onSettings,
        onAskPermission = { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
        onSort = vm::setSort,
        onFollow = { stop, row ->
            val est = row.catchable(stop.walkMin) ?: row.estimates.firstOrNull()
            if (est != null) follow(Tracked(
                stopName = stop.stop.name, stopCode = stop.stop.code, isTrain = stop.stop.mode and Mode.TRAIN != 0,
                lat = stop.stop.lat, lon = stop.stop.lon, line = row.line.short, headsign = row.headsign,
                departure = Instant.now().plusSeconds((est.inMinutes * 60).toLong()), train = est.train,
                estimated = est.kind == Kind.AVERAGE, stopId = stop.stop.id,
            ))
        },
        onAlight = { stop, line -> rides.alight(Ride(stop.stop.id, stop.stop.name, line.short)) },
        onQuery = vm::search, listState = listState, onHold = { vm.hold(it) }, onLine = onLine, riding = riding,
    )

}

/** First visit: where live waiting times come from. */
@Composable
fun LiveNotice(insets: WindowInsets, onUnderstood: () -> Unit, onWithout: () -> Unit) {
    Scaffold(contentWindowInsets = insets) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.DirectionsBus, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(stringResource(R.string.live_notice_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.live_notice_body), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.atm_notice), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = onUnderstood, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.live_notice_ok)) }
            TextButton(onClick = onWithout) { Text(stringResource(R.string.live_notice_without)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyScaffold(
    state: NearbyState,
    hasPermission: Boolean,
    heading: Float?,
    insets: WindowInsets,
    onSettings: () -> Unit,
    onAskPermission: () -> Unit,
    onSort: (Boolean) -> Unit,
    onFollow: (StopView, DepartureRow) -> Unit,
    onAlight: (StopView, Line) -> Unit = { _, _ -> },
    onQuery: (String?) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    onHold: (Long) -> Unit = {},
    /** Opens a line's stops, from the stop it was tapped at if any. */
    onLine: (Line, StopView?) -> Unit = { _, _ -> },
    /** The line the user is on, or at the stop to get on: getting off is what's next there. */
    riding: String? = null,
) {
    val searching = state.query != null
    Scaffold(
        contentWindowInsets = insets,
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        OutlinedTextField(
                            value = state.query ?: "", onValueChange = { onQuery(it) }, singleLine = true,
                            placeholder = { Text(stringResource(R.string.search_hint)) },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            shape = RoundedCornerShape(28.dp),
                        )
                        LaunchedEffect(Unit) { focus.requestFocus() }
                    } else Text(stringResource(R.string.nearby_title))
                },
                actions = {
                    if (searching) IconButton(onClick = { onQuery(null) }) { Icon(Icons.Filled.Close, stringResource(R.string.search_close)) }
                    else IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Search, stringResource(R.string.search)) }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                windowInsets = insets,
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(), state = listState,
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!searching) item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!state.sortBySoonest, { onSort(false) }, SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text(stringResource(R.string.sort_closest))
                    }
                    SegmentedButton(state.sortBySoonest, { onSort(true) }, SegmentedButtonDefaults.itemShape(1, 2)) {
                        Text(stringResource(R.string.sort_soonest))
                    }
                }
                Text(
                    stringResource(if (state.sortBySoonest) R.string.legend_soonest else R.string.nearby_legend),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp),
                )
            }
            if (!searching && metroTrouble(state.metro, state.alerts)) item(key = "metro") { MetroAlert(state.metro, state.alerts) }
            when {
                searching -> if (state.query!!.isNotBlank() && state.stops.isEmpty() && state.lines.isEmpty()) item { Hint(stringResource(R.string.search_none)) }
                !hasPermission -> item {
                    SoftCard(container = MaterialTheme.colorScheme.primaryContainer) {
                        Text(stringResource(R.string.location_needed))
                        FilledTonalButton(onClick = onAskPermission) { Text(stringResource(R.string.location_allow)) }
                    }
                }
                state.location == null -> item { Hint(stringResource(R.string.locating)) }
                state.stops.isEmpty() && state.updatedAt > 0 -> item { Hint(stringResource(R.string.no_stops)) }
            }
            if (searching && state.lines.isNotEmpty()) item(key = "lines") { FoundLines(state.lines) { onLine(it, null) } }
            // A line, and a stop's name that isn't one of its stops
            if (searching && state.lines.isNotEmpty() && state.stops.isEmpty() && ' ' in state.query!!.trim()) item { Hint(stringResource(R.string.search_none_on_line)) }
            items(state.stops, key = { it.stop.id }) { s ->
                StopCard(s, heading, state.sortBySoonest, onHold, state.trenord, onAlight = { onAlight(s, it) }, onLine = { onLine(it, s) }, riding = riding) { onFollow(s, it) }
            }
            if (!searching && !state.sortBySoonest && state.complete && state.stops.isNotEmpty()) item {
                Text(
                    stringResource(R.string.list_end), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline, modifier = Modifier.fillMaxWidth().padding(8.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** The lines a search found: tapping one shows its stops. */
@Composable
private fun FoundLines(lines: List<Line>, onLine: (Line) -> Unit) {
    SoftCard {
        for (l in lines) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onLine(l) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineBadge(l)
            Spacer(Modifier.width(10.dp))
            Text(routeName(l.long).ifBlank { l.short }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.line_stops), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.LocationOn, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun modeIcon(mode: Int) = when {
    mode and Mode.TRAIN != 0 -> Icons.Filled.Train
    mode and Mode.METRO != 0 -> Icons.Filled.Subway
    mode and Mode.TRAM != 0 && mode and Mode.BUS == 0 -> Icons.Filled.Tram
    else -> Icons.Filled.DirectionsBus
}

@Composable
private fun StopCard(
    s: StopView,
    heading: Float?,
    soonestFirst: Boolean,
    onHold: (Long) -> Unit,
    trenord: io.github.ljlies.trasportami.realtime.TrenordReport? = null,
    shownAbove: Set<String> = emptySet(),
    onAlight: (Line) -> Unit = {},
    onLine: (Line) -> Unit = {},
    riding: String? = null,
    onFollow: (DepartureRow) -> Unit,
) {
    var open by remember(s.stop.id) { mutableStateOf<String?>(null) }
    // While a line is unfolded (reading a notice, choosing to follow) the list keeps still
    LaunchedEffect(open) {
        while (open != null) {
            onHold(15_000)
            kotlinx.coroutines.delay(10_000)
        }
    }
    SoftCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(modeIcon(s.stop.mode), null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.stop.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (s.distanceM.isNaN()) "" else stringResource(R.string.distance_walk, distanceText(s.distanceM), s.walkMin.roundToInt().coerceAtLeast(1))) +
                        if (s.live == Live.FAILED) (if (s.distanceM.isNaN()) "" else " · ") + stringResource(R.string.live_unavailable) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (heading != null && !s.distanceM.isNaN()) {
                // Subtle arrow towards the stop, turning with the phone
                val target = (s.bearing - heading).toFloat()
                val angle by animateFloatAsState(target, label = "arrow")
                Icon(
                    Icons.Filled.Navigation, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    modifier = Modifier.size(26.dp).rotate(angle),
                )
            }
        }
        val sorted = if (soonestFirst) s.rows.sortedBy { it.catchable(s.walkMin)?.inMinutes ?: Double.MAX_VALUE } else s.rows
        var keptOrder by remember(s.stop.id) { mutableStateOf<List<String>>(emptyList()) }
        val rows = if (open != null && keptOrder.isNotEmpty())
            sorted.sortedBy { r -> keptOrder.indexOf(r.line.short + "/" + r.headsign).let { if (it < 0) Int.MAX_VALUE else it } }
        else sorted.also { keptOrder = it.map { r -> r.line.short + "/" + r.headsign } }
        // Notices about several of the lines here (a board notice naming them, an article on
        // them, Trenord's item on a section): once for the whole card, with the lines they
        // concern, so they're seen whichever line one looks at. The rest under their line.
        val shownRows = rows.take(6)
        val shared = sharedNotices(shownRows)
        val sharedKeys = shared.map { it.key }.toSet()
        // A box of its own, a shade apart, under the stop's name: what concerns several of its
        // lines, then (folded) Trenord's longer-term notices for the lines here
        val rest = s.trainNotices.filter { n -> n.key !in sharedKeys && shownRows.none { r -> r.trainNotices.any { it.key == n.key } } }
        if (shared.isNotEmpty() || rest.isNotEmpty()) Column(
            Modifier.fillMaxWidth().padding(top = 2.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SharedNotices(shared, trenord)
            TrainNoticeFolder(rest, trenord)
        }
        val trainShown = shownAbove.toMutableSet()
        for (r in shownRows) {
            val key = r.line.short + "/" + r.headsign
            DepartureLine(r, s.walkMin) { open = if (open == key) null else key }
            androidx.compose.animation.AnimatedVisibility(open == key) {
                DepartureDetails(
                    r, s.walkMin, onAlight = if (r.line.short in s.reachedBy) ({ onAlight(r.line) }) else null,
                    onStops = if (r.line.mode != Mode.TRAIN) ({ onLine(r.line) }) else null,
                    riding = r.line.short.equals(riding, ignoreCase = true),
                ) { onFollow(r) }
            }
            // The line's own notices show without unfolding the line: the board's, then articles
            for (n in r.notices) if (noticeKey(n) !in sharedKeys) when {
                n.board -> BoardNote(n.body, Modifier.padding(start = 50.dp))
                else -> ArticleEntry(n, Modifier.padding(start = 50.dp))
            }
            // Trenord's: the line not running normally, a strike, a notice naming one of its trains
            for (n in r.trainNotices) if (n.key !in sharedKeys && trainShown.add(n.key)) TrainNotice(n, Modifier.padding(start = 50.dp), compact = true)
        }
        for (l in s.endingHere) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LineBadge(l)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.line_ends_here), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            NotifyButton(stringResource(R.string.ride_start)) { onAlight(l) }
        }
        if (s.rows.isEmpty() && (s.endingHere.isEmpty() || s.live == Live.LOADING)) Text(
            stringResource(if (s.live == Live.LOADING) R.string.loading else R.string.no_service_soon),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A notice about several lines at a stop, and those lines. */
private class SharedNotice(val key: String, val lines: List<String>, val board: io.github.ljlies.trasportami.realtime.Bulletin?, val train: io.github.ljlies.trasportami.realtime.TrenordNotice?)

private fun noticeKey(n: io.github.ljlies.trasportami.realtime.Bulletin) = if (n.board) "b:" + n.body else "a:" + (n.url ?: n.title)

/** The notices that rows of two lines or more at a stop have in common, in the rows' order. */
private fun sharedNotices(rows: List<DepartureRow>): List<SharedNotice> {
    val lines = LinkedHashMap<String, MutableSet<String>>()
    val atm = HashMap<String, io.github.ljlies.trasportami.realtime.Bulletin>()
    val trains = HashMap<String, io.github.ljlies.trasportami.realtime.TrenordNotice>()
    for (r in rows) {
        for (n in r.notices) { val k = noticeKey(n); atm[k] = n; lines.getOrPut(k) { mutableSetOf() } += r.line.short }
        for (n in r.trainNotices) { trains[n.key] = n; lines.getOrPut(n.key) { mutableSetOf() } += r.line.short }
    }
    return lines.filter { it.value.size >= 2 }.map { (k, l) ->
        SharedNotice(k, l.sortedBy(io.github.ljlies.trasportami.transit.TransitDb.Companion::lineOrder), atm[k], trains[k])
    }
}

@Composable
private fun SharedNotices(shared: List<SharedNotice>, trenord: io.github.ljlies.trasportami.realtime.TrenordReport?, modifier: Modifier = Modifier) {
    if (shared.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (n in shared) {
            val label = n.lines.joinToString(", ")
            when {
                n.train != null -> TrainNotice(n.train, label = label, compact = true)
                n.board?.board == true -> Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 22.dp))
                    BoardNote(n.board.body)
                }
                n.board != null -> Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(start = 22.dp))
                    ArticleEntry(n.board)
                }
            }
        }
    }
}

private fun distanceText(m: Double): String = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else "%.1f km".format(m / 1000)

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun DepartureLine(r: DepartureRow, walkMin: Double, onClick: () -> Unit) {
    val first = r.estimates.firstOrNull() ?: return
    val catchable = r.catchable(walkMin)
    val reachable = first.kind == Kind.AVERAGE || first.inMinutes >= walkMin
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LineBadge(r.line)
            Spacer(Modifier.width(10.dp))
            // Destination, then the status right after it; the destination comes first: the
            // status words give way (shortened, or gone) before it does
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(r.headsign, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                r.status?.let {
                    Spacer(Modifier.width(6.dp))
                    StatusPill(it.severity, statusText(it.text), Modifier.weight(1f, fill = false))
                }
            }
            Spacer(Modifier.width(8.dp))
            WaitText(first, if (reachable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        }
        // On a line of its own, so as not to take the destination's room
        if (!reachable && catchable != null) Text(
            catchString(catchable), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}



/** ATM's wording of a status, in the app's language where it's a known one. */
@Composable
fun statusText(text: String): String {
    val s = text.trim().lowercase()
    return when {
        s.isEmpty() || s == "regolare" -> stringResource(R.string.metro_ok)
        s == "rallentata" || s == "circolazione rallentata" -> stringResource(R.string.metro_slowed)
        s == "tratta sospesa" -> stringResource(R.string.metro_part_suspended)
        s == "sospesa" || s == "linea sospesa" || s == "interrotta" -> stringResource(R.string.metro_suspended)
        else -> text.trim()
    }
}

@Composable
fun severityColors(sev: io.github.ljlies.trasportami.realtime.Severity) = when (sev) {
    io.github.ljlies.trasportami.realtime.Severity.OK -> Color(0xFFCFE9D6) to Color(0xFF1E5631)
    io.github.ljlies.trasportami.realtime.Severity.WARN -> Color(0xFFFFD9A8) to Color(0xFF4A2800)
    io.github.ljlies.trasportami.realtime.Severity.ALERT -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
}

@Composable
fun StatusPill(sev: io.github.ljlies.trasportami.realtime.Severity, text: String, modifier: Modifier = Modifier) {
    val (bg, fg) = severityColors(sev)
    Text(
        text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private fun metroTrouble(report: io.github.ljlies.trasportami.realtime.MetroReport?, board: io.github.ljlies.trasportami.realtime.AlertBoard?) =
    report?.lines.orEmpty().any { it.severity != io.github.ljlies.trasportami.realtime.Severity.OK } || board?.metro.orEmpty().isNotEmpty()

/**
 * Only when a metro line isn't running normally: that line, its status and ATM's message. ATM's
 * board can say so before the status table does ("M1, M2 e M3 chiudono alle 18"): its notices
 * about the metro are shown as they are, unless the table has ATM's own message, which says the
 * same (the board is written alongside it).
 */
@Composable
private fun MetroAlert(report: io.github.ljlies.trasportami.realtime.MetroReport?, board: io.github.ljlies.trasportami.realtime.AlertBoard?) {
    val ok = io.github.ljlies.trasportami.realtime.Severity.OK
    val troubled = report?.lines.orEmpty().filter { it.severity != ok }
    val message = report?.message?.takeIf { troubled.isNotEmpty() }
    val notices = if (message != null) emptyList() else board?.metro.orEmpty()
    if (troubled.isEmpty() && notices.isEmpty()) return
    val worst = (troubled.map { it.severity } + if (notices.isEmpty()) emptyList() else listOf(io.github.ljlies.trasportami.realtime.Severity.WARN)).max()
    val (bg, fg) = severityColors(worst)
    SoftCard(container = bg) {
        // One row per line, so the status needn't agree with several ("Chiusa", not "Chiuse")
        for (l in troubled) for (d in l.directions.filter { it.severity != ok }) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                LineBadge(io.github.ljlies.trasportami.transit.Line(-1, io.github.ljlies.trasportami.transit.Source.ATM, l.line, "", Mode.METRO, null))
                Spacer(Modifier.width(10.dp))
                Text(
                    (if (d.label.isEmpty()) "" else "→ ${d.label}  ") + statusText(d.text).replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.titleSmall, color = fg, modifier = Modifier.weight(1f),
                )
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = fg) }
        for (n in notices) BoardNote(n.text, color = fg)
    }
}

/** One of ATM's notices for a line, in a soft warm box. */
@Composable
private fun Notice(n: io.github.ljlies.trasportami.realtime.Bulletin) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (n.url != null) Modifier.clickable { try { uri.openUri(n.url) } catch (_: Exception) {} } else Modifier)
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (n.title.isNotEmpty()) Text(
            n.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer,
            textDecoration = if (n.url != null) androidx.compose.ui.text.style.TextDecoration.Underline else null,
        )
        if (n.body.isNotEmpty() && n.body != n.title) Text(
            n.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

/** A line unfolded: its next departures, how often it runs, when to leave, and Follow. */
@Composable
private fun DepartureDetails(r: DepartureRow, walkMin: Double, onAlight: (() -> Unit)? = null, onStops: (() -> Unit)? = null, riding: Boolean = false, onFollow: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = 50.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val small = MaterialTheme.typography.bodySmall
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        // The star in the corner, where it stays whatever else there is
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                r.status?.let { Notice(io.github.ljlies.trasportami.realtime.Bulletin(
                    if (it.label.isEmpty()) stringResource(R.string.metro_line_status, r.line.short, statusText(it.text))
                    else stringResource(R.string.metro_direction_status, r.line.short, it.label, statusText(it.text)), "")) }
                val trains = r.estimates.filter { it.kind == Kind.TRAIN }
                for (t in trains.take(4)) {
                    val parts = listOfNotNull(
                        waitString(t),
                        t.platform?.let { stringResource(R.string.platform, it) },
                        t.train?.let { stringResource(R.string.train_number, it) },
                    )
                    Text(parts.joinToString(" · "), style = small, color = soft,
                        textDecoration = if (t.cancelled) TextDecoration.LineThrough else null)
                }
                r.headwayMin?.let { Text(stringResource(R.string.runs_every, it.roundToInt().coerceAtLeast(1)), style = small, color = soft) }
                if (r.estimates.any { it.kind == Kind.AVERAGE && !it.noService } && r.estimates.none { it.kind == Kind.LIVE }) {
                    Text(stringResource(R.string.average_note), style = small, color = soft)
                }
                r.catchable(walkMin)?.takeIf { it.kind != Kind.AVERAGE }?.let { c ->
                    val spare = (c.inMinutes - walkMin).roundToInt()
                    Text(
                        if (spare <= 0) stringResource(R.string.leave_now)
                        else stringResource(R.string.leave_in, spare),
                        style = small, color = soft,
                    )
                }
            }
            // Starred lines get their news at the regular pace, whatever the news setting
            if (r.line.mode != Mode.TRAIN || io.github.ljlies.trasportami.realtime.TrenordNews.isLine(r.line.short)) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val settings = remember { io.github.ljlies.trasportami.Settings(context) }
                var starred by remember(r.line.short) { mutableStateOf(r.line.short in settings.favoriteLines) }
                // Just the star, as in most apps; its meaning is told in My lines
                // Its icon in line with the times above, not its touch area
                IconButton(modifier = Modifier.offset(x = 12.dp), onClick = {
                    starred = !starred
                    settings.favoriteLines = if (starred) settings.favoriteLines + r.line.short else settings.favoriteLines - r.line.short
                    io.github.ljlies.trasportami.news.NewsJob.schedule(context)
                }) {
                    Icon(
                        if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        stringResource(if (starred) R.string.line_unstar_short else R.string.line_star),
                        tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // What to be notified of
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NotifyButton(stringResource(R.string.track_start), main = !riding || onAlight == null, onFollow)
            if (onAlight != null) NotifyButton(stringResource(R.string.ride_start), main = riding, onAlight)
        }
        if (onStops != null) OpenButton(stringResource(R.string.line_stops), onStops)
    }
}

@Composable
private fun waitString(e: Estimate): String = when {
    e.cancelled -> stringResource(R.string.wait_cancelled)
    e.noService -> stringResource(R.string.wait_no_service)
    e.kind == Kind.LIVE && (e.arriving || e.inMinutes < 0.5) -> stringResource(R.string.wait_arriving)
    e.kind == Kind.LIVE -> stringResource(R.string.wait_minutes, e.inMinutes.roundToInt())
    e.kind == Kind.TRAIN -> (e.clock?.let { CLOCK.format(it) } ?: "") +
        (e.delayMin?.takeIf { it > 0 }?.let { " +$it′" } ?: "")
    e.laterService -> stringResource(R.string.wait_from, e.clock?.let { CLOCK.format(it) } ?: "")
    else -> stringResource(R.string.wait_approx, e.inMinutes.roundToInt().coerceAtLeast(1))
}

/**
 * The first departure one can still make on foot, always by its wait ("in time for the one in
 * 15 min"); a train also by its time ("… in 15 min (19:05 +2′)"). One wording for every case.
 */
@Composable
private fun catchString(e: Estimate): String {
    val wait = when (e.kind) {
        Kind.TRAIN -> stringResource(R.string.wait_minutes, e.inMinutes.roundToInt()) + " (" + waitString(e) + ")"
        else -> waitString(e)
    }
    return stringResource(R.string.catch_in, wait)
}

@Composable
private fun WaitText(e: Estimate, color: Color) {
    // A new time fades in over the old one, rather than jumping
    androidx.compose.animation.AnimatedContent(
        waitString(e), label = "wait",
        transitionSpec = { androidx.compose.animation.fadeIn() togetherWith androidx.compose.animation.fadeOut() },
    ) { text -> Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = if (e.kind == Kind.AVERAGE) FontWeight.Normal else FontWeight.SemiBold,
        fontStyle = if (e.kind == Kind.AVERAGE) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (e.cancelled) TextDecoration.LineThrough else null,
        color = if (e.kind == Kind.TRAIN && (e.delayMin ?: 0) >= 5) MaterialTheme.colorScheme.tertiary else color,
    ) }
}

/** Soft line colours: the metro lines' own hues, gentle neutrals for the rest. */
@Composable
fun LineBadge(line: Line) {
    val dark = MaterialTheme.colorScheme.surface.red < 0.5f
    val (bg, fg) = when {
        line.mode == Mode.METRO -> when (line.short.uppercase()) {
            "M1" -> Color(0xFFF2B8B5) to Color(0xFF5C1A16)
            "M2" -> Color(0xFFBFE3B4) to Color(0xFF173B12)
            "M3" -> Color(0xFFF0D483) to Color(0xFF453500)
            "M4" -> Color(0xFFB9CCF2) to Color(0xFF13285A)
            "M5" -> Color(0xFFD9C6EA) to Color(0xFF3A2352)
            else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        }
        line.mode == Mode.TRAIN -> Color(0xFFC6E5D2) to Color(0xFF0F3A22)
        line.mode == Mode.TRAM -> Color(0xFFF6DDC3) to Color(0xFF4A2A0C)
        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }.let { (b, f) -> if (dark && line.mode != Mode.BUS) b.copy(alpha = 0.85f) to f else b to f }
    Box(
        Modifier.widthIn(min = 40.dp).background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(line.short.ifEmpty { "—" }, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
