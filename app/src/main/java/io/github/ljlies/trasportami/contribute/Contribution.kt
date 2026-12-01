// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.contribute

import android.content.Context
import android.net.Uri
import io.github.ljlies.trasportami.BuildConfig
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.ticket.CodeKind
import io.github.ljlies.trasportami.ticket.TapType
import io.github.ljlies.trasportami.ticket.UnknownCode

/**
 * A station name the user offers for a code on their ticket, sent as a prefilled GitHub issue
 * that they review and submit themselves in the browser. It never includes the ticket number,
 * the chip UID or the authentication codes; only the code, the record it came from, the time
 * of day and the name.
 */
object Contribution {
    fun hhmm(minuteOfDay: Int) = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

    fun issueTitle(u: UnknownCode, name: String): String = when (u.kind) {
        CodeKind.TAP -> "Tap station 0x%03x: %s".format(u.code, name)
        CodeKind.SALE -> "Sale point 0x%04x: %s".format(u.code, name)
    }

    /**
     * The report. By default only what's needed to name the code: the code and the name. With
     * [details], also the time of day of the tap and the tap record (useful for research, but
     * they tie the sender to a place at a time).
     */
    fun issueBody(u: UnknownCode, name: String, appVersion: String = BuildConfig.VERSION_NAME, details: Boolean = false): String = buildString {
        appendLine("Station name contributed from TrasportaMi $appVersion.")
        appendLine()
        appendLine("- Name given: **$name**")
        when (u.kind) {
            CodeKind.TAP -> {
                appendLine("- Kind: tap record station code (bits 57-67)")
                appendLine("- Code: `0x%03x` (`%s`)".format(u.code, u.code.toString(2).padStart(11, '0')))
                if (details) {
                    u.tapType?.let { appendLine("- Tap: " + when (it) { TapType.IN -> "first tap-in"; TapType.OUT -> "tap-out"; TapType.REENTRY -> "tap-in again"; else -> "other" }) }
                    u.minuteOfDay?.let { appendLine("- Time of day of the tap: ${hhmm(it)}") }
                    if (u.record.isNotEmpty()) appendLine("- Tap record, first 3 pages: `${u.record}`")
                }
            }
            CodeKind.SALE -> {
                appendLine("- Kind: sale point / machine (product record bits 128-143)")
                appendLine("- Code: `0x%04x` (station `0x%03x`, machine %d)".format(u.code, u.code ushr 4, u.code and 0xf))
            }
        }
    }

    fun issueUri(u: UnknownCode, name: String, details: Boolean = false): Uri = Uri.parse(BuildConfig.ISSUES_URL).buildUpon()
        .appendQueryParameter("title", issueTitle(u, name))
        .appendQueryParameter("body", issueBody(u, name, details = details))
        .appendQueryParameter("labels", "station-data")
        .build()

    /** A private report by email, to the project's address (only the maintainer sees it). */
    fun emailIntent(u: UnknownCode, name: String, details: Boolean = false): android.content.Intent =
        android.content.Intent(android.content.Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(android.content.Intent.EXTRA_EMAIL, arrayOf(BuildConfig.REPORT_EMAIL))
            .putExtra(android.content.Intent.EXTRA_SUBJECT, "TrasportaMi: " + issueTitle(u, name))
            .putExtra(android.content.Intent.EXTRA_TEXT, issueBody(u, name, details = details))

    /** Station names to suggest while typing (metro, suburban rail and train stations). */
    fun suggestions(context: Context): List<String> = try {
        context.assets.open("stations.txt").bufferedReader().readLines().filter { it.isNotBlank() }
    } catch (e: Exception) {
        emptyList()
    }

    fun describe(context: Context, u: UnknownCode): String = when (u.kind) {
        CodeKind.TAP -> when (u.tapType) {
            TapType.IN -> context.getString(R.string.contribute_where_tap_in, u.minuteOfDay?.let(::hhmm) ?: "?")
            TapType.OUT, TapType.REENTRY -> context.getString(R.string.contribute_where_tap_out, u.minuteOfDay?.let(::hhmm) ?: "?")
            else -> context.getString(R.string.contribute_where_tap, u.minuteOfDay?.let(::hhmm) ?: "?")
        }
        CodeKind.SALE -> context.getString(R.string.contribute_where_sale)
    }
}
