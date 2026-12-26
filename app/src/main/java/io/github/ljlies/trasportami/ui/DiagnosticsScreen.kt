// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.diag.AtmProbe
import io.github.ljlies.trasportami.ticket.ScanExport
import io.github.ljlies.trasportami.ticket.StibmTicket
import io.github.ljlies.trasportami.ticket.TicketStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Checks, from this phone, which way of reading ATM waiting times works. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stop by remember { mutableStateOf("11484") }
    var running by remember { mutableStateOf(false) }
    var plain by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var web by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var page by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var metro by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var board by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var trenord by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var trains by remember { mutableStateOf<List<io.github.ljlies.trasportami.realtime.ViaggiaTreno.Attempt>>(emptyList()) }
    var surveying by remember { mutableStateOf(false) }
    var surveyStep by remember { mutableStateOf("") }
    var survey by remember { mutableStateOf<String?>(null) }
    val view = androidx.compose.ui.platform.LocalView.current

    Scaffold(topBar = { BackTopBar(stringResource(R.string.diag_title), onBack) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodyMedium)
            var newsError by remember { mutableStateOf(io.github.ljlies.trasportami.news.NewsJob.lastError(context)) }
            newsError?.let {
                SoftCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Text(stringResource(R.string.diag_news_error), style = MaterialTheme.typography.titleSmall)
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    OutlinedButton(onClick = {
                        io.github.ljlies.trasportami.news.NewsJob.clearError(context)
                        newsError = null
                    }) { Text(stringResource(R.string.diag_clear)) }
                }
            }
            var lastCheck by remember { mutableStateOf(io.github.ljlies.trasportami.news.NewsJob.lastCheck(context)) }
            var checking by remember { mutableStateOf(false) }
            SoftCard {
                Text(stringResource(R.string.diag_news_last), style = MaterialTheme.typography.titleSmall)
                lastCheck?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                // Tell everything current again, now (one full check, like opening Nearby)
                OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            io.github.ljlies.trasportami.Settings(context).newsSeen = emptySet()
                            io.github.ljlies.trasportami.news.NewsJob.check(context)
                        }
                        lastCheck = io.github.ljlies.trasportami.news.NewsJob.lastCheck(context)
                        checking = false
                    }
                }) { Text(stringResource(R.string.diag_news_again)) }
            }
            // Which of ATM's board emoji have been met, and which have no icon here yet
            val emoji = remember { io.github.ljlies.trasportami.news.NewsJob.emojiSeen(context).sorted() }
            if (emoji.isNotEmpty()) SoftCard {
                Text(stringResource(R.string.diag_board_emoji), style = MaterialTheme.typography.titleSmall)
                Text(emoji.joinToString("  ") { if (hasBoardIcon(it)) it else "$it?" }, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.diag_board_emoji_hint), style = MaterialTheme.typography.bodySmall)
            }
            ScansCard()
            Text(
                stringResource(R.string.atm_notice), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = stop, onValueChange = { stop = it.filter(Char::isDigit) }, singleLine = true,
                    label = { Text(stringResource(R.string.diag_stop)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Button(enabled = !running && stop.isNotEmpty(), onClick = {
                running = true; plain = null; web = null; page = null; metro = null; board = null; trenord = null; trains = emptyList()
                scope.launch {
                    plain = withContext(Dispatchers.IO) { AtmProbe.run(stop) }
                    web = AtmProbe.runWebView(context, stop)
                    page = AtmProbe.runWebViewPage(context, stop)
                    metro = withContext(Dispatchers.IO) { AtmProbe.runMetro() }
                    board = withContext(Dispatchers.IO) { AtmProbe.runBoard() }
                    trenord = withContext(Dispatchers.IO) { AtmProbe.runTrenord(context.cacheDir) }
                    for (m in io.github.ljlies.trasportami.realtime.ViaggiaTreno.Method.entries) {
                        trains = trains + io.github.ljlies.trasportami.realtime.ViaggiaTreno.attempt(context, m, "S01067")
                    }
                    running = false
                }
            }) { Text(stringResource(R.string.diag_run)) }
            if (running) CircularProgressIndicator()
            plain?.let { ProbeCard(stringResource(R.string.diag_plain), it) }
            web?.let { ProbeCard(stringResource(R.string.diag_webview), it) }
            page?.let { ProbeCard(stringResource(R.string.diag_webview_page), it) }
            metro?.let { ProbeCard(stringResource(R.string.diag_metro), it) }
            board?.let { ProbeCard(stringResource(R.string.diag_board), it) }
            trenord?.let { ProbeCard(stringResource(R.string.diag_trenord), it) }
            for (t in trains) ProbeCard(
                stringResource(R.string.diag_trains, t.method.name.lowercase()),
                AtmProbe.Result(t.status ?: if (t.entries != null) 200 else null, null, 0,
                    t.entries?.let { "Milano Domodossola" },
                    t.entries.orEmpty().take(4).map { "${it.category} ${it.number} → ${it.destination}" to (if (it.delayMin > 0) "+${it.delayMin}′" else "") },
                    if (t.entries == null) t.excerpt else "", null),
            )

            // Survey of ATM's notices: GiroMilano vs InfoTraffico, Italian vs English. It asks
            // GiroMilano for a long while: for the developer's own builds only
            if (io.github.ljlies.trasportami.BuildConfig.DEBUG) Text(stringResource(R.string.diag_survey_title), style = MaterialTheme.typography.titleMedium)
            if (io.github.ljlies.trasportami.BuildConfig.DEBUG) Text(stringResource(R.string.diag_survey_desc), style = MaterialTheme.typography.bodySmall)
            if (io.github.ljlies.trasportami.BuildConfig.DEBUG) Button(enabled = !surveying && !running, onClick = {
                surveying = true; survey = null
                view.keepScreenOn = true
                scope.launch {
                    try {
                        survey = io.github.ljlies.trasportami.diag.NoticeSurvey.run(context) { surveyStep = it }
                    } catch (e: Exception) {
                        survey = io.github.ljlies.trasportami.FileShare.header("notice survey") + "\n" + e
                    } finally {
                        surveying = false
                        view.keepScreenOn = false
                    }
                }
            }) { Text(stringResource(R.string.diag_survey_run)) }
            if (surveying) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp))
                Text(surveyStep, style = MaterialTheme.typography.bodyMedium)
            }
            survey?.let { report ->
                SoftCard {
                    Text(stringResource(R.string.diag_survey_share), style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                context.startActivity(withContext(Dispatchers.IO) {
                                    io.github.ljlies.trasportami.FileShare.intent(context, "atm-notices", "txt", "text/plain", report)
                                })
                            }
                        }) { Text(stringResource(R.string.diag_share_file)) }
                        OutlinedButton(onClick = {
                            context.startActivity(android.content.Intent.createChooser(
                                android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(android.content.Intent.EXTRA_TEXT, report), null,
                            ))
                        }) { Text(stringResource(R.string.diag_share_text)) }
                    }
                    Text(report, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/** The raw ticket scans, for research on tickets read with this app only. */
@Composable
private fun ScansCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { Settings(context) }
    // The scans of each ticket, the last one read first
    val tickets = remember {
        TicketStore(context).all().groupBy { it.uidHex }.values.sortedByDescending { scans -> scans.maxOf { it.scannedAt } }
    }
    var leftOut by remember { mutableStateOf(settings.unsharedTickets) }
    var withLocation by remember { mutableStateOf(settings.shareScanLocations) }
    var choosing by remember { mutableStateOf(false) }
    val chosen = tickets.filter { it.first().uidHex !in leftOut }
    val scanCount = tickets.sumOf { it.size }
    SoftCard {
        Text(stringResource(R.string.diag_scans), style = MaterialTheme.typography.titleSmall)
        Text(pluralStringResource(R.plurals.diag_scans_count, scanCount, scanCount), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.diag_scans_hint), style = MaterialTheme.typography.bodySmall)
        CheckRow(withLocation, { withLocation = it; settings.shareScanLocations = it }) {
            Text(stringResource(R.string.diag_scans_location), style = MaterialTheme.typography.bodyMedium)
        }
        if (withLocation) Text(
            stringResource(R.string.diag_scans_location_warning), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        if (tickets.isNotEmpty()) {
            Text(stringResource(R.string.diag_scans_chosen, chosen.size, tickets.size), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { choosing = !choosing }) {
                Text(stringResource(if (choosing) R.string.diag_scans_choose_done else R.string.diag_scans_choose))
            }
        }
        if (choosing) for (scans in tickets) {
            val last = scans.maxBy { it.scannedAt }
            CheckRow(last.uidHex !in leftOut, { on ->
                leftOut = if (on) leftOut - last.uidHex else leftOut + last.uidHex
                settings.unsharedTickets = leftOut
            }) {
                Text(
                    if (StibmTicket.isStibm(last)) stringResource(R.string.ticket_number, StibmTicket(last).printedNumber)
                    else stringResource(R.string.diag_scans_other, last.uidHex),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val read = Instant.ofEpochMilli(last.scannedAt).atZone(ZoneId.systemDefault())
                Text(
                    stringResource(R.string.read_at, whenText(read, Instant.now())), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(enabled = chosen.isNotEmpty(), onClick = {
            scope.launch {
                val intent = withContext(Dispatchers.IO) { ScanExport.shareIntent(context, withLocation, leftOut) }
                intent?.let(context::startActivity)
            }
        }) { Text(stringResource(R.string.diag_scans_share)) }
    }
}

/** A checkbox with its text: a tap anywhere on the row changes it. */
@Composable
private fun CheckRow(checked: Boolean, onChange: (Boolean) -> Unit, label: @Composable ColumnScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(content = label)
    }
}

@Composable
private fun ProbeCard(title: String, r: AtmProbe.Result) {
    SoftCard(
        container = if (r.works) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(if (r.works) R.string.diag_works else R.string.diag_blocked),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "HTTP ${r.status ?: "—"} · ${r.contentType ?: ""} · ${r.millis} ms",
            style = MaterialTheme.typography.bodySmall,
        )
        r.stopName?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        for ((line, wait) in r.lines) Row(Modifier.fillMaxWidth()) {
            Text(line, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(wait, style = MaterialTheme.typography.bodyMedium)
        }
        if (!r.works) {
            r.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (r.excerpt.isNotEmpty()) Text(r.excerpt, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}
