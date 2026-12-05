// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import io.github.ljlies.trasportami.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Requests ATM's GiroMilano stop endpoint, to see on a real phone which way works: Android's
 * standard HTTP stack, or the system WebView (Chromium, which the site's bot protection accepts
 * like any browser).
 */
object AtmProbe {
    const val URL_TEMPLATE = "https://giromilano.atm.it/proxy.tpportal/api/tpPortal/geodata/pois/stops/%s"

    data class Result(
        val status: Int?,
        val contentType: String?,
        val millis: Long,
        val stopName: String?,
        val lines: List<Pair<String, String>>,
        val excerpt: String,
        val error: String?,
    ) {
        val works: Boolean get() = status == 200 && stopName != null
    }

    const val SITE = "https://giromilano.atm.it/"
    const val PATH_TEMPLATE = "/proxy.tpportal/api/tpPortal/geodata/pois/stops/%s"

    /** Through the system WebView, from inside ATM's own page (how the site itself asks). */
    suspend fun runWebViewPage(context: android.content.Context, stopCode: String): Result {
        val started = System.currentTimeMillis()
        val text = WebViewFetcher.fetchFromPage(context, SITE, PATH_TEMPLATE.format(stopCode.trim()))
        val parsed = text?.let { parse(it) }
        return Result(
            status = if (parsed != null) 200 else null, contentType = null,
            millis = System.currentTimeMillis() - started,
            stopName = parsed?.first, lines = parsed?.second ?: emptyList(),
            excerpt = text?.take(400) ?: "", error = if (text == null) "no response" else null,
        )
    }

    /** Through the system WebView, opening the address directly. */
    suspend fun runWebView(context: android.content.Context, stopCode: String): Result {
        val started = System.currentTimeMillis()
        val text = WebViewFetcher.fetchText(context, URL_TEMPLATE.format(stopCode.trim()))
        val parsed = text?.let { parse(it) }
        return Result(
            status = if (parsed != null) 200 else null, contentType = null,
            millis = System.currentTimeMillis() - started,
            stopName = parsed?.first, lines = parsed?.second ?: emptyList(),
            excerpt = text?.take(400) ?: "", error = if (text == null) "timeout" else null,
        )
    }

    /** The metro status table on ATM's website (an ordinary request). */
    fun runMetro(): Result {
        val started = System.currentTimeMillis()
        return try {
            val conn = URL(io.github.ljlies.trasportami.realtime.MetroStatus.HOMEPAGE).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "TrasportaMi/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.SOURCE_URL})")
            val status = conn.responseCode
            val body = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            val home = io.github.ljlies.trasportami.realtime.AtmHomepage.parse(body)
            val report = home.metro
            Result(
                status, conn.contentType, System.currentTimeMillis() - started,
                report?.let { "Metro" },
                report?.lines.orEmpty().map { it.line to it.directions.joinToString { d -> d.text } } +
                    listOfNotNull(report?.message?.let { "" to it }) +
                    home.changes.map { (it.date ?: "") to it.title },
                if (report == null) body.take(400) else "", null,
            )
        } catch (e: Exception) {
            Result(null, null, System.currentTimeMillis() - started, null, emptyList(), "", e.toString())
        }
    }

    /** ATM's notice board (alert.atm.it, an ordinary request). */
    /** Trenord's news per corridor (and its list of lines), fresh. */
    fun runTrenord(cacheDir: java.io.File?): Result {
        val started = System.currentTimeMillis()
        val r = io.github.ljlies.trasportami.realtime.TrenordNews.fetch(0, cacheDir)
        val outcome = io.github.ljlies.trasportami.realtime.TrenordNews.lastOutcome
        return Result(
            outcome?.removePrefix("HTTP ")?.toIntOrNull(), "application/json", System.currentTimeMillis() - started,
            r?.let { "${it.corridorNames.size} corridors, ${it.lineCorridor.size} lines" },
            r?.notices.orEmpty().take(12).map { n ->
                (if (n.disruption) "L${n.level} " else if (n.strike) "✊ " else "") + n.lines.sortedBy(io.github.ljlies.trasportami.transit.TransitDb.Companion::lineOrder).take(4).joinToString(" ") to n.text.take(140)
            },
            "", if (r == null) outcome else null,
        )
    }

    fun runBoard(): Result {
        val started = System.currentTimeMillis()
        return try {
            val conn = URL(io.github.ljlies.trasportami.realtime.AtmAlerts.URL_IT).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", io.github.ljlies.trasportami.realtime.AtmHomepage.userAgent())
            val status = conn.responseCode
            val body = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            val board = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(body)
            Result(
                status, conn.contentType, System.currentTimeMillis() - started, board?.title,
                board?.items.orEmpty().map { (if (it.isParking) "P" else it.lines.joinToString(" ")) to it.text },
                if (board == null) body.take(400) else "", null,
            )
        } catch (e: Exception) {
            Result(null, null, System.currentTimeMillis() - started, null, emptyList(), "", e.toString())
        }
    }

    /** With Android's standard HTTP stack and an honest User-Agent. */
    fun run(stopCode: String): Result {
        val started = System.currentTimeMillis()
        return try {
            val conn = URL(URL_TEMPLATE.format(stopCode.trim())).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "TrasportaMi/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.SOURCE_URL})")
            val status = conn.responseCode
            val body = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            val parsed = parse(body)
            Result(status, conn.contentType, System.currentTimeMillis() - started, parsed?.first, parsed?.second ?: emptyList(),
                body.take(400), null)
        } catch (e: Exception) {
            Result(null, null, System.currentTimeMillis() - started, null, emptyList(), "", e.toString())
        }
    }

    /** Stop name and (line, waiting message) pairs from GiroMilano's JSON, or null. */
    fun parse(body: String): Pair<String, List<Pair<String, String>>>? = try {
        val o = JSONObject(body)
        val lines = o.optJSONArray("Lines")
        val out = mutableListOf<Pair<String, String>>()
        if (lines != null) for (i in 0 until lines.length()) {
            val l = lines.getJSONObject(i)
            val code = l.optJSONObject("Line")?.optString("LineCode") ?: "?"
            val dir = l.optString("Direction", "")
            val wait = if (l.isNull("WaitMessage")) "—" else l.optString("WaitMessage")
            out += "$code $dir".trim() to wait
        }
        o.optString("Description").takeIf { it.isNotEmpty() }?.let { it to out }
    } catch (e: Exception) {
        null
    }
}
