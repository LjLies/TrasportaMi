// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Tram
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Contactless
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.ticket.CodeKind
import io.github.ljlies.trasportami.ticket.JourneyTimes
import io.github.ljlies.trasportami.ticket.MILAN
import io.github.ljlies.trasportami.ticket.ReadError
import io.github.ljlies.trasportami.ticket.StationNames
import io.github.ljlies.trasportami.ticket.StibmTicket
import io.github.ljlies.trasportami.ticket.TapRecord
import io.github.ljlies.trasportami.ticket.TapType
import io.github.ljlies.trasportami.ticket.TicketState
import io.github.ljlies.trasportami.ticket.TicketViewModel
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun TicketScreen(tickets: TicketViewModel, nfcEnabled: Boolean?, onSettings: () -> Unit, insets: WindowInsets = ScaffoldDefaults.contentWindowInsets) {
    val state by tickets.state.collectAsState()
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var reminderOn by remember { mutableStateOf(settings.reminderEnabled) }
    var now by remember { mutableStateOf(Instant.now()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                delay(1000)
            }
        }
    }
    // The journey's line news is fetched only while this screen is seen (the background
    // check looks after notifications)
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        tickets.setVisible(true)
        onStopOrDispose { tickets.setVisible(false) }
    }

    // Ask for the notification permission the first time a scan has something to remind about
    var askedPermission by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) tickets.refresh()
        io.github.ljlies.trasportami.news.NewsJob.schedule(context)
    }
    LaunchedEffect(state.scanCount) {
        if (state.scanCount > 0 && !askedPermission && Build.VERSION.SDK_INT >= 33 &&
            state.journey?.isActive(Instant.now()) == true &&
            (settings.reminderEnabled || settings.countdownNotification) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedPermission = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val removedText = stringResource(R.string.history_removed)
    val undoText = stringResource(R.string.undo)
    val notTicket = stringResource(R.string.error_not_ticket)
    val readFailed = stringResource(R.string.error_read_failed)
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(if (it == ReadError.NOT_A_TICKET) notTicket else readFailed)
            tickets.clearError()
        }
    }

    state.toAsk.firstOrNull()?.let { code ->
        ContributeDialog(
            code = code,
            onAnswer = { name -> tickets.answered(code, name) },
            onNeverAsk = { tickets.neverAsk() },
        )
    }

    TicketScaffold(state, nfcEnabled, now, reminderOn, snackbar, onSettings, insets = insets, onReminder = {
        reminderOn = it
        settings.reminderEnabled = it
        tickets.refresh()
    }, onOpen = tickets::open, onClose = tickets::close, onRemove = { entry ->
        tickets.remove(entry)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(removedText, undoText, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) tickets.undoRemove()
        }
    }, onClearAll = tickets::clearHistory)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TicketScaffold(
    state: TicketState,
    nfcEnabled: Boolean?,
    now: Instant,
    reminderOn: Boolean,
    snackbar: SnackbarHostState,
    onSettings: () -> Unit,
    onReminder: (Boolean) -> Unit,
    insets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    onOpen: (io.github.ljlies.trasportami.ticket.HistoryEntry) -> Unit = {},
    onClose: () -> Unit = {},
    onRemove: (io.github.ljlies.trasportami.ticket.HistoryEntry) -> Unit = {},
    onClearAll: () -> Unit = {},
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) ConfirmDialog(stringResource(R.string.history_clear_confirm), { onClearAll(); confirmClear = false }) { confirmClear = false }
    val context = LocalContext.current
    Scaffold(
        contentWindowInsets = insets,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                windowInsets = insets,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.reading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (nfcEnabled == null) item { NfcCard(stringResource(R.string.nfc_missing), null) }
                else if (!nfcEnabled) item {
                    NfcCard(stringResource(R.string.nfc_off)) {
                        context.startActivity(Intent(AndroidSettings.ACTION_NFC_SETTINGS))
                    }
                }
                val ticket = state.ticket
                if (ticket == null) {
                    item { ScanPrompt(big = true) }
                    if (state.history.isNotEmpty()) {
                        item {
                            // The button's text on the title's baseline
                            Row {
                                Text(
                                    stringResource(R.string.history_title), style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f).alignByBaseline().padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
                                )
                                Text(
                                    stringResource(R.string.history_clear_all), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.alignByBaseline().clip(MaterialTheme.shapes.small)
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { confirmClear = true }
                                        .padding(horizontal = 8.dp, vertical = 14.dp),
                                )
                            }
                        }
                        items(state.history.size, key = { state.history[it].ticket.dump.uidHex }) { i ->
                            val e = state.history[i]
                            SwipeAway(onGone = { onRemove(e) }, Modifier.animateItem()) {
                                HistoryCard(e, now, onRemove = { onRemove(e) }) { onOpen(e) }
                            }
                        }
                    }
                } else {
                    item {
                        androidx.compose.material3.TextButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.history_back))
                        }
                    }
                    state.journey?.takeIf { !it.isActive(now) && now.isBefore(it.end.toInstant().plusMillis(io.github.ljlies.trasportami.ticket.SHOW_EXPIRED_MS)) }
                        ?.let { item { ExpiredCard(it) } }
                    item { JourneyCard(state.journey, now, reminderOn, onReminder, ticket, state.names) }
                    state.lineNews?.let { n -> if (state.journey?.isActive(now) == true) item { LineNewsCard(n) } }
                    item { RidesCard(ticket, state.names, now) }
                    if (ticket.lastJourneyTaps.isNotEmpty()) item { TapsCard(ticket, state.journey, state.names) }
                    item { TicketFooter(ticket, now) }
                    item { ScanPrompt(big = false) }
                }
            }
        }
    }
}

@Composable
private fun NfcCard(text: String, onOpen: (() -> Unit)?) {
    SoftCard(container = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(text, color = MaterialTheme.colorScheme.onTertiaryContainer)
        if (onOpen != null) FilledTonalButton(onClick = onOpen) { Text(stringResource(R.string.nfc_open_settings)) }
    }
}

@Composable
fun ScanPrompt(big: Boolean) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val s by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "s")
    if (big) {
        SoftCard(container = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier.size(140.dp).scale(s).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Contactless, contentDescription = null, modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(
                    stringResource(R.string.scan_title), style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.scan_body), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Contactless, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.scan_again), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Made on each use: it follows the app's language. */
private val DATE: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** "18:46" on [now]'s day, otherwise with the date. */
fun whenText(t: ZonedDateTime, now: Instant): String {
    val local = t.withZoneSameInstant(ZoneId.systemDefault())
    return if (local.toLocalDate() == now.atZone(ZoneId.systemDefault()).toLocalDate()) TIME.format(local)
    else DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(local)
}

@Composable
private fun JourneyCard(
    journey: JourneyTimes?,
    now: Instant,
    reminderOn: Boolean,
    onReminder: (Boolean) -> Unit,
    ticket: StibmTicket,
    names: StationNames?,
) {
    val active = journey?.isActive(now) == true
    SoftCard(container = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        if (journey != null && active) {
            val context = LocalContext.current
            val reminderMinutes = remember { Settings(context).reminderMinutes }
            val remaining = journey.remaining(now)
            val total = java.time.Duration.between(journey.start, journey.end).seconds.coerceAtLeast(1)
            val soon = remaining.toMinutes() < reminderMinutes
            Text(
                stringResource(R.string.journey_running), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                CountdownRing(
                    fraction = remaining.seconds.toFloat() / total,
                    soon = soon,
                    minutes = remaining.toMinutes(),
                    seconds = remaining.seconds % 60,
                )
            }
            Text(
                stringResource(R.string.valid_until, TIME.format(journey.end.withZoneSameInstant(ZoneId.systemDefault()))),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            val startStation = ticket.lastJourneyTaps.firstOrNull { it.type == TapType.IN }?.let { stationLabel(it, names) }
            Text(
                if (startStation != null) stringResource(R.string.started_at_station, whenText(journey.start, now), startStation)
                else stringResource(R.string.started_at, whenText(journey.start, now)),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                FilterChip(
                    selected = reminderOn,
                    onClick = { onReminder(!reminderOn) },
                    leadingIcon = {
                        Icon(if (reminderOn) Icons.Filled.Notifications else Icons.Filled.NotificationsOff, null, Modifier.size(18.dp))
                    },
                    label = {
                        Text(
                            if (reminderOn) pluralStringResource(R.plurals.reminder_chip_on, reminderMinutes, reminderMinutes)
                            else stringResource(R.string.reminder_chip_off),
                        )
                    },
                )
            }
            if (!journey.certain) AssumptionNote()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.TaskAlt, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.no_journey), style = MaterialTheme.typography.titleMedium)
            }
            if (journey != null) {
                // Over: show what happened (first tap-in to last tap-out), not the validity window,
                // and the day only when it's known
                val end = journey.lastTapAt.takeIf { journey.lastTapType == TapType.OUT && it.isAfter(journey.start) }
                fun t(z: ZonedDateTime) = if (journey.certain) whenText(z, now) else TIME.format(z.withZoneSameInstant(ZoneId.systemDefault()))
                Text(
                    if (end != null) stringResource(R.string.last_journey, t(journey.start), TIME.format(end.withZoneSameInstant(ZoneId.systemDefault())))
                    else stringResource(R.string.last_journey_started, t(journey.start)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!journey.certain) Text(
                    stringResource(R.string.day_unknown), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.no_journey_recorded), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Just expired: say so plainly, in red. */
@Composable
private fun ExpiredCard(j: JourneyTimes) {
    SoftCard(container = MaterialTheme.colorScheme.errorContainer) {
        Text(
            stringResource(R.string.expired_title, TIME.format(j.end.withZoneSameInstant(ZoneId.systemDefault()))),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(stringResource(R.string.expired_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

/** ATM's news for the lines of the journey in progress. */
@Composable
private fun LineNewsCard(n: io.github.ljlies.trasportami.ticket.LineNews) {
    val calm = n.metro.isEmpty() && n.items.isEmpty() && n.changes.isEmpty() && n.trains.isEmpty()
    SoftCard(container = if (calm) MaterialTheme.colorScheme.surfaceContainerLow else Color(0xFFFFD9A8)) {
        val fg = if (calm) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF4A2800)
        Text(stringResource(R.string.line_news_title, n.lines.joinToString(", ")), style = MaterialTheme.typography.titleSmall, color = fg)
        if (calm) Text(stringResource(R.string.line_news_none), style = MaterialTheme.typography.bodySmall, color = fg)
        for ((line, d) in n.metro) Text("$line: ${statusText(d.text)}", style = MaterialTheme.typography.bodyMedium, color = fg, fontWeight = FontWeight.SemiBold)
        for (i in n.items) BoardNote(i.text, color = fg)
        for (c in n.changes) ArticleEntry(io.github.ljlies.trasportami.realtime.Bulletin(c.text, "", c.url))
        for (t in n.trains) TrainNotice(t, label = t.lines.filter { it in n.lines }.joinToString(", "), color = fg)
    }
}

/** A ticket read before: number, when, rides left and its last journey. */
@Composable
private fun HistoryCard(e: io.github.ljlies.trasportami.ticket.HistoryEntry, now: Instant, onRemove: () -> Unit = {}, onClick: () -> Unit) {
    val read = ZonedDateTime.ofInstant(Instant.ofEpochMilli(e.ticket.dump.scannedAt), ZoneId.systemDefault())
    val removeLabel = stringResource(R.string.history_remove)
    // Swiping isn't there for screen readers: the same as an action
    SoftCard(modifier = Modifier.clickable(onClick = onClick).semantics {
        customActions = listOf(CustomAccessibilityAction(removeLabel) { onRemove(); true })
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ConfirmationNumber, null, tint = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ticket_number, e.ticket.printedNumber), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.read_at, whenText(read, now)) +
                        (e.ticket.unusedRides?.let { " · " + pluralStringResource(R.plurals.history_rides, it, it) } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (e.journey?.isActive(now) == true) Text(
                stringResource(R.string.history_valid), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AssumptionNote(text: Int = R.string.date_assumed) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 4.dp)) {
        Icon(Icons.Filled.Info, null, Modifier.size(16.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(text), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun CountdownRing(fraction: Float, soon: Boolean, minutes: Long, seconds: Long) {
    val track = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f)
    val arc = if (soon) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Box(Modifier.size(196.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2
            val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            drawArc(arc, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Minutes up to 99 (a Mi1-Mi3 journey is 90), hours:minutes beyond
            val hours = minutes >= 100
            val big = if (hours) "%d:%02d".format(minutes / 60, minutes % 60) else minutes.toString()
            Text(big, fontSize = 56.sp, fontWeight = FontWeight.Light, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                if (hours) stringResource(R.string.hours_left)
                else if (minutes == 0L) stringResource(R.string.seconds_left, seconds)
                else pluralStringResource(R.plurals.minutes_left, minutes.toInt(), minutes.toInt()),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

/** Line and vehicle of a bus/tram validation. */
@Composable
private fun surfaceLabel(tap: TapRecord): String {
    val line = tap.line ?: return ""
    val vehicle = tap.vehicle
    return if (vehicle != null && vehicle > 0) stringResource(R.string.tap_surface_line_vehicle, line, vehicle)
    else stringResource(R.string.tap_surface_line, line)
}

@Composable
fun stationLabel(tap: TapRecord, names: StationNames?): String =
    names?.name(CodeKind.TAP, tap.stationCode) ?: stringResource(R.string.station_unknown, "%03x".format(tap.stationCode))

@Composable
private fun RidesCard(ticket: StibmTicket, names: StationNames?, now: Instant) {
    SoftCard {
        val rides = ticket.unusedRides
        if (rides != null) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(rides.toString(), fontSize = 44.sp, fontWeight = FontWeight.Light, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    pluralStringResource(R.plurals.rides_left, rides, rides), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        } else {
            Text(stringResource(R.string.rides_unreadable), style = MaterialTheme.typography.bodyMedium)
        }
        ticket.topUps?.let {
            Text(
                if (it == 0) stringResource(R.string.never_topped_up) else pluralStringResource(R.plurals.top_ups, it, it),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ticket.products.isNotEmpty()) Spacer(Modifier.height(4.dp))
        for (p in ticket.products) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Storefront, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        if (p.productCode == 3) stringResource(R.string.product_ordinary)
                        else stringResource(R.string.product_unknown, "%02x".format(p.productCode)),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        (names?.name(CodeKind.SALE, p.salePoint)?.let { stringResource(R.string.loaded_at, it) }
                            ?: stringResource(R.string.loaded_at_unknown, "%04x".format(p.salePoint))) +
                            (p.loadedOn?.let { ", " + DATE.format(it) } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Of no interest once its rides are used
                    p.validUntil?.takeIf { !ticket.isUsedUp(p) }?.let { until ->
                        val expired = now.atZone(MILAN).toLocalDate().isAfter(until)
                        Text(
                            stringResource(if (expired) R.string.product_expired else R.string.product_expires, DATE.format(until)),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TapsCard(ticket: StibmTicket, journey: JourneyTimes?, names: StationNames?) {
    SoftCard {
        Text(stringResource(R.string.taps_title), style = MaterialTheme.typography.titleMedium)
        val taps = ticket.lastJourneyTaps
        if (taps.none { it.minutesIntoJourney == 0 && it.type == TapType.IN }) {
            // Only the last two taps fit on the ticket, but each one records when the journey began
            val start = taps.first().journeyStartMinute
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.Login, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.journey_start), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(if (taps.any { it.isSurface }) R.string.journey_start_surface else R.string.journey_start_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    journey?.start?.let { TIME.format(it.withZoneSameInstant(ZoneId.systemDefault())) }
                        ?: "%02d:%02d".format(start / 60, start % 60),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        for (tap in taps) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when {
                        tap.isBus -> Icons.Filled.DirectionsBus
                        tap.isSurface -> Icons.Filled.Tram
                        tap.type == TapType.OUT -> Icons.AutoMirrored.Filled.Logout
                        else -> Icons.AutoMirrored.Filled.Login
                    },
                    null, tint = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(when {
                            tap.isBus -> R.string.tap_bus
                            tap.isSurface -> R.string.tap_tram
                            tap.type == TapType.OUT -> R.string.tap_out
                            tap.type == TapType.REENTRY -> R.string.tap_reentry
                            else -> R.string.tap_in
                        }),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        if (tap.isSurface) surfaceLabel(tap)
                        else stationLabel(tap, names),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val at = journey?.start?.plusMinutes(tap.minutesIntoJourney.toLong())
                Text(
                    at?.let { TIME.format(it.withZoneSameInstant(ZoneId.systemDefault())) }
                        ?: "%02d:%02d".format(tap.minuteOfDay / 60, tap.minuteOfDay % 60),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun TicketFooter(ticket: StibmTicket, now: Instant) {
    val read = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ticket.dump.scannedAt), ZoneId.systemDefault())
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.ticket_number, ticket.printedNumber), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.read_at, whenText(read, now)), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.experimental_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Swiped either way, [content] goes: a bin shows under it as it moves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeAway(onGone: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state, modifier = modifier,
        onDismiss = { onGone() },
        backgroundContent = {
            // Only while it's moving: at rest the card's corners would show it
            if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                val toEnd = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                Box(
                    Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd,
                ) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.history_remove), tint = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        },
    ) { content() }
}
