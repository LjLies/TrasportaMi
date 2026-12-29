// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * One item of ATM's notice board, with the lines it names ("Linee 2, 14, 19 e B16." -> 2, 14, 19,
 * B16). ATM starts most items with an emoji (🚦, 🚧, 🅿️); the items listed under a heading go
 * without, and get the heading's here, so each reads on its own. [section] is the heading ATM
 * writes as ":: Metropolitane" over a group of items, if any.
 *
 * ATM may introduce a list of lines with a paragraph ("C'è una manifestazione in zona … Stiamo
 * cambiando il servizio di queste linee:"): that one [isIntro], and the list's items have its
 * text as their [intro], since they say little without it. So do the paragraphs that follow the
 * list ("Considerate maggiori tempi di viaggio…"), which are [closing].
 */
data class AlertItem(
    val text: String,
    val lines: Set<String>,
    val section: String? = null,
    /** The text as ATM wrote it, before an emoji was added: what [key] is made from. */
    val original: String = text,
    val intro: String? = null,
    val isIntro: Boolean = false,
    val closing: Boolean = false,
) {
    /** Stable key, to tell new items from ones already seen. */
    val key: String get() = original.hashCode().toUInt().toString(16)

    /** The text for under its [intro]: without the emoji, when that's the intro's. */
    val textUnderIntro: String get() = if (intro != null) original else text

    /** About car parks (full, closed…): ATM starts those with the blue P sign. */
    val isParking: Boolean get() {
        val t = text.trimStart()
        if (t.codePointAt(0) == 0x1F17F) return true
        val words = t.dropWhile { !it.isLetter() }.lowercase()
        return listOf("parchegg", "i parchegg", "il parchegg", "parking", "the parking", "car park").any { words.startsWith(it) }
    }

    /** About a lift or an escalator at a station, not about the trains. */
    val isAccessibility: Boolean get() {
        val t = text.lowercase()
        return listOf("ascensor", "scala mobile", "scale mobili", "montascal", "lift", "elevator", "escalator").any { it in t }
    }

    /** The metro lines it names. */
    val metroLines: Set<String> get() = lines.filter { MetroStatus.isMetro(it) }.toSet()
}

/** [html] is the text as it came, for [io.github.ljlies.trasportami.diag.BoardLog]. */
data class AlertBoard(val id: Long, val title: String, val items: List<AlertItem>, val html: String = "") {
    fun forLine(line: String): List<AlertItem> = items.filter { it.lines.any { l -> l.equals(line, ignoreCase = true) } }

    /**
     * Items about how metro lines run ("M1, M2 e M3 sono chiuse"), whatever the status table on
     * ATM's homepage says yet; not the ones about a station's lifts.
     */
    val metro: List<AlertItem> get() = items.filter { it.metroLines.isNotEmpty() && !it.isAccessibility }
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
    private val LIST = Regex("""<[uo]l\b""", RegexOption.IGNORE_CASE)
    private val BOLD = Regex("""<strong[^>]*>(.*?)</strong>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LINE = Regex("""(?<![\p{L}\d'’])(M[1-5]|[A-Z]{0,2}\d{1,3}[A-Z]?)(?![\p{L}\d])""")

    // "Venerdì 1 gennaio", "30 e 31 dicembre", "Friday 1 January": not tram 1
    private val DATE = Regex("""\b\d{1,2}[°º]?(?:\s+(?:e|and)\s+\d{1,2})?\s+(?:gennaio|febbraio|marzo|aprile|maggio|giugno|luglio|agosto|settembre|ottobre|novembre|dicembre|january|february|march|april|may|june|july|august|september|october|november|december)\b""", RegexOption.IGNORE_CASE)

    /**
     * The lines named at the start of a notice: in its bold lead-in when it has one, else its
     * first sentence ("Tram 4.", "Linee 2, 14, 19 e B16.", "Filobus 90/91.").
     */
    fun linesIn(lead: String): Set<String> = LINE.findAll(DATE.replace(lead, " ")).map { it.value.uppercase() }
        .filter { it.any(Char::isDigit) }.toSet()

    fun parse(json: String): AlertBoard? = try {
        val o = JSONObject(json)
        val html = o.optString("alert_text")
        var section: String? = null
        var emoji: String? = null
        var intro: String? = null
        var end = 0
        // Whether the last item was in a list, and whether something separates it from the next
        var lastListed = false
        var between = false
        val items = mutableListOf<AlertItem>()
        for (m in BLOCK.findAll(html)) {
            val inner = m.groupValues[2]
            val listed = m.groupValues[1].equals("li", true)
            val newList = listed && LIST.containsMatchIn(html.substring(end, m.range.first))
            end = m.range.last + 1
            // A paragraph that only wraps a list is handled through its items
            if (!listed && inner.contains("<li", true)) continue
            val text = GiroMilano.plain(inner).trim { it.isWhitespace() || it == '\u00a0' }
            if (text.isEmpty()) continue
            // "---" separates groups of items
            if (text.all { it == '-' || it.isWhitespace() || it == '\u00a0' }) { emoji = null; intro = null; between = true; continue }
            // ":: Metropolitane" heads the items that follow
            if (text.startsWith("::")) {
                section = text.removePrefix("::").trim().takeIf { it.isNotEmpty() }
                emoji = null
                intro = null
                between = true
                continue
            }
            val own = leadingEmoji(text)
            if (own != null) emoji = own
            val shown = if (own == null) "${emoji ?: DEFAULT_EMOJI} $text" else text
            // Without a bold lead-in, the first sentence names lines only if it starts with them
            // ("Tram 4.", "Linee 2 e 14.", not "Dopo l'1 sono in servizio…", after 1 am)
            val lead = boldLead(inner) ?: text.substringBefore(". ").takeIf { LEAD_START.containsMatchIn(it) } ?: ""
            val lines = linesIn(lead)
            if (newList) {
                // The paragraph right before a list introduces it, unless it's about a line itself
                val before = items.lastOrNull()
                if (!between && before != null && !lastListed && before.lines.isEmpty()) {
                    intro = before.text
                    items[items.lastIndex] = before.copy(intro = null, isIntro = true, closing = false)
                } else if (!lastListed) intro = null
            }
            // After the list, a paragraph with its own emoji or lines is about something else
            if (!listed && (own != null || lines.isNotEmpty())) intro = null
            items += AlertItem(shown, lines, section, text, intro, closing = !listed && intro != null)
            lastListed = listed
            between = false
        }
        AlertBoard(o.optLong("id"), GiroMilano.plain(o.optString("alert_title")), items.distinctBy { it.text }, html)
    } catch (e: Exception) {
        null
    }

    /**
     * The bold lead-in of an item, with its pieces joined when only "e", "and" or a comma
     * separate them ("<b>M1, M2</b> e <b>M3</b> sono chiuse" -> "M1, M2 e M3"), or null.
     */
    private fun boldLead(html: String): String? {
        val parts = BOLD.findAll(html).toList()
        if (parts.isEmpty()) return null
        val out = StringBuilder(GiroMilano.plain(parts[0].groupValues[1]))
        for (i in 1 until parts.size) {
            val between = GiroMilano.plain(html.substring(parts[i - 1].range.last + 1, parts[i].range.first)).trim()
            if (!CONNECTOR.matches(between)) break
            out.append(' ').append(between).append(' ').append(GiroMilano.plain(parts[i].groupValues[1]))
        }
        return out.toString()
    }

    private val LEAD_START = Regex("""^[^\p{L}\d]*(tram|bus|autobus|filobus|trolleybus|linea|linee|line|lines|metro|M[1-5]\b|[A-Z]{0,2}\d)""", RegexOption.IGNORE_CASE)

    private val CONNECTOR = Regex("""(?i)|,|e|ed|and|&|/""")

    /** For items with no emoji of their own or from a heading. */
    const val DEFAULT_EMOJI = "ℹ️"

    /** The emoji (with any variation selector) a text starts with, or null. */
    fun leadingEmoji(text: String): String? {
        if (text.isEmpty()) return null
        val cp = text.codePointAt(0)
        val symbol = Character.getType(cp) == Character.OTHER_SYMBOL.toInt() || cp >= 0x1F000
        if (!symbol) return null
        return text.takeWhile { !it.isLetterOrDigit() && !it.isWhitespace() && it != '\u00a0' }.takeIf { it.isNotEmpty() }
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
