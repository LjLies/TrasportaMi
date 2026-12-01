// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

/*
 * Milan (STIBM) paper tickets on MIFARE Ultralight EV1 (MF0UL21), as sold and reloaded at the
 * machines. Layout reverse engineered from before/after dumps of purchases, tap-ins and
 * tap-outs (also documented in the "milan-ultralight" branch of LjLies/metrodroid). Partly
 * decoded: in particular the date of a tap is not known, only its time of day.
 *
 *   0-1    UID; printed on the ticket as "01-" + UID bytes reversed, in decimal
 *   4      86 08 00 00 on every sample: used for detection (page 5 all zero)
 *   6-9    authentication codes (never used or shown here)
 *   10-16  product slot 1   } a top-up writes the new product into one slot and clears the
 *   17-23  product slot 2   } other, unless a journey is still running
 *            bits 0-23     38 07 12 (network)
 *            bits 24-31    03 on every sample so far (all Mi1-Mi3 tickets): product type?
 *            bits 56-67    grows over time, roughly one step a day
 *            bits 128-143  sale point / machine
 *   24-28  area A   } tap records; the reader picks the area. Current records use 3 pages:
 *   30-34  area B   }   bits 0-10  journey number (grows), 11-21 time of this tap (minutes),
 *                       37 set on a tap-in again within the journey, 38-39 1 = the journey's
 *                       first tap-in, 2 = any later validation, 57-67 ATM's station number
 *                       (the one the old RicaricaMi card used; consecutive along M5 from
 *                       0x3b1 Bignami), 68-71 always 0001, 72-82 time of the journey's first
 *                       tap-in (minutes)
 *   29, 35 flags for areas A and B
 *
 * Counter 0 = (top-ups << 16) + (0xffff - products not yet used).
 */

const val AREA_PAGES = 5
const val SLOT_PAGES = 7

class ProductSlot(val slot: Int, val raw: ByteArray) {
    val productCode: Int get() = raw[3].toInt() and 0xff
    val salePoint: Int get() = raw.bits(128, 16)
    val issueCounter: Int get() = raw.bits(56, 12)
}

/** [IN]: the journey's first tap-in (a ride is used); [OUT]: a tap-out; [REENTRY]: tapping in again within the journey. */
enum class TapType { IN, OUT, REENTRY, OTHER }

class TapRecord(val area: Char, val raw: ByteArray, val flag: Int) {
    /** Records written today use the first 3 pages; an older 5-page format isn't decoded. */
    val isDecodable: Boolean get() = !raw.isAllZero() && raw.copyOfRange(13, 20).isAllZero() && (raw[12].toInt() and 0x0f) == 0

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
    /** ATM's station number (11 bits at 57-67). */
    val stationCode: Int get() = raw.bits(57, 11)
    val journeyStartMinute: Int get() = raw.bits(72, 11)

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
        ProductSlot(1, dump.range(10, SLOT_PAGES)),
        ProductSlot(2, dump.range(17, SLOT_PAGES)),
    ).filter { !it.raw.isAllZero() }

    val taps: List<TapRecord> = listOf(
        TapRecord('A', dump.range(24, AREA_PAGES), flagOf(29)),
        TapRecord('B', dump.range(30, AREA_PAGES), flagOf(35)),
    ).filter { it.isDecodable }

    private fun flagOf(page: Int): Int = dump.page(page).let { (it[3].toInt() and 0xff) }

    /**
     * The latest tap: the one whose time of day came most recently before the scan (journey
     * numbers don't keep growing: 2031 on 1 Dec came after 2035 on 27 Nov). Without a scan
     * time, the furthest into the latest-starting journey.
     */
    val lastTap: TapRecord?
        get() {
            if (dump.scannedAt <= 0) return taps.maxWithOrNull(compareBy({ it.journeyNumber }, { it.minutesIntoJourney }))
            val scan = java.time.Instant.ofEpochMilli(dump.scannedAt).atZone(MILAN)
            val scanMinute = scan.hour * 60 + scan.minute
            return taps.minByOrNull { ((scanMinute - it.minuteOfDay) % 1440 + 1440) % 1440 }
        }

    /** Taps of the latest journey, in order. */
    val lastJourneyTaps: List<TapRecord>
        get() {
            val last = lastTap ?: return emptyList()
            return taps.filter { it.journeyStartMinute == last.journeyStartMinute && it.journeyNumber == last.journeyNumber }
                .sortedBy { it.minutesIntoJourney }
                .ifEmpty { listOf(last) }
        }

    /** Times topped up, from counter 0; null if unreadable. */
    val topUps: Int? get() = dump.counters.getOrNull(0)?.let { it ushr 16 }

    /** Products (rides) loaded and not yet started, from counter 0; null if unreadable. */
    val unusedRides: Int?
        get() {
            val c = dump.counters.getOrNull(0) ?: return null
            val n = 0xffff - (c and 0xffff)
            return n.takeIf { it in 0..50 }
        }

    companion object {
        /** True for a STIBM paper ticket: page 4 is 86 08 00 00 and page 5 empty on every sample. */
        fun isStibm(dump: TicketDump): Boolean =
            dump.pages.size >= 36 &&
                dump.page(4).contentEquals(byteArrayOf(0x86.toByte(), 0x08, 0, 0)) &&
                dump.page(5).isAllZero()
    }
}
