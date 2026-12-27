// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ljlies.trasportami.BuildConfig
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.diag.AtmProbe
import io.github.ljlies.trasportami.diag.ProbeRun
import io.github.ljlies.trasportami.news.NewsJob
import io.github.ljlies.trasportami.ticket.TicketStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Checks, from this phone, which way of reading ATM waiting times works. */
@Composable
fun DiagnosticsScreen(diag: DiagnosticsViewModel = viewModel(), onShare: () -> Unit, onShareScans: () -> Unit, onShareBoards: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var newsError by remember { mutableStateOf(NewsJob.lastError(context)) }
    var lastCheck by remember { mutableStateOf(NewsJob.lastCheck(context)) }
    var checking by remember { mutableStateOf(false) }
    // Which of ATM's board emoji have been met, and which have no icon here yet
    val emoji = remember { NewsJob.emojiSeen(context).sorted() }
    val view = LocalView.current
    DisposableEffect(diag.surveying) {
        view.keepScreenOn = diag.surveying
        onDispose { view.keepScreenOn = false }
    }
    val somethingToShare = newsError != null || lastCheck != null || emoji.isNotEmpty() || diag.probes.isNotEmpty() || diag.survey != null

    Scaffold(topBar = {
        BackTopBar(stringResource(R.string.diag_title), onBack) { ShareButton(somethingToShare, onShare) }
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodyMedium)
            newsError?.let {
                SoftCard(container = MaterialTheme.colorScheme.errorContainer) {
                    var asking by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.diag_news_error), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { asking = true }) { Text(stringResource(R.string.diag_clear)) }
                    }
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    if (asking) AlertDialog(
                        onDismissRequest = { asking = false },
                        title = { Text(stringResource(R.string.diag_clear_title)) },
                        text = { Text(stringResource(R.string.diag_clear_text)) },
                        confirmButton = {
                            TextButton(onClick = {
                                NewsJob.clearError(context)
                                newsError = null
                            }) { Text(stringResource(R.string.diag_clear)) }
                        },
                        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
                    )
                }
            }
            SoftCard {
                Text(stringResource(R.string.diag_news_last), style = MaterialTheme.typography.titleSmall)
                lastCheck?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                // Tell everything current again, now (one full check, like opening Nearby)
                OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            Settings(context).newsSeen = emptySet()
                            NewsJob.check(context)
                        }
                        lastCheck = NewsJob.lastCheck(context)
                        checking = false
                    }
                }) { Text(stringResource(R.string.diag_news_again)) }
            }
            if (emoji.isNotEmpty()) SoftCard {
                Text(stringResource(R.string.diag_board_emoji), style = MaterialTheme.typography.titleSmall)
                Text(emoji.joinToString("  ") { if (hasBoardIcon(it)) it else "$it?" }, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.diag_board_emoji_hint), style = MaterialTheme.typography.bodySmall)
            }
            // ATM's boards, kept raw by the background news checks, have a share screen of their own
            val boardCount by androidx.compose.runtime.produceState(0, checking) {
                value = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.diag.BoardLog(context).count() }
            }
            SoftCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.diag_boards), style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (boardCount == 0) stringResource(R.string.diag_nothing_yet)
                            else pluralStringResource(R.plurals.diag_boards_count, boardCount, boardCount),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    ShareButton(boardCount > 0, onShareBoards)
                }
            }
            // And so do the raw ticket scans
            val scanCount = remember { TicketStore(context).all().size }
            SoftCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.diag_scans), style = MaterialTheme.typography.titleSmall)
                        Text(pluralStringResource(R.plurals.diag_scans_count, scanCount, scanCount), style = MaterialTheme.typography.bodySmall)
                    }
                    ShareButton(scanCount > 0, onShareScans)
                }
            }
            Text(
                stringResource(R.string.atm_notice), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = diag.stop, onValueChange = { diag.stop = it.filter(Char::isDigit) }, singleLine = true,
                label = { Text(stringResource(R.string.diag_stop)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(enabled = !diag.running && diag.stop.isNotEmpty(), onClick = diag::runTests) { Text(stringResource(R.string.diag_run)) }
            if (diag.running) CircularProgressIndicator()
            for (p in diag.probes) ProbeCard(probeTitle(p), p.result)

            // Survey of ATM's notices: GiroMilano vs InfoTraffico, Italian vs English. It asks
            // GiroMilano for a long while: for the developer's own builds only
            if (BuildConfig.DEBUG) {
                Text(stringResource(R.string.diag_survey_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.diag_survey_desc), style = MaterialTheme.typography.bodySmall)
                Button(enabled = !diag.surveying && !diag.running, onClick = diag::runSurvey) { Text(stringResource(R.string.diag_survey_run)) }
            }
            if (diag.surveying) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp))
                Text(diag.surveyStep, style = MaterialTheme.typography.bodyMedium)
            }
            diag.survey?.let { SoftCard { Text(it.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } }
        }
    }
}

@Composable
private fun ShareButton(enabled: Boolean, onClick: () -> Unit) = IconButton(onClick = onClick, enabled = enabled) {
    Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.share))
}

@Composable
private fun probeTitle(p: ProbeRun): String = when (p.kind) {
    ProbeRun.Kind.PLAIN -> stringResource(R.string.diag_plain)
    ProbeRun.Kind.WEBVIEW -> stringResource(R.string.diag_webview)
    ProbeRun.Kind.WEBVIEW_PAGE -> stringResource(R.string.diag_webview_page)
    ProbeRun.Kind.METRO -> stringResource(R.string.diag_metro)
    ProbeRun.Kind.BOARD -> stringResource(R.string.diag_board)
    ProbeRun.Kind.TRENORD -> stringResource(R.string.diag_trenord)
    ProbeRun.Kind.TRAINS -> stringResource(R.string.diag_trains, p.train?.name.orEmpty().lowercase())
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
