// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.Elevator
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalParking
import androidx.compose.material.icons.outlined.Signpost
import androidx.compose.material.icons.outlined.Subway
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Traffic
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.Tram
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.realtime.AppLanguage
import io.github.ljlies.trasportami.realtime.AtmAlerts
import io.github.ljlies.trasportami.realtime.Bulletin
import io.github.ljlies.trasportami.realtime.InfoTraffico
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A notice from ATM's board: short, always shown. Like the articles' calendar, it has a mark
 * in a slot of its own: ATM's emoji (on the notice or on its heading) drawn as the matching
 * icon, so that every mark is in the same quiet style; a plain "i" when there's no emoji, or
 * one we have no icon for. The Christmas tree stays as it is, in colour. Notifications keep
 * ATM's emoji.
 */
@Composable
fun BoardNote(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodySmall,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    // ℹ️ counts as a letter for Unicode: looked for by itself
    val emoji = if (text.startsWith(AtmAlerts.DEFAULT_EMOJI)) AtmAlerts.DEFAULT_EMOJI else AtmAlerts.leadingEmoji(text)
    val body = if (emoji == null) text else text.removePrefix(emoji).trimStart()
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        if (emoji != null && shownAsIs(emoji)) {
            // Sized in dp, like the icons, to fit the slot whatever the text size
            val size = with(LocalDensity.current) { 13.dp.toSp() }
            Box(Modifier.size(16.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                Text(emoji, fontSize = size, lineHeight = size, maxLines = 1, softWrap = false)
            }
        } else {
            Icon(
                boardIcon(emoji), contentDescription = null, tint = color.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp).padding(top = 1.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(body, style = style, color = color, modifier = Modifier.weight(1f))
    }
}

/** Whether the app has a mark for [emoji]: an icon, or the emoji itself (not the fallback "i"). */
fun hasBoardIcon(emoji: String): Boolean = shownAsIs(emoji) || boardIcon(emoji) != Icons.Outlined.Info

/** Emoji shown in colour instead of as an icon: 🎄, on the notice for Christmas day. */
private fun shownAsIs(emoji: String): Boolean = emoji.codePointAt(0) == 0x1F384

/** The icon for the emoji ATM starts a notice with. */
private fun boardIcon(emoji: String?): androidx.compose.ui.graphics.vector.ImageVector =
    when (emoji?.codePointAt(0)) {
        0x1F6A6, 0x1F6A5 -> Icons.Outlined.Traffic              // 🚦 🚥
        0x1F6A7 -> Icons.Outlined.Construction                   // 🚧
        0x1F17F -> Icons.Outlined.LocalParking                   // 🅿️
        0x26A0 -> Icons.Outlined.WarningAmber                    // ⚠️
        0x1F687, 0x1F689, 0x24C2 -> Icons.Outlined.Subway        // 🚇 Ⓜ️
        0x1F68B, 0x1F68A -> Icons.Outlined.Tram         // 🚋 🚊
        0x1F68C, 0x1F68D, 0x1F68E -> Icons.Outlined.DirectionsBus // 🚌 🚍 🚎
        0x1F686, 0x1F683 -> Icons.Outlined.Train                 // 🚆
        0x1F6D7 -> Icons.Outlined.Elevator                       // 🛗
        0x26D4, 0x1F6AB -> Icons.Outlined.Block                  // ⛔ 🚫
        0x1F4E2, 0x1F4E3 -> Icons.Outlined.Campaign              // 📢
        0x2705, 0x2714, 0x1F7E2 -> Icons.Outlined.TaskAlt        // ✅ ✔️ 🟢
        0x1FAA7 -> Icons.Outlined.Signpost                       // 🪧
        else -> Icons.Outlined.Info
    }

/**
 * An article about a change to a line's service: one line with its title, unfolding in place
 * to its text. The text is GiroMilano's when we have it; otherwise (or for ATM's English
 * version, when the app is in English) it's fetched from the article's page on unfolding.
 */
@Composable
fun ArticleEntry(b: Bulletin, modifier: Modifier = Modifier, startOpen: Boolean = false) {
    var open by rememberSaveable(b.url ?: b.title) { mutableStateOf(startOpen) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Filled.Event, contentDescription = stringResource(R.string.planned_change),
                tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp).padding(top = 1.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                b.title.ifEmpty { b.body.lineSequence().first() }, Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary,
                maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            )
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(open) { ArticleBody(b) }
    }
}

@Composable
private fun ArticleBody(b: Bulletin) {
    val english = AppLanguage.english()
    // Fetch when there's no text yet, or for ATM's English version
    val fetch = b.url != null && b.body.isEmpty() || english && (b.englishUrl != null || b.url != null)
    val key = b.url ?: b.englishUrl ?: b.title
    var loading by rememberSaveable(key) { mutableStateOf(fetch) }
    var fetched by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var fetchedTitle by rememberSaveable(key) { mutableStateOf<String?>(null) }
    if (fetch) LaunchedEffect(key) {
        if (fetched == null) {
            val a = withContext(Dispatchers.IO) {
                b.englishUrl?.takeIf { english }?.let { InfoTraffico.englishArticle(it) }
                    ?: b.url?.let { InfoTraffico.article(it, english) }
            }
            // An Italian article doesn't replace GiroMilano's (same) Italian text
            if (a != null && (b.body.isEmpty() || a.english)) {
                fetched = a.body
                if (a.english) fetchedTitle = a.title
            }
        }
        loading = false
    }
    val uri = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().padding(start = 22.dp, top = 2.dp, bottom = 6.dp)
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val fg = MaterialTheme.colorScheme.onTertiaryContainer
        fetchedTitle?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = fg) }
        val text = fetched ?: b.body
        when {
            text.isNotEmpty() -> Text(text, style = MaterialTheme.typography.bodySmall, color = fg)
            loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else -> Text(stringResource(R.string.notice_unavailable), style = MaterialTheme.typography.bodySmall, color = fg)
        }
        // A quiet way out to ATM's page, for pictures, maps and links the text doesn't carry
        if (b.url != null) Text(
            stringResource(R.string.notice_open_site), style = MaterialTheme.typography.labelSmall,
            color = fg.copy(alpha = 0.7f), textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { try { uri.openUri(b.url) } catch (_: Exception) {} }
                .padding(vertical = 6.dp),
        )
    }
}

/** An article opened from a notification. */
@Composable
fun NoticeDialog(title: String, url: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                ArticleEntry(Bulletin(title, "", url), startOpen = true)
            }
        },
    )
}

/**
 * ATM's whole notice board, from its notification (which can only show so much): the notices
 * about the user's lines (followed, travelled on or starred) first.
 */
@Composable
fun BoardDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var board by androidx.compose.runtime.remember { mutableStateOf<io.github.ljlies.trasportami.realtime.AlertBoard?>(null) }
    var loading by androidx.compose.runtime.remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        board = withContext(Dispatchers.IO) { io.github.ljlies.trasportami.realtime.AtmAlerts.fetch() }
        loading = false
    }
    val s = io.github.ljlies.trasportami.Settings(context)
    val mine = io.github.ljlies.trasportami.news.NewsJob.watching(s) + s.favoriteLines
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.diag_board)) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val b = board
                when {
                    b != null && b.items.isNotEmpty() -> BoardNotices(b, mine)
                    loading -> CircularProgressIndicator(Modifier.size(24.dp))
                    board != null -> Text(stringResource(R.string.board_empty), style = MaterialTheme.typography.bodyMedium)
                    else -> Text(stringResource(R.string.notice_unavailable), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
    )
}

/**
 * The board's notices, the ones about the lines in [mine] first. ATM's introduction to a list
 * stays over its items, also over the user's.
 */
@Composable
fun BoardNotices(board: io.github.ljlies.trasportami.realtime.AlertBoard, mine: Set<String>) {
    val named = board.items.filter { i -> i.lines.any { it in mine } }
    // Lists with nothing left but the user's lines: their closing paragraphs go there too
    val whole = named.mapNotNull { it.intro }.toSet() -
        (board.items - named.toSet()).filter { !it.closing }.mapNotNull { it.intro }.toSet()
    val yours = board.items.filter { it in named || it.closing && it.intro in whole }
    // The rest in ATM's order, under ATM's headings
    val rest = board.items.filter { it !in yours && !(it.isIntro && it.text in whole) }
    if (board.title.isNotBlank()) Text(board.title, style = MaterialTheme.typography.titleSmall)
    if (yours.isNotEmpty()) {
        BoardHeading(stringResource(R.string.board_mine))
        var intro: String? = null
        for (i in yours) {
            val short = i.shortIntro
            if (short != null && short != intro) BoardLine(short, heading = true)
            intro = short
            BoardItem(i)
        }
    }
    if (yours.isNotEmpty() && rest.isNotEmpty() && rest.first().section == null) BoardHeading(stringResource(R.string.board_other))
    var section: String? = null
    for (i in rest) {
        if (i.section != null && i.section != section) BoardHeading(i.section)
        section = i.section
        BoardItem(i)
    }
}

/** A notice; one from an introduced list is under its introduction's text, without repeating its mark. */
@Composable
private fun BoardItem(i: io.github.ljlies.trasportami.realtime.AlertItem) {
    if (i.intro == null || AtmAlerts.leadingEmoji(i.original) != null) BoardLine(i.text, if (i.intro == null) 0.dp else 22.dp, heading = i.isIntro)
    else Text(
        i.original, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 22.dp, top = 2.dp, bottom = 2.dp),
    )
}

@Composable
private fun BoardLine(text: String, indent: androidx.compose.ui.unit.Dp = 0.dp, heading: Boolean = false) = BoardNote(
    text, Modifier.padding(start = indent),
    style = MaterialTheme.typography.bodyMedium.let { if (heading) it.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) else it },
    color = MaterialTheme.colorScheme.onSurface,
)

@Composable
private fun BoardHeading(text: String) = Text(
    text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 6.dp),
)
