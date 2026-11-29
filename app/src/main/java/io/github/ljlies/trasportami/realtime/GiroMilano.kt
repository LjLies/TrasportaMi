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

/** ATM's live waiting time for one line at a stop. */
data class AtmWait(val line: String, val direction: String, val minutes: Int?, val arriving: Boolean, val cancelled: Boolean)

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

        private val MINUTES = Regex("""^\s*(\d+)\s*min""", RegexOption.IGNORE_CASE)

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
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
