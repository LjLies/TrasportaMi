// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One of the tests run from Diagnostics, and when it ended. */
class ProbeRun(val kind: Kind, val at: LocalDateTime, val result: AtmProbe.Result, val train: ViaggiaTreno.Method? = null) {
    /** [title] is what the report, always in English, calls it. */
    enum class Kind(val title: String, val ofStop: Boolean = false) {
        PLAIN("ordinary connection", true), WEBVIEW("built-in browser engine", true),
        WEBVIEW_PAGE("built-in browser engine, from inside ATM's page", true),
        METRO("metro status, from ATM's website"), BOARD("ATM's notice board"),
        TRENORD("Trenord news"), TRAINS("trains (ViaggiaTreno)"),
    }
}

/** The report of the notices survey, and when it ended. */
class SurveyRun(val at: LocalDateTime, val text: String)

/**
 * What the Diagnostics screen shows, as text to share: in English, oldest first. The stop tested
 * and the lines watched, which can tell where the user is, are left out unless asked for, and
 * internet addresses always.
 */
class DiagnosticsReport(
    private val newsError: String?,
    private val lastCheck: String?,
    private val emoji: Set<String>,
    private val stop: String,
    private val probes: List<ProbeRun>,
    private val survey: SurveyRun?,
) {
    fun text(withStopsAndLines: Boolean, now: LocalDateTime = LocalDateTime.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val entries = mutableListOf<Pair<LocalDateTime, String>>()
        // Both are kept as "(time): (text)", the check's time possibly followed by the lines it was about
        newsError?.let { e ->
            val at = try { Instant.parse(e.substringBefore(": ")).atZone(zone).toLocalDateTime() } catch (_: Exception) { null }
            entries += (at ?: now) to "Last background news error\n" + if (at != null) e.substringAfter(": ") else e
        }
        lastCheck?.let { c ->
            val at = try { LocalDateTime.parse(c.take(19).substringBefore(' ').removeSuffix(":")) } catch (_: Exception) { null }
            val text = if (withStopsAndLines) c else c.replace(QUICK_LINES, "(quick)")
            entries += (at ?: now) to "Last background news check\n$text"
        }
        for (p in probes) entries += p.at to describe(p, withStopsAndLines)
        survey?.let { entries += it.at to "ATM notices survey\n${it.text.trimEnd()}" }
        if (emoji.isNotEmpty()) entries += now to "Emoji seen on ATM's board so far\n${emoji.sorted().joinToString(" ")}"
        return entries.sortedBy { it.first }.joinToString("\n\n", postfix = "\n") { (at, text) -> "${TIME.format(at)} $text" }
            .replace(IPV4, "(IP address)").replace(IPV6, "(IP address)")
    }

    private fun describe(p: ProbeRun, withStop: Boolean): String = buildString {
        val r = p.result
        val hide = p.kind.ofStop && !withStop
        append("Test: ${p.kind.title}")
        p.train?.let { append(", ${it.name.lowercase()}") }
        if (p.kind.ofStop) append(if (hide) " (stop left out)" else ", stop $stop")
        append("\n${if (r.works) "Works" else "Didn't work"} · HTTP ${r.status ?: "-"} · ${r.contentType ?: "-"} · ${r.millis} ms")
        if (!hide) {
            r.stopName?.let { append("\n$it") }
            for ((line, wait) in r.lines) append("\n$line: $wait")
        }
        if (!r.works) {
            // Errors can quote the address asked for, with the stop's code in it
            fun shown(s: String) = if (hide) s.replace(stop, "(stop)") else s
            r.error?.let { append("\n${shown(it)}") }
            if (r.excerpt.isNotEmpty()) append("\n" + if (hide && r.excerpt.trimStart().startsWith("{")) "(answer about the stop left out)" else shown(r.excerpt))
        }
    }

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val QUICK_LINES = Regex("""\(quick, [^)]*\)""")
        // Error pages and messages can quote this phone's address
        val IPV4 = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
        val IPV6 = Regex("""(?<![0-9a-fA-F:])(?:[0-9a-fA-F]{1,4}:{1,2}){3,7}[0-9a-fA-F]{1,4}(?![0-9a-fA-F:])""")
    }
}
