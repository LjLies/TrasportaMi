// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.nearby.NearbyViewModel
import io.github.ljlies.trasportami.ticket.TicketViewModel

enum class Screen { MAIN, SETTINGS, DIAGNOSTICS, ABOUT }
enum class Tab { NEARBY, LINES, TICKET }

@Composable
fun AppRoot(
    tickets: TicketViewModel,
    nearby: NearbyViewModel,
    nfcEnabled: Boolean?,
    openStop: Long? = null,
    onStopOpened: () -> Unit = {},
    startTab: Tab = Tab.NEARBY,
    openNotice: Pair<String, String>? = null,
    onNoticeClosed: () -> Unit = {},
    openBoard: Boolean = false,
    onBoardClosed: () -> Unit = {},
    openTrenord: Boolean = false,
    onTrenordClosed: () -> Unit = {},
    openLines: Boolean = false,
    onLinesOpened: () -> Unit = {},
    lines: LinesViewModel? = null,
) {
    openNotice?.let { (title, url) -> NoticeDialog(title, url, onNoticeClosed) }
    if (openBoard) BoardDialog(onBoardClosed)
    if (openTrenord) TrenordDialog(onTrenordClosed)
    var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }
    var tab by rememberSaveable { mutableStateOf(startTab) }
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
    BackHandler(enabled = screen != Screen.MAIN) {
        screen = if (screen == Screen.SETTINGS) Screen.MAIN else Screen.SETTINGS
    }
    AnimatedContent(screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
        when (s) {
            Screen.MAIN -> Scaffold(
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
                        Tab.NEARBY -> NearbyScreen(nearby, onSettings = { screen = Screen.SETTINGS }, insets = insets)
                        Tab.LINES -> if (lines != null) LinesScreen(lines, onSettings = { screen = Screen.SETTINGS }, insets = insets)
                        Tab.TICKET -> TicketScreen(tickets, nfcEnabled, onSettings = { screen = Screen.SETTINGS }, insets = insets)
                    }
                }
            }
            Screen.SETTINGS -> SettingsScreen(
                onBack = { screen = Screen.MAIN; tickets.refresh() },
                onDiagnostics = { screen = Screen.DIAGNOSTICS },
                onAbout = { screen = Screen.ABOUT },
                onClearHistory = { tickets.clearHistory() },
            )
            Screen.DIAGNOSTICS -> DiagnosticsScreen(onBack = { screen = Screen.SETTINGS })
            Screen.ABOUT -> AboutScreen(onBack = { screen = Screen.SETTINGS })
        }
    }
}
