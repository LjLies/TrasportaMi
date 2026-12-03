// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import android.content.Context
import io.github.ljlies.trasportami.BuildConfig
import io.github.ljlies.trasportami.realtime.AtmAlerts
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * A one-off survey, run from Diagnostics, to answer two questions about ATM's notices:
 *  1. Are GiroMilano's line notices (TrafficBulletins) the same as the articles listed on ATM's
 *     InfoTraffico pages? Every ATM bus and tram line is covered by asking ~60 stops, and each
 *     notice's title is looked up among the articles' titles (and the other way round).
 *  2. Does GiroMilano give English notices? A few stops with notices are asked again with
 *     ?lang=it and ?lang=en, also in the "pois/{code}" form some other projects use.
 * The result is a plain-text report for the user to share.
 */
object NoticeSurvey {
    const val INDEX_IT = "https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx"
    const val INDEX_EN = "https://www.atm.it/en/ViaggiaConNoi/InfoTraffico/Pages/default2.aspx"
    private const val STOPS = "/proxy.tpportal/api/tpPortal/geodata/pois/stops/%s"
    private const val POIS = "/proxy.tpportal/api/tpPortal/geodata/pois/%s"

    /**
     * Between GiroMilano requests: well below a burst, about the pace of the Nearby screen
     * refreshing a few stops, so the survey (~75 requests) takes about five minutes.
     */
    private const val PAUSE_MS = 4_000L

    /** Consecutive failures after which the survey stops, in case it's being throttled. */
    private const val MAX_FAILURES = 3

    data class Article(val title: String, val url: String, val lines: Set<String>)

    private val LINK = Regex("""<a\b[^>]*href="([^"]*InfoTraffico/Pag(?:ine|es)/[^"#]+\.aspx)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** The articles on an InfoTraffico list page. */
    fun parseIndex(html: String): List<Article> = LINK.findAll(html).mapNotNull { m ->
        val href = GiroMilano.decodeEntities(m.groupValues[1])
        if (href.substringAfterLast('/').startsWith("default", ignoreCase = true)) return@mapNotNull null
        val title = GiroMilano.plain(m.groupValues[2]).trim()
        if (title.isEmpty()) return@mapNotNull null
        val lines = if (':' in title) AtmAlerts.linesIn(title.substringBefore(':')) else emptySet()
        Article(title, if (href.startsWith("/")) "https://www.atm.it$href" else href, lines)
    }.distinctBy { it.url }.toList()

    /** Titles compared without case, accents, punctuation or spacing. */
    fun same(a: String, b: String): Boolean {
        val x = TransitDb.normalize(a)
        val y = TransitDb.normalize(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || (minOf(x.length, y.length) >= 12 && (x.contains(y) || y.contains(x))))
    }

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "TrasportaMi/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.SOURCE_URL})")
        if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) {
        null
    }

    private data class Notice(val line: String, val title: String, val body: String)

    private fun notices(json: String?): List<Notice>? = try {
        val lines = JSONObject(json ?: return null).optJSONArray("Lines") ?: return null
        (0 until lines.length()).flatMap { i ->
            val l = lines.getJSONObject(i)
            val code = l.optJSONObject("Line")?.optString("LineCode")?.trim().orEmpty()
            GiroMilano.bulletins(l.optJSONArray("TrafficBulletins")).map { Notice(code, it.title, it.body) }
        }.distinct()
    } catch (e: Exception) {
        null
    }

    private fun oneLine(s: String, max: Int = 90) = s.replace('\n', ' ').let { if (it.length > max) it.take(max - 1) + "…" else it }

    suspend fun run(context: Context, progress: (String) -> Unit): String {
        val out = StringBuilder()
        out.appendLine("TrasportaMi ${BuildConfig.VERSION_NAME} · notice survey · ${java.time.LocalDateTime.now().withNano(0)}")
        progress("InfoTraffico")
        val itHtml = withContext(Dispatchers.IO) { get(INDEX_IT) }
        val enHtml = withContext(Dispatchers.IO) { get(INDEX_EN) }
        val it = itHtml?.let { parseIndex(it) }.orEmpty()
        val en = enHtml?.let { parseIndex(it) }.orEmpty()
        out.appendLine("InfoTraffico list: ${if (itHtml == null) "unavailable" else "${it.size} articles"} (Italian), " +
            "${if (enHtml == null) "unavailable" else "${en.size}"} (English)")

        val gm = GiroMilano.get(context)
        val stops = withContext(Dispatchers.IO) { TransitDb.get(context).stopsCoveringSurfaceLines() }
        val found = mutableListOf<Pair<String, Notice>>()   // stop code, notice
        val asked = mutableSetOf<String>()                   // lines whose stops answered
        var failed = 0
        var answered = 0
        var inARow = 0
        var stopped = false
        for ((i, s) in stops.withIndex()) {
            progress("GiroMilano ${i + 1}/${stops.size}")
            val n = notices(gm.raw(STOPS.format(s.first)))
            if (n == null) {
                failed++
                if (++inARow >= MAX_FAILURES) { stopped = true; break }
            } else {
                inARow = 0
                answered++
                asked += s.second
                found += n.map { s.first to it }
            }
            delay(PAUSE_MS)
        }
        if (stopped) out.appendLine("Stopped after $MAX_FAILURES failures in a row (possibly throttled): results are partial, and the language test is skipped.")
        out.appendLine("GiroMilano: ${answered + failed} of ${stops.size} stops asked, $answered answered, ${asked.size} lines covered, " +
            "${found.size} notices (${found.map { it.second.title }.distinct().size} distinct titles)")
        if (answered == 0) out.appendLine("GiroMilano didn't answer: no comparison possible.")

        // 1. GiroMilano notices against the InfoTraffico list
        val distinct = found.groupBy { it.second.title }
        val matched = distinct.keys.filter { t -> it.any { same(it.title, t) } }
        out.appendLine()
        out.appendLine("== GiroMilano notices found in InfoTraffico: ${matched.size} of ${distinct.size}")
        for ((title, list) in distinct.toSortedMap()) {
            val mark = if (title in matched) "✓" else "✗"
            out.appendLine("$mark ${oneLine(title.ifEmpty { "(no title) " + list.first().second.body })}  [lines ${list.map { it.second.line }.distinct().sorted().joinToString(" ")}]")
        }

        // ...and the other way round, for the articles naming lines we could ask about
        val relevant = it.filter { a -> a.lines.any { it in asked } }
        val back = relevant.filter { a -> found.any { same(it.second.title, a.title) } }
        out.appendLine()
        out.appendLine("== InfoTraffico articles naming surveyed lines that GiroMilano also has: ${back.size} of ${relevant.size}")
        for (a in relevant) out.appendLine("${if (a in back) "✓" else "✗"} ${oneLine(a.title)}  [${a.lines.sorted().joinToString(" ")}]")
        val noLines = it.filter { it.lines.isEmpty() || it.lines.none { l -> l in asked } }
        out.appendLine()
        out.appendLine("== InfoTraffico articles naming no surveyed line (metro, general, other): ${noLines.size}")
        for (a in noLines) out.appendLine("· ${oneLine(a.title)}")

        // 2. Languages
        out.appendLine()
        out.appendLine("== Languages")
        val samples = if (stopped) emptyList() else found.map { it.first }.distinct().take(3)
        if (samples.isEmpty()) out.appendLine("No stop with notices to compare.")
        for (code in samples) {
            out.appendLine("Stop $code:")
            for ((label, path) in listOf(
                "stops/{code}" to STOPS.format(code),
                "stops/{code}?lang=it" to STOPS.format(code) + "?lang=it",
                "stops/{code}?lang=en" to STOPS.format(code) + "?lang=en",
                "pois/{code}?lang=it" to POIS.format(code) + "?lang=it",
                "pois/{code}?lang=en" to POIS.format(code) + "?lang=en",
            )) {
                progress("$label · $code")
                val text = gm.raw(path)
                val n = notices(text)
                out.appendLine("  $label: " + when {
                    text == null -> "no answer"
                    n == null -> "not the expected JSON: ${oneLine(text, 120)}"
                    n.isEmpty() -> "no notices"
                    else -> n.joinToString(" | ") { "${it.line}: ${oneLine(it.title, 60)} / ${oneLine(it.body, 80)}" }
                })
                delay(PAUSE_MS)
            }
        }
        progress("")
        return out.toString()
    }
}
