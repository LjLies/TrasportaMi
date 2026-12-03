// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import io.github.ljlies.trasportami.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

/**
 * A planned change to ATM's service, from the "Cambiamenti programmati al servizio" list on
 * ATM's homepage (InfoTraffico): strikes, diversions, works, extra services. ATM shortens long
 * titles ("…orari e dev..."); the page at [url] has the whole story.
 */
data class ServiceChange(val title: String, val date: String?, val url: String, val lines: Set<String>) {
    /** Stable key, to tell new changes from ones already seen. */
    val key: String get() = "change:$url"

    /** Strikes concern every line, whichever it names. */
    val isStrike: Boolean get() = title.contains("sciopero", ignoreCase = true)

    fun concerns(line: String): Boolean = isStrike || lines.any { it.equals(line, ignoreCase = true) }

    /** The title with its date, as ATM shows it. */
    val text: String get() = if (date == null) title else "$title ($date)"
}

/** What TrasportaMi reads from ATM's homepage: the metro status and the planned changes. */
data class AtmHomepageData(val metro: MetroReport?, val changes: List<ServiceChange>)

/**
 * ATM's homepage, fetched once for the metro status table and the list of planned service
 * changes. Plain request, identifying the app.
 */
object AtmHomepage {
    const val URL_IT = "https://www.atm.it/it/Pagine/default.aspx"
    private const val SITE = "https://www.atm.it"

    private val ITEM = Regex("""class="news-item"[^>]*>\s*<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val HREF = Regex("""href="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val DATE = Regex("""\s+-\s+(\d{1,2}/\d{1,2}(?:/\d{2,4})?)\s*$""")

    /**
     * The planned changes in the homepage [html]. Lines are taken from before the colon ("Tram
     * 1: deviazione", "Linee 4, 96, 97 e N25: …"); a title without one names no line.
     */
    fun parseChanges(html: String): List<ServiceChange> = ITEM.findAll(html).mapNotNull { m ->
        val href = HREF.find(m.groupValues[1])?.groupValues?.get(1)?.let { GiroMilano.plain(it) }?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val url = (if (href.startsWith("/")) SITE + href else href).replace(" ", "%20")
        val full = GiroMilano.plain(m.groupValues[2]).trim()
        if (full.isEmpty()) return@mapNotNull null
        val date = DATE.find(full)?.groupValues?.get(1)
        val title = DATE.replace(full, "").trim()
        val lines = if (':' in title) AtmAlerts.linesIn(title.substringBefore(':')) else emptySet()
        ServiceChange(title, date, url, lines)
    }.distinctBy { it.url }.toList()

    fun parse(html: String): AtmHomepageData = AtmHomepageData(MetroStatus.parseHomepage(html), parseChanges(html))

    @Volatile private var cached: Pair<Long, AtmHomepageData>? = null

    /** How the last fetch went ("HTTP 200", or the error), for Diagnostics. */
    @Volatile var lastOutcome: String? = null
        private set

    /** The homepage's data (cached for [maxAgeMs]), or null if the page can't be had. */
    fun fetch(maxAgeMs: Long = 120_000): AtmHomepageData? {
        cached?.let { (t, d) -> if (System.currentTimeMillis() - t < maxAgeMs) return d }
        return try {
            val conn = URL(URL_IT).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", userAgent())
            val code = conn.responseCode
            lastOutcome = "HTTP $code"
            if (code != 200) null
            else parse(conn.inputStream.bufferedReader().use { it.readText() }).also {
                if (it.metro == null && it.changes.isEmpty()) lastOutcome = "HTTP 200, but nothing recognisable on the page"
                cached = System.currentTimeMillis() to it
            }
        } catch (e: Exception) {
            lastOutcome = e.toString()
            null
        }
    }

    fun userAgent() = "TrasportaMi/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.SOURCE_URL})"
}
