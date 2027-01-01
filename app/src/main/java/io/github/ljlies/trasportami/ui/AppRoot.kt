// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.nearby.NearbyViewModel
import io.github.ljlies.trasportami.ticket.TicketViewModel

enum class Screen {
    MAIN, SETTINGS, DIAGNOSTICS, ABOUT, SHARE_DIAGNOSTICS, SHARE_SCANS, SHARE_BOARDS, LINE, ROUTES;

    /** Where back leads from here */
    val parent get() = when (this) { MAIN, SETTINGS, LINE, ROUTES -> MAIN; DIAGNOSTICS, ABOUT -> SETTINGS; SHARE_DIAGNOSTICS, SHARE_SCANS, SHARE_BOARDS -> DIAGNOSTICS }
}
private val LINE_SAVER = androidx.compose.runtime.saveable.listSaver<LineRequest, Any>(
    save = { listOf(it.line, it.from ?: -1L, it.towards ?: -1L, it.aboard) },
    restore = { LineRequest(it[0] as String, (it[1] as Long).takeIf { id -> id >= 0 }, (it[2] as Long).takeIf { id -> id >= 0 }, it[3] as Boolean) },
)

enum class Tab { NEARBY, LINES, TICKET }

@Composable
fun AppRoot(
    tickets: TicketViewModel,
    nearby: NearbyViewModel,
    nfcEnabled: Boolean?,
    openStop: Long? = null,
    onStopOpened: () -> Unit = {},
    openLine: io.github.ljlies.trasportami.LineToOpen? = null,
    onLineOpened: () -> Unit = {},
    startTab: Tab = Tab.NEARBY,
    openNotice: Pair<String, String>? = null,
    onNoticeClosed: () -> Unit = {},
    openBoard: Boolean = false,
    onBoardClosed: () -> Unit = {},
    openTrenord: Boolean = false,
    onTrenordClosed: () -> Unit = {},
    openTrip: Boolean = false,
    onTripOpened: () -> Unit = {},
    openLines: Boolean = false,
    onLinesOpened: () -> Unit = {},
    lines: LinesViewModel? = null,
    routes: io.github.ljlies.trasportami.routes.RoutesViewModel? = null,
) {
    openNotice?.let { (title, url) -> NoticeDialog(title, url, onNoticeClosed) }
    if (openBoard) BoardDialog(onBoardClosed)
    if (openTrenord) TrenordDialog(onTrenordClosed)
    var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    // The line whose stops are shown, as strings and numbers so that it survives a restart
    var lineShown by rememberSaveable(stateSaver = LINE_SAVER) { mutableStateOf(LineRequest("")) }
    // Each time a line is opened it starts anew, but coming back to it finds it as it was
    var linesOpened by rememberSaveable { mutableIntStateOf(0) }
    val kept = rememberSaveableStateHolder()
    // Routes are asked for from several places, and back leads to the one they were asked from
    var routesFrom by rememberSaveable { mutableStateOf(Screen.MAIN) }
    fun showRoutes(stop: Long?, line: String? = null) {
        if (stop != null) routes?.goTo(stop, line) else routes?.showFollowed()
        if (screen != Screen.ROUTES) routesFrom = screen
        screen = Screen.ROUTES
    }
    val parent = if (screen == Screen.ROUTES) routesFrom else screen.parent
    fun showLine(request: LineRequest) {
        lineShown = request
        linesOpened++
        screen = Screen.LINE
    }
    val ticketState by tickets.state.collectAsState()
    // Reading a ticket shows it, whatever was on screen
    LaunchedEffect(ticketState.scanCount, ticketState.reading) {
        if (ticketState.scanCount > 0 || ticketState.reading) { tab = Tab.TICKET; screen = Screen.MAIN }
    }
    // A news notification's "My lines" action: where its lines can be unstarred or unwatched
    LaunchedEffect(openLines) {
        if (openLines) {
            tab = Tab.LINES
            screen = Screen.MAIN
            onLinesOpened()
        }
    }
    // A notification about a stop opens it in Nearby
    LaunchedEffect(openStop) {
        if (openStop != null) {
            tab = Tab.NEARBY
            screen = Screen.MAIN
            nearby.showStop(openStop)
            onStopOpened()
        }
    }
    // The line being ridden: its stops, to pick the one to get off at
    LaunchedEffect(openLine) {
        if (openLine != null) {
            showLine(LineRequest(openLine.line, openLine.next, openLine.last, aboard = true))
            onLineOpened()
        }
    }
    // The route being followed
    LaunchedEffect(openTrip) {
        if (openTrip) {
            showRoutes(null)
            onTripOpened()
        }
    }
    fun back() {
        if (screen == Screen.SETTINGS) tickets.refresh()
        screen = parent
    }
    ScreenHost(screen, ::back, parent) { s ->
        when (s) {
            Screen.MAIN -> kept.SaveableStateProvider("main") { Scaffold(
                bottomBar = {
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == Tab.NEARBY, onClick = { tab = Tab.NEARBY },
                            icon = { Icon(Icons.Filled.NearMe, null) }, label = { Text(stringResource(R.string.tab_nearby)) },
                        )
                        NavigationBarItem(
                            selected = tab == Tab.LINES, onClick = { tab = Tab.LINES },
                            icon = { Icon(Icons.Filled.Star, null) }, label = { Text(stringResource(R.string.tab_lines)) },
                        )
                        NavigationBarItem(
                            selected = tab == Tab.TICKET, onClick = { tab = Tab.TICKET },
                            icon = { Icon(Icons.Filled.ConfirmationNumber, null) }, label = { Text(stringResource(R.string.tab_ticket)) },
                        )
                    }
                },
            ) { padding ->
                val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
                    when (tab) {
                        Tab.NEARBY -> NearbyScreen(
                            nearby, onSettings = { screen = Screen.SETTINGS }, insets = insets, onRoutes = ::showRoutes,
                            onLine = { line, stop -> showLine(LineRequest(line.short, stop?.stop?.id)) },
                        )
                        Tab.LINES -> if (lines != null) LinesScreen(
                            lines, onSettings = { screen = Screen.SETTINGS }, insets = insets,
                            onLine = { showLine(LineRequest(it.short)) },
                        )
                        Tab.TICKET -> TicketScreen(tickets, nfcEnabled, onSettings = { screen = Screen.SETTINGS }, insets = insets)
                    }
                }
            } }
            Screen.SETTINGS -> SettingsScreen(
                onBack = ::back,
                onDiagnostics = { screen = Screen.DIAGNOSTICS },
                onAbout = { screen = Screen.ABOUT },
            )
            Screen.DIAGNOSTICS -> DiagnosticsScreen(
                onShare = { screen = Screen.SHARE_DIAGNOSTICS },
                onShareScans = { screen = Screen.SHARE_SCANS },
                onShareBoards = { screen = Screen.SHARE_BOARDS },
                onBack = ::back,
            )
            Screen.SHARE_DIAGNOSTICS -> ShareDiagnosticsScreen(onBack = ::back)
            Screen.SHARE_SCANS -> ShareScansScreen(onBack = ::back)
            Screen.SHARE_BOARDS -> ShareBoardsScreen(onBack = ::back)
            Screen.ABOUT -> AboutScreen(onBack = ::back)
            Screen.ROUTES -> if (routes != null) RoutesScreen(routes, onBack = ::back)
            Screen.LINE -> kept.SaveableStateProvider("line $linesOpened") {
                LineScreen(lineShown, onBack = ::back, onRoute = ::showRoutes, onStop = { stop ->
                    tab = Tab.NEARBY
                    screen = Screen.MAIN
                    nearby.showStop(stop.id)
                })
            }
        }
    }
}

/**
 * Shows [screen], with predictive back: while the back gesture is held, the screen shrinks and
 * fades towards the one behind it, following the finger. Letting go completes it ([onBack]),
 * cancelling puts it back. Forward moves just cross-fade.
 */
private const val BACK_MS = 300

@Composable
internal fun ScreenHost(screen: Screen, onBack: () -> Unit, parent: Screen = screen.parent, content: @Composable (Screen) -> Unit) {
    val screens = remember { SeekableTransitionState(screen) }
    LaunchedEffect(screen) { screens.animateTo(screen) }
    PredictiveBackHandler(enabled = screen != Screen.MAIN) { progress ->
        try {
            progress.collect { screens.seekTo(it.progress, parent) }
            onBack()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The gesture was cancelled, and so is this coroutine: the way back must not be
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { screens.animateTo(screen) }
            throw e
        }
    }
    rememberTransition(screens, label = "screen").AnimatedContent(
        transitionSpec = {
            // Back: the screen behind is already there, underneath; this one shrinks, staying
            // solid until near the end, so mid-gesture it reads as a card being pulled away
            if (targetState.ordinal < initialState.ordinal) ContentTransform(
                EnterTransition.None,
                scaleOut(tween(BACK_MS, easing = LinearEasing), targetScale = 0.9f) +
                    fadeOut(tween(BACK_MS / 3, delayMillis = BACK_MS * 2 / 3, easing = LinearEasing)),
                targetContentZIndex = -1f,
            )
            else fadeIn() togetherWith fadeOut()
        },
    ) { content(it) }
}
