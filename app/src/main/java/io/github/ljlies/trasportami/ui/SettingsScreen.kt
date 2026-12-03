// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.ticket.JourneyClock
import io.github.ljlies.trasportami.ticket.Reminders

@Composable
fun SettingsScreen(onBack: () -> Unit, onDiagnostics: () -> Unit, onAbout: () -> Unit, onClearHistory: () -> Unit) {
    val context = LocalContext.current
    val s = remember { Settings(context) }
    var reminder by remember { mutableStateOf(s.reminderEnabled) }
    var minutes by remember { mutableStateOf(s.reminderMinutes) }
    var countdown by remember { mutableStateOf(s.countdownNotification) }
    var validity by remember { mutableStateOf(s.validityMinutes) }
    var ask by remember { mutableStateOf(s.askStationNames) }
    var named by remember { mutableStateOf(s.userNames.size) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val exact = remember { Reminders.canScheduleExact(context) }
    var walking by remember { mutableStateOf(s.walkingKmh) }
    var live by remember { mutableStateOf(s.liveTimes) }
    var arrival by remember { mutableStateOf(s.dismissOnArrival) }
    var hurry by remember { mutableStateOf(s.hurrySound) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.settings), onBack) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            // The user's lines: starred ones (from a line's details), and the ones being watched
            SectionTitle(stringResource(R.string.settings_lines))
            var starred by remember { mutableStateOf(s.favoriteLines.sorted()) }
            if (starred.isEmpty()) Text(
                stringResource(R.string.settings_lines_none), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
            )
            val db = remember { io.github.ljlies.trasportami.transit.TransitDb.get(context) }
            for (line in starred) ListItem(
                // The line's pill, as in Nearby, and where it runs
                leadingContent = { LineBadge(db.atmLine(line) ?: io.github.ljlies.trasportami.transit.Line(-1, io.github.ljlies.trasportami.transit.Source.ATM, line, "",
                    if (line.matches(Regex("M[1-5]"))) io.github.ljlies.trasportami.transit.Mode.METRO else io.github.ljlies.trasportami.transit.Mode.BUS, null)) },
                headlineContent = { Text(db.atmLine(line)?.long?.takeIf { it.isNotBlank() } ?: line, maxLines = 2) },
                trailingContent = {
                    androidx.compose.material3.IconButton(onClick = {
                        s.favoriteLines = s.favoriteLines - line
                        starred = s.favoriteLines.sorted()
                        io.github.ljlies.trasportami.news.NewsJob.schedule(context)
                    }) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Clear, stringResource(R.string.line_unstar, line)) }
                },
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            )
            var watched by remember { mutableStateOf(io.github.ljlies.trasportami.news.NewsJob.watching(s)) }
            if (watched.isNotEmpty()) ListItem(
                headlineContent = { Text(stringResource(R.string.settings_watching, watched.sorted().joinToString(", "))) },
                supportingContent = {
                    Text(stringResource(R.string.settings_watching_until,
                        java.time.Instant.ofEpochMilli(s.watchUntil).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))))
                },
                trailingContent = {
                    TextButton(onClick = {
                        s.watchUntil = 0
                        watched = emptySet()
                        io.github.ljlies.trasportami.news.NewsJob.schedule(context)
                    }) { Text(stringResource(R.string.settings_watching_stop)) }
                },
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            )

            SectionTitle(stringResource(R.string.settings_nearby))
            SwitchRow(stringResource(R.string.settings_live), stringResource(R.string.atm_notice), live) {
                live = it; s.liveTimes = it
            }
            Row2(
                stringResource(R.string.settings_walking),
                stringResource(R.string.walking_value, "%.1f".format(walking)) +
                    if (s.learnPace && s.paceSamples > 0) " · " + pluralStringResource(R.plurals.walking_learned, s.paceSamples, s.paceSamples) else "",
            ) { dialog = "walking" }
            var learn by remember { mutableStateOf(s.learnPace) }
            SwitchRow(stringResource(R.string.settings_learn_pace), stringResource(R.string.settings_learn_pace_desc), learn) {
                learn = it; s.learnPace = it
            }
            SwitchRow(stringResource(R.string.settings_hurry), stringResource(R.string.settings_hurry_desc), hurry) {
                hurry = it; s.hurrySound = it
            }
            SwitchRow(stringResource(R.string.settings_arrival), stringResource(R.string.settings_arrival_desc), arrival) {
                arrival = it; s.dismissOnArrival = it
            }

            var news by remember { mutableStateOf(s.newsMode) }
            val notifyPermission = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
            ) { io.github.ljlies.trasportami.news.NewsJob.schedule(context) }
            Row2(stringResource(R.string.settings_news), newsLabel(news) + "\n" + stringResource(R.string.settings_news_desc)) { dialog = "news" }
            if (dialog == "news") ChoiceDialog(stringResource(R.string.settings_news), io.github.ljlies.trasportami.news.NewsCheck.MODES, news, { newsLabel(it) }) {
                news = it; s.newsMode = it // what was already told stays told
                io.github.ljlies.trasportami.news.NewsJob.schedule(context)
                if (it != "off" && Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.POST_NOTIFICATIONS,
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                dialog = null
            }

            var interval by remember { mutableStateOf(s.newsInterval) }
            if (news != "off") Row2(stringResource(R.string.settings_news_interval), stringResource(R.string.every_minutes, interval)) { dialog = "interval" }
            if (dialog == "interval") ChoiceDialog(stringResource(R.string.settings_news_interval), listOf(15, 30, 60), interval,
                { stringResource(R.string.every_minutes, it) }) {
                interval = it; s.newsInterval = it
                io.github.ljlies.trasportami.news.NewsJob.schedule(context)
                dialog = null
            }

            SectionTitle(stringResource(R.string.settings_reminders))
            SwitchRow(stringResource(R.string.settings_reminder), stringResource(R.string.settings_reminder_desc), reminder) {
                reminder = it; s.reminderEnabled = it
            }
            Row2(
                stringResource(R.string.settings_reminder_minutes),
                pluralStringResource(R.plurals.minutes_before, minutes, minutes),
            ) { dialog = "minutes" }
            SwitchRow(stringResource(R.string.settings_countdown), stringResource(R.string.settings_countdown_desc), countdown) {
                countdown = it; s.countdownNotification = it
            }
            if (!exact && Build.VERSION.SDK_INT >= 31) Row2(
                stringResource(R.string.settings_exact), stringResource(R.string.settings_exact_desc),
            ) {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)),
                )
            }

            SectionTitle(stringResource(R.string.settings_ticket))
            Row2(stringResource(R.string.settings_validity), validityLabel(validity)) { dialog = "validity" }

            SectionTitle(stringResource(R.string.settings_stations))
            SwitchRow(stringResource(R.string.settings_ask), stringResource(R.string.settings_ask_desc), ask) {
                ask = it; s.askStationNames = it
                if (it) s.askedCodes = emptySet()
            }
            if (named > 0) Row2(
                stringResource(R.string.settings_names),
                pluralStringResource(R.plurals.settings_names_count, named, named),
            ) { dialog = "names" }

            SectionTitle(stringResource(R.string.settings_general))
            Row2(stringResource(R.string.settings_language), languageLabel()) { dialog = "language" }
            Row2(stringResource(R.string.settings_clear), stringResource(R.string.settings_clear_desc)) { dialog = "clear" }
            Row2(stringResource(R.string.diag_title), stringResource(R.string.settings_diag_desc), onClick = onDiagnostics)
            Row2(stringResource(R.string.about_title), stringResource(R.string.settings_about_desc), onClick = onAbout)
        }
    }

    when (dialog) {
        "minutes" -> ChoiceDialog(
            stringResource(R.string.settings_reminder_minutes), listOf(5, 10, 15, 20, 30), minutes,
            { pluralStringResource(R.plurals.minutes_before, it, it) },
        ) { minutes = it; s.reminderMinutes = it; dialog = null }
        "walking" -> ChoiceDialog(
            stringResource(R.string.settings_walking), listOf(3.5f, 4.5f, 5.5f), walking, { walkingLabel(it) },
        ) { walking = it; s.walkingKmh = it; s.paceSamples = 0; dialog = null }
        "validity" -> ChoiceDialog(
            stringResource(R.string.settings_validity), JourneyClock.VALIDITY_CHOICES, validity, { validityLabel(it) },
        ) { validity = it; s.validityMinutes = it; dialog = null }
        "language" -> {
            val current = AppCompatDelegate.getApplicationLocales().toLanguageTags().take(2)
            ChoiceDialog(stringResource(R.string.settings_language), listOf("", "en", "it"), current, { languageName(it) }) {
                dialog = null
                AppCompatDelegate.setApplicationLocales(
                    if (it.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(it),
                )
            }
        }
        "names" -> ConfirmDialog(stringResource(R.string.settings_names_clear), {
            s.userNames = emptyMap(); s.askedCodes = emptySet(); named = 0; dialog = null
        }) { dialog = null }
        "clear" -> ConfirmDialog(stringResource(R.string.settings_clear_confirm), { onClearHistory(); dialog = null }) { dialog = null }
    }
}

/** "Mi1–Mi3 · 90 min": each zone beyond Mi3 adds 20 minutes. */
@Composable
fun validityLabel(minutes: Int): String {
    val zones = 3 + (minutes - 90) / 20
    return stringResource(R.string.validity_choice, zones, minutes)
}

@Composable
private fun newsLabel(mode: String): String = stringResource(
    when (mode) {
        "important" -> R.string.news_important
        "board" -> R.string.news_board
        "all" -> R.string.news_all
        else -> R.string.news_off
    },
)

@Composable
fun walkingLabel(kmh: Float): String = stringResource(
    when {
        kmh < 4f -> R.string.walking_slow
        kmh > 5f -> R.string.walking_fast
        else -> R.string.walking_normal
    },
)

@Composable
private fun languageName(tag: String): String = when (tag) {
    "en" -> "English"
    "it" -> "Italiano"
    else -> stringResource(R.string.language_system)
}

@Composable
private fun languageLabel(): String = languageName(AppCompatDelegate.getApplicationLocales().toLanguageTags().take(2))

@Composable
fun SwitchRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = desc?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { onChange(!checked) },
    )
}

@Composable
fun Row2(title: String, desc: String?, onClick: (() -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = desc?.let { { Text(it) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
fun <T> ChoiceDialog(title: String, options: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = { onPick(selected) },
        title = { Text(title) },
        text = {
            Column {
                for (o in options) Row(
                    Modifier.fillMaxWidth().selectable(selected = o == selected, onClick = { onPick(o) }).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = o == selected, onClick = { onPick(o) })
                    Text(label(o), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
fun ConfirmDialog(text: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onNo) { Text(stringResource(R.string.cancel)) } },
    )
}
