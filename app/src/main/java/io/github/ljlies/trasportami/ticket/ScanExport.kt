// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.content.Context
import android.content.Intent
import io.github.ljlies.trasportami.FileShare
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * The kept ticket scans, raw, as one JSON file to share from Diagnostics: for research on tickets
 * read by people who only have this app. Each scan is in UL Dumper's layout ([TicketDump.toUlDumperJson]),
 * plus "anomalies" when the decoding met something unexpected ([StibmTicket.anomalies]).
 * What's left out of a file (tickets, locations) stays in [TicketStore].
 */
object ScanExport {
    fun json(scans: List<TicketDump>, zone: ZoneId = ZoneId.systemDefault(), withLocation: Boolean = false): JSONObject {
        val app = FileShare.app
        return JSONObject()
            .put("app", app)
            // Which phones can read the counters, for one, depends on the phone
            .put("android", FileShare.android)
            .put("phone", FileShare.phone)
            .put("exportedAt", System.currentTimeMillis())
            .put("scans", JSONArray(scans.sortedBy { it.scannedAt }.map { scan ->
                scan.toUlDumperJson(app, zone, withLocation).also { o ->
                    val odd = if (StibmTicket.isStibm(scan)) StibmTicket(scan).anomalies else emptyList()
                    if (odd.isNotEmpty()) o.put("anomalies", JSONArray(odd))
                }
            }))
    }

    /**
     * Writes the file, without the tickets in [leftOut] (their [TicketDump.uidHex]), and returns a
     * share sheet for it, or null when there's nothing to export.
     */
    fun shareIntent(context: Context, withLocation: Boolean, leftOut: Set<String>): Intent? {
        val scans = TicketStore(context).all().filter { it.uidHex !in leftOut }
        if (scans.isEmpty()) return null
        return FileShare.file(context, "scans", "json", "application/json", json(scans, withLocation = withLocation).toString(1))
    }
}
