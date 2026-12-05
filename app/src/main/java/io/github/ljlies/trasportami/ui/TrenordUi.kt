// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Train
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.news.NewsJob
import io.github.ljlies.trasportami.news.TrenordCheck
import io.github.ljlies.trasportami.realtime.AppLanguage
import io.github.ljlies.trasportami.realtime.TrenordNews
import io.github.ljlies.trasportami.realtime.TrenordNotice
import io.github.ljlies.trasportami.realtime.TrenordReport
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Trenord's words for a line's status, in the app's language. */
@Composable
fun trainStatusText(n: TrenordNotice): String =
    stringResource(if (n.level >= 3) R.string.train_status_serious else R.string.train_status_critical)

/**
 * One of Trenord's news items, in the same quiet style as ATM's notices: a mark, then the text.
 * A line not running normally is told in full; anything else (often long: works, timetable
 * changes) shows its start, and unfolds to the rest and the link to Trenord's notice, usually
 * a PDF with the trains concerned. [label] says which lines it's about, where that isn't clear.
 */
@Composable
fun TrainNotice(
    n: TrenordNotice,
    modifier: Modifier = Modifier,
    label: String? = null,
    color: androidx.compose.ui.graphics.Color? = null,
    /** A disruption folds to its headline too (where a status pill already says it). */
    compact: Boolean = false,
) {
    val always = n.disruption && !compact
    var open by rememberSaveable(n.key) { mutableStateOf(false) }
    val fg = color ?: if (always) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .then(if (always) Modifier else Modifier.clickable { open = !open }).padding(vertical = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                when {
                    n.disruption -> Icons.Outlined.WarningAmber
                    n.strike -> Icons.Outlined.Campaign
                    else -> Icons.Outlined.Train
                },
                contentDescription = null,
                tint = when {
                    color != null -> color.copy(alpha = 0.8f)
                    n.disruption && n.level >= 3 -> MaterialTheme.colorScheme.error
                    n.disruption -> MaterialTheme.colorScheme.tertiary
                    else -> fg.copy(alpha = 0.7f)
                },
                modifier = Modifier.size(16.dp).padding(top = 1.dp),
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg)
                // Trenord's headline, then the rest
                n.title?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = fg,
                        maxLines = if (always || open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                }
                // A short headline ("LINEA R16") says little by itself: the text starts below it
                if (n.title == null || always || open || n.title!!.length < 30) Text(
                    n.body, style = MaterialTheme.typography.bodySmall, color = fg,
                    maxLines = if (always || open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!always) Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null,
                tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(always || open) {
            if (n.link != null) Text(
                stringResource(if (n.link.endsWith(".pdf", ignoreCase = true)) R.string.trenord_notice_pdf else R.string.trenord_notice_link),
                style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.7f), textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(start = 22.dp).clip(RoundedCornerShape(4.dp))
                    .clickable { try { uri.openUri(n.link) } catch (_: Exception) {} }.padding(vertical = 4.dp),
            )
        }
    }
}

/**
 * Several of Trenord's notices, folded into one line ("Trenord notices (4)") so that a station
 * served by many lines doesn't fill the list; unfolded, each with the lines it's about.
 */
@Composable
fun TrainNoticeFolder(notices: List<TrenordNotice>, report: TrenordReport?, modifier: Modifier = Modifier) {
    if (notices.isEmpty()) return
    var open by rememberSaveable(notices.map { it.key }.sorted().joinToString()) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Train, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                pluralStringResource(R.plurals.trenord_notices, notices.size, notices.size), Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary,
            )
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(open) {
            Column(
                Modifier.fillMaxWidth().padding(start = 22.dp, top = 2.dp, bottom = 6.dp)
                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val fg = MaterialTheme.colorScheme.onTertiaryContainer
                if (AppLanguage.english()) ItalianOnly(color = fg)
                for (n in notices) TrainNotice(n, label = TrenordCheck.label(n, emptyList(), report), color = fg)
            }
        }
    }
}

/** Trenord writes in Italian only: said once, where its texts start, in the English app. */
@Composable
fun ItalianOnly(modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(
    stringResource(R.string.trenord_italian_only), style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.8f), modifier = modifier,
)

/**
 * Trenord's news, from its notifications: the user's lines first, then the other lines calling
 * in Milan; for the rest, Trenord's website.
 */
@Composable
fun TrenordDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var report by remember { mutableStateOf<TrenordReport?>(null) }
    var milan by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            milan = TransitDb.get(context).trenordMilanLines
            report = TrenordNews.fetch(cacheDir = context.cacheDir)
        }
        loading = false
    }
    val s = Settings(context)
    val mine = (NewsJob.watching(s) + s.favoriteLines).map { it.uppercase() }.toSet()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.trenord_news)) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TrenordNewsList(report, milan, mine, loading)
            }
        },
    )
}

/** Trenord's news: [mine] lines' first, then the other lines calling in Milan ([milan]). */
@Composable
fun TrenordNewsList(report: TrenordReport?, milan: Set<String>, mine: Set<String>, loading: Boolean = false) {
    val uri = LocalUriHandler.current
    val all = report?.notices.orEmpty()
    val yours = all.filter { n -> n.lines.any { it in mine } }
    val milanNotices = all.filter { it !in yours && TrenordNews.inMilanArea(it, milan) }
    when {
        all.isNotEmpty() -> {
            if (AppLanguage.english()) ItalianOnly()
            if (yours.isNotEmpty()) {
                DialogHeading(stringResource(R.string.board_mine))
                for (n in yours) TrainNotice(n, label = TrenordCheck.label(n, n.lines.filter { it in mine }, report))
            }
            if (milanNotices.isNotEmpty()) {
                DialogHeading(stringResource(R.string.trenord_milan_lines))
                for (n in milanNotices) TrainNotice(n, label = TrenordCheck.label(n, emptyList(), report))
            }
            Text(
                stringResource(R.string.trenord_elsewhere), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(4.dp))
                    .clickable { try { uri.openUri(TrenordNews.SITE_URL) } catch (_: Exception) {} }.padding(vertical = 4.dp),
            )
        }
        loading -> CircularProgressIndicator(Modifier.size(24.dp))
        report != null -> Text(stringResource(R.string.trenord_none), style = MaterialTheme.typography.bodyMedium)
        else -> Text(stringResource(R.string.notice_unavailable), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DialogHeading(text: String) = Text(
    text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 6.dp),
)
