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
        // The 18 Nov train validation
        assertEquals(listOf("A:IN@${hm(13, 43)}/${hm(13, 43)}"), load("empty").tapsString())
    }

    @Test
    fun lastTapIsTheLatest() {
        val t = load("a_after_tapout").lastTap!!
        assertEquals(TapType.OUT, t.type)
        assertEquals(hm(18, 58), t.minuteOfDay)
        // The old 5-page record on the loaded tickets isn't decoded, so no journey there
        assertNull(load("mi1mi3_loaded_a").lastTap)
        assertEquals(hm(18, 46), load("a_after_topup_mid_journey").lastTap!!.journeyStartMinute)
    }

    @Test
    fun journeyLastTapsInOrder() {
        val taps = load("a_trip1_after_tapout").lastJourneyTaps
        assertEquals(listOf(TapType.IN, TapType.OUT), taps.map { it.type })
    }

    @Test
    fun stationCodes() {
        val domoIn = load("a_trip1_after_tapin").taps.single().stationCode
        val domoOut = load("a_after_tapout").taps.first { it.type == TapType.OUT }.stationCode
        assertEquals(domoIn, domoOut)
        assertEquals(0x3bd, domoIn)
        assertEquals(0x39f, load("a_trip1_after_tapout").taps.first { it.type == TapType.OUT }.stationCode)
        assertEquals(0x3b9, load("a_after_tapin").taps.single().stationCode)
        // 1 Dec: Tre Torri, and Garibaldi through the M2 turnstiles (not M5's code)
        assertEquals(0x3be, load("b_tretorri_after_tapin").lastTap!!.stationCode)
        assertEquals(0x367, load("b_garibaldi_m2_after_tapout").taps.first { it.type == TapType.OUT }.stationCode)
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
        assertEquals(1, before.topUps)
        assertEquals(0, before.unusedRides)
        val after = load("used_after_topup")
        assertEquals(2, after.topUps)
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
        val t = load("a_trip1_after_tapin")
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
        store.add(dump("a_after_topup"))   // 18:45, no journey
        store.add(dump("a_after_tapin"))   // 18:46, tapped in at 18:46
        val later = load("a_after_tapout") // 18:58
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
        val names = StationNames(StationNames.parseKnown("""{"tap": {"0x3bd": "Domodossola"}, "sale": {"0x392": "Garibaldi M5"}}"""), emptyMap())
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
    fun salePointsNamedByStation() {
        val names = StationNames(StationNames.parseKnown(javaClass.classLoader!!.getResource("stibm_codes.json")?.readText()
            ?: java.io.File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        // Different machines at the same station
        assertEquals("Tre Torri M5", names.name(CodeKind.SALE, 0x3956))
        assertEquals("Tre Torri M5", names.name(CodeKind.SALE, 0x3950))
        assertEquals("Garibaldi M5", names.name(CodeKind.SALE, 0x3926))
        assertNull(names.name(CodeKind.SALE, 0x2206))
        // The loaded tickets' 7 Nov machine is no longer asked about
        assertTrue(load("mi1mi3_loaded_a").unknownCodes(names).none { it.kind == CodeKind.SALE })
    }

    @Test
    fun twoTripsInOneJourney() {
        // Tre Torri in 16:29, Garibaldi out 16:39, Gioia in again 16:49, Centrale out 16:53:
        // one journey (same number and start), one ride used, later validations all "2"
        val names = listOf("b_tretorri_after_tapin", "b_garibaldi_m2_after_tapout", "b_gioia_after_reentry", "b_centrale_after_tapout")
        val tickets = names.map { load(it) }
        assertEquals(setOf(2031), tickets.flatMap { t -> t.lastJourneyTaps.map { it.journeyNumber } }.toSet())
        assertEquals(setOf(hm(16, 29)), tickets.flatMap { t -> t.lastJourneyTaps.map { it.journeyStartMinute } }.toSet())
        assertEquals(setOf(0), tickets.map { it.unusedRides }.toSet())
        val gioia = load("b_gioia_after_reentry").lastTap!!
        assertEquals(hm(16, 49), gioia.minuteOfDay)
        assertEquals(TapType.REENTRY, gioia.type) // bit 37
        assertEquals(0x366, gioia.stationCode)
        assertEquals(TapType.IN, load("b_tretorri_after_tapin").lastTap!!.type)
        // Topping up at Centrale (M2): sale point station 0x3b5, the journey record kept
        val topup = load("b_centrale_after_topup")
        assertEquals(listOf(0x3b56), topup.products.map { it.salePoint })
        assertEquals(1, topup.unusedRides)
        assertEquals(hm(16, 29), topup.lastTap!!.journeyStartMinute)
    }

    @Test
    fun shippedNamesCoverTheSeenStations() {
        val names = StationNames(StationNames.parseKnown(java.io.File("src/main/assets/stibm_codes.json").readText()), emptyMap())
        assertEquals("Tre Torri M5", names.name(CodeKind.TAP, 0x3be))
        assertEquals("Caiazzo M2", names.name(CodeKind.TAP, load("b_caiazzo_after_tapin").lastTap!!.stationCode))
        assertEquals("Gerusalemme M5", names.name(CodeKind.TAP, load("b_gerusalemme_after_tapout").lastTap!!.stationCode))
        assertEquals(TapType.OUT, load("b_gerusalemme_after_tapout").lastTap!!.type)
        assertEquals("Centrale M2", names.name(CodeKind.SALE, 0x3b56))
        assertTrue(load("b_centrale_after_topup").unknownCodes(names).isEmpty())
    }

    @Test
    fun reportsAreMinimalUnlessAsked() {
        val code = load("b_caiazzo_after_tapin").unknownCodes(StationNames(emptyMap(), emptyMap())).first { it.kind == CodeKind.TAP }
        val plain = io.github.ljlies.trasportami.contribute.Contribution.issueBody(code, "Caiazzo M2", "test")
        assertTrue(plain.contains("0x364"))
        assertFalse(plain.contains("18:23"))
        assertFalse(plain.contains(code.record))
        val detailed = io.github.ljlies.trasportami.contribute.Contribution.issueBody(code, "Caiazzo M2", "test", details = true)
        assertTrue(detailed.contains("18:23") && detailed.contains(code.record))
    }
}
