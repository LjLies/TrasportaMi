// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.nearby.Aboard
import io.github.ljlies.trasportami.nearby.Locations
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.news.NewsJob
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.LineStops
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which line to show the stops of, and from where. */
data class LineRequest(
    val line: String,
    /** The stop the user is at or, [aboard], the next one. */
    val from: Long? = null,
    /** The last stop of the way they're going, if it's known. */
    val towards: Long? = null,
    val aboard: Boolean = false,
)

/** One way a line runs, and its stops in order. */
class LineDirection(val headsign: String, val stops: List<Stop>) {
    /** What tells it from the others with the same destination: the first stop only it has. */
    fun via(all: List<LineDirection>): String? {
        val twins = all.filter { it !== this && it.headsign == headsign }
        if (twins.isEmpty()) return null
        return stops.firstOrNull { s -> twins.none { t -> t.stops.any { it.id == s.id } } }?.name
    }
}

class LineView(
    val line: Line,
    val directions: List<LineDirection>,
    /** The direction to start on. */
    val initial: Int,
    /** The stop of each direction nearest to the user, where one is close. */
    val near: Set<Long>,
)

private const val NEAR_M = 500.0

/** Reads [request]'s line; [lat]/[lon] is where the user is, if the phone already knows. */
fun lineView(db: TransitDb, request: LineRequest, lat: Double?, lon: Double?): LineView? {
    val line = db.atmLine(request.line) ?: return null
    val patterns = db.directionsOf(request.line)
    val directions = patterns.map { p -> LineDirection(p.headsign, p.stops.toList().mapNotNull(db::stop)) }
    val near = if (lat == null || lon == null) emptySet() else directions.mapNotNull { d ->
        d.stops.minByOrNull { Geo.distance(lat, lon, it.lat, it.lon) }?.takeIf { Geo.distance(lat, lon, it.lat, it.lon) <= NEAR_M }?.id
    }.toSet()
    return LineView(line, directions, LineStops.directionFrom(patterns, request.from, request.towards) ?: 0, near)
}

/** A line's stops in order, one direction at a time, to pick the one to get off at. */
@Composable
fun LineScreen(request: LineRequest, onBack: () -> Unit, onRoute: (Long, String?) -> Unit, onStop: (Stop) -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val rides = rememberRideActions(onRoute)
    val loaded by produceState<Result<LineView?>?>(null, request) {
        value = withContext(Dispatchers.IO) {
            val here = Locations.lastKnown(context, maxAgeMs = 5 * 60_000L)
            Result.success(lineView(TransitDb.get(context), request, here?.latitude, here?.longitude))
        }
    }
    var starred by remember(request.line) { mutableStateOf(request.line in settings.favoriteLines) }
    LineContent(
        request, loaded?.getOrNull(), loaded != null, starred, onBack,
        onStar = {
            starred = !starred
            settings.favoriteLines = if (starred) settings.favoriteLines + request.line else settings.favoriteLines - request.line
            NewsJob.schedule(context)
        },
        onAboard = { rides.aboard(Aboard(request.line)) },
        onAlight = { rides.alight(Ride(it.id, it.name, request.line)) },
        onStop = onStop, onRoute = { onRoute(it.id, null) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LineContent(
    request: LineRequest,
    view: LineView?,
    loaded: Boolean,
    starred: Boolean = false,
    onBack: () -> Unit = {},
    onStar: () -> Unit = {},
    onAboard: () -> Unit = {},
    onAlight: (Stop) -> Unit = {},
    onStop: (Stop) -> Unit = {},
    onRoute: (Stop) -> Unit = {},
    initiallyOpen: Long? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (view != null) {
                            LineBadge(view.line)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                routeName(view.line.long).ifBlank { stringResource(R.string.line_name, request.line) },
                                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        } else Text(stringResource(R.string.line_name, request.line))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    IconButton(onClick = onStar) {
                        Icon(
                            if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            stringResource(if (starred) R.string.line_unstar_short else R.string.line_star),
                            tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        if (view == null || view.directions.isEmpty()) {
            if (loaded) Box(Modifier.padding(padding)) { Hint(stringResource(R.string.line_no_stops)) }
            return@Scaffold
        }
        var chosen by rememberSaveable(request) { mutableIntStateOf(view.initial) }
        var open by rememberSaveable(request, chosen) { mutableStateOf(initiallyOpen) }
        val direction = view.directions[chosen]
        val from = request.from?.let { id -> direction.stops.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
        // Metro rides can't be followed: there's no position underground
        val surface = view.line.mode != Mode.METRO
        val near = if (request.aboard) -1 else direction.stops.indexOfFirst { it.id in view.near }
        val list = rememberLazyListState()
        // Once for each direction: not again when coming back from a stop's route
        var placed by rememberSaveable(request) { mutableIntStateOf(-1) }
        LaunchedEffect(request, chosen) {
            if (placed == chosen) return@LaunchedEffect
            placed = chosen
            // The stop one is at, with the one before it still in sight
            val at = from ?: near.takeIf { it >= 0 }
            list.scrollToItem(if (at == null) 0 else maxOf(0, at - 1))
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            // On one row however many they are: usually two, but some lines have several branches
            LazyRow(
                state = rememberLazyListState(view.initial), contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                item {
                    Text(stringResource(R.string.line_directions), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(view.directions.size) { i ->
                    val d = view.directions[i]
                    val via = d.via(view.directions)
                    FilterChip(chosen == i, { chosen = i }, {
                        Text(if (via != null) stringResource(R.string.line_direction_via, d.headsign, via) else d.headsign)
                    })
                }
            }
            // Metro rides can't be followed: nothing to pick
            if (surface) Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.line_pick_stop), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!request.aboard) TextButton(onClick = onAboard, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    // The bell, as on the other buttons that start a notification
                    Icon(Icons.Filled.NotificationsActive, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.line_aboard))
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp)) {
                itemsIndexed(direction.stops, key = { i, s -> "$i/${s.id}" }) { i, stop ->
                    StopRow(
                        stop, first = i == 0, last = i == direction.stops.lastIndex,
                        passed = from != null && i < from,
                        label = when {
                            i == from -> stringResource(if (request.aboard) R.string.line_next_here else R.string.line_from_here)
                            i == near && from == null -> stringResource(R.string.line_near_you)
                            else -> null
                        },
                        open = open == stop.id, onClick = { open = if (open == stop.id) null else stop.id },
                        // Aboard, the next stop is still ahead; otherwise one doesn't get off where one gets on
                        onAlight = if (surface && i > 0 && (from == null || i > from || (request.aboard && i == from))) ({ onAlight(stop) }) else null,
                        onStop = { onStop(stop) }, onRoute = { onRoute(stop) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StopRow(
    stop: Stop, first: Boolean, last: Boolean, passed: Boolean, label: String?, open: Boolean,
    onClick: () -> Unit, onAlight: (() -> Unit)?, onStop: () -> Unit, onRoute: () -> Unit,
) {
    val rail = if (passed) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary
    // The rail is drawn behind the row, as tall as it gets when the buttons take two lines
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).drawBehind {
            val x = 12.dp.toPx()
            val stop = 22.dp.toPx()
            if (!first) drawLine(rail, Offset(x, 0f), Offset(x, stop), 3.dp.toPx())
            if (!last) drawLine(rail, Offset(x, stop), Offset(x, size.height), 3.dp.toPx())
        },
    ) {
        Box(Modifier.width(24.dp)) {
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = 15.dp).size(14.dp).background(rail, CircleShape).padding(3.dp)
                    .background(if (label != null) rail else MaterialTheme.colorScheme.surface, CircleShape),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                stop.name, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (label != null || open) FontWeight.SemiBold else FontWeight.Normal,
                color = if (passed) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            )
            if (label != null) Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (open) FlowRow {
                if (onAlight != null) NotifyButton(stringResource(R.string.ride_start), onClick = onAlight)
                OpenButton(stringResource(R.string.route_open), onRoute)
                OpenButton(stringResource(R.string.line_open_stop), onStop)
            }
        }
    }
}
