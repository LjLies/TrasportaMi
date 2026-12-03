// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One item of ATM's notice board, with the lines it names ("Linee 2, 14, 19 e B16." -> 2, 14, 19, B16). */
data class AlertItem(val text: String, val lines: Set<String>) {
    /** Stable key, to tell new items from ones already seen. */
    val key: String get() = text.hashCode().toUInt().toString(16)

    /** About car parks (full, closed…): ATM starts those with the blue P sign. */
    val isParking: Boolean get() {
        val t = text.trimStart()
        if (t.codePointAt(0) == 0x1F17F) return true
        val words = t.dropWhile { !it.isLetter() }.lowercase()
        return listOf("parchegg", "i parchegg", "il parchegg", "parking", "the parking", "car park").any { words.startsWith(it) }
    }
}

data class AlertBoard(val id: Long, val title: String, val items: List<AlertItem>) {
    fun forLine(line: String): List<AlertItem> = items.filter { it.lines.any { l -> l.equals(line, ignoreCase = true) } }
}

/**
 * ATM's live notice board (alert.atm.it, the "Avvisi" box on ATM's website): diversions,
 * slowdowns, works, full car parks. It answers ordinary requests with JSON holding the board as
 * HTML; each paragraph or list item is a notice, usually starting with the lines in bold.
 */
object AtmAlerts {
    const val URL_IT = "https://alert.atm.it/it"
    const val URL_EN = "https://alert.atm.it/en"

    private val BLOCK = Regex("""<(p|li)\b[^>]*>(.*?)</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val BOLD = Regex("""<strong[^>]*>(.*?)</strong>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LINE = Regex("""(?<![\p{L}\d])(M[1-5]|[A-Z]{0,2}\d{1,3}[A-Z]?)(?![\p{L}\d])""")

    /**
     * The lines named at the start of a notice: in its bold lead-in when it has one, else its
     * first sentence ("Tram 4.", "Linee 2, 14, 19 e B16.", "Filobus 90/91.").
     */
    fun linesIn(lead: String): Set<String> = LINE.findAll(lead).map { it.value.uppercase() }
        .filter { it.any(Char::isDigit) }.toSet()

    fun parse(json: String): AlertBoard? = try {
        val o = JSONObject(json)
        val html = o.optString("alert_text")
        val items = BLOCK.findAll(html).mapNotNull { m ->
            val inner = m.groupValues[2]
            // A paragraph that only wraps a list is handled through its items
            if (m.groupValues[1].equals("p", true) && inner.contains("<li", true)) return@mapNotNull null
            val text = GiroMilano.plain(inner)
            if (text.isBlank() || text.trim().all { it == '-' || it.isWhitespace() || it == ' ' }) return@mapNotNull null
            val lead = BOLD.find(inner)?.groupValues?.get(1)?.let { GiroMilano.plain(it) } ?: text.substringBefore(". ")
            AlertItem(text, linesIn(lead))
        }.distinctBy { it.text }.toList()
        AlertBoard(o.optLong("id"), GiroMilano.plain(o.optString("alert_title")), items)
    } catch (e: Exception) {
        null
    }

    @Volatile private var cached: Triple<Long, Boolean, AlertBoard>? = null

    /** How the last fetch went ("HTTP 200", or the error), for Diagnostics. */
    @Volatile var lastOutcome: String? = null
        private set

    /** The board (cached for [maxAgeMs]), or null if it can't be had. */
    fun fetch(maxAgeMs: Long = 120_000, english: Boolean = AppLanguage.english()): AlertBoard? {
        cached?.let { (t, en, b) -> if (en == english && System.currentTimeMillis() - t < maxAgeMs) return b }
        return try {
            val conn = URL(if (english) URL_EN else URL_IT).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", AtmHomepage.userAgent())
            val code = conn.responseCode
            lastOutcome = "HTTP $code"
            if (code != 200) null
            else parse(conn.inputStream.bufferedReader().use { it.readText() }).also {
                if (it == null) lastOutcome = "HTTP 200, but not the expected JSON"
                else cached = Triple(System.currentTimeMillis(), english, it)
            }
        } catch (e: Exception) {
            lastOutcome = e.toString()
            null
        }
    }
}
