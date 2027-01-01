// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

/*
 * Milan (STIBM) paper tickets on MIFARE Ultralight EV1 (MF0UL21), as sold and reloaded at the
 * machines. Layout reverse engineered from before/after dumps of purchases, tap-ins and
 * tap-outs (also documented in the "milan-ultralight" branch of LjLies/metrodroid). Partly
 * decoded.
 *
 *   0-1    UID; printed on the ticket as "01-" + UID bytes reversed, in decimal
 *   4      86 08 00 00 on every sample: used for detection (page 5 all zero)
 *   6-9    authentication codes (never used or shown here)
 *   10-16  product slot 1   } the last two products loaded: a top-up overwrites the older one
 *   17-23  product slot 2   } (ATM machines also clear a used one). They aren't the rides
 *                             left: a ticket can hold three rides in two slots (counter 0)
 *            bits 0-23     38 07 12 (network)
 *            bits 24-31    03 on every sample so far (all Mi1-Mi3 tickets): product type?
 *            bits 56-67    day number: days since 25 Aug 2022 when loaded on a ticket with
 *                          nothing left on it, otherwise the previous one + 1 (the ticket's
 *                          "base day", which tap records count from)
 *            bits 94-104   validity start, the day it was really loaded: 0x7f2 - (day - bits 56-67),
 *                          as in tap records
 *            bits 105-115  validity end, the same way: 4 years less a day later on every sample.
 *                          Both match what a validator showed
 *            bits 128-143  sale point / machine
 *   24-28  area A   } tap records; the reader picks the area. Current records use 3 pages:
 *   30-34  area B   }   bits 0-10  0x7f2 - (day of the journey's first tap-in - base day),
 *                       i.e. the journey's date (a top-up adds one to both, and copies the
 *                       latest record over the older one so it stays dated), 11-21 time of
 *                       this tap (minutes),
 *                       37 set on a tap-in again within the journey, 38-39 1 = the journey's
 *                       first tap-in, 2 = any later validation, 57-67 ATM's station number
 *                       (the one the old RicaricaMi card used; consecutive along M5 from
 *                       0x3b1 Bignami), 68-71 always 0001, 72-82 time of the journey's first
 *                       tap-in (minutes)
 *                     Bus/tram validations use up to 5 pages. Bits 0-21 and 37-39 as
 *                       above, 54 bus (1) or tram (0), 55-67 vehicle number, 68-81 line of
 *                       this validation,
 *                       104-114 likely first validation time.
 *   29, 35 flags for areas A and B
 *
 * Counter 0 = (loads << 16) + (0xffff - products not yet used); the purchase is the first load.
 */

const val AREA_PAGES = 5
const val SLOT_PAGES = 7

class ProductSlot(val slot: Int, val raw: ByteArray, private val scannedAt: Long = 0) {
    val productCode: Int get() = raw[3].toInt() and 0xff
    val salePoint: Int get() = raw.bits(128, 16)
    val issueCounter: Int get() = raw.bits(56, 12)

    /** Days of validity after the first; 11 bits, so the difference holds even if the end wraps. */
    private val validityDays: Int get() = (raw.bits(94, 11) - raw.bits(105, 11)) and 0x7ff

    /**
     * The day this was loaded; null if there are no dates, or they don't make sense together or
     * with the scan. Not [issueCounter] alone, which is right only for a ticket that was empty:
     * two top-ups on one day have different ones.
     */
    val loadedOn: java.time.LocalDate?
        get() = StibmTicket.DAY_ZERO.plusDays((issueCounter + StibmTicket.JOURNEY_TODAY - raw.bits(94, 11)).toLong())
            .takeIf { validityDays in 1..MAX_VALIDITY_DAYS && !raw.copyOfRange(12, 16).isAllZero() }
            ?.takeIf { scannedAt <= 0 || !it.isAfter(java.time.Instant.ofEpochMilli(scannedAt).atZone(MILAN).toLocalDate()) }

    /** The last day it can be used. */
    val validUntil: java.time.LocalDate? get() = loadedOn?.plusDays(validityDays.toLong())

    private companion object {
        /** Every sample has 1460 (4 years less a day); much more than that is a misreading. */
        const val MAX_VALIDITY_DAYS = 5 * 366
    }
}

/** [IN]: the journey's first tap-in (a ride is used); [OUT]: a tap-out; [REENTRY]: tapping in again within the journey. */
enum class TapType { IN, OUT, REENTRY, OTHER }

class TapRecord(val area: Char, val raw: ByteArray, val flag: Int) {
    /** Even a first tram validation with an empty fifth page uses the fourth page. */
    val isSurface: Boolean get() = !raw.copyOfRange(13, 20).isAllZero()

    /** Metro/train records use the first 3 pages (and a flag in the fourth). */
    val isDecodable: Boolean get() = !raw.isAllZero() && (isSurface || (raw[12].toInt() and 0x0f) == 0)

    /**
     * A flag in the fourth page (0x20 in its first byte), seen on records written after tapping
     * in again within the same journey. Meaning not known yet.
     */
    val page4Flag: Int get() = raw[12].toInt() and 0xff

    val journeyNumber: Int get() = raw.bits(0, 11)
    val minuteOfDay: Int get() = raw.bits(11, 11)
    val type: TapType
        get() = when (raw.bits(38, 2)) {
            1 -> TapType.IN
            2 -> if (raw.bits(37, 1) == 1) TapType.REENTRY else TapType.OUT
            else -> TapType.OTHER
        }
    /** ATM's station number (11 bits at 57-67); meaningless on a bus/tram validation. */
    val stationCode: Int get() = raw.bits(57, 11)

    /**
     * Every validation of a bus/tram journey carries its start at 104-114 (the validators
     * show the same start). Bits 117-127 are not a time.
     */
    val journeyStartMinute: Int
        get() = when {
            !isSurface -> raw.bits(72, 11)
            type == TapType.IN -> minuteOfDay
            else -> raw.bits(104, 11)
        }

    /**
     * The line of this bus/tram validation (bits 68-81): after a change it is the new line.
     * The two bits before it belong to [vehicle], so reading from bit 66 gave nonsense for cars
     * whose number has them set.
     */
    val line: Int? get() = if (isSurface) raw.bits(68, 14) else null

    /**
     * The tram or bus fleet number (bits 55-67, at least 13 bits: it reads the 7700-series
     * Tramlink cars too). Checked against the numbers on trams and on a bus.
     */
    val vehicle: Int? get() = if (isSurface) raw.bits(55, 13) else null

    /**
     * Bit 54 of a bus/tram validation: set on every bus seen and on no tram. Likely, not
     * certain, which is harmless: it only picks the word and icon.
     */
    val isBus: Boolean get() = isSurface && raw.bits(54, 1) == 1

    /**
     * Whether [line] is a bus line by its number, where that's clear: Milan's tram lines are
     * below 30 and bus lines (trolleybuses included) 40 and up. Null in between, or without a
     * line.
     */
    val busByLine: Boolean?
        get() = line?.let { when { it >= 40 -> true; it < 30 -> false; else -> null } }

    /** Minutes from the journey's first tap-in to this tap (journeys can cross midnight). */
    val minutesIntoJourney: Int get() = ((minuteOfDay - journeyStartMinute) % 1440 + 1440) % 1440
}

class StibmTicket(val dump: TicketDump) {
    /** Number printed on the ticket, after "01-". */
    val printedNumber: String
        get() {
            var v = 0L
            for (b in dump.uid.reversedArray()) v = (v shl 8) or (b.toLong() and 0xff)
            return v.toString()
        }

    val products: List<ProductSlot> = listOf(
        ProductSlot(1, dump.range(10, SLOT_PAGES), dump.scannedAt),
        ProductSlot(2, dump.range(17, SLOT_PAGES), dump.scannedAt),
    ).filter { !it.raw.isAllZero() }

    /**
     * Whether [product] is known to have no rides left: none are left at all, or a later top-up
     * started the numbering afresh, which only happens on an empty ticket. False when it can't
     * be told.
     */
    fun isUsedUp(product: ProductSlot): Boolean =
        unusedRides == 0 || products.any { it.issueCounter > product.issueCounter + 1 }

    val taps: List<TapRecord> = listOf(
        TapRecord('A', dump.range(24, AREA_PAGES), flagOf(29)),
        TapRecord('B', dump.range(30, AREA_PAGES), flagOf(35)),
    ).filter { it.isDecodable }

    private fun flagOf(page: Int): Int = dump.page(page).let { (it[3].toInt() and 0xff) }

    /**
     * The latest tap: the one whose time of day came most recently before the scan (journey
     * numbers don't keep growing: a later journey can have a lower one); of two copies of
     * it, the one a top-up rewrote (one higher). Without a scan time, the furthest into the
     * latest-starting journey.
     */
    val lastTap: TapRecord?
        get() {
            if (dump.scannedAt <= 0) return taps.maxWithOrNull(compareBy({ it.journeyNumber }, { it.minutesIntoJourney }))
            val scan = java.time.Instant.ofEpochMilli(dump.scannedAt).atZone(MILAN)
            val scanMinute = scan.hour * 60 + scan.minute
            return taps.minWithOrNull(compareBy({ ((scanMinute - it.minuteOfDay) % 1440 + 1440) % 1440 }, { -it.journeyNumber }))
        }

    /**
     * The day tap records count from: the newest product's day number (see the layout
     * above). A top-up that continues the numbering (+1) rewrites the last record to match;
     * one that starts afresh from the date doesn't, so while that newest product is unused the
     * records still count from the older one. Null when that can't be told (no counters).
     */
    val baseDay: Int?
        get() {
            val sorted = products.map { it.issueCounter }.sorted()
            val newest = sorted.lastOrNull() ?: return null
            val older = sorted.getOrNull(sorted.size - 2) ?: return newest
            if (newest == older + 1) return newest
            val unused = unusedRides ?: return null
            return if (unused >= 1) older else newest
        }

    /**
     * The date of [tap]'s journey (of its first tap-in), from the base day. Two
     * journeys made on one day counted from the newest product even with rides in reserve.
     * Null without products or if it falls after the scan.
     */
    fun journeyDate(tap: TapRecord): java.time.LocalDate? {
        val base = baseDay ?: return null
        var day = base + JOURNEY_TODAY - tap.journeyNumber
        if (dump.scannedAt > 0) {
            val scanDay = java.time.temporal.ChronoUnit.DAYS.between(DAY_ZERO, java.time.Instant.ofEpochMilli(dump.scannedAt).atZone(MILAN).toLocalDate()).toInt()
            // Journey numbers are 11 bits
            while (day > scanDay + 1) day -= 2048
            if (day > scanDay) return null
        }
        return DAY_ZERO.plusDays(day.toLong())
    }

    /**
     * Things in the decoding that contradict what we expect, for the Diagnostics export (not
     * shown on the ticket): so far, a bus/tram bit (54) that disagrees with the line number.
     */
    val anomalies: List<String>
        get() = taps.mapNotNull { t ->
            val byLine = t.busByLine ?: return@mapNotNull null
            if (byLine == t.isBus) null
            else "area ${t.area}: bit 54 says ${if (t.isBus) "bus" else "tram"}, line ${t.line} is usually a ${if (byLine) "bus" else "tram"}"
        }

    /** Taps of the latest journey, in order. */
    val lastJourneyTaps: List<TapRecord>
        get() {
            val last = lastTap ?: return emptyList()
            return taps.filter { it.journeyStartMinute == last.journeyStartMinute && it.journeyNumber == last.journeyNumber }
                .sortedBy { it.minutesIntoJourney }
                .ifEmpty { listOf(last) }
        }

    /**
     * Times products were loaded, from counter 0: the purchase counts, so a ticket never
     * topped up reads 1. Null if unreadable.
     */
    val loads: Int? get() = dump.counters.getOrNull(0)?.let { it ushr 16 }

    /** Times topped up after the purchase; null if unreadable. */
    val topUps: Int? get() = loads?.let { (it - 1).coerceAtLeast(0) }

    /** Products (rides) loaded and not yet started, from counter 0; null if unreadable. */
    val unusedRides: Int?
        get() {
            val c = dump.counters.getOrNull(0) ?: return null
            val n = 0xffff - (c and 0xffff)
            return n.takeIf { it in 0..50 }
        }

    companion object {
        /** Day number 0. */
        val DAY_ZERO: java.time.LocalDate = java.time.LocalDate.of(2022, 8, 25)

        /** The journey number of a journey started on the base day. */
        const val JOURNEY_TODAY = 0x7f2

        /** True for a STIBM paper ticket: page 4 is 86 08 00 00 and page 5 empty on every sample. */
        fun isStibm(dump: TicketDump): Boolean =
            dump.pages.size >= 36 &&
                dump.page(4).contentEquals(byteArrayOf(0x86.toByte(), 0x08, 0, 0)) &&
                dump.page(5).isAllZero()
    }
}
