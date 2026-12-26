// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.content.Context
import android.content.Intent
import io.github.ljlies.trasportami.BuildConfig
import io.github.ljlies.trasportami.FileShare
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * Every kept ticket scan, raw, as one JSON file to share from Diagnostics: for research on tickets
 * read by people who only have this app. Each scan is in UL Dumper's layout ([TicketDump.toUlDumperJson]),
 * plus "anomalies" when the decoding met something unexpected ([StibmTicket.anomalies]).
 */
object ScanExport {
    fun json(scans: List<TicketDump>, zone: ZoneId = ZoneId.systemDefault(), withLocation: Boolean = false): JSONObject {
        val app = "TrasportaMi ${BuildConfig.VERSION_NAME}"
        return JSONObject()
            .put("app", app)
            .put("exportedAt", System.currentTimeMillis())
            .put("scans", JSONArray(scans.sortedBy { it.scannedAt }.map { scan ->
                scan.toUlDumperJson(app, zone, withLocation).also { o ->
                    val odd = if (StibmTicket.isStibm(scan)) StibmTicket(scan).anomalies else emptyList()
                    if (odd.isNotEmpty()) o.put("anomalies", JSONArray(odd))
                }
            }))
    }

    /** Writes the file and returns a share sheet for it, or null when there's nothing to export. */
    fun shareIntent(context: Context, withLocation: Boolean): Intent? {
        val scans = TicketStore(context).all()
        if (scans.isEmpty()) return null
        return FileShare.intent(context, "scans", "json", "application/json", json(scans, withLocation = withLocation).toString(1))
    }
}
