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
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.diag.AtmProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var trains by remember { mutableStateOf<List<io.github.ljlies.trasportami.realtime.ViaggiaTreno.Attempt>>(emptyList()) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.diag_title), onBack) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodyMedium)
            io.github.ljlies.trasportami.news.NewsJob.lastError(context)?.let {
                SoftCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Text(stringResource(R.string.diag_news_error), style = MaterialTheme.typography.titleSmall)
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
            var lastCheck by remember { mutableStateOf(io.github.ljlies.trasportami.news.NewsJob.lastCheck(context)) }
            var checking by remember { mutableStateOf(false) }
            if (lastCheck != null || io.github.ljlies.trasportami.BuildConfig.DEBUG) SoftCard {
                Text(stringResource(R.string.diag_news_last), style = MaterialTheme.typography.titleSmall)
                lastCheck?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                // For trying the notifications out: tell everything current again, now
                if (io.github.ljlies.trasportami.BuildConfig.DEBUG) OutlinedButton(enabled = !checking, onClick = {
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
                running = true; plain = null; web = null; page = null; metro = null; board = null; trains = emptyList()
                scope.launch {
                    plain = withContext(Dispatchers.IO) { AtmProbe.run(stop) }
                    web = AtmProbe.runWebView(context, stop)
                    page = AtmProbe.runWebViewPage(context, stop)
                    metro = withContext(Dispatchers.IO) { AtmProbe.runMetro() }
                    board = withContext(Dispatchers.IO) { AtmProbe.runBoard() }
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
            for (t in trains) ProbeCard(
                stringResource(R.string.diag_trains, t.method.name.lowercase()),
                AtmProbe.Result(t.status ?: if (t.entries != null) 200 else null, null, 0,
                    t.entries?.let { "Milano Domodossola" },
                    t.entries.orEmpty().take(4).map { "${it.category} ${it.number} → ${it.destination}" to (if (it.delayMin > 0) "+${it.delayMin}′" else "") },
                    if (t.entries == null) t.excerpt else "", null),
            )
        }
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
