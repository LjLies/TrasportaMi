// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * One of Trenord's news items about a corridor (a *direttrice*, such as "Treviglio-Milano-Varese",
 * which several lines share). Trenord marks each either as a notice ("info": works, timetable
 * changes, replacement buses, planned far ahead) or as the line's status, with a [level]: 0-1
 * running normally, 2 disrupted, 3 seriously disrupted.
 */
data class TrenordNotice(
    /** Stable key, to tell new items from ones already seen. */
    val key: String,
    /** The text, cleaned up, without the addresses (see [link]). */
    val text: String,
    /** Where the details are (usually a PDF with the trains concerned), if given. */
    val link: String?,
    val date: Instant?,
    val level: Int,
    /** A status, not a notice. */
    val status: Boolean,
    val corridors: Set<String>,
    /** The lines it's about: the ones it names, else every line of its corridors. */
    val lines: Set<String>,
) {
    /** A status saying the line isn't running normally. */
    val disruption: Boolean get() = status && level >= 2

    val severity: Severity get() = when {
        !disruption -> Severity.OK
        level >= 3 -> Severity.ALERT
        else -> Severity.WARN
    }

    val strike: Boolean get() = STRIKE.containsMatchIn(text)

    /** Trenord's headline, when the text starts with one ("CIRCOLAZIONE RALLENTATA PER LE LINEE…", "LINEA S4"). */
    val title: String? get() = headline?.first

    /** The text after the headline, or all of it. */
    val body: String get() = headline?.second ?: text

    /** An update's time comes on a line of its own ("AGGIORNAMENTO ORE 17:27"): it goes with the headline. */
    private val headline: Pair<String, String>? get() {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 2) return null
        val update = UPDATE.matches(lines[0]) && lines.size >= 3
        val title = if (update) lines[0] + " · " + lines[1] else lines[0]
        if (title.length > 200) return null
        return title to lines.drop(if (update) 2 else 1).joinToString("\n")
    }

    /**
     * The train numbers it names ("i treni R 2960 e 1917"), to match with departures: not the
     * years ("2026"), unless right after "treno" or a category, nor buses ("7728A").
     */
    val trains: Set<String> get() = TRAIN_NUMBER.findAll(text).filter { m ->
        m.value.toInt() !in 1990..2099 || TRAIN_BEFORE.containsMatchIn(text.substring(0, m.range.first))
    }.map { it.value }.toSet() + LISTED_TRAIN.findAll(text).map { it.groupValues[1] }

    private companion object {
        val STRIKE = Regex("""(?i)\bscioper""")
        val UPDATE = Regex("""(?i)aggiornamento( (delle )?ore \d{1,2}[:.]\d{2})?""")
        val TRAIN_NUMBER = Regex("""(?<![\d.,:/\p{L}])\d{4,5}(?![\d.,:/\p{L}])""")
        val TRAIN_BEFORE = Regex("""(?i)(\btren[oi]|\bRE?|\bS\d{1,2})\s+$""")
        /** Trains listed one per line, Ferrovienord's with 3 digits: "- 859 (MILANO CADORNA 16:32 - SARONNO 17:07) cancellato". */
        val LISTED_TRAIN = Regex("""(?m)^\s*-\s*(\d{3,5})\s*\(""")
    }
}

/** All of Trenord's news, and which corridor each line belongs to. */
data class TrenordReport(
    val notices: List<TrenordNotice>,
    /** Line ("S5", "RE5") -> corridor ("D027"). */
    val lineCorridor: Map<String, String>,
    /** Corridor -> Trenord's name for it. */
    val corridorNames: Map<String, String> = emptyMap(),
) {
    fun forLine(line: String): List<TrenordNotice> = notices.filter { line.uppercase() in it.lines }

    /** The line's status, when it isn't running normally: the worst, then the newest. */
    fun status(line: String): TrenordNotice? =
        forLine(line).filter { it.disruption }.maxWithOrNull(compareBy({ it.level }, { it.date }))

    /** The notices that name [train]. */
    fun forTrain(train: String): List<TrenordNotice> = notices.filter { train in it.trains }
}

/**
 * Trenord's news per corridor, as its website shows them on each line's page ("Stato della
 * linea", "Avvisi"): public JSON, in Italian only. Lines are matched to corridors with Trenord's
 * own list of lines.
 */
object TrenordNews {
    const val NEWS_URL = "https://www.trenord.it/mia/direttrici/"
    const val LINES_URL = "https://www.trenord.it/mia/linee/"
    /** The website's own page for the lines' news. */
    const val SITE_URL = "https://www.trenord.it/linee-e-orari/circolazione/le-nostre-linee/"

    /** Whether [short] is the name of a Trenord line ("S5", "R13", "RE5"): ATM uses none of these. */
    fun isLine(short: String): Boolean = Regex("""(?i)(S|R|RE)\d{1,2}""").matches(short)

    /** "RE_5" (Trenord's list) -> "RE5" (the timetables, and what people write). */
    fun lineName(code: String): String = code.replace("_", "").replace(" ", "").uppercase()

    fun parseLines(json: String): Map<String, String>? = try {
        val a = JSONArray(json)
        (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optInt("trash", 0) == 0 && it.optString("code").isNotBlank() && it.optString("direttrice").isNotBlank() }
            .associate { lineName(it.getString("code")) to it.getString("direttrice") }
    } catch (e: Exception) {
        null
    }

    fun parse(json: String, lineCorridor: Map<String, String>): TrenordReport? = try {
        val a = JSONArray(json)
        val byCorridor = lineCorridor.entries.groupBy({ it.value }, { it.key })
        val known = lineCorridor.keys
        val names = HashMap<String, String>()
        // The same item is often on several corridors (a strike, a timetable change): one item
        val items = LinkedHashMap<String, TrenordNotice>()
        for (i in 0 until a.length()) {
            val d = a.getJSONObject(i)
            val corridor = d.optString("nome").takeIf { it.isNotBlank() } ?: continue
            names[corridor] = clean(d.optString("descrizione"))
            val news = d.optJSONArray("news") ?: continue
            for (j in 0 until news.length()) {
                val n = news.getJSONObject(j)
                val raw = n.optString("description").takeIf { it.isNotBlank() } ?: continue
                val date = n.optString("date").let { s -> try { Instant.parse(s) } catch (e: Exception) { null } }
                val key = "trenord:" + "$date\n$raw".hashCode().toUInt().toString(16)
                val prev = items[key]
                if (prev != null) {
                    items[key] = prev.copy(corridors = prev.corridors + corridor)
                    continue
                }
                val (text, link) = text(raw)
                val notice = TrenordNotice(
                    key, text, link, date, n.optInt("severity_code", 1),
                    status = n.optString("severity_description") != "info",
                    corridors = setOf(corridor), lines = linesIn(text, known),
                )
                // A status at level 0-1 is what Trenord's site shows under "Circolazione
                // regolare": nothing to tell (it has been used for advertising, on every line).
                // Notices proper are "info".
                if (notice.status && notice.level <= 1 && !notice.strike) continue
                items[key] = notice
            }
        }
        // Not naming any line: about the lines of its corridors that call at both ends of the
        // section it names ("tra Milano Bovisa e Milano Cadorna"), or else all of them
        val notices = items.values.map { n ->
            if (n.lines.isNotEmpty()) return@map n
            val all = n.corridors.flatMap { byCorridor[it].orEmpty() }.toSet()
            n.copy(lines = section(n.text)?.let { all intersect it }?.takeIf { it.isNotEmpty() } ?: all)
        }.sortedWith(compareByDescending<TrenordNotice> { it.disruption }.thenByDescending { it.level }.thenByDescending { it.date })
        TrenordReport(notices, lineCorridor, names)
    } catch (e: Exception) {
        null
    }

    /**
     * The lines at a train station, by its name as Trenord writes it ("MILANO BOVISA"), or null
     * if it isn't known: from the timetables (set by the app; tests set their own).
     */
    @Volatile var stationLines: ((String) -> Set<String>?)? = null

    private val SECTION = Regex("""(?i)\btra (?:le stazioni di )?([\p{L}'’. -]+?) e ([\p{L}'’. -]+)""")

    /**
     * The lines calling at both stations of the section [text] names, or null if it names none
     * the timetables know. The second name runs on ("Milano Cadorna per un guasto"): shortened
     * word by word until it's a station.
     */
    fun section(text: String): Set<String>? {
        val lookup = stationLines ?: return null
        val m = SECTION.find(text) ?: return null
        fun resolve(name: String): Set<String>? {
            var words = name.trim().split(Regex("""\s+"""))
            while (words.isNotEmpty()) {
                lookup(words.joinToString(" "))?.let { return it }
                words = words.dropLast(1)
            }
            return null
        }
        val a = resolve(m.groupValues[1]) ?: return null
        val b = resolve(m.groupValues[2]) ?: return null
        return a intersect b
    }

    private val LINE = Regex("""(?<![\p{L}\d])(RE|S|R)\s?(\d{1,2})(?![\p{L}\d])""")

    /** The lines [text] names, among the [known] ones ("treni S11", not "treni R 2960"). */
    fun linesIn(text: String, known: Set<String>): Set<String> =
        LINE.findAll(text).map { it.groupValues[1] + it.groupValues[2] }.filter { it in known }.toSet()

    private val URL_RE = Regex("""https?://[^\s()<>"]+""")
    private val INTRO = Regex(
        """(?iu)[,;]?[ \t]*(per maggiori info(rmazioni)?[ \t]*,?[ \t]*(consulta(re)? (il seguente|l')[ \t]*avviso|clicca qui)?""" +
            """|scopri di più|clicca qui|al seguente link|consulta(re)? (il seguente|l')[ \t]*avviso)[ \t]*:?[ \t]*(?=\(?https?://)""",
    )
    private val TRACKING = Regex("""[?&](_gl|_ga|utm_[a-z]+)=.*$""")

    /**
     * Trenord's text for reading: Windows-1252 punctuation decoded (its apostrophes arrive as
     * U+0092), addresses taken out (the first is kept as the link), the formulas of politeness
     * at the start dropped ("Si informa la Gentile Clientela che dal…" -> "Dal…").
     */
    fun text(raw: String): Pair<String, String?> {
        var t = clean(raw)
        // "address (same address?tracking)": once is enough
        t = Regex("""(\S+)\s*\((https?://[^)\s]+)\)""").replace(t) { m ->
            val shown = m.groupValues[1].removeSuffix(":")
            val target = m.groupValues[2]
            if (target.substringAfter("://").startsWith(shown.substringAfter("://").substringBefore('?'))) target
            else m.value
        }
        // What only introduces the address goes with it ("Per maggiori informazioni, consultare
        // il seguente avviso: https://…"): the address becomes a link of its own
        t = INTRO.replace(t, "")
        // A pointer to Trenord's own app and website for following the trains
        t = Regex("""(?i)info sull.andamento de[il] tren[oi] in app[^\n]*""").replace(t, "")
        val link = URL_RE.find(t)?.value?.let { TRACKING.replace(it, "") }?.trimEnd('.', ',', ';')
        t = URL_RE.replace(t, "")
            .replace(Regex("""\(\s*\)"""), "")
            .replace(Regex("""[ \t]+"""), " ")
            .replace(Regex(""" *\n[\s\n]*"""), "\n")
            .trim()
        t = Regex("""^(?i)(gentil[ei] client[ei]|gentile clientela)\s*,?\s*""").replace(t, "")
        t = Regex("""^(?i)si (informa|avvisa|comunica) (la )?gentile clientela( che)?\s*,?\s*""").replace(t, "")
        // A colon stays when the link follows it ("Sono previste:"), as in Trenord's text
        t = t.replaceFirstChar { it.uppercase() }.trimEnd(' ', ',', ';').let { if (link == null) it.trimEnd(':') else it }
        if (t.isNotEmpty() && t.last().isLetterOrDigit()) t += "."
        return t to link
    }

    /** Decodes the C1 controls Trenord sends for Windows-1252 punctuation (’ “ ” –). */
    fun clean(s: String): String {
        if (s.none { it in '\u0080'..'\u009f' }) return s.trim()
        val cp1252 = java.nio.charset.Charset.forName("windows-1252")
        return buildString {
            for (c in s) append(if (c in '\u0080'..'\u009f') String(byteArrayOf(c.code.toByte()), cp1252) else c)
        }.trim()
    }

    /**
     * Whether a notice is about the Milan area: some of its lines call at a Milan station
     * ([milanLines], from the timetables), not only in, say, the Valtellina.
     */
    fun inMilanArea(n: TrenordNotice, milanLines: Set<String>): Boolean = n.lines.any { it in milanLines }

    @Volatile private var cached: Pair<Long, TrenordReport>? = null
    @Volatile private var linesCached: Pair<Long, Map<String, String>>? = null

    /** How the last fetch went ("HTTP 200", or the error), for Diagnostics. */
    @Volatile var lastOutcome: String? = null
        private set

    /**
     * Trenord's news (cached for [maxAgeMs]), or null if they can't be had. The list of lines
     * changes once a year or so: it's kept for a day, in [cacheDir] if given.
     */
    fun fetch(maxAgeMs: Long = 120_000, cacheDir: File? = null): TrenordReport? {
        cached?.let { (t, r) -> if (System.currentTimeMillis() - t < maxAgeMs) return r }
        val lines = lines(cacheDir) ?: return null
        val body = get(NEWS_URL) ?: return null
        return parse(body, lines).also {
            if (it == null) lastOutcome = "HTTP 200, but not the expected JSON"
            else cached = System.currentTimeMillis() to it
        }
    }

    private const val DAY = 24 * 3_600_000L

    private fun lines(cacheDir: File?): Map<String, String>? {
        val now = System.currentTimeMillis()
        linesCached?.let { (t, m) -> if (now - t < DAY) return m }
        val file = cacheDir?.let { File(it, "trenord_lines.json") }
        if (file != null && file.exists() && now - file.lastModified() < DAY) {
            parseLines(file.readText())?.takeIf { it.isNotEmpty() }?.let { linesCached = file.lastModified() to it; return it }
        }
        val body = get(LINES_URL)
        val parsed = body?.let { parseLines(it) }?.takeIf { it.isNotEmpty() }
        if (parsed != null) {
            linesCached = now to parsed
            try { file?.writeText(body) } catch (_: Exception) {}
            return parsed
        }
        // An old list is better than none
        return file?.takeIf { it.exists() }?.let { parseLines(it.readText()) }
    }

    private fun get(url: String): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", AtmHomepage.userAgent())
        val code = conn.responseCode
        lastOutcome = "HTTP $code"
        if (code != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        lastOutcome = e.toString()
        null
    }
}
