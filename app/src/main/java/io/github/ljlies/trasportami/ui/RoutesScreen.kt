// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.Tracked
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Problem
import io.github.ljlies.trasportami.routes.Proposal
import io.github.ljlies.trasportami.routes.RoutesState
import io.github.ljlies.trasportami.routes.RoutesViewModel
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Stop
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** Ways to get to a stop or station: one card for each stop where something is to be done. */
@Composable
fun RoutesScreen(vm: RoutesViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsState()
    val rides = rememberRideActions()
    RoutesContent(
        state, onBack, vm::choose, vm::query, vm::pick, vm::swap, vm::leaveAt, vm::search, vm::forget,
        onBoard = { p, ride ->
            val before = p.route.legs.takeWhile { it !== ride }.sumOf { it.seconds }
            val (line, headsign) = ride.lines[0]
            rides.follow(Tracked(
                stopName = ride.board.name, stopCode = ride.board.code, isTrain = line.mode == Mode.TRAIN,
                lat = ride.board.lat, lon = ride.board.lon, line = line.short, headsign = headsign,
                departure = Instant.now().plusSeconds((before + ride.waitSeconds).toLong()), train = ride.train?.number,
                estimated = !p.live && ride.train == null, stopId = ride.board.id,
            ))
        },
        onAlight = { rides.alight(Ride(it.alight.id, it.alight.name, it.lines[0].first.short)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutesContent(
    state: RoutesState,
    onBack: () -> Unit = {},
    onChoose: (Boolean?) -> Unit = {},
    onQuery: (String) -> Unit = {},
    onPick: (End) -> Unit = {},
    onSwap: () -> Unit = {},
    onLeaveAt: (LocalTime?) -> Unit = {},
    onRefresh: () -> Unit = {},
    onForget: (End.At) -> Unit = {},
    onBoard: (Proposal, Leg.Ride) -> Unit = { _, _ -> },
    onAlight: (Leg.Ride) -> Unit = {},
) {
    // Back from choosing a place: to the routes found before
    BackHandler(state.choosing != null && state.to != null) { onChoose(null) }
    // The top scrolls away with the cards and comes back at the first scroll up, wherever they are
    val top = TopAppBarDefaults.enterAlwaysScrollBehavior(canScroll = { state.choosing == null })
    LaunchedEffect(state.choosing, state.searches, state.searching) { top.state.heightOffset = 0f }
    Scaffold(Modifier.nestedScroll(top.nestedScrollConnection), topBar = {
        ScrollingAway(top.state) {
            BackTopBar(stringResource(R.string.routes), onBack)
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EndField(stringResource(R.string.routes_from), state.from, state.choosing == true, state.query, onQuery) { onChoose(true) }
                    EndField(stringResource(R.string.routes_to), state.to, state.choosing == false, state.query, onQuery) { onChoose(false) }
                }
                IconButton(onClick = onSwap, enabled = state.to != null) { Icon(Icons.Filled.SwapVert, stringResource(R.string.routes_swap)) }
            }
            if (state.choosing == null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                LeaveAt(state.leaveAt, onLeaveAt)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, stringResource(R.string.routes_refresh)) }
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.choosing != null) Suggestions(state, onPick, onForget)
            else {
                if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                when (state.problem) {
                    Problem.NO_POSITION -> Hint(stringResource(R.string.routes_no_position))
                    Problem.NONE_FOUND -> Hint(stringResource(R.string.routes_none))
                    null -> if (state.proposals.isNotEmpty()) Proposals(state, onBoard, onAlight)
                }
            }
        }
    }
}

/** The top of a screen, taller than an app bar, that [state] moves up and away like one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScrollingAway(state: TopAppBarState, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.background(MaterialTheme.colorScheme.surface).statusBarsPadding().clipToBounds()) {
        Column(
            Modifier.layout { measurable, constraints ->
                val all = measurable.measure(constraints)
                state.heightOffsetLimit = -all.height.toFloat()
                val shown = (all.height + state.heightOffset.roundToInt()).coerceIn(0, all.height)
                layout(all.width, shown) { all.place(0, shown - all.height) }
            },
            content = content,
        )
    }
}

@Composable
private fun EndField(label: String, end: End?, choosing: Boolean, query: String, onQuery: (String) -> Unit, onChoose: () -> Unit) {
    if (choosing) {
        val focus = remember { FocusRequester() }
        OutlinedTextField(
            query, onQuery, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text(label) },
            placeholder = { Text(stringResource(R.string.routes_hint)) }, shape = RoundedCornerShape(16.dp),
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
    } else Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onChoose).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            when (end) {
                null -> stringResource(R.string.routes_hint)
                End.Here -> stringResource(R.string.routes_here)
                is End.At -> end.name
            },
            style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (end == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Suggestions(state: RoutesState, onPick: (End) -> Unit, onForget: (End.At) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (state.query.isBlank() && (if (state.choosing == true) state.to else state.from) != End.Here)
            item { PlaceRow(Icons.Filled.MyLocation, stringResource(R.string.routes_here)) { onPick(End.Here) } }
        if (state.query.isBlank()) items(state.suggestions, key = { "${it.name}/${it.lat}/${it.lon}" }) {
            Forgettable({ onForget(it) }, Modifier.animateItem()) { PlaceRow(modeIcon(it.mode), it.name) { onPick(it) } }
        } else items(state.suggestions) { PlaceRow(modeIcon(it.mode), it.name) { onPick(it) } }
        if (state.query.isBlank() && state.suggestions.isNotEmpty()) item {
            Text(
                stringResource(R.string.routes_recent_note), Modifier.padding(8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
            )
        }
        if (state.query.isNotBlank() && state.suggestions.isEmpty()) item { Hint(stringResource(R.string.routes_no_place)) }
    }
}

/** A row that a swipe either way takes off the list; for a screen reader, an action does. */
@Composable
private fun Forgettable(onForget: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val label = stringResource(R.string.routes_forget)
    SwipeToDismissBox(
        rememberSwipeToDismissBoxState(),
        backgroundContent = {
            Row(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) { repeat(2) { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.onErrorContainer) } }
        },
        modifier = modifier.semantics { customActions = listOf(CustomAccessibilityAction(label) { onForget(); true }) },
        onDismiss = { onForget() },
    ) { Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() } }
}

@Composable
private fun PlaceRow(icon: ImageVector, name: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LeaveAt(time: LocalTime?, onLeaveAt: (LocalTime?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    AssistChip(
        { open = true },
        { Text(if (time == null) stringResource(R.string.routes_now) else stringResource(R.string.routes_at, "%02d:%02d".format(time.hour, time.minute))) },
        leadingIcon = { Icon(Icons.Filled.Schedule, null, Modifier.size(18.dp)) },
    )
    if (!open) return
    val shown = time ?: LocalTime.now(ZoneId.of("Europe/Rome"))
    val picker = rememberTimePickerState(shown.hour, shown.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.routes_leave)) },
        text = { TimePicker(picker) },
        confirmButton = { TextButton({ open = false; onLeaveAt(LocalTime.of(picker.hour, picker.minute)) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton({ open = false; onLeaveAt(null) }) { Text(stringResource(R.string.routes_now)) } },
    )
}

private fun clock(second: Int): String = Math.floorMod(second, 86_400).let { "%02d:%02d".format(it / 3600, it / 60 % 60) }

private fun minutes(seconds: Int): Int = (seconds / 60.0).roundToInt().coerceAtLeast(1)

@Composable
private fun Proposals(state: RoutesState, onBoard: (Proposal, Leg.Ride) -> Unit, onAlight: (Leg.Ride) -> Unit) {
    val pager = rememberPagerState { state.proposals.size }
    LaunchedEffect(state.searches) { pager.scrollToPage(0) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        if (state.proposals.size > 1) repeat(state.proposals.size) {
            Box(Modifier.size(8.dp).background(if (it == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
    // The next one shows at the edge, so it's clear there's more
    HorizontalPager(
        pager, Modifier.fillMaxSize(), pageSpacing = 12.dp, verticalAlignment = Alignment.Top,
        contentPadding = PaddingValues(start = 16.dp, end = if (state.proposals.size > 1) 36.dp else 16.dp),
    ) { page ->
        state.proposals.getOrNull(page)?.let { p ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Summary(p)
                Steps(p, state, onBoard, onAlight)
            }
        }
    }
}

@Composable
private fun Summary(p: Proposal) {
    val r = p.route
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
        Text(
            stringResource(R.string.routes_summary, minutes(r.seconds), clock(r.arrival)),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        )
        val walk = r.legs.filterIsInstance<Leg.Walk>().sumOf { it.seconds }
        Text(
            listOfNotNull(
                when (r.rides.size) {
                    0 -> null
                    1 -> stringResource(R.string.routes_direct)
                    else -> pluralStringResource(R.plurals.routes_changes, r.rides.size - 1, r.rides.size - 1)
                },
                if (walk >= 30) stringResource(R.string.routes_walk_total, minutes(walk)) else null,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The stops where something is to be done, with what's between them. */
@Composable
private fun Steps(p: Proposal, state: RoutesState, onBoard: (Proposal, Leg.Ride) -> Unit, onAlight: (Leg.Ride) -> Unit) {
    val legs = p.route.legs
    var t = p.route.start
    var arrived: Leg.Ride? = null
    for ((i, leg) in legs.withIndex()) {
        when (leg) {
            is Leg.Walk -> {
                // Got off, and going on to another stop on foot
                arrived?.let { StopStep(it.alight, t, off = it, onAlight = onAlight) }
                arrived = null
                Between(Icons.AutoMirrored.Filled.DirectionsWalk, 
                    // Like the time, longer than the straight line
                    stringResource(R.string.routes_walk, minutes(leg.seconds), distanceText(leg.metres * 1.3)),
                )
            }
            is Leg.Ride -> {
                val first = legs.take(i).none { it is Leg.Ride }
                StopStep(leg.board, t, off = arrived, on = leg, live = first && p.live, onAlight = onAlight, onBoard = if (first && state.leaveAt == null) ({ onBoard(p, leg) }) else null)
                Through(leg)
                arrived = leg
            }
        }
        t += leg.seconds
    }
    val name = (state.to as? End.At)?.name ?: stringResource(R.string.routes_here)
    val last = arrived
    if (last != null && last.alight.name == name) StopStep(last.alight, t, off = last, end = true, onAlight = onAlight)
    else {
        last?.let { StopStep(it.alight, t, off = it, onAlight = onAlight) }
        SoftCard(container = MaterialTheme.colorScheme.primaryContainer) { StopTitle(Icons.Filled.Flag, name, t) }
    }
}

@Composable
private fun StopTitle(icon: ImageVector, name: String, time: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        Text(clock(time), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A stop to get [off] at, [on] at, or both, reached at [time]. */
@Composable
private fun StopStep(
    stop: Stop, time: Int, off: Leg.Ride? = null, on: Leg.Ride? = null, live: Boolean = false, end: Boolean = false,
    onAlight: (Leg.Ride) -> Unit, onBoard: (() -> Unit)? = null,
) {
    SoftCard(container = if (end) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        StopTitle(if (end) Icons.Filled.Flag else modeIcon(stop.mode), stop.name, time)
        if (on != null) {
            for ((line, headsign) in on.lines.take(MAX_LINES)) Row(verticalAlignment = Alignment.CenterVertically) {
                LineBadge(line)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.line_towards, headsign), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            val headway = on.headway
            Text(
                when {
                    on.train != null -> stringResource(R.string.routes_train, clock(on.departure!!), on.train.number)
                    live -> stringResource(R.string.routes_wait_live, clock(time + on.waitSeconds))
                    // Nothing running for a while: when it should come matters more than how often
                    on.waitSeconds > 1800 -> stringResource(R.string.routes_wait_long, clock(time + on.waitSeconds))
                    else -> stringResource(R.string.routes_wait, minutes(on.waitSeconds), minutes(headway ?: 0))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Metro and train rides can't be followed: only their departures
        val alight = off?.takeIf { it.lines[0].first.mode == Mode.BUS || it.lines[0].first.mode == Mode.TRAM }
        if (alight != null || onBoard != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onBoard != null) NotifyButton(stringResource(R.string.track_start), onClick = onBoard)
            if (alight != null) NotifyButton(stringResource(R.string.ride_start), main = false) { onAlight(alight) }
        }
    }
}

@Composable
private fun Between(icon: ImageVector, text: String) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The ride between two cards; a tap unfolds the stops on the way. */
@Composable
private fun Through(ride: Leg.Ride) {
    var open by remember(ride) { mutableStateOf(false) }
    val count = ride.through.size + 1
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = ride.through.isNotEmpty()) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.MoreVert, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                pluralStringResource(R.plurals.routes_stops, count, count, minutes(ride.rideSeconds)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) for (s in ride.through) Text(s.name, Modifier.padding(start = 34.dp, top = 6.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

private const val MAX_LINES = 4
