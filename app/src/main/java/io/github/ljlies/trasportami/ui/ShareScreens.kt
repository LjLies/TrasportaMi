// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ljlies.trasportami.FileShare
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.ticket.ScanExport
import io.github.ljlies.trasportami.ticket.StibmTicket
import io.github.ljlies.trasportami.ticket.TicketStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/*
 * The screens that share something from Diagnostics. Their layout and words are the same in all
 * of LjL's apps, and come from docs/log-sharing/LogSharing.kt in LjL-Droid: see "Sharing logs" in
 * its docs/app-guidelines.md before changing them.
 */

/** The text report of what Diagnostics shows. */
@Composable
fun ShareDiagnosticsScreen(diag: DiagnosticsViewModel = viewModel(), onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var withStops by remember { mutableStateOf(settings.shareStopsAndLines) }
    fun text() = FileShare.header + diag.report().text(withStops)
    ShareScreen(
        stringResource(R.string.share_diag_title), stringResource(R.string.share_diag_about), onBack,
        file = { FileShare.file(context, "diagnostics", "txt", "text/plain", text()) },
        text = { FileShare.text(text()) },
    ) {
        SwitchItem(stringResource(R.string.share_diag_stops), stringResource(R.string.share_diag_stops_desc), withStops) {
            withStops = it
            settings.shareStopsAndLines = it
        }
    }
}

/** The raw ticket scans, for research on tickets read with this app only. */
@Composable
fun ShareScansScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    // The last scan of each ticket, the last one read first
    val tickets = remember {
        TicketStore(context).all().groupBy { it.uidHex }.values.map { scans -> scans.maxBy { it.scannedAt } }.sortedByDescending { it.scannedAt }
    }
    var leftOut by remember { mutableStateOf(settings.unsharedTickets) }
    var withLocation by remember { mutableStateOf(settings.shareScanLocations) }
    val count = tickets.count { it.uidHex !in leftOut }
    ShareScreen(
        stringResource(R.string.share_scans_title), stringResource(R.string.share_scans_about), onBack,
        summary = pluralStringResource(R.plurals.share_tickets, count, count), enabled = count > 0,
        file = { ScanExport.shareIntent(context, withLocation, leftOut) },
    ) {
        SwitchItem(stringResource(R.string.diag_scans_location), stringResource(R.string.diag_scans_location_warning), withLocation) {
            withLocation = it
            settings.shareScanLocations = it
        }
        Text(
            stringResource(R.string.share_tickets_heading),
            Modifier.padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
        for (t in tickets) ListItem(
            onClick = {
                leftOut = if (t.uidHex in leftOut) leftOut - t.uidHex else leftOut + t.uidHex
                settings.unsharedTickets = leftOut
            },
            modifier = Modifier.semantics { role = Role.Checkbox; toggleableState = ToggleableState(t.uidHex !in leftOut) },
            leadingContent = { Checkbox(checked = t.uidHex !in leftOut, onCheckedChange = null) },
            supportingContent = {
                val read = Instant.ofEpochMilli(t.scannedAt).atZone(ZoneId.systemDefault())
                Text(stringResource(R.string.read_at, whenText(read, Instant.now())))
            },
        ) {
            Text(
                if (StibmTicket.isStibm(t)) stringResource(R.string.ticket_number, StibmTicket(t).printedNumber)
                else stringResource(R.string.diag_scans_other, t.uidHex),
            )
        }
    }
}

/** ATM's notice boards as they came, to check how the app reads them. */
@Composable
fun ShareBoardsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    ShareScreen(
        stringResource(R.string.share_boards_title), stringResource(R.string.share_boards_about), onBack,
        file = { io.github.ljlies.trasportami.diag.BoardLog.shareIntent(context) },
    ) {}
}

/**
 * [about] says what the file holds, [choices] follow it, and the buttons stay at the bottom, under
 * [summary]. Without [text], what's shared isn't meant to be read as text.
 */
@Composable
private fun ShareScreen(
    title: String,
    about: String,
    onBack: () -> Unit,
    file: () -> Intent?,
    summary: String? = null,
    enabled: Boolean = true,
    text: (() -> Intent)? = null,
    choices: @Composable ColumnScope.() -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun share(intent: () -> Intent?) {
        scope.launch { withContext(Dispatchers.IO) { intent() }?.let(context::startActivity) }
    }
    Scaffold(
        topBar = { BackTopBar(title, onBack) },
        bottomBar = {
            Surface {
                Column(Modifier.navigationBarsPadding().fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    summary?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { share(file) }, enabled = enabled, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.share_file)) }
                        if (text != null) FilledTonalButton(onClick = { share(text) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.share_text))
                        }
                    }
                }
            }
        },
    ) { padding ->
        // List items have side margins of their own: the rest is given the same ones
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                about, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            choices()
        }
    }
}

/** A kind of private data to include: a tap anywhere on the row changes it. */
@Composable
private fun SwitchItem(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    onClick = { onChange(!checked) },
    modifier = Modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(checked) },
    supportingContent = { Text(desc) },
    trailingContent = { Switch(checked = checked, onCheckedChange = null) },
) { Text(title) }
