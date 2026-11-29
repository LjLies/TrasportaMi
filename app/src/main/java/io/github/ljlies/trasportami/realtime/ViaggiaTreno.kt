// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import io.github.ljlies.trasportami.BuildConfig
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A train leaving a station, from the live board. */
data class TrainBoardEntry(
    val number: String,
    val category: String,
    val destination: String,
    val scheduled: Instant,
    val delayMin: Int,
    val platform: String?,
    val cancelled: Boolean,
)

/**
 * Live departure boards from ViaggiaTreno (the RFI network's public information service, which
 * also covers Trenord and Ferrovienord stations), as used by its website.
 */
object ViaggiaTreno {
    private const val PATH = "www.viaggiatreno.it/infomobilita/resteasy/viaggiatreno"

    // The service sits behind a CDN that turns away clients without a browser-like User-Agent
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36 TrasportaMi/${BuildConfig.VERSION_NAME}"

    /** Ways of asking, tried in this order until one answers; the one that works is kept. */
    enum class Method { HTTPS, HTTP, WEBVIEW }

    data class Attempt(val method: Method, val status: Int?, val entries: List<TrainBoardEntry>?, val excerpt: String)

    @Volatile private var working: Method? = null
    @Volatile private var failedUntil = 0L

    fun url(method: Method, stationCode: String, at: Date = Date()): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT'Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Rome") }
        val when_ = URLEncoder.encode(fmt.format(at), "UTF-8").replace("+", "%20")
        val scheme = if (method == Method.HTTPS) "https" else "http"
        return "$scheme://$PATH/partenze/$stationCode/$when_"
    }

    /** One try with one [method]. */
    suspend fun attempt(context: android.content.Context, method: Method, stationCode: String): Attempt {
        val u = url(method, stationCode)
        if (method == Method.WEBVIEW) {
            val text = io.github.ljlies.trasportami.diag.WebViewFetcher.fetchText(context, u)
            return Attempt(method, null, text?.let { parse(it) }, text?.take(300) ?: "")
        }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val conn = URL(u).openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                Attempt(method, code, if (code == 200) parse(body) else null, body.take(300))
            } catch (e: Exception) {
                Attempt(method, null, null, e.toString())
            }
        }
    }

    /** Departures from [stationCode], or null if no way of asking works right now. */
    suspend fun departures(context: android.content.Context, stationCode: String): List<TrainBoardEntry>? {
        if (System.currentTimeMillis() < failedUntil) return null
        val order = listOfNotNull(working) + Method.entries.filter { it != working }
        for (m in order) {
            attempt(context, m, stationCode).entries?.let { working = m; return it }
        }
        // Nothing works: don't keep knocking for a while
        failedUntil = System.currentTimeMillis() + 5 * 60_000
        return null
    }

    fun parse(text: String): List<TrainBoardEntry>? = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val scheduled = o.optLong("orarioPartenza", 0).takeIf { it > 0 } ?: return@mapNotNull null
            fun str(k: String) = if (o.isNull(k)) null else o.optString(k).trim().takeIf { it.isNotEmpty() }
            TrainBoardEntry(
                number = o.optInt("numeroTreno").toString(),
                category = str("categoriaDescrizione") ?: str("categoria") ?: "",
                destination = str("destinazione") ?: "",
                scheduled = Instant.ofEpochMilli(scheduled),
                delayMin = o.optInt("ritardo", 0),
                platform = str("binarioEffettivoPartenzaDescrizione") ?: str("binarioProgrammatoPartenzaDescrizione"),
                cancelled = o.optInt("provvedimento", 0) == 1,
            )
        }
    } catch (e: Exception) {
        null
    }
}
