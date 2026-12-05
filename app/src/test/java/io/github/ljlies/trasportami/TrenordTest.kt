// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.realtime.Severity
import io.github.ljlies.trasportami.realtime.TrenordNews
import io.github.ljlies.trasportami.realtime.TrenordReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Trenord's news per corridor (fixture: trenord.it/mia, 5 December 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrenordTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource("trenord/$name")!!.readText()

    private val lines by lazy { TrenordNews.parseLines(res("linee.json"))!! }

    private fun report(): TrenordReport = TrenordNews.parse(res("direttrici.json"), lines)!!

    @Test
    fun linesAndCorridors() {
        assertEquals("D027", lines["S5"])
        // "RE_5" in Trenord's list, "RE5" in the timetables
        assertEquals("D003", lines["RE5"])
        assertTrue(lines.keys.none { '_' in it })
    }

    @Test
    fun noticesFromCorridors() {
        val r = report()
        // The same item on several corridors is one item
        // The status at level 1 ("Circolazione regolare") carried an advert on all 42
        // corridors: not told
        assertEquals(25, r.notices.size)
        assertTrue(r.notices.none { "luogo unico" in it.text })
        assertTrue(r.notices.none { it.status })

        // Windows-1252 punctuation decoded; the politeness formula and the address gone
        val r18 = r.notices.single { "Molteno" in it.text && "R18" in it.text }
        assertTrue(r18.text, r18.text.startsWith("Come già anticipato"))
        assertTrue(r18.text, "dell’Orario" in r18.text && "“R18”" in r18.text)
        assertFalse("http" in r18.text)
        assertEquals(setOf("R18"), r18.lines)

        // Named lines only, when it names some; else the corridor's lines
        val s11 = r.notices.single { "Artigiano in Fiera" in it.text && !it.status }
        assertEquals(setOf("S11"), s11.lines)
        assertEquals(setOf("25187"), s11.trains)
        val breno = r.notices.single { "Pian Camuno" in it.text }
        assertEquals(setOf("R3", "R9", "RE3", "S31"), breno.lines)
        // "R 2960" is a train, not line R2; years and buses aren't trains
        assertEquals(setOf("2960", "1917"), breno.trains)
        assertTrue(r.notices.single { "7728A" in it.text }.trains.isEmpty())
        assertEquals(listOf(breno), r.forTrain("1917"))

        // The address that only follows "per maggiori info clicca qui" is the link
        val novi = r.notices.single { "Novi Ligure" in it.text }
        assertTrue(novi.text, novi.text.endsWith("nei giorni feriali:"))
        assertTrue(novi.link!!.endsWith("modifiche_di_periodicita.pdf"))
        val triuggio = r.notices.single { "Triuggio" in it.text }
        assertTrue(triuggio.text, triuggio.text.endsWith("Villasanta."))

        // Nothing disrupted that day
        assertNull(r.status("S5"))
        assertTrue(r.forLine("s5").isNotEmpty())
    }

    @Test
    fun disruptionsAndStrikes() {
        val json = """[
          {"nome":"D027","descrizione":"TREVIGLIO-MILANO-VARESE","news":[
            {"description":"Circolazione rallentata tra Gallarate e Busto Arsizio per un guasto alla linea. Ritardi fino a 30 minuti.","date":"2026-12-05T08:00:00.000Z","severity_code":2,"severity_description":"warning"},
            {"description":"Per uno sciopero nazionale, venerdì 11 dicembre i treni potranno subire cancellazioni.","date":"2026-12-04T08:00:00.000Z","severity_code":1,"severity_description":"info"}]},
          {"nome":"D001","descrizione":"NOVARA-MILANO-TREVIGLIO","news":[
            {"description":"Circolazione sospesa tra Magenta e Vittuone per un investimento.","date":"2026-12-05T09:00:00.000Z","severity_code":3,"severity_description":"critical"},
            {"description":"Per uno sciopero nazionale, venerdì 11 dicembre i treni potranno subire cancellazioni.","date":"2026-12-04T08:00:00.000Z","severity_code":1,"severity_description":"info"}]},
          {"nome":"D008","descrizione":"CHIAVENNA-COLICO","news":[
            {"description":"Circolazione rallentata tra Colico e Chiavenna.","date":"2026-12-05T09:00:00.000Z","severity_code":2,"severity_description":"warning"}]}
        ]"""
        val r = TrenordNews.parse(json, lines)!!
        assertEquals(Severity.WARN, r.status("S5")!!.severity)
        assertEquals(Severity.ALERT, r.status("S6")!!.severity)
        // Worst first
        assertTrue(r.notices.first().text.startsWith("Circolazione sospesa"))
        val strike = r.notices.single { it.strike }
        assertEquals(setOf("D027", "D001"), strike.corridors)
        // Milan area: lines calling at a Milan station (here, as the timetables would say)
        val milan = setOf("S5", "S6")
        assertTrue(TrenordNews.inMilanArea(r.status("S5")!!, milan))
        assertFalse(TrenordNews.inMilanArea(r.status("R11")!!, milan))
    }

    private val disrupted = """[
      {"nome":"D027","descrizione":"TREVIGLIO-MILANO-VARESE","news":[
        {"description":"Circolazione rallentata tra Gallarate e Busto Arsizio per un guasto.","date":"2026-12-05T08:00:00.000Z","severity_code":2,"severity_description":"warning"},
        {"description":"Dal 7 dicembre lavori a Busto Arsizio: i treni S5 subiscono variazioni: https://example.org/a.pdf","date":"2026-12-01T08:00:00.000Z","severity_code":1,"severity_description":"info"}]},
      {"nome":"D008","descrizione":"CHIAVENNA-COLICO","news":[
        {"description":"Circolazione sospesa tra Colico e Chiavenna.","date":"2026-12-05T09:00:00.000Z","severity_code":3,"severity_description":"warning"}]}
    ]"""

    @Test
    fun newsModes() {
        val r = TrenordNews.parse(disrupted, lines)!!
        val milan = setOf("S5", "S6")
        fun keys(mode: String, watched: Set<String> = emptySet(), fav: Set<String> = emptySet()) =
            io.github.ljlies.trasportami.news.TrenordCheck.relevant(mode, watched, r, milan, fav).map { it.text.lineSequence().first() to it.kind }
        // Off: nothing unless it's one of the user's lines
        assertTrue(keys("off").isEmpty())
        // Important: disruptions on lines through Milan, one notification each; not Colico's
        assertEquals(listOf("🚆 S5" to io.github.ljlies.trasportami.news.NewsItem.Kind.TRAIN), keys("important"))
        // All: also the notices
        assertEquals(2, keys("all").size)
        // A starred line far from Milan gets its news anyway, in any mode
        val r11 = keys("off", fav = setOf("R11"))
        assertEquals(1, r11.size)
        assertEquals("🚆 R11", r11.single().first)
        // Travelling on it: "on your line"
        assertTrue(io.github.ljlies.trasportami.news.TrenordCheck.relevant("off", setOf("S5"), r, milan).all { it.onWatchedLine })
    }

    @Test
    fun trainRows() {
        val r = TrenordNews.parse(disrupted, lines)!!
        val line = io.github.ljlies.trasportami.transit.Line(1, io.github.ljlies.trasportami.transit.Source.TRENORD, "S5", "", io.github.ljlies.trasportami.transit.Mode.TRAIN, null)
        val est = io.github.ljlies.trasportami.transit.Estimate(5.0, io.github.ljlies.trasportami.transit.Kind.TRAIN, train = "24123")
        val row = io.github.ljlies.trasportami.nearby.Departures.trainNews(io.github.ljlies.trasportami.transit.DepartureRow(line, "Treviglio", listOf(est), null), r)
        assertEquals(2, row.trainStatus!!.level)
        // With the row: the disruption; the works notice waits in the station's folded list
        assertEquals(1, row.trainNotices.size)
        val station = io.github.ljlies.trasportami.nearby.Departures.stationNotices(emptyList(), listOf(row), r)
        assertEquals(1, station.size)
        assertTrue(station.single().text.startsWith("Dal 7 dicembre"))
        assertEquals("https://example.org/a.pdf", station.single().link)
    }

    /** The afternoon of 5 December 2026: police checks between Bovisa and Cadorna (real). */
    @Test
    fun realDisruption() {
        val r = TrenordNews.parse(res("direttrici_disruption.json"), lines)!!
        assertTrue(r.notices.none { "luogo unico" in it.text })
        // "very critical" is level 3, "critical" 2
        val s3 = r.status("S3")!!
        assertEquals(3, s3.level)
        assertEquals(Severity.ALERT, s3.severity)
        assertEquals("CIRCOLAZIONE RALLENTATA PER LE LINEE S3-S4-R16-RE7-RE51-RE54: RITARDI STIMATI FINO A 30 MINUTI", s3.title)
        assertTrue(s3.body.startsWith("La circolazione della direttrice"))
        // Trenord's pointer to its own app goes
        assertFalse(s3.text, "Info sull" in s3.text)
        assertEquals(setOf("S3", "S4", "R16", "RE7", "RE51", "RE54"), s3.lines)
        assertEquals(3, r.status("S5")!!.level)
        assertNull(r.status("S2"))
        // Ferrovienord's trains have 3 digits, listed one per line
        val r16 = r.notices.single { it.title == "LINEA R16" }
        assertEquals(2, r16.level)
        assertEquals(setOf("663"), r16.trains)
        assertEquals(setOf("859", "862"), r.notices.single { it.text.startsWith("S3 - Variazioni") }.trains)
        assertEquals(listOf(r16), r.forTrain("663"))
    }

    /** Later that afternoon: the checks are over; updates are timed in their headlines (real). */
    @Test
    fun updates() {
        val r = TrenordNews.parse(res("direttrici_ended.json"), lines)!!
        // "LINEA RE 51", with a space
        assertTrue(r.notices.single { it.title == "LINEA RE 51" }.lines.contains("RE51"))
        assertTrue(r.notices.any { (it.title ?: "").startsWith("AGGIORNAMENTO ORE 17:42: ACCERTAMENTI") })
        // The time on a line of its own goes with the headline that follows
        val json = """[{"nome":"D031","descrizione":"SARONNO-MILANO-LODI","news":[{"description":"AGGIORNAMENTO ORE 17:27\n\nCIRCOLAZIONE RALLENTATA PER LE LINEE S3-S4: RITARDI FINO A 30 MINUTI\n\nLa circolazione è rallentata.","date":"2026-12-05T16:27:00.000Z","severity_code":3,"severity_description":"very critical"}]}]"""
        val n = TrenordNews.parse(json, lines)!!.notices.single()
        assertEquals("AGGIORNAMENTO ORE 17:27 · CIRCOLAZIONE RALLENTATA PER LE LINEE S3-S4: RITARDI FINO A 30 MINUTI", n.title)
        assertEquals("La circolazione è rallentata.", n.body)
    }

    /** Two updates naming no line, one per section: each to the lines calling at both its ends. */
    @Test
    fun sections() {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(org.robolectric.RuntimeEnvironment.getApplication())
        TrenordNews.stationLines = { db.trenordLinesAt(it) }
        try {
            assertEquals(setOf("S1", "S2", "S12", "S13"), TrenordNews.section("tra le stazioni di MILANO BOVISA e MILANO LANCETTI per un guasto"))
            assertNull(TrenordNews.section("tra Milano e Pavia"))
            val r = TrenordNews.parse(res("direttrici_ended.json"), lines)!!
            val lancetti = r.notices.single { (it.title ?: "").startsWith("AGGIORNAMENTO ORE 17:42") }
            val cadorna = r.notices.single { (it.title ?: "").startsWith("AGGIORNAMENTO ORE 17:40") }
            assertEquals(setOf("S1", "S12", "S13"), lancetti.lines)
            assertTrue(cadorna.lines.containsAll(setOf("S3", "S4", "R16", "RE54")))
            assertFalse("S1" in cadorna.lines)
            // The S3 only gets the update about its own section
            assertEquals(listOf(cadorna), r.forLine("S3").filter { (it.title ?: "").startsWith("AGGIORNAMENTO") })
        } finally {
            TrenordNews.stationLines = null
        }
    }

    /** Live waits not refreshed for a while count down from when they arrived. */
    @Test
    fun waitsCountDown() {
        val w = listOf(
            io.github.ljlies.trasportami.realtime.AtmWait("19", "Lambrate", 10, false, false),
            io.github.ljlies.trasportami.realtime.AtmWait("1", "Greco", 3, false, false),
            io.github.ljlies.trasportami.realtime.AtmWait("10", "24 Maggio", null, true, false),
        )
        val countDown = io.github.ljlies.trasportami.nearby.NearbyViewModel.Companion::countDown
        assertEquals(w, countDown(w, 0.2))
        val later = countDown(w, 5.0)!!
        assertEquals(5, later[0].minutes)
        // Should have come by now, or was arriving: the line's average until fresh times
        assertNull(later[1].minutes)
        assertFalse(later[2].arriving)
        assertNull(countDown(w, 25.0))
    }
}
