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
    var metroPlain by remember { mutableStateOf<AtmProbe.Result?>(null) }
    var metroPage by remember { mutableStateOf<AtmProbe.Result?>(null) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.diag_title), onBack) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodyMedium)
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
                running = true; plain = null; web = null; page = null; metroPlain = null; metroPage = null
                scope.launch {
                    plain = withContext(Dispatchers.IO) { AtmProbe.run(stop) }
                    web = AtmProbe.runWebView(context, stop)
                    page = AtmProbe.runWebViewPage(context, stop)
                    metroPlain = withContext(Dispatchers.IO) { AtmProbe.runMetro() }
                    metroPage = AtmProbe.runMetroPage(context)
                    running = false
                }
            }) { Text(stringResource(R.string.diag_run)) }
            if (running) CircularProgressIndicator()
            plain?.let { ProbeCard(stringResource(R.string.diag_plain), it) }
            web?.let { ProbeCard(stringResource(R.string.diag_webview), it) }
            page?.let { ProbeCard(stringResource(R.string.diag_webview_page), it) }
            metroPlain?.let { ProbeCard(stringResource(R.string.diag_metro_plain), it) }
            metroPage?.let { ProbeCard(stringResource(R.string.diag_metro_page), it) }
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
