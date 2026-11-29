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

/** A service notice ATM attaches to a line (diversions, strikes, works…). */
data class Bulletin(val title: String, val body: String)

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

    private var metro: Pair<Long, List<MetroLine>>? = null

    /** Whether a plain request gets the metro status (null: not tried yet). */
    @Volatile private var plainMetro: Boolean? = null

    /**
     * The metro lines' status, or null if it can't be had right now. Tries an ordinary request
     * first, and the WebView only if that's turned away.
     */
    suspend fun metroStatus(maxAgeMs: Long = 60_000): List<MetroLine>? {
        metro?.let { (t, m) -> if (System.currentTimeMillis() - t < maxAgeMs) return m }
        if (plainMetro != false) {
            val plain = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { plainGet(MetroStatus.PATH) }
                ?.let { MetroStatus.parse(it) }?.takeIf { it.isNotEmpty() }
            plainMetro = plain != null
            if (plain != null) {
                metro = System.currentTimeMillis() to plain
                return plain
            }
        }
        if (!ensureReady()) return null
        val text = parallel.withPermit { request(MetroStatus.PATH) } ?: return null
        val lines = MetroStatus.parse(text)?.takeIf { it.isNotEmpty() } ?: return null
        metro = System.currentTimeMillis() to lines
        return lines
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

    private fun plainGet(path: String): String? = try {
        val conn = java.net.URL("https://giromilano.atm.it$path").openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "TrasportaMi/${io.github.ljlies.trasportami.BuildConfig.VERSION_NAME} (Android; ${io.github.ljlies.trasportami.BuildConfig.SOURCE_URL})")
        if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) {
        null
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

        private val MINUTES = Regex("""^\s*(\d+)\s*min""", RegexOption.IGNORE_CASE)

        /** Notices still in force, as plain text (the body can carry HTML). */
        fun bulletins(a: org.json.JSONArray?, now: java.time.Instant = java.time.Instant.now()): List<Bulletin> {
            if (a == null) return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val b = a.optJSONObject(i) ?: return@mapNotNull null
                val expires = parseDate(b.optString("ExpirationDate"))
                if (expires != null && expires.isBefore(now)) return@mapNotNull null
                val title = plain(b.optString("Title"))
                val body = plain(b.optString("Body"))
                if (title.isEmpty() && body.isEmpty()) null else Bulletin(title, body)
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
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&egrave;", "è").replace("&agrave;", "à")
                .replace("&ograve;", "ò").replace("&ugrave;", "ù").replace("&igrave;", "ì").replace("&eacute;", "é")
                .lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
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
