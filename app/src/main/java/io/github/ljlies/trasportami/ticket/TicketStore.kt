// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.time.Instant

/**
 * The scans of each ticket, kept on the phone only. They help date journeys, and they are the
 * raw data Diagnostics can export: every distinct state of a ticket is kept, while repeated scans
 * of an unchanged ticket only keep the first and the last (all that dating needs).
 */
class TicketStore(private val file: File) {
    companion object {
        const val PER_TICKET = 100
        const val OVERALL = 1000

        /** Left out of backups by name, in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "scans.json"
    }

    constructor(context: Context) : this(File(context.filesDir, FILE))

    fun all(): List<TicketDump> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { TicketDump.fromJson(a.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun add(dump: TicketDump) {
        val list = (all() + dump).sortedBy { it.scannedAt }
        val kept = list.groupBy { it.uidHex }.values.flatMap { prune(it).takeLast(PER_TICKET) }
            .sortedBy { it.scannedAt }.takeLast(OVERALL)
        file.writeText(JSONArray(kept.map { it.toJson() }).toString())
    }

    /** The last scan of a STIBM ticket (other tags are kept for the record, not shown). */
    fun latest(): TicketDump? = all().filter { StibmTicket.isStibm(it) }.maxByOrNull { it.scannedAt }

    /** Drops the scans in the middle of a run of identical ones ([scans] of one ticket, in time order). */
    private fun prune(scans: List<TicketDump>): List<TicketDump> = scans.filterIndexed { i, d ->
        i == 0 || i == scans.lastIndex || !d.sameContent(scans[i - 1]) || !d.sameContent(scans[i + 1])
    }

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
