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
    private const val BASE = "https://www.viaggiatreno.it/infomobilita/resteasy/viaggiatreno"

    // The service sits behind a CDN that turns away clients without a browser-like User-Agent
    private val USER_AGENT = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36 TrasportaMi/${BuildConfig.VERSION_NAME}"

    fun departures(stationCode: String, at: Date = Date()): List<TrainBoardEntry>? = try {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT'Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Rome") }
        val when_ = URLEncoder.encode(fmt.format(at), "UTF-8").replace("+", "%20")
        val conn = URL("$BASE/partenze/$stationCode/$when_").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", "application/json")
        if (conn.responseCode != 200) null
        else parse(conn.inputStream.bufferedReader().use { it.readText() })
    } catch (e: Exception) {
        null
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
