// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.ticket.CodeKind
import io.github.ljlies.trasportami.ticket.JourneyClock
import io.github.ljlies.trasportami.ticket.MILAN
import io.github.ljlies.trasportami.ticket.StationNames
import io.github.ljlies.trasportami.ticket.StibmTicket
import io.github.ljlies.trasportami.ticket.TapType
import io.github.ljlies.trasportami.ticket.TicketDump
import io.github.ljlies.trasportami.ticket.TicketStore
import io.github.ljlies.trasportami.ticket.unknownCodes
import io.github.ljlies.trasportami.ticket.showable
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime

/**
 * Decoding checked against anonymised research dumps (fake UIDs, dummy authentication codes,
 * real record data). Robolectric only for the real org.json.
 */
@RunWith(RobolectricTestRunner::class)
class StibmTicketTest {
    private fun dump(name: String): TicketDump {
        val text = javaClass.classLoader!!.getResource("milan/$name.json")!!.readText()
        return TicketDump.fromMetrodroidJson(JSONObject(text))
    }

    private fun load(name: String): StibmTicket {
        val d = dump(name)
        assertTrue("$name is a STIBM ticket", StibmTicket.isStibm(d))
        return StibmTicket(d)
    }

    private fun hm(h: Int, m: Int) = h * 60 + m

    private fun StibmTicket.tapsString() = taps.map { "${it.area}:${it.type}@${it.minuteOfDay}/${it.journeyStartMinute}" }

    private fun local(t: ZonedDateTime) = t.toLocalDateTime()

    @Test
    fun taps() {
        assertEquals(listOf<String>(), load("a_after_topup").tapsString())
        assertEquals(listOf("B:IN@${hm(16, 29)}/${hm(16, 29)}"), load("a_trip1_after_tapin").tapsString())
        assertEquals(
            listOf("A:OUT@${hm(16, 45)}/${hm(16, 29)}", "B:IN@${hm(16, 29)}/${hm(16, 29)}"),
            load("a_trip1_after_tapout").tapsString(),
        )
        assertEquals(
            listOf("A:IN@${hm(18, 46)}/${hm(18, 46)}", "B:OUT@${hm(18, 58)}/${hm(18, 46)}"),
            load("a_after_tapout").tapsString(),
        )
        // A train validation
        assertEquals(listOf("A:IN@${hm(13, 43)}/${hm(13, 43)}"), load("empty").tapsString())
    }

    @Test
    fun lastTapIsTheLatest() {
        val t = load("a_after_tapout").lastTap!!
        assertEquals(TapType.OUT, t.type)
        assertEquals(hm(18, 58), t.minuteOfDay)
        // The 5-page record on the loaded tickets is a bus/tram validation
        assertTrue(load("mi1mi3_loaded_a").lastTap!!.isSurface)
        assertEquals(hm(18, 46), load("a_after_topup_mid_journey").lastTap!!.journeyStartMinute)
    }

    @Test
    fun journeyLastTapsInOrder() {
        val taps = load("a_trip1_after_tapout").lastJourneyTaps
        assertEquals(listOf(TapType.IN, TapType.OUT), taps.map { it.type })
    }

    @Test
    fun stationCodes() {
        val firstIn = load("a_trip1_after_tapin").taps.single().stationCode
        val laterOut = load("a_after_tapout").taps.first { it.type == TapType.OUT }.stationCode
        assertEquals(firstIn, laterOut)
        assertEquals(0x3bd, firstIn)
        assertEquals(0x39f, load("a_trip1_after_tapout").taps.first { it.type == TapType.OUT }.stationCode)
        assertEquals(0x3b9, load("a_after_tapin").taps.single().stationCode)
        // An interchange has a number for each line: here the M2 turnstiles, not M5's
        assertEquals(0x3be, load("b_trip1_after_tapin").lastTap!!.stationCode)
        assertEquals(0x367, load("b_trip1_after_tapout").taps.first { it.type == TapType.OUT }.stationCode)
    }

    @Test
    fun salePoints() {
        assertEquals(listOf(0x3956), load("used_after_topup").products.map { it.salePoint })
        assertEquals(listOf(0x3926), load("a_after_topup").products.map { it.salePoint })
        assertEquals(listOf(0x3946), load("a_after_topup_mid_journey").products.map { it.salePoint })
        assertEquals(listOf(3, 3), load("mi1mi3_loaded_a").products.map { it.productCode })
    }

    @Test
    fun counters() {
        val before = load("used_before_topup")
        assertEquals(1, before.loads); assertEquals(0, before.topUps)
        assertEquals(0, before.unusedRides)
        val after = load("used_after_topup")
        assertEquals(2, after.loads); assertEquals(1, after.topUps)
        assertEquals(1, after.unusedRides)
        assertEquals(0, load("a_after_tapin").unusedRides)
        assertEquals(1, load("a_after_topup_mid_journey").unusedRides)
        // Metrodroid exports have no counters
        assertNull(load("empty").unusedRides)
    }

    @Test
    fun printedNumber() {
        // Fake UID of the anonymised dump; the real ticket's number checks out the same way
        assertEquals("54542119393739012", load("empty").printedNumber)
    }

    @Test
    fun allSamplesAreTickets() {
        for (n in listOf("a_after_tapin", "empty", "mi1mi3_loaded_b", "used_before_topup")) load(n)
    }

    @Test
    fun journeyAssumedWithoutHistory() {
        // Without products the ticket's date can't be read: the time of day alone
        val full = load("a_trip1_after_tapin")
        val t = StibmTicket(TicketDump(full.dump.pages.mapIndexed { i, p -> if (i in 10..23) ByteArray(4) else p }, full.dump.counters, full.dump.scannedAt))
        assertNull(t.journeyDate(t.lastTap!!))
        val times = JourneyClock.resolve(t, 90, null, null)!!
        assertEquals(LocalDateTime.of(2026, 11, 27, 16, 29), local(times.start))
        assertEquals(LocalDateTime.of(2026, 11, 27, 17, 59), local(times.end))
        assertFalse(times.certain)
        assertTrue(times.isActive(Instant.ofEpochMilli(t.dump.scannedAt)))
        assertEquals(Duration.ofMinutes(89).plusSeconds(23), times.remaining(Instant.ofEpochMilli(t.dump.scannedAt)).withNanos(0))
    }

    @Test
    fun journeyCertainAfterAScanWithoutIt() {
        val store = TicketStore(File.createTempFile("scans", ".json").apply { delete() })
        store.add(dump("a_after_topup"))   // no journey
        store.add(dump("a_after_tapin"))   // just tapped in
        val later = load("a_after_tapout")
        store.add(later.dump)
        val times = store.journeyTimes(later, 90)!!
        assertTrue(times.certain)
        assertEquals(LocalDateTime.of(2026, 11, 27, 18, 46), local(times.start))
        assertEquals(LocalDateTime.of(2026, 11, 27, 18, 58), local(times.lastTapAt))
        assertEquals(TapType.OUT, times.lastTapType)
        // A top-up during the journey keeps the record (journey number + 1): still the same journey
        val mid = load("a_after_topup_mid_journey")
        store.add(mid.dump)
        assertTrue(store.journeyTimes(mid, 90)!!.certain)
    }

    @Test
    fun journeyDates() {
        fun date(name: String) = load(name).let { t -> t.journeyDate(t.lastTap!!) }
        val nov18 = LocalDate.of(2026, 11, 18)
        val nov27 = LocalDate.of(2026, 11, 27)
        val dec1 = LocalDate.of(2026, 12, 1)
        // A train tap on another ticket, on a product loaded long before
        assertEquals(nov18, date("used_before_topup"))
        for (n in listOf("a_trip1_after_tapin", "a_trip1_after_tapout", "a_after_tapin", "a_after_tapout", "a_after_topup_mid_journey"))
            assertEquals(n, nov27, date(n))
        for (n in listOf("b_trip1_after_tapin", "b_trip1_after_tapout", "b_trip2_after_reentry", "b_trip2_after_tapout",
            "b_trip2_after_topup", "b_trip3_after_tapin", "b_trip3_after_tapout"))
            assertEquals(n, dec1, date(n))
        // Later top-ups rewrote the last record, which keeps its date
        assertEquals(dec1, date("two_rides_after_topup"))
        assertEquals(dec1, date("three_rides_after_topup"))
        // Products loaded on a ticket with nothing left carry that day
        assertEquals(LocalDate.of(2026, 11, 19), load("used_after_topup").products.single().let { StibmTicket.DAY_ZERO.plusDays(it.issueCounter.toLong()) })
        assertEquals(nov27, load("a_after_topup").products.single().let { StibmTicket.DAY_ZERO.plusDays(it.issueCounter.toLong()) })
    }

    @Test
    fun oldJourneyDatedFromTheTicket() {
        // Scanned days later, earlier in the day than the journey started: not yesterday's
        val t = load("three_rides_after_topup")
        val times = JourneyClock.resolve(t, 90, null, null)!!
        assertEquals(LocalDateTime.of(2026, 12, 1, 18, 23), local(times.start))
        assertTrue(times.certain)
        // The same journey as on the earlier scans, though top-ups since added 3 to its number
        assertTrue(JourneyClock.sameJourney(load("b_trip3_after_tapout"), t))
        assertFalse(JourneyClock.sameJourney(load("b_trip1_after_tapin"), t))
    }

    @Test
    fun twoJourneysWithRidesInReserve() {
        // Replay only the changed validation areas on an existing anonymised ticket.
        val before = dump("three_rides_after_topup")
        val pages = before.pages.toMutableList()
        fun scan(area: Int, record: String, time: String, rides: Int): StibmTicket {
            record.chunked(8).forEachIndexed { i, page ->
                pages[area + i] = page.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            }
            val at = Instant.parse("2026-12-15T${time}:00+01:00").toEpochMilli()
            return StibmTicket(TicketDump(pages.toList(), listOf(0xbffff - rides, 0, null), at))
        }
        val metro = scan(30, "fcaf84046158203bd17c3c410000000000000000", "16:34", 2)
        val exit = scan(24, "fcafd8046258203a317c3c410000000000000000", "16:57", 2)
        val tram = scan(30, "fcb1c0042159e07b8002803e718e1c4100000000", "18:57", 1)
        val repeat = scan(24, "fcb1d8042659e07b8002803e718e1c4120000000", "19:03", 1)
        for (t in listOf(metro, exit, tram, repeat)) {
            assertEquals(0x7e5, t.lastTap!!.journeyNumber)
            assertEquals(LocalDate.of(2026, 12, 15), t.journeyDate(t.lastTap!!))
        }
        assertEquals(0x3bd, metro.lastTap!!.stationCode)
        assertEquals(0x3a3, exit.lastTap!!.stationCode)
        assertFalse(JourneyClock.sameJourney(exit, tram))
        assertTrue(JourneyClock.sameJourney(tram, repeat))
        assertEquals(listOf(TapType.IN, TapType.REENTRY), repeat.lastJourneyTaps.map { it.type })
        assertEquals(6, repeat.lastTap!!.minutesIntoJourney)
        for (t in listOf(tram, repeat)) {
            assertEquals(10, t.lastTap!!.line)
            assertEquals(hm(18, 56), t.lastTap!!.journeyStartMinute)
            val journey = JourneyClock.resolve(t, 90, null, null)!!
            assertEquals(LocalDateTime.of(2026, 12, 15, 20, 26), local(journey.end))
        }
    }

    @Test
    fun busTramValidation() {
        // A bus, then (probably) a tram; tickets A and B carry the same validations
        for (n in listOf("a_before_trip1", "b_ticket_bus_tram")) {
            val t = load(n)
            val tap = t.lastTap!!
            assertTrue(n, tap.isSurface)
            assertEquals(n, hm(18, 26), tap.minuteOfDay)
            assertEquals(n, TapType.REENTRY, tap.type)
            // The start is inferred from the field repeated on tram records, not independently timed
            assertEquals(n, hm(17, 4), tap.journeyStartMinute)
            assertEquals(n, 85, tap.line)
            // Bought after the journey, the newest product doesn't date it: the older one does
            assertEquals(n, LocalDate.of(2026, 11, 3), t.journeyDate(tap))
            val j = JourneyClock.resolve(t, 90, null, null)!!
            assertEquals(LocalDateTime.of(2026, 11, 3, 17, 4), local(j.start))
            assertEquals(LocalDateTime.of(2026, 11, 3, 18, 26), local(j.lastTapAt))
            // No station number to ask about
            assertTrue(t.unknownCodes(StationNames(emptyMap(), emptyMap())).none { it.kind == CodeKind.TAP })
        }
        // Without counters it can't tell which product the record counts from
        assertNull(load("mi1mi3_loaded_a").let { it.journeyDate(it.lastTap!!) })
        // Metro records carry no line
        assertNull(load("a_after_tapin").lastTap!!.line)
        assertFalse(load("a_after_tapin").lastTap!!.isSurface)
    }

    @Test
    fun moreRidesThanSlots() {
        val two = load("two_rides_after_topup")
        assertEquals(2, two.unusedRides)
        assertEquals(listOf(0x3938, 0x5e00), two.products.map { it.salePoint })
        // Three rides, two slots: an unused product was overwritten
        val three = load("three_rides_after_topup")
        assertEquals(3, three.unusedRides)
        assertEquals(11, three.loads); assertEquals(10, three.topUps)
        assertEquals(listOf(0x3938, 0x36ee), three.products.map { it.salePoint })
        assertEquals(listOf(0x617, 0x618), three.products.map { it.issueCounter })
    }

    @Test
    fun journeyAcrossMidnightIsYesterday() {
        val at = ZonedDateTime.of(2026, 11, 28, 0, 20, 0, 0, MILAN).toInstant()
        val start = JourneyClock.latestAtOrBefore(at, hm(23, 50), MILAN)
        assertEquals(LocalDateTime.of(2026, 11, 27, 23, 50), start.toLocalDateTime())
        // Same minute counts as "before" (taps are minute-resolved)
        val same = JourneyClock.latestAtOrBefore(at.plusSeconds(30), hm(0, 20), MILAN)
        assertEquals(LocalDateTime.of(2026, 11, 28, 0, 20), same.toLocalDateTime())
    }

    @Test
    fun unknownCodesAskedOnce() {
        val names = StationNames(StationNames.parseKnown("""{"tap": {"0x3bd": "Domodossola"}, "sale": {"0x3926": "Garibaldi M5"}}"""), emptyMap())
        val unknown = load("a_trip1_after_tapout").unknownCodes(names)
        assertEquals(listOf("tap:${0x39f}"), unknown.filter { it.kind == CodeKind.TAP }.map { it.kind.key(it.code) })
        assertEquals("Domodossola", names.name(CodeKind.TAP, 0x3bd))
        assertEquals("Garibaldi M5", names.name(CodeKind.SALE, 0x3926))
        val withUser = StationNames(emptyMap(), mapOf("tap:${0x39f}" to "Centrale"))
        assertNotNull(withUser.name(CodeKind.TAP, 0x39f))
    }

    @Test
    fun dumpRoundTrip() {
        val d = dump("a_after_tapout")
        val back = TicketDump.fromJson(d.toJson())
        assertEquals(d.uidHex, back.uidHex)
        assertEquals(d.counters, back.counters)
        assertEquals(d.scannedAt, back.scannedAt)
    }

    @Test
    fun ticketShownWhileValidAndTenMinutesAfter() {
        val t = load("a_after_tapin")
        val j = JourneyClock.resolve(t, 90, null, null)!!
        val end = j.end.toInstant()
        assertTrue(j.showable(end.minusSeconds(60)))
        assertTrue(j.showable(end.plusSeconds(9 * 60)))
        assertFalse(j.showable(end.plusSeconds(11 * 60)))
    }

    @Test
    fun lineAndVehicleAfterAChange() {
        // A change of tram within a journey: each record has the line of its own validation,
        // and the vehicle number's low bits sit just before the line (they used to spill into it)
        val t = load("a_two_trams_after_change")
        assertEquals(listOf(9, 10), t.taps.map { it.line })
        assertEquals(setOf(hm(18, 22)), t.taps.map { it.journeyStartMinute }.toSet())
        assertEquals(10, t.lastTap!!.line)
        // A newer car's number needs more than 11 bits
        assertTrue(t.taps.first().vehicle!! > 0x7ff)
        assertTrue(t.taps.all { it.vehicle != null })
        // Older samples read the same as before
        assertEquals(10, load("a_before_double_topup").lastTap!!.line)
        assertEquals(19, load("a_tram_after_tapin").lastTap!!.line)
        assertNull(load("a_after_tapin").lastTap!!.vehicle)
        // Bit 54: bus or tram
        assertFalse(t.taps.any { it.isBus })
        assertTrue(load("a_before_trip1").lastTap!!.isBus)
        assertFalse(load("a_after_tapin").lastTap!!.isBus)
        // The bit agrees with the line numbers on every sample: nothing to report
        for (n in listOf("a_two_trams_after_change", "a_before_trip1", "a_tram_after_tapin", "a_after_tapin"))
            assertEquals(n, emptyList<String>(), load(n).anomalies)
        // A tram line read with the bus bit set is reported
        val d = dump("a_two_trams_after_change")
        val pages = d.pages.map { it.copyOf() }
        pages[25][2] = (pages[25][2].toInt() or 0x02).toByte() // bit 54 of area A
        val odd = StibmTicket(TicketDump(pages, d.counters, d.scannedAt)).anomalies
        assertEquals(1, odd.size)
        assertTrue(odd.single().contains("bus"))

    }

    @Test
    fun tramTapInStartsAJourney() {
        // First validation on a tram, after a top-up: the journey starts with the tap itself, not
        // at the time in the record's last field
        val t = load("a_tram_after_tapin")
        val tap = t.lastTap!!
        assertTrue(tap.isSurface)
        assertEquals(TapType.IN, tap.type)
        assertEquals(hm(23, 34), tap.minuteOfDay)
        assertEquals(hm(23, 34), tap.journeyStartMinute)
        assertEquals(19, tap.line)
        assertEquals(2, t.unusedRides)
        assertEquals(LocalDate.of(2026, 12, 20), t.journeyDate(tap))
        val j = JourneyClock.resolve(t, 90, null, null)!!
        assertEquals(LocalDateTime.of(2026, 12, 20, 23, 34), local(j.start))
        assertTrue(j.certain)
        assertTrue(j.isActive(Instant.ofEpochMilli(t.dump.scannedAt)))
        // Only this validation belongs to the journey, not the older tram record
        assertEquals(listOf(hm(23, 34)), t.lastJourneyTaps.map { it.minuteOfDay })
    }

    @Test
    fun doubleTopUp() {
        // Two rides loaded at once: one product (day +1), the other slot cleared, and only the
        // latest tram record kept, still with the journey's start
        val t = load("a_after_double_topup")
        assertEquals(listOf(0x395e), t.products.map { it.salePoint })
        assertEquals(listOf(0x619), t.products.map { it.issueCounter })
        val tap = t.lastTap!!
        assertEquals(hm(19, 2), tap.minuteOfDay)
        assertEquals(hm(18, 56), tap.journeyStartMinute)
        assertEquals(LocalDate.of(2026, 12, 15), t.journeyDate(tap))
        assertTrue(JourneyClock.sameJourney(load("a_before_double_topup"), t))
        val names = StationNames(StationNames.parseKnown(File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        assertEquals("Portello M5", names.name(CodeKind.SALE, 0x395e))
    }

    @Test
    fun foundTicket() {
        // Unknown sale point; the first tap-in is overwritten, leaving a re-entry and a tap-out
        val t = load("found_ticket")
        assertEquals(listOf(0x3874), t.products.map { it.salePoint })
        assertEquals(0, t.unusedRides)
        assertEquals(0, t.topUps)
        assertEquals(listOf(TapType.REENTRY to 0x39d, TapType.OUT to 0x3bd), t.lastJourneyTaps.map { it.type to it.stationCode })
        assertEquals(LocalDate.of(2026, 12, 19), t.journeyDate(t.lastTap!!))
        assertEquals(hm(11, 32), t.lastTap!!.journeyStartMinute)
    }

    @Test
    fun loadAndExpiryDates() {
        fun dates(name: String) = load(name).products.map { it.loadedOn to it.validUntil }
        // As a validator showed them, on a top-up that continued the numbering
        assertEquals(listOf(LocalDate.of(2026, 12, 20) to LocalDate.of(2030, 12, 19)), dates("a_after_double_topup"))
        // Topped up when empty: the numbering starts from the day
        assertEquals(listOf(LocalDate.of(2026, 11, 19) to LocalDate.of(2030, 11, 18)), dates("used_after_topup"))
        assertEquals(setOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 11)), dates("three_rides_after_topup").map { it.first }.toSet())
        // The second top-up of one day: the base day alone would say the day after
        val second = load("a_after_topup_mid_journey").products.single()
        assertEquals(LocalDate.of(2026, 11, 28), StibmTicket.DAY_ZERO.plusDays(second.issueCounter.toLong()))
        assertEquals(LocalDate.of(2026, 11, 27), second.loadedOn)
        // After several top-ups it falls behind instead: here two days early
        val later = load("b_trip2_after_topup").products.single()
        assertEquals(LocalDate.of(2026, 11, 29), StibmTicket.DAY_ZERO.plusDays(later.issueCounter.toLong()))
        assertEquals(LocalDate.of(2026, 12, 1), later.loadedOn)
        // A date after the scan is a misreading: not shown
        val early = dump("used_after_topup").let { StibmTicket(TicketDump(it.pages, it.counters, it.scannedAt - 86_400_000L)) }
        assertNull(early.products.single().loadedOn)
        // Not dates
        val d = dump("used_after_topup")
        val blank = StibmTicket(TicketDump(d.pages.mapIndexed { i, p -> if (i == 13 || i == 20) ByteArray(4) else p }, d.counters, d.scannedAt))
        assertNull(blank.products.single().loadedOn)
        assertNull(blank.products.single().validUntil)
    }

    @Test
    fun usedUpProducts() {
        // Topped up when empty, then never used: only the top-up has a ride
        val t = load("found_ticket_one_ride")
        assertEquals(1, t.unusedRides)
        assertEquals(LocalDate.of(2026, 6, 17), t.journeyDate(t.lastTap!!))
        assertEquals(
            listOf(LocalDate.of(2026, 6, 19) to false, LocalDate.of(2026, 6, 17) to true),
            t.products.map { it.loadedOn to t.isUsedUp(it) },
        )
        assertTrue(load("found_ticket").let { it.isUsedUp(it.products.single()) })
        assertTrue(load("three_rides_after_topup").let { u -> u.products.none { u.isUsedUp(it) } })
    }

    @Test
    fun salePointsNamedByMachine() {
        val names = StationNames(StationNames.parseKnown(File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        // Machines sharing the first three digits can be at different stations
        assertEquals("Tre Torri M5", names.name(CodeKind.SALE, 0x3953))
        assertNull(names.name(CodeKind.SALE, 0x395a))
        assertNull(names.name(CodeKind.SALE, 0x3874))
        // The user's own names from earlier versions, keyed by the first three digits
        val legacy = StationNames(emptyMap(), mapOf("sale:${0x387}" to "Somewhere"))
        assertEquals("Somewhere", legacy.name(CodeKind.SALE, 0x3874))
        val now = StationNames(emptyMap(), mapOf(CodeKind.SALE.key(0x3874) to "Somewhere"))
        assertEquals("Somewhere", now.name(CodeKind.SALE, 0x3874))
        assertNull(now.name(CodeKind.SALE, 0x3875))
    }

    @Test
    fun salePointsNamedByStation() {
        val names = StationNames(StationNames.parseKnown(javaClass.classLoader!!.getResource("stibm_codes.json")?.readText()
            ?: java.io.File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        // Different machines at the same station
        assertEquals("Tre Torri M5", names.name(CodeKind.SALE, 0x3956))
        assertEquals("Tre Torri M5", names.name(CodeKind.SALE, 0x3950))
        assertEquals("Garibaldi M5", names.name(CodeKind.SALE, 0x3926))
        assertNull(names.name(CodeKind.SALE, 0x2206))
        // The loaded tickets' machine is no longer asked about
        assertTrue(load("mi1mi3_loaded_a").unknownCodes(names).none { it.kind == CodeKind.SALE })
    }

    @Test
    fun twoTripsInOneJourney() {
        // In, out, in again, out:
        // one journey (same number and start), one ride used, later validations all "2"
        val names = listOf("b_trip1_after_tapin", "b_trip1_after_tapout", "b_trip2_after_reentry", "b_trip2_after_tapout")
        val tickets = names.map { load(it) }
        assertEquals(setOf(2031), tickets.flatMap { t -> t.lastJourneyTaps.map { it.journeyNumber } }.toSet())
        assertEquals(setOf(hm(16, 29)), tickets.flatMap { t -> t.lastJourneyTaps.map { it.journeyStartMinute } }.toSet())
        assertEquals(setOf(0), tickets.map { it.unusedRides }.toSet())
        val reentry = load("b_trip2_after_reentry").lastTap!!
        assertEquals(hm(16, 49), reentry.minuteOfDay)
        assertEquals(TapType.REENTRY, reentry.type) // bit 37
        assertEquals(0x366, reentry.stationCode)
        assertEquals(TapType.IN, load("b_trip1_after_tapin").lastTap!!.type)
        // Topping up keeps the journey record
        val topup = load("b_trip2_after_topup")
        assertEquals(listOf(0x3b56), topup.products.map { it.salePoint })
        assertEquals(1, topup.unusedRides)
        assertEquals(hm(16, 29), topup.lastTap!!.journeyStartMinute)
    }

    @Test
    fun shippedNamesCoverTheSeenStations() {
        val names = StationNames(StationNames.parseKnown(java.io.File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        assertEquals("Loreto", names.name(CodeKind.TAP, 0x3a3))
        assertEquals("Tre Torri M5", names.name(CodeKind.TAP, 0x3be))
        assertEquals("Caiazzo M2", names.name(CodeKind.TAP, load("b_trip3_after_tapin").lastTap!!.stationCode))
        assertEquals("Gerusalemme M5", names.name(CodeKind.TAP, load("b_trip3_after_tapout").lastTap!!.stationCode))
        assertEquals(TapType.OUT, load("b_trip3_after_tapout").lastTap!!.type)
        assertEquals("Centrale M2", names.name(CodeKind.SALE, 0x3b56))
        assertTrue(load("b_trip2_after_topup").unknownCodes(names).isEmpty())
        assertEquals(listOf("Gerusalemme M5", "Moscova M2"), load("three_rides_after_topup").products.map { names.name(CodeKind.SALE, it.salePoint) })
    }

    @Test
    fun reportsAreMinimalUnlessAsked() {
        val code = load("b_trip3_after_tapin").unknownCodes(StationNames(emptyMap(), emptyMap())).first { it.kind == CodeKind.TAP }
        val plain = io.github.ljlies.trasportami.contribute.Contribution.issueBody(code, "Caiazzo M2", "test")
        assertTrue(plain.contains("0x364"))
        assertFalse(plain.contains("18:23"))
        assertFalse(plain.contains(code.record))
        val detailed = io.github.ljlies.trasportami.contribute.Contribution.issueBody(code, "Caiazzo M2", "test", details = true)
        assertTrue(detailed.contains("18:23") && detailed.contains(code.record))
    }
}
