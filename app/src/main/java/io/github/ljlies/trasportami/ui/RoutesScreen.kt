// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.nearby.Trip
import io.github.ljlies.trasportami.nearby.TripState
import io.github.ljlies.trasportami.nearby.byMetro
import io.github.ljlies.trasportami.nearby.onSurface
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Problem
import io.github.ljlies.trasportami.routes.Proposal
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.routes.RoutesState
import io.github.ljlies.trasportami.routes.RoutesViewModel
import io.github.ljlies.trasportami.transit.Stop
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Following a route: what's on, and what can be done about it. */
class RouteAlerts(
    /** Routes are followed without asking for each. */
    val on: Boolean = false,
    /** Rings when a departure could be missed. */
    val hurry: Boolean = true,
    val following: TripState? = null,
    /** Asked for, and about to be [following]. */
    val starting: Route? = null,
    /** The stop asked to be told to get off at, without a route. */
    val alighting: Ride? = null,
    val onSwitch: (Boolean, Proposal) -> Unit = { _, _ -> },
    val onFollow: (Proposal) -> Unit = {},
    /** Takes away the alert for [alighting]. */
    val onStop: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onSeeFollowed: () -> Unit = {},
    /** The route on screen has changed. */
    val onShown: (Proposal?) -> Unit = {},
)

/** Ways to get to a stop or station: one card for each stop where something is to be done. */
@Composable
fun RoutesScreen(vm: RoutesViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val settings = remember { Settings(context) }
    val here = stringResource(R.string.routes_here)
    val rides = rememberRideActions()
    val following by TrackingService.following.collectAsStateWithLifecycle()
    val alighting by TrackingService.alighting.collectAsStateWithLifecycle()
    var on by remember { mutableStateOf(settings.routeAlerts) }
    var starting by remember { mutableStateOf<Route?>(null) }
    LaunchedEffect(starting, following) {
        if (following?.trip?.route !== starting) delay(3000)
        starting = null
    }
    // Stopped, from wherever: not to start again by itself
    var followed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(following != null) {
        if (followed && following == null) vm.decline()
        followed = following != null
    }
    fun trip(p: Proposal, auto: Boolean = false) = Trip(p.route, (state.to as? End.At)?.name ?: here, state.base, auto)
    fun follow(p: Proposal) {
        if (rides.trip(trip(p))) starting = p.route
    }
    var shown by remember { mutableStateOf<Proposal?>(null) }
    // Leaving the app with a route on screen is taken as setting off on it
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        val p = shown ?: return@LifecycleEventEffect
        val setting = on && !state.declined && state.choosing == null && state.from == End.Here && state.leaveAt == null &&
            p.route.rides.isNotEmpty() && Duration.between(state.base, Instant.now()).toMinutes() < 15
        if (!setting || TrackingService.active.value || activity?.isChangingConfigurations == true) return@LifecycleEventEffect
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return@LifecycleEventEffect
        try {
            TrackingService.start(context, trip(p, auto = true))
        } catch (e: IllegalStateException) {
            // Too late for the system to let it start: as if it hadn't been on
        }
    }
    RoutesContent(
        state, onBack, vm::choose, vm::query, vm::pick, vm::swap, vm::leaveAt, vm::search, vm::forget,
        RouteAlerts(
            on, settings.hurrySound, following, starting, alighting,
            onSwitch = { now, p ->
                on = now
                settings.routeAlerts = now
                if (now) follow(p) else if (following != null) TrackingService.stop(context)
            },
            onFollow = ::follow,
            onStop = { TrackingService.stop(context) },
            onPrevious = { TrackingService.previousIntent(context).send() },
            onNext = { TrackingService.nextIntent(context).send() },
            onSeeFollowed = vm::showFollowed,
            onShown = { shown = it },
        ),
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
    alerts: RouteAlerts = RouteAlerts(),
) {
    // Nothing searched for: the route being followed, if there's one
    val followed = alerts.following?.takeIf { !state.browsing && state.to == null }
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
                    EndField(stringResource(R.string.routes_from), state.from, followed == null && state.choosing == true, state.query, onQuery) { onChoose(true) }
                    EndField(stringResource(R.string.routes_to), followed?.let { End.At(it.trip.to, 0.0, 0.0, 0) } ?: state.to, followed == null && state.choosing == false, state.query, onQuery) { onChoose(false) }
                }
                IconButton(onClick = onSwap, enabled = state.to != null) { Icon(Icons.Filled.SwapVert, stringResource(R.string.routes_swap)) }
            }
            if (state.choosing == null && followed == null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                LeaveAt(state.leaveAt, onLeaveAt)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, stringResource(R.string.routes_refresh)) }
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (followed != null) Proposals(state, alerts, followed)
            else if (state.choosing != null) Suggestions(state, onPick, onForget)
            else {
                if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                when (state.problem) {
                    Problem.NO_POSITION -> Hint(stringResource(R.string.routes_no_position))
                    Problem.NONE_FOUND -> Hint(stringResource(R.string.routes_none))
                    null -> Unit
                }
                val following = alerts.following?.takeIf { it.trip.to == placeName(state.to) && !state.searching }
                if (following != null || state.proposals.isNotEmpty()) Proposals(state, alerts, following)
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
private fun placeName(end: End?): String = (end as? End.At)?.name ?: stringResource(R.string.routes_here)

/** The routes found; [followed] is the one being followed, if it goes to the same place: it stays where it was among them, or comes first. */
@Composable
private fun Proposals(state: RoutesState, alerts: RouteAlerts, followed: TripState?) {
    val found = followed?.let { f -> state.proposals.indexOfFirst { it.route.sameWayAs(f.trip.route) } } ?: -1
    val pages = if (followed != null && found < 0) listOf(Proposal(followed.trip.route)) + state.proposals else state.proposals
    val followedPage = if (followed == null) -1 else maxOf(found, 0)
    val pager = rememberPagerState(followedPage.coerceAtLeast(0)) { pages.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.searches) { pager.scrollToPage(followedPage.coerceAtLeast(0)) }
    val current = pages.getOrNull(pager.currentPage)
    LaunchedEffect(current) { alerts.onShown(current) }
    DisposableEffect(Unit) { onDispose { alerts.onShown(null) } }
    val to = followed?.trip?.to ?: placeName(state.to)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        if (pages.size > 1) repeat(pages.size) {
            Box(Modifier.size(8.dp).background(if (it == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
    // The next one shows at the edge, so it's clear there's more
    HorizontalPager(
        pager, Modifier.fillMaxSize(), pageSpacing = 12.dp, verticalAlignment = Alignment.Top,
        contentPadding = PaddingValues(start = 16.dp, end = if (pages.size > 1) 36.dp else 16.dp),
    ) { page ->
        pages.getOrNull(page)?.let { p ->
            val now = followed?.takeIf { page == followedPage }
            // The route as it was when it was started, moved on by how late it is by now
            val route = now?.trip?.route ?: p.route
            val late = now?.let { Duration.between(it.trip.base.plusSeconds(route.seconds.toLong()), it.arrival).seconds.toInt() } ?: 0
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Summary(route, now, late)
                val alighting = alerts.alighting?.takeIf { it.stopName == to }
                if (route.rides.isNotEmpty()) AlertCard(p, state, alerts, now, alighting) {
                    if (followedPage >= 0) scope.launch { pager.animateScrollToPage(followedPage) } else alerts.onSeeFollowed()
                }
                val notes = when {
                    now != null || alerts.on && state.leaveAt == null -> Notes.ALL
                    alighting != null -> Notes.LAST
                    else -> Notes.NONE
                }
                Steps(if (now != null) Proposal(route) else p, to, notes, alerts.hurry, now, late)
            }
        }
    }
}

@Composable
private fun Summary(r: Route, now: TripState?, late: Int) {
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
        // On the way, the time that's left
        val seconds = if (now == null) r.seconds else Duration.between(Instant.now(), now.arrival).seconds.toInt().coerceIn(0, r.seconds + maxOf(late, 0))
        Text(
            stringResource(R.string.routes_summary, minutes(seconds), clock(r.arrival + late)),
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

/**
 * The alerts along the way, laid out alike whatever goes on: the switch, how things stand, and what
 * can be done about it. [now] is this route's progress, if it's the one followed.
 */
@Composable
private fun AlertCard(p: Proposal, state: RoutesState, alerts: RouteAlerts, now: TripState?, alighting: Ride?, onSee: () -> Unit) {
    val other = alerts.following?.takeIf { now == null }
    val starting = now == null && alerts.starting === p.route
    // Only for routes that leave now; what's already followed can be stopped from any
    val possible = state.leaveAt == null || alerts.following != null
    val on = alerts.on || alerts.following != null
    @Composable
    fun status(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)
    @Composable
    fun followThis() {
        if (state.leaveAt == null) NotifyButton(stringResource(R.string.trip_switch), main = false) { alerts.onFollow(p) }
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(on, enabled = possible, role = Role.Switch) { alerts.onSwitch(it, p) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.trip_alerts), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(on, null, Modifier.padding(vertical = 4.dp), enabled = possible)
        }
        when {
            now != null || starting -> {
                val step = now?.step ?: 0
                val steps = p.route.rides.size * 2
                status(stringResource(R.string.trip_step, step + 1, steps))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val padding = PaddingValues(horizontal = 8.dp)
                    TextButton(alerts.onPrevious, enabled = now != null && step > 0, contentPadding = padding) { Text(stringResource(R.string.trip_previous)) }
                    TextButton(alerts.onNext, enabled = now != null && step < steps - 1, contentPadding = padding) { Text(stringResource(R.string.trip_next)) }
                }
            }
            other != null -> {
                status(stringResource(R.string.trip_other, other.trip.to))
                FlowRow {
                    followThis()
                    OpenButton(stringResource(R.string.trip_see), onSee)
                }
            }
            alighting != null -> {
                Text(stringResource(R.string.alight_card_title, alighting.line), style = MaterialTheme.typography.titleSmall)
                status(stringResource(R.string.alight_card_body, alighting.stopName, alighting.line))
                FlowRow {
                    if (on) followThis()
                    TextButton(alerts.onStop) { Text(stringResource(R.string.alight_card_off)) }
                }
            }
            state.leaveAt != null -> status(stringResource(R.string.trip_only_now))
            !on -> status(stringResource(R.string.trip_explained))
            else -> {
                // Not by itself from elsewhere, or after having been stopped
                val waits = state.from == End.Here && !state.declined
                status(stringResource(if (waits) R.string.trip_when else R.string.trip_not_here))
                NotifyButton(stringResource(R.string.trip_start), main = false) { alerts.onFollow(p) }
            }
        }
    }
}

private enum class Notes { NONE, LAST, ALL }

/** The stops where something is to be done, with what's between them; [now] is how far one has got, [late] by how many seconds. */
@Composable
private fun Steps(p: Proposal, to: String, notes: Notes, hurry: Boolean, now: TripState? = null, late: Int = 0) {
    val legs = p.route.legs
    val rides = p.route.rides
    var t = p.route.start + late
    var arrived: Leg.Ride? = null
    @Composable
    fun stop(stop: Stop, off: Leg.Ride?, on: Leg.Ride?, live: Boolean = false, end: Boolean = false) {
        val steps = listOfNotNull(off?.let { rides.indexOf(it) * 2 + 1 }, on?.let { rides.indexOf(it) * 2 })
        val last = off != null && off === rides.last()
        StopStep(
            stop, t, off, on, live, end,
            notes = (notes == Notes.ALL || notes == Notes.LAST && last) && (now == null || steps.max() >= now.step), hurry = hurry,
            again = rides.take(off?.let { rides.indexOf(it) } ?: 0).any { !it.onSurface },
            now = now?.takeIf { it.step in steps }, past = now != null && steps.max() < now.step,
        )
    }
    for ((i, leg) in legs.withIndex()) {
        when (leg) {
            is Leg.Walk -> {
                // Got off, and going on to another stop on foot
                arrived?.let { stop(it.alight, it, null) }
                arrived = null
                Between(
                    Icons.AutoMirrored.Filled.DirectionsWalk,
                    // Like the time, longer than the straight line
                    stringResource(R.string.routes_walk, minutes(leg.seconds), distanceText(leg.metres * 1.3)),
                )
            }
            is Leg.Ride -> {
                stop(leg.board, arrived, leg, live = p.live && legs.take(i).none { it is Leg.Ride })
                Through(leg)
                arrived = leg
            }
        }
        t += leg.seconds
    }
    val last = arrived
    if (last != null && last.alight.name == to) stop(last.alight, last, null, end = true)
    else {
        last?.let { stop(it.alight, it, null) }
        SoftCard(container = MaterialTheme.colorScheme.primaryContainer) { StopTitle(Icons.Filled.Flag, to, t) }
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
    notes: Boolean = false, hurry: Boolean = true, again: Boolean = false, now: TripState? = null, past: Boolean = false,
) {
    SoftCard(
        Modifier.alpha(if (past) 0.5f else 1f)
            .then(if (now != null) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large) else Modifier),
        container = if (end) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        StopTitle(if (end) Icons.Filled.Flag else modeIcon(stop.mode), stop.name, time)
        val strong = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.primary)
        // Getting off comes first, where it's also where one gets on again
        if (now != null && now.step % 2 == 1) now.stopsLeft?.let { Text(pluralStringResource(R.plurals.trip_left, it, it), style = strong) }
        if (notes && off != null) when {
            off.onSurface -> Note(true, stringResource(R.string.note_alight))
            // Explained at the first one
            again -> Note(false, stringResource(R.string.note_rail_again))
            off.byMetro -> Note(false, stringResource(R.string.note_metro_alight))
            else -> Note(false, stringResource(R.string.note_train_alight))
        }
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
        if (now != null && now.step % 2 == 0) now.departure?.let {
            Text(stringResource(R.string.trip_leaves, HOUR.format(it.atZone(ZoneId.of("Europe/Rome")))), style = strong)
        }
        if (notes && on != null) {
            if (on.byMetro) Note(false, stringResource(R.string.note_metro_board))
            else if (hurry) Note(true, stringResource(R.string.note_board))
        }
    }
}

/** What to expect at a stop: a bell where there will be a sound, a crossed one where there won't. */
@Composable
private fun Note(sound: Boolean, text: String) {
    val color = if (sound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (sound) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsOff, null, Modifier.size(18.dp), tint = color)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

private val HOUR = DateTimeFormatter.ofPattern("HH:mm")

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
