// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.time.Instant

/** The last scans of each ticket, kept on the phone only (they help date journeys). */
class TicketStore(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "scans.json"))

    fun all(): List<TicketDump> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { TicketDump.fromJson(a.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun add(dump: TicketDump) {
        val list = (all() + dump).sortedBy { it.scannedAt }
        // Keep the last 20 scans per ticket and 200 overall
        val kept = list.groupBy { it.uidHex }.values.flatMap { it.takeLast(20) }.sortedBy { it.scannedAt }.takeLast(200)
        file.writeText(JSONArray(kept.map { it.toJson() }).toString())
    }

    fun latest(): TicketDump? = all().maxByOrNull { it.scannedAt }

    fun clear() {
        file.delete()
    }

    /** Forgets all scans of the ticket [uidHex], returning them (for [restore]). */
    fun remove(uidHex: String): List<TicketDump> {
        val (gone, kept) = all().partition { it.uidHex == uidHex }
        file.writeText(JSONArray(kept.map { it.toJson() }).toString())
        return gone
    }

    /** Puts back scans taken out by [remove]. */
    fun restore(dumps: List<TicketDump>) {
        val list = (all() + dumps).distinctBy { it.uidHex to it.scannedAt }.sortedBy { it.scannedAt }
        file.writeText(JSONArray(list.map { it.toJson() }).toString())
    }

    /** Dates [ticket]'s last journey using earlier scans of the same ticket. */
    fun journeyTimes(ticket: StibmTicket, validityMinutes: Int, history: List<TicketDump> = all()): JourneyTimes? {
        if (ticket.lastTap == null) return null
        val sameTicket = history.filter { it.uidHex == ticket.dump.uidHex && it.scannedAt <= ticket.dump.scannedAt }
            .map { StibmTicket(it) }
        val withJourney = sameTicket.filter { JourneyClock.sameJourney(it, ticket) }
        val firstWith = (withJourney.map { it.dump.scannedAt } + ticket.dump.scannedAt).min()
        val lastWithout = sameTicket.filter { it.dump.scannedAt < firstWith && !JourneyClock.sameJourney(it, ticket) }
            .maxOfOrNull { it.dump.scannedAt }
        return JourneyClock.resolve(
            ticket, validityMinutes,
            firstSeenWith = Instant.ofEpochMilli(firstWith),
            lastSeenWithout = lastWithout?.let { Instant.ofEpochMilli(it) },
        )
    }
}
