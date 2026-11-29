// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.contribute.Contribution
import io.github.ljlies.trasportami.ticket.UnknownCode

/**
 * Asks the user to name a station or sale point the app doesn't know. Sending opens a prefilled
 * GitHub issue in the browser, which they review and submit themselves.
 */
@Composable
fun ContributeDialog(code: UnknownCode, onAnswer: (String?) -> Unit, onNeverAsk: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        text = {
            ContributeContent(code, Modifier, onSend = { name ->
                val uri = Contribution.issueUri(code, name)
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    // No browser: copy the text so it can be sent another way
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                        ClipData.newPlainText("TrasportaMi", Contribution.issueBody(code, name)),
                    )
                    Toast.makeText(context, R.string.contribute_copied, Toast.LENGTH_LONG).show()
                }
                onAnswer(name)
            }, onAnswer = onAnswer, onNeverAsk = onNeverAsk)
        },
        confirmButton = {},
    )
}

/** The question, the name field with suggestions, and the answers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContributeContent(
    code: UnknownCode,
    modifier: Modifier,
    onSend: (String) -> Unit,
    onAnswer: (String?) -> Unit,
    onNeverAsk: () -> Unit,
) {
    val context = LocalContext.current
    val all = remember { Contribution.suggestions(context) }
    var name by remember(code) { mutableStateOf("") }
    val matches = remember(name) {
        if (name.length < 2) emptyList()
        else all.filter { it.contains(name.trim(), ignoreCase = true) }.sortedBy { !it.startsWith(name.trim(), true) }.take(5)
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.contribute_title), style = MaterialTheme.typography.headlineSmall)
        Text(Contribution.describe(context, code), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.contribute_body))
        OutlinedTextField(
            value = name, onValueChange = { name = it }, singleLine = true,
            label = { Text(stringResource(R.string.contribute_name)) }, modifier = Modifier.fillMaxWidth(),
        )
        if (matches.isNotEmpty() && matches.none { it == name }) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in matches) SuggestionChip(onClick = { name = m }, label = { Text(m) })
        }
        Text(
            stringResource(R.string.contribute_privacy), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(enabled = name.isNotBlank(), onClick = { onSend(name.trim()) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.contribute_send))
        }
        OutlinedButton(enabled = name.isNotBlank(), onClick = { onAnswer(name.trim()) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.contribute_save_only))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onNeverAsk) { Text(stringResource(R.string.contribute_never)) }
            TextButton(onClick = { onAnswer(null) }) { Text(stringResource(R.string.not_now)) }
        }
    }
}
