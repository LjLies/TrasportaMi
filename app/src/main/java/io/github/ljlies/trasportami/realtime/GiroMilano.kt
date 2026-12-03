// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A notice about a line. Either an article about a change to the service (GiroMilano's line
 * notices are InfoTraffico articles; [url] is the article's page, [body] may be empty until it's
 * fetched), or, with [board], a short notice from ATM's notice board (text in [body]).
 */
data class Bulletin(
    val title: String,
    val body: String,
    val url: String? = null,
    val board: Boolean = false,
    /** The article's English version, when GiroMilano's text links it. */
    val englishUrl: String? = null,
)

/** ATM's live waiting time for one line at a stop, with the line's current notices. */
data class AtmWait(
    val line: String,
    val direction: String,
    val minutes: Int?,
    val arriving: Boolean,
    val cancelled: Boolean,
    val bulletins: List<Bulletin> = emptyList(),
)

/**
 * Live waiting times from the service behind ATM's GiroMilano website. It only answers web
 * browsers, so the requests are made by the system WebView (Android's built-in Chromium) from
 * inside GiroMilano's own page, as the site's scripts do. One hidden WebView is kept while needed.
 */
class GiroMilano private constructor(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<String?>>()
    private val ids = AtomicInteger()
    private val parallel = Semaphore(4)
    private val cache = ConcurrentHashMap<String, Pair<Long, List<AtmWait>>>()
    private val releaseLater = Runnable { release() }

    /** Live waits at stop [code], or null if they can't be had right now. */
    suspend fun waits(code: String, maxAgeMs: Long = 20_000): List<AtmWait>? {
        cache[code]?.let { (t, w) -> if (System.currentTimeMillis() - t < maxAgeMs) return w }
        if (!ensureReady()) return null
        val text = parallel.withPermit { request(PATH.format(code)) } ?: return null
        val waits = parse(text) ?: return null
        cache[code] = System.currentTimeMillis() to waits
        return waits
    }

    /** Any GiroMilano API [path] (from the site's root), as text, or null. For Diagnostics. */
    suspend fun raw(path: String): String? {
        if (!ensureReady()) return null
        return parallel.withPermit { request(path) }
    }

    private suspend fun ensureReady(): Boolean {
        main.removeCallbacks(releaseLater)
        main.postDelayed(releaseLater, IDLE_MS)
        val d = synchronized(this) {
            ready?.takeUnless { it.isCompleted && !it.getCompleted() } ?: CompletableDeferred<Boolean>().also {
                ready = it
                main.post { load(it) }
            }
        }
        return withTimeoutOrNull(25_000) { d.await() } ?: false
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun load(d: CompletableDeferred<Boolean>) {
        web?.destroy()
        val w = WebView(context.applicationContext)
        w.settings.javaScriptEnabled = true
        w.addJavascriptInterface(object {
            @JavascriptInterface
            fun result(id: Int, text: String?) {
                pending.remove(id)?.complete(text)
            }
        }, "TrasportaMi")
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                d.complete(true)
            }
        }
        w.loadUrl(SITE)
        web = w
    }

    private suspend fun request(path: String): String? {
        val id = ids.incrementAndGet()
        val d = CompletableDeferred<String?>()
        pending[id] = d
        val js = "fetch(" + JSONObject.quote(path) + ", {headers: {'Accept': 'application/json'}})" +
            ".then(r => r.ok ? r.text() : null).then(t => TrasportaMi.result($id, t))" +
            ".catch(e => TrasportaMi.result($id, null))"
        main.post { web?.evaluateJavascript(js, null) ?: d.complete(null) }
        val text = withTimeoutOrNull(15_000) { d.await() }
        pending.remove(id)
        if (text == null) synchronized(this) { ready = null } // reload the page next time
        return text
    }

    /** Drops the WebView (after a while without requests). */
    fun release() {
        main.post {
            web?.destroy()
            web = null
            synchronized(this) { ready = null }
        }
    }

    companion object {
        const val SITE = "https://giromilano.atm.it/"
        const val PATH = "/proxy.tpportal/api/tpPortal/geodata/pois/stops/%s"
        private const val IDLE_MS = 3 * 60_000L

        @Volatile private var instance: GiroMilano? = null
        fun get(context: Context): GiroMilano = instance ?: synchronized(this) {
            instance ?: GiroMilano(context.applicationContext).also { instance = it }
        }

        private val ENGLISH_LINK = Regex("""<a\b[^>]*href="([^"]+)"[^>]*>\s*English(?:\s+version)?\s*</a>""", RegexOption.IGNORE_CASE)
        private val ENGLISH_LEAD = Regex("""^\s*English(?:\s+version)?\s+""")

        private val MINUTES = Regex("""^\s*(\d+)\s*min""", RegexOption.IGNORE_CASE)

        /** Notices still in force, as plain text (the body can carry HTML). */
        fun bulletins(a: org.json.JSONArray?, now: java.time.Instant = java.time.Instant.now()): List<Bulletin> {
            if (a == null) return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val b = a.optJSONObject(i) ?: return@mapNotNull null
                val expires = parseDate(b.optString("ExpirationDate"))
                if (expires != null && expires.isBefore(now)) return@mapNotNull null
                val title = plain(b.optString("Title"))
                val html = b.optString("Body")
                // The article's text, which may start with a link to its English version
                val english = ENGLISH_LINK.find(html)?.groupValues?.get(1)?.let { decodeEntities(it) }
                    ?.let { if (it.startsWith("/")) "https://www.atm.it$it" else it }?.replace(" ", "%20")
                val body = plain(html).replace(ENGLISH_LEAD, "")
                if (title.isEmpty() && body.isEmpty()) null else Bulletin(title, body, englishUrl = english)
            }.distinct()
        }

        /** ISO dates, with or without zone, or .NET's "/Date(1795969422000)/". */
        fun parseDate(s: String?): java.time.Instant? {
            if (s.isNullOrBlank() || s == "null") return null
            Regex("""/Date\((-?\d+)""").find(s)?.let { return java.time.Instant.ofEpochMilli(it.groupValues[1].toLong()) }
            return try {
                java.time.OffsetDateTime.parse(s).toInstant()
            } catch (e: Exception) {
                try {
                    java.time.LocalDateTime.parse(s).atZone(java.time.ZoneId.of("Europe/Rome")).toInstant()
                } catch (e: Exception) {
                    null
                }
            }
        }

        /** HTML to plain text, without leaning on Android (so it's testable anywhere). */
        fun plain(html: String?): String {
            if (html.isNullOrBlank() || html == "null") return ""
            return html.replace(Regex("(?i)<br\\s*/?>|</p>|</li>"), "\n")
                .replace(Regex("<[^>]+>"), "")
                .let { decodeEntities(it) }
                .lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
        }

        private val ENTITIES = mapOf(
            "nbsp" to " ", "amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">",
            "laquo" to "«", "raquo" to "»", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
            "ndash" to "–", "mdash" to "—", "hellip" to "…", "euro" to "€", "deg" to "°",
        )
        private val ACCENTS = mapOf("grave" to '\u0300', "acute" to '\u0301', "circ" to '\u0302', "uml" to '\u0308')

        /** Named (&egrave; &Egrave; &rsquo;…) and numeric (&#39; &#x1F6A6;) HTML entities. */
        fun decodeEntities(s: String): String = Regex("&(#x[0-9a-fA-F]+|#\\d+|[A-Za-z]+);").replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                ENTITIES.containsKey(e) -> ENTITIES[e]
                e.length > 1 && ACCENTS.keys.any { e.endsWith(it) && e.length == it.length + 1 } -> {
                    val mark = ACCENTS.entries.first { e.endsWith(it.key) }.value
                    java.text.Normalizer.normalize("${e[0]}$mark", java.text.Normalizer.Form.NFC)
                }
                else -> null
            } ?: m.value
        }

        /** Lines and waits from GiroMilano's stop JSON, or null if it isn't that. */
        fun parse(text: String): List<AtmWait>? = try {
            val o = JSONObject(text)
            val lines = o.optJSONArray("Lines") ?: return null
            (0 until lines.length()).map { i ->
                val l = lines.getJSONObject(i)
                val msg = if (l.isNull("WaitMessage")) "" else l.optString("WaitMessage").trim()
                AtmWait(
                    line = l.optJSONObject("Line")?.optString("LineCode")?.trim() ?: "",
                    direction = l.optString("Direction", "").trim(),
                    minutes = MINUTES.find(msg)?.groupValues?.get(1)?.toInt(),
                    arriving = msg.contains("arrivo", ignoreCase = true),
                    cancelled = msg.contains("soppress", ignoreCase = true),
                    bulletins = bulletins(l.optJSONArray("TrafficBulletins")),
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
