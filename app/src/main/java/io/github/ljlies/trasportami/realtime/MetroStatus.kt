// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import io.github.ljlies.trasportami.transit.TransitDb

/** How a metro line (or one direction of it) is running. */
enum class Severity { OK, WARN, ALERT }

/**
 * One direction of a metro line, with ATM's own wording of its status ("Regolare", …). An empty
 * [label] means the whole line.
 */
data class MetroDirection(val label: String, val text: String) {
    val severity: Severity get() = MetroStatus.severity(text)
}

data class MetroLine(val line: String, val directions: List<MetroDirection>) {
    /** The worse of the directions. */
    val severity: Severity get() = directions.maxOfOrNull { it.severity } ?: Severity.OK

    /**
     * The direction towards [headsign] (a timetable destination such as "Abbiategrasso"),
     * matched by name. If none matches, the line's worst direction, unless that one is clearly
     * towards one of [others] (the line's other destinations at the same station).
     */
    fun towards(headsign: String, others: List<String> = emptyList()): MetroDirection? {
        fun matches(d: MetroDirection, h: String): Boolean {
            val l = TransitDb.normalize(d.label)
            val n = TransitDb.normalize(h)
            return l.isNotEmpty() && n.isNotEmpty() && (l.contains(n) || n.contains(l))
        }
        directions.firstOrNull { matches(it, headsign) }?.let { return it }
        val worst = directions.maxByOrNull { it.severity } ?: return null
        return worst.takeIf { w -> others.none { it != headsign && matches(w, it) } }
    }
}

/** The metro lines' status as on ATM's website, and its message about them, if any. */
data class MetroReport(val lines: List<MetroLine>, val message: String?)

/**
 * The metro lines' status, from the table on ATM's homepage: one status per line, in ATM's
 * words, and a message row that explains disruptions. The page answers ordinary requests.
 */
object MetroStatus {
    const val HOMEPAGE = "https://www.atm.it/it/Pagine/default.aspx"

    /** "Regolare" is fine; suspended, interrupted or closed is serious; anything else is a warning. */
    fun severity(text: String): Severity {
        val s = text.lowercase()
        return when {
            s.isBlank() || s.trim() == "regolare" -> Severity.OK
            listOf("sospes", "interrott", "chius", "ferm").any { s.contains(it) } -> Severity.ALERT
            else -> Severity.WARN
        }
    }

    private val STATUS = Regex("""_lb_(M\d)_Stato"[^>]*>(.*?)</""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val MESSAGE = Regex("""StatusLinee_Messaggio"[^>]*>\s*<td[^>]*>(.*?)</td>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** The status table from ATM's homepage HTML, or null if it isn't there. */
    fun parseHomepage(html: String): MetroReport? {
        val lines = STATUS.findAll(html).map { m ->
            MetroLine(m.groupValues[1].uppercase(), listOf(MetroDirection("", GiroMilano.plain(m.groupValues[2]))))
        }.distinctBy { it.line }.sortedBy { it.line }.toList()
        if (lines.isEmpty()) return null
        val message = MESSAGE.find(html)?.groupValues?.get(1)?.let { GiroMilano.plain(it) }?.takeIf { it.isNotBlank() }
        return MetroReport(lines, message)
    }

    @Volatile private var cached: Pair<Long, MetroReport>? = null

    /** The current status (cached for [maxAgeMs]), or null if the page can't be had. */
    fun fetch(maxAgeMs: Long = 120_000): MetroReport? {
        cached?.let { (t, r) -> if (System.currentTimeMillis() - t < maxAgeMs) return r }
        return try {
            val conn = java.net.URL(HOMEPAGE).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "TrasportaMi/${io.github.ljlies.trasportami.BuildConfig.VERSION_NAME} (Android; ${io.github.ljlies.trasportami.BuildConfig.SOURCE_URL})")
            if (conn.responseCode != 200) null
            else parseHomepage(conn.inputStream.bufferedReader().use { it.readText() })?.also {
                cached = System.currentTimeMillis() to it
            }
        } catch (e: Exception) {
            null
        }
    }
}
