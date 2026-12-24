// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    /** What following a route does is explained on a card, rather than there being just a bell. */
    val card: Boolean = true,
    /** Rings when a departure could be missed. */
    val hurry: Boolean = true,
    val following: TripState? = null,
    /** Asked for, and about to be [following]. */
    val starting: Route? = null,
    /** The stop asked to be told to get off at, without a route. */
    val alighting: Ride? = null,
    /** The card is swiped away, or brought back with the bell. */
    val onCard: (Boolean) -> Unit = {},
    val onFollow: (Proposal) -> Unit = {},
    /** Stops [following], or takes away the alert for [alighting]. */
    val onStop: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onSeeFollowed: () -> Unit = {},
    val messages: SnackbarHostState = SnackbarHostState(),
)

/** Ways to get to a stop or station: one card for each stop where something is to be done. */
@Composable
fun RoutesScreen(vm: RoutesViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val here = stringResource(R.string.routes_here)
    val rides = rememberRideActions()
    val following by TrackingService.following.collectAsStateWithLifecycle()
    val alighting by TrackingService.alighting.collectAsStateWithLifecycle()
    var card by remember { mutableStateOf(settings.routeAlertsCard) }
    var starting by remember { mutableStateOf<Route?>(null) }
    LaunchedEffect(starting, following) {
        if (following?.trip?.route !== starting) delay(3000)
        starting = null
    }
    fun follow(p: Proposal) {
        if (rides.trip(Trip(p.route, (state.to as? End.At)?.name ?: here, state.base))) starting = p.route
    }
    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val stopped = stringResource(R.string.trip_stopped)
    val undo = stringResource(R.string.undo)
    // It may only have been in the way: for a moment, it can go on from where it was
    fun stop() {
        val trip = following
        val ride = alighting
        TrackingService.stop(context)
        scope.launch {
            messages.currentSnackbarData?.dismiss()
            if (messages.showSnackbar(stopped, undo, duration = SnackbarDuration.Long) != SnackbarResult.ActionPerformed) return@launch
            if (trip != null) TrackingService.start(context, trip.trip, trip.step) else if (ride != null) TrackingService.start(context, ride)
        }
    }
    RoutesContent(
        state, onBack, vm::choose, vm::query, vm::pick, vm::swap, vm::leaveAt, vm::search, vm::forget,
        RouteAlerts(
            card, settings.hurrySound, following, starting, alighting,
            onCard = {
                card = it
                settings.routeAlertsCard = it
            },
            onFollow = ::follow,
            onStop = ::stop,
            onPrevious = { TrackingService.previousIntent(context).send() },
            onNext = { TrackingService.nextIntent(context).send() },
            onSeeFollowed = vm::showFollowed,
            messages = messages,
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
    val pages = rememberPages(state, followed ?: alerts.following?.takeIf { it.trip.to == placeName(state.to) && !state.searching })
    // Back from choosing a place: to the routes found before
    BackHandler(state.choosing != null && state.to != null) { onChoose(null) }
    // The top scrolls away with the cards and comes back at the first scroll up, wherever they are
    val top = TopAppBarDefaults.enterAlwaysScrollBehavior(canScroll = { state.choosing == null })
    LaunchedEffect(state.choosing, state.searches, state.searching) { top.state.heightOffset = 0f }
    // Where the bell was seen behind the card, to come from there
    var bellFrom by remember { mutableStateOf<Offset?>(null) }
    val strip = if (state.choosing == null || followed != null) stripFor(state, alerts, pages) else null
    Scaffold(Modifier.nestedScroll(top.nestedScrollConnection), snackbarHost = { SnackbarHost(alerts.messages) }, topBar = {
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
                if (strip == AlertStrip.BELL) Bell(bellFrom, onSeen = { bellFrom = null }) { alerts.onCard(true) }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, stringResource(R.string.routes_refresh)) }
            }
            Box(Modifier.fillMaxWidth().animateContentSize()) { if (strip != null) AlertCard(strip, alerts, pages) { bellFrom = it } }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (followed != null) Proposals(alerts, pages, strip)
            else if (state.choosing != null) Suggestions(state, onPick, onForget)
            else {
                if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                when (state.problem) {
                    Problem.NO_POSITION -> Hint(stringResource(R.string.routes_no_position))
                    Problem.NONE_FOUND -> Hint(stringResource(R.string.routes_none))
                    null -> Unit
                }
                if (pages.all.isNotEmpty()) Proposals(alerts, pages, strip)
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

/**
 * The routes found, a page each. [followed] is the one being followed, if it goes to the same place:
 * it stays where it was among them, or comes first.
 */
private class Pages(val all: List<Proposal>, val followed: TripState?, val followedPage: Int, val to: String, val pager: PagerState) {
    val current: Proposal? get() = all.getOrNull(pager.currentPage)
    val onFollowed: Boolean get() = followed != null && pager.currentPage == followedPage
}

@Composable
private fun rememberPages(state: RoutesState, followed: TripState?): Pages {
    val found = followed?.let { f -> state.proposals.indexOfFirst { it.route.sameWayAs(f.trip.route) } } ?: -1
    val all = if (followed != null && found < 0) listOf(Proposal(followed.trip.route)) + state.proposals else state.proposals
    val followedPage = if (followed == null) -1 else maxOf(found, 0)
    val count by rememberUpdatedState(all.size)
    val pager = rememberPagerState(followedPage.coerceAtLeast(0)) { count }
    LaunchedEffect(state.searches) { pager.scrollToPage(followedPage.coerceAtLeast(0)) }
    return Pages(all, followed, followedPage, followed?.trip?.to ?: placeName(state.to), pager)
}

@Composable
private fun Proposals(alerts: RouteAlerts, pages: Pages, strip: AlertStrip?) {
    val pager = pages.pager
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        if (pages.all.size > 1) repeat(pages.all.size) {
            Box(Modifier.size(8.dp).background(if (it == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
    // The next one shows at the edge, so it's clear there's more
    HorizontalPager(
        pager, Modifier.fillMaxSize(), pageSpacing = 12.dp, verticalAlignment = Alignment.Top,
        contentPadding = PaddingValues(start = 16.dp, end = if (pages.all.size > 1) 36.dp else 16.dp),
    ) { page ->
        pages.all.getOrNull(page)?.let { p ->
            val now = pages.followed?.takeIf { page == pages.followedPage }
            // The route as it was when it was started, moved on by how late it is by now
            val route = now?.trip?.route ?: p.route
            val late = now?.let { Duration.between(it.trip.base.plusSeconds(route.seconds.toLong()), it.arrival).seconds.toInt() } ?: 0
            val scroll = rememberScrollState()
            var stepAt by remember { mutableIntStateOf(0) }
            val above = with(LocalDensity.current) { 24.dp.roundToPx() }
            // Each step comes into view as it's reached; from there on, scrolling is up to the user
            LaunchedEffect(now?.step) {
                val step = now?.step ?: return@LaunchedEffect
                // Once it's been laid out as the current one
                repeat(2) { withFrameNanos {} }
                scroll.animateScrollTo(if (step == 0) 0 else (stepAt - above).coerceAtLeast(0))
            }
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
                Summary(route, now, late)
                val notes = when {
                    now != null || strip == AlertStrip.OFFER -> Notes.ALL
                    strip == AlertStrip.ALIGHTING -> Notes.LAST
                    else -> Notes.NONE
                }
                Steps(if (now != null) Proposal(route) else p, pages.to, notes, alerts.hurry, now, late) { stepAt = it }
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

/** What the top says about the alerts along the way; with just the bell, there's no card. */
private enum class AlertStrip { OFFER, BELL, PROGRESS, OTHER, ALIGHTING }

private fun stripFor(state: RoutesState, alerts: RouteAlerts, pages: Pages): AlertStrip? {
    val shown = pages.current
    val possible = state.leaveAt == null && shown != null && shown.route.rides.isNotEmpty()
    return when {
        alerts.starting != null && alerts.starting === shown?.route || pages.onFollowed -> AlertStrip.PROGRESS
        alerts.following != null -> if (possible) AlertStrip.OTHER else AlertStrip.PROGRESS
        alerts.alighting != null && alerts.alighting.stopName == pages.to -> AlertStrip.ALIGHTING
        // It stays during a search, rather than come and go
        possible || state.searching && state.leaveAt == null -> if (alerts.card) AlertStrip.OFFER else AlertStrip.BELL
        else -> null
    }
}

/** Brings the card back. It gets here [from] behind the card just swiped away, then swings to be noticed. */
@Composable
private fun Bell(from: Offset?, onSeen: () -> Unit, onClick: () -> Unit) {
    val start = remember { from }
    var at by remember { mutableStateOf<Offset?>(null) }
    val way = remember { Animatable(if (start == null) 0f else 1f) }
    val swing = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (start == null) return@LaunchedEffect
        // Only the once, not each time it's on screen again
        onSeen()
        way.animateTo(0f, tween(450))
        swing.animateTo(0f, keyframes {
            durationMillis = 700
            -22f at 100
            20f at 220
            -14f at 340
            10f at 460
            -5f at 580
        })
    }
    // The whole button moves, as it clips what it holds
    IconButton(onClick, Modifier.onGloballyPositioned { if (at == null) at = it.positionInRoot() }.graphicsLayer {
        val a = at ?: return@graphicsLayer
        if (start == null) return@graphicsLayer
        translationX = (start.x - a.x) * way.value
        translationY = (start.y - a.y) * way.value
    }) {
        Icon(
            Icons.Filled.NotificationsNone, stringResource(R.string.trip_alerts), tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.graphicsLayer {
                rotationZ = swing.value
                transformOrigin = TransformOrigin(0.5f, 0.1f)
            },
        )
    }
}

/** The alerts along the way, for the route on screen: explained and offered, or how far they've got, in one row. */
@Composable
private fun AlertCard(strip: AlertStrip, alerts: RouteAlerts, pages: Pages, onBellAt: (Offset) -> Unit) {
    val scope = rememberCoroutineScope()
    val color = MaterialTheme.colorScheme.secondaryContainer
    val outside = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    fun follow() {
        pages.current?.let(alerts.onFollow)
    }
    @Composable
    fun row(content: @Composable RowScope.() -> Unit) = Row(
        outside.heightIn(min = 48.dp).background(color, RoundedCornerShape(20.dp)).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically, content = content,
    )
    val small = MaterialTheme.typography.bodySmall
    when (strip) {
        AlertStrip.BELL -> Unit
        AlertStrip.OFFER -> {
            val label = stringResource(R.string.close)
            SwipeToDismissBox(
                rememberSwipeToDismissBoxState(),
                // What will be left of it, right below where it goes
                backgroundContent = {
                    Box(Modifier.fillMaxSize().padding(end = 48.dp), contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.size(48.dp).onGloballyPositioned { onBellAt(it.positionInRoot()) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.NotificationsNone, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                modifier = outside.semantics { customActions = listOf(CustomAccessibilityAction(label) { alerts.onCard(false); true }) },
                onDismiss = { alerts.onCard(false) },
            ) {
                Column(Modifier.fillMaxWidth().background(color, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.trip_explained), style = small)
                    Button(::follow, enabled = pages.current != null, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        Icon(Icons.Filled.NotificationsActive, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.trip_start))
                    }
                }
            }
        }
        AlertStrip.PROGRESS -> row {
            // Until it has started, where it's going to start from
            val now = alerts.following
            val step = now?.step ?: 0
            val steps = now?.trip?.steps ?: (pages.current?.route?.rides.orEmpty().size * 2)
            Icon(Icons.Filled.NotificationsActive, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.trip_step, step + 1, steps), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            IconButton(alerts.onPrevious, enabled = now != null && step > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.trip_previous)) }
            IconButton(alerts.onNext, enabled = now != null && step < steps - 1) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.trip_next)) }
            // Away from the arrows, not to be hit by mistake
            Spacer(Modifier.width(20.dp))
            IconButton(alerts.onStop, enabled = now != null) { Icon(Icons.Filled.Close, stringResource(R.string.trip_stop)) }
        }
        AlertStrip.OTHER -> row {
            val padding = PaddingValues(horizontal = 8.dp)
            Text(stringResource(R.string.trip_other), Modifier.weight(1f).padding(vertical = 6.dp), style = small)
            TextButton(::follow, contentPadding = padding) { Text(stringResource(R.string.trip_this)) }
            TextButton({
                if (pages.followedPage >= 0) scope.launch { pages.pager.animateScrollToPage(pages.followedPage) } else alerts.onSeeFollowed()
            }, contentPadding = padding) { Text(stringResource(R.string.trip_that)) }
            Spacer(Modifier.width(4.dp))
        }
        AlertStrip.ALIGHTING -> alerts.alighting?.let { ride ->
            Row(outside.background(color, RoundedCornerShape(20.dp)).padding(start = 16.dp)) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(stringResource(R.string.alight_card_body, ride.stopName, ride.line), style = small)
                    if (pages.current?.route?.rides.orEmpty().isNotEmpty()) NotifyButton(stringResource(R.string.trip_start), main = false, onClick = ::follow)
                }
                IconButton(alerts.onStop) { Icon(Icons.Filled.Close, stringResource(R.string.alight_card_off)) }
            }
        }
    }
}

private enum class Notes { NONE, LAST, ALL }

/** The stops where something is to be done, with what's between them; [now] is how far one has got, [late] by how many seconds. */
@Composable
private fun Steps(p: Proposal, to: String, notes: Notes, hurry: Boolean, now: TripState? = null, late: Int = 0, onNowAt: (Int) -> Unit = {}) {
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
            now = now?.takeIf { it.step in steps }, past = now != null && steps.max() < now.step, onNowAt = onNowAt,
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
    notes: Boolean = false, hurry: Boolean = true, again: Boolean = false, now: TripState? = null, past: Boolean = false, onNowAt: (Int) -> Unit = {},
) {
    SoftCard(
        Modifier.alpha(if (past) 0.5f else 1f)
            .then(if (now != null) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large).onPlaced { onNowAt(it.positionInParent().y.roundToInt()) } else Modifier),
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
