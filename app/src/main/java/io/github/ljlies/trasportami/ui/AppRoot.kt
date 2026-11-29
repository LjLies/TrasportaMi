package io.github.ljlies.trasportami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.ljlies.trasportami.ticket.TicketViewModel

enum class Screen { TICKET, SETTINGS, DIAGNOSTICS, ABOUT }

@Composable
fun AppRoot(tickets: TicketViewModel, nfcEnabled: Boolean?, start: Screen = Screen.TICKET) {
    var screen by rememberSaveable { mutableStateOf(start) }
    BackHandler(enabled = screen != Screen.TICKET) {
        screen = if (screen == Screen.SETTINGS) Screen.TICKET else Screen.SETTINGS
    }
    AnimatedContent(screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
        when (s) {
            Screen.TICKET -> TicketScreen(tickets, nfcEnabled, onSettings = { screen = Screen.SETTINGS })
            Screen.SETTINGS -> SettingsScreen(
                onBack = { screen = Screen.TICKET; tickets.refresh() },
                onDiagnostics = { screen = Screen.DIAGNOSTICS },
                onAbout = { screen = Screen.ABOUT },
                onClearHistory = { tickets.clearHistory() },
            )
            Screen.DIAGNOSTICS -> DiagnosticsScreen(onBack = { screen = Screen.SETTINGS })
            Screen.ABOUT -> AboutScreen(onBack = { screen = Screen.SETTINGS })
        }
    }
}
