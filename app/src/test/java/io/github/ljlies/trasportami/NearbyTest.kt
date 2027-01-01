// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.nearby.Departures
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.realtime.TrainBoardEntry
import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import io.github.ljlies.trasportami.transit.DepartureRow
import io.github.ljlies.trasportami.transit.Estimate
import io.github.ljlies.trasportami.transit.Geo
import io.github.ljlies.trasportami.transit.Kind
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Schedules
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.StopLine
import io.github.ljlies.trasportami.transit.TransitDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class NearbyTest {
    private val milan = ZoneId.of("Europe/Rome")
    private val wednesday = ZonedDateTime.of(2027, 1, 20, 18, 30, 0, 0, milan)

    private fun line(short: String, mode: Int = Mode.BUS) = Line(1, Source.ATM, short, "", mode, null)

    private fun hourly(weekday: Int) = ByteArray(72).also { for (h in 6..21) it[h] = weekday.toByte() }

    @Test
    fun giroMilanoParsing() {
        val json = """{"Code":"11484","Description":"Via Torino Via S. Maria Valle","Lines":[
            {"Line":{"LineCode":"2"},"Direction":"P.le Negrelli","WaitMessage":"8 min"},
            {"Line":{"LineCode":"3"},"Direction":"Gratosoglio","WaitMessage":"in arrivo"},
            {"Line":{"LineCode":"14"},"Direction":"Lorenteggio","WaitMessage":null},
            {"Line":{"LineCode":"94"},"Direction":"x","WaitMessage":"Soppressa"}]}"""
        val w = GiroMilano.parse(json)!!
        assertEquals(listOf(8, null, null, null), w.map { it.minutes })
        assertTrue(w[1].arriving)
        assertTrue(w[3].cancelled)
        assertNull(GiroMilano.parse("<HTML>Access Denied</HTML>"))
    }

    @Test
    fun viaggiaTrenoParsing() {
        val json = """[{"numeroTreno":765,"categoriaDescrizione":"REG","destinazione":"CAMNAGO-LENTATE",
            "orarioPartenza":1795969422000,"ritardo":3,"binarioProgrammatoPartenzaDescrizione":"2","provvedimento":0}]"""
        val b = ViaggiaTreno.parse(json)!!.single()
        assertEquals("765", b.number)
        assertEquals(3, b.delayMin)
        assertEquals("2", b.platform)
        assertEquals("Camnago-Lentate", Departures.titleCase(b.destination))
    }

    @Test
    fun dayTypesAndHolidays() {
        assertEquals(0, Schedules.dayType(LocalDate.of(2026, 11, 25)))
        assertEquals(1, Schedules.dayType(LocalDate.of(2026, 11, 28)))
        assertEquals(2, Schedules.dayType(LocalDate.of(2026, 11, 29)))
        assertEquals(2, Schedules.dayType(LocalDate.of(2026, 12, 7))) // Sant'Ambrogio, Monday
        assertEquals(LocalDate.of(2027, 3, 28), Schedules.easter(2027))
        assertEquals(2, Schedules.dayType(LocalDate.of(2027, 3, 29))) // Easter Monday
    }

    @Test
    fun averageWaitIsHalfTheHeadway() {
        val sl = StopLine(line("M5", Mode.METRO), "Bignami", hourly(12))
        val e = Schedules.average(sl, wednesday)!!
        assertEquals(5.0, e.headwayMin!!, 0.01)
        assertEquals(2.5, e.inMinutes, 0.01)
        // At 23:30 there's no service: nothing within 3 hours either (until 6:00)
        assertNull(Schedules.average(sl, wednesday.withHour(23)))
        // At 5:10 it starts at 6:00
        val early = Schedules.average(sl, wednesday.withHour(5).withMinute(10))!!
        assertTrue(early.laterService)
        assertEquals(50 + 2.5, early.inMinutes, 0.01)
    }

    @Test
    fun catchableOnFoot() {
        // Live in 3 min, but the stop is 6 min away: the next one, about a headway (8 min) later
        val row = DepartureRow(line("14"), "Lorenteggio", listOf(Estimate(3.0, Kind.LIVE)), 8.0)
        assertEquals(11.0, row.catchable(6.0)!!.inMinutes, 0.01)
        assertEquals(3.0, row.catchable(2.0)!!.inMinutes, 0.01)
        // Average: walk there, then wait half a headway
        val metro = DepartureRow(line("M1", Mode.METRO), "Bisceglie", listOf(Estimate(2.0, Kind.AVERAGE, headwayMin = 4.0)), 4.0)
        assertEquals(9.0, metro.catchable(7.0)!!.inMinutes, 0.01)
        // Trains: the first one still reachable
        val trains = DepartureRow(line("S5", Mode.TRAIN), "Varese", listOf(Estimate(4.0, Kind.TRAIN), Estimate(19.0, Kind.TRAIN)), null)
        assertEquals(19.0, trains.catchable(10.0)!!.inMinutes, 0.01)
    }

    @Test
    fun walking() {
        // Duomo to Cordusio is about 300 m as the crow flies
        val d = Geo.distance(45.4642, 9.1900, 45.4655, 9.1865)
        assertTrue(d in 250.0..350.0)
        assertEquals(5.2, Geo.walkMinutes(300.0, 4.5), 0.1)
        assertEquals(90.0, Geo.bearing(45.0, 9.0, 45.0, 9.1), 0.1)
    }

    @Test
    fun databaseAroundDomodossola() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val near = db.stopsNear(45.4799, 9.1617, 500.0)
        val names = near.map { it.name }
        assertTrue(names.toString(), names.any { it == "Domodossola" })
        assertTrue(names.toString(), names.any { it == "Milano Domodossola" })
        val metro = near.first { it.name == "Domodossola" }
        val lines = db.linesAt(metro)
        assertTrue(lines.all { it.line.short == "M5" })
        val rows = Departures.rows(metro, lines, wednesday)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { it.estimates.single().kind == Kind.AVERAGE })
        // The train station: timetable departures on a weekday evening
        val station = near.first { it.name == "Milano Domodossola" }
        val sec = wednesday.toLocalTime().toSecondOfDay()
        val schedule = db.trainsFrom(station, wednesday.toLocalDate(), sec, sec + 90 * 60)
        assertTrue(schedule.isNotEmpty())
        // With a live board, the line name comes from the timetable by train number
        val first = schedule.first()
        val board = listOf(TrainBoardEntry(first.train, "REG", "SARONNO", wednesday.toInstant().plusSeconds(600), 4, "1", false))
        val trainRows = Departures.rows(station, db.linesAt(station), wednesday, board = board, schedule = schedule)
        assertEquals(first.line.short, trainRows.single().line.short)
        assertEquals(14.0, trainRows.single().estimates.single().inMinutes, 0.01)
    }

    @Test
    fun surfaceStopWithLiveTimes() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val stop = db.stopsNear(45.4608, 9.1832, 100.0).first { it.code == "11484" }
        val atm = GiroMilano.parse("""{"Lines":[{"Line":{"LineCode":"2"},"Direction":"P.le Negrelli","WaitMessage":"8 min"},
            {"Line":{"LineCode":"3"},"Direction":"1","WaitMessage":"in arrivo"}]}""")
        val rows = Departures.rows(stop, db.linesAt(stop), wednesday, atm = atm)
        // Sorted by expected wait: arriving, then the 14's average, then the live 8 min
        assertEquals(listOf("3", "14", "2"), rows.map { it.line.short })
        assertTrue(rows[0].estimates.single().arriving)
        assertEquals("Gratosoglio", rows[0].headsign) // ATM's "1" isn't a destination
        assertEquals(Kind.AVERAGE, rows[1].estimates.single().kind) // no live time for the 14
        assertNotNull(rows[1].headwayMin)
        assertEquals("P.le Negrelli", rows[2].headsign) // ATM's direction text wins
    }

    @Test
    fun searchByName() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        assertEquals("p ta romana", TransitDb.normalize("P.ta Romàna"))
        val r = db.search("domodossola", 45.48, 9.16).map { it.name }
        assertTrue(r.toString(), "Domodossola" in r && "Milano Domodossola" in r)
        // Stations before stop poles of the same name
        assertTrue(r.indexOf("Domodossola") < r.indexOf("Domodossola FN M5"))
        assertTrue(db.search("centrale", null, null).any { it.name == "Milano Centrale" })
        assertTrue(db.search("  ", null, null).isEmpty())
    }

    @Test
    fun nearestWidensTheSearch() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val near = db.nearest(45.4799, 9.1617, 60)
        assertEquals(60, near.size)
        val d = near.map { Geo.distance(45.4799, 9.1617, it.lat, it.lon) }
        assertEquals(d.sorted(), d)
    }

    @Test
    fun trafficBulletins() {
        val json = """{"Lines":[{"Line":{"LineCode":"19"},"Direction":"0","WaitMessage":"4 min","TrafficBulletins":[
            {"Title":"Linea 19: deviazione","Body":"<p>Per lavori in via Mac Mahon<br/>il tram &egrave; deviato.</p>",
             "PublicationDate":"2026-11-20T00:00:00","ExpirationDate":"2099-12-31T23:59:00"},
            {"Title":"Vecchio avviso","Body":"finito","ExpirationDate":"/Date(1000)/"}]}]}"""
        val w = GiroMilano.parse(json)!!.single()
        assertEquals(1, w.bulletins.size)
        assertEquals("Linea 19: deviazione", w.bulletins[0].title)
        assertEquals("Per lavori in via Mac Mahon\nil tram è deviato.", w.bulletins[0].body)
        // The notice reaches the line's row at the stop
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val stop = db.stopsNear(45.4806, 9.1628, 300.0).first { s -> db.linesAt(s).any { it.line.short == "19" } }
        val row = Departures.rows(stop, db.linesAt(stop), wednesday, atm = listOf(w)).first { it.line.short == "19" }
        assertEquals(listOf("Linea 19: deviazione"), row.notices.map { it.title })
        // A stop without notices
        assertTrue(GiroMilano.parse("""{"Lines":[{"Line":{"LineCode":"2"},"WaitMessage":"3 min"}]}""")!!.single().bulletins.isEmpty())
    }

    @Test
    fun metroStatus() {
        val html = javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
        val r = io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage(html)!!
        assertEquals(listOf("M1", "M2", "M3", "M4", "M5"), r.lines.map { it.line })
        assertEquals("Regolare", r.lines[0].directions.single().text)
        assertEquals("Circolazione rallentata", r.lines[4].directions.single().text)
        assertEquals(io.github.ljlies.trasportami.realtime.Severity.WARN, r.lines[4].severity)
        assertTrue(r.message!!.startsWith("M5: circolazione rallentata"))
        assertTrue(r.message!!.contains("\nSi prevede"))
        assertEquals(io.github.ljlies.trasportami.realtime.Severity.ALERT, io.github.ljlies.trasportami.realtime.MetroStatus.severity("Tratta sospesa"))
        assertNull(io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage("<html>Access Denied</html>"))
        // A line-wide status marks every direction of the line at a nearby station
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val domo = db.stopsNear(45.4799, 9.1617, 500.0).first { it.name == "Domodossola" }
        val rows = Departures.rows(domo, db.linesAt(domo), wednesday, metro = r.lines)
        assertTrue(rows.all { it.status?.text == "Circolazione rallentata" })
        // Per-direction statuses (if ATM ever gives them) stay on their direction
        val dirs = listOf(io.github.ljlies.trasportami.realtime.MetroLine("M5", listOf(
            io.github.ljlies.trasportami.realtime.MetroDirection("Bignami", "Rallentata"),
            io.github.ljlies.trasportami.realtime.MetroDirection("San Siro Stadio", "Regolare"))))
        val rows2 = Departures.rows(domo, db.linesAt(domo), wednesday, metro = dirs)
        assertEquals("Rallentata", rows2.first { it.headsign == "Bignami" }.status?.text)
        assertNull(rows2.first { it.headsign != "Bignami" }.status)
    }

    @Test
    fun hurryRingsOnceWhenFallingBehind() {
        val h = io.github.ljlies.trasportami.nearby.HurryCheck()
        // On time: 4 min walk, leaves in 6
        assertFalse(h.update(240.0, 360.0, 0))
        // The bus is early: leaves in 3, still 4 min away -> ring, once
        assertTrue(h.update(240.0, 180.0, 10_000))
        assertFalse(h.update(230.0, 170.0, 20_000))
        // Hovering at the limit doesn't re-arm
        assertFalse(h.update(170.0, 175.0, 30_000))
        assertFalse(h.update(200.0, 170.0, 40_000))
        // Well ahead again (re-armed), then behind again after the minimum gap -> rings again
        assertFalse(h.update(60.0, 170.0, 150_000))
        assertTrue(h.update(200.0, 160.0, 200_000))
        // Departed long ago: quiet
        assertFalse(io.github.ljlies.trasportami.nearby.HurryCheck().update(300.0, -60.0, 0))
    }

    @Test
    fun atmNoticeBoard() {
        val json = javaClass.classLoader!!.getResource("atm/alerts.json")!!.readText()
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(json)!!
        assertEquals(12231L, b.id)
        assertTrue(b.items.none { it.text.trim('-', ' ', '\u00a0').isEmpty() })
        assertEquals(setOf("92"), b.items.first { it.text.contains("Filobus 92") }.lines)
        assertEquals(setOf("2", "14", "19", "B16"), b.items.first { it.text.contains("Linee") }.lines)
        assertEquals(setOf("4"), b.items.first { it.text.contains("Tram 4") }.lines)
        assertEquals(setOf("90", "91"), b.items.first { it.text.contains("90/91") }.lines)
        assertEquals(setOf("M2"), b.items.first { it.text.contains("M2.") }.lines)
        // Items under "🚧 Cantieri:" take its emoji; the key stays ATM's text's
        val tram4 = b.items.first { it.text.contains("Tram 4") }
        assertEquals("🚧 Tram 4. È sostituito dal bus B4 tra Niguarda e Parco Nord (fermate dei bus).", tram4.text)
        assertEquals(tram4.original.hashCode().toUInt().toString(16), tram4.key)
        assertTrue(b.items.first { it.text.contains("Filobus 92") }.text.startsWith("🚦Filobus"))
        // A lift out of order isn't news about the metro running
        assertTrue(b.metro.isEmpty())
        assertTrue(b.items.first { it.text.contains("parcheggi") }.lines.isEmpty())
        assertTrue(tram4.text.contains("È sostituito"))
        assertEquals(1, b.forLine("19").size)
        assertEquals("È à é ’ ' \uD83D\uDEA6", GiroMilano.decodeEntities("&Egrave; &agrave; &eacute; &rsquo; &#39; &#x1F6A6;"))
        // On the nearby rows of line 19
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val stop = db.stopsNear(45.4806, 9.1628, 300.0).first { s -> db.linesAt(s).any { it.line.short == "19" } }
        val row = Departures.rows(stop, db.linesAt(stop), wednesday, alerts = b).first { it.line.short == "19" }
        assertTrue(row.notices.any { it.body.contains("maggiori tempi") })
        // With the planned changes: the board's notice first, then the article, linked
        val changes = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText())
        val both = Departures.rows(stop, db.linesAt(stop), wednesday, alerts = b, changes = changes).first { it.line.short == "19" }
        assertTrue(both.notices.first().board)
        val article = both.notices.single { !it.board }
        assertEquals("Tram 19: deviazione", article.title)
        assertNotNull(article.url)
    }

    @Test
    fun boardSectionsAndMetroClosures() {
        // A strike: ":: Metropolitane" headings, items with no emoji of their own
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts_strike.json")!!.readText())!!
        assertTrue(b.items.none { it.text.contains("::") || it.text.trim('-', ' ', '\u00a0').isEmpty() })
        val closed = b.items.first { it.text.contains("sono chiuse") }
        assertEquals("ℹ️ M1, M2 e M3 sono chiuse", closed.text)
        assertEquals("Metropolitane", closed.section)
        assertEquals(setOf("M1", "M2", "M3"), closed.lines)
        assertEquals("Linee di superficie", b.items.first { it.text.contains("Tram, bus") }.section)
        // "Dopo l'1" is after 1 am, not tram 1
        assertTrue(b.items.first { it.text.contains("Dopo l") }.lines.isEmpty())
        // The metro lines the board talks about, M4 and M5 "staying open" included
        assertEquals(setOf("M1", "M2", "M3", "M4", "M5"), b.metro.flatMap { it.metroLines }.toSet())
        // "Important" tells them even when the status table says nothing yet
        val imp = io.github.ljlies.trasportami.news.NewsCheck.relevant("important", emptySet(), null, null, b)
        assertEquals(2, imp.size)
        assertEquals("", io.github.ljlies.trasportami.realtime.AtmAlerts.leadingEmoji("x") ?: "")
        assertEquals("🅿️", io.github.ljlies.trasportami.realtime.AtmAlerts.leadingEmoji("🅿️ I parcheggi"))
        // ATM may leave no space after the emoji
        assertEquals("🎄", io.github.ljlies.trasportami.realtime.AtmAlerts.leadingEmoji("🎄Le linee metropolitane"))
        for (e in listOf("🎄", "🟢", "✅", "🪧")) assertTrue(e, io.github.ljlies.trasportami.ui.hasBoardIcon(e))
        assertFalse(io.github.ljlies.trasportami.ui.hasBoardIcon("🦄"))
        // Closed means not running; closing early or in part doesn't
        val ms = io.github.ljlies.trasportami.realtime.MetroStatus
        assertTrue(ms.closed("Chiusa")); assertTrue(ms.closed("Sospesa")); assertTrue(ms.closed("Closed"))
        assertFalse(ms.closed("Chiusura anticipata")); assertFalse(ms.closed("Sospesa tra Cadorna e Lotto")); assertFalse(ms.closed("Rallentata"))
        // A closed metro line's rows: no wait, after the rest
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val stop = db.stopsNear(45.4806, 9.1628, 2000.0).first { s -> s.mode and io.github.ljlies.trasportami.transit.Mode.METRO != 0 }
        val line = db.linesAt(stop).first().line.short
        val m = listOf(io.github.ljlies.trasportami.realtime.MetroLine(line, listOf(io.github.ljlies.trasportami.realtime.MetroDirection("", "Chiusa"))))
        val rows = Departures.rows(stop, db.linesAt(stop), wednesday, metro = m).filter { it.line.short == line }
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { r -> r.estimates.single().noService && r.headwayMin == null && r.catchable(5.0) == null })
    }

    @Test
    fun datesAreNotLines() {
        val lines = io.github.ljlies.trasportami.realtime.AtmAlerts::linesIn
        for (d in listOf("Venerdì 1 gennaio.", "30 e 31 dicembre", "Friday 1 January.", "1° maggio")) assertEquals(d, emptySet<String>(), lines(d))
        assertEquals(setOf("4"), lines("Tram 4, 7 gennaio"))
        assertEquals(setOf("1", "19"), lines("Tram 1 e 19."))
    }

    @Test
    fun boardIntroductions() {
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts_demonstration.json")!!.readText())!!
        fun item(part: String) = b.items.first { it.text.contains(part) }
        assertEquals(2, b.items.count { it.isIntro })
        val tram5 = item("Tram 5.")
        assertTrue(item("Stiamo cambiando").isIntro)
        assertEquals(item("Stiamo cambiando").text, tram5.intro)
        // The paragraphs after the list go with it; the separator ends it
        assertTrue(item("Considerate").closing); assertTrue(item("Percorso").closing)
        assertNull(item("orario festivo").intro); assertFalse(item("orario festivo").isIntro)
        assertEquals("🚧 Cantieri: queste linee sono deviate.", item("Tram 4.").intro)
        // Told with the user's lines, once for each list, and never by itself
        val n = io.github.ljlies.trasportami.news.NewsCheck
        fun told(mode: String, vararg lines: String) = n.relevant(mode, emptySet(), null, null, b, lines.toSet())
        assertEquals("⚠️ C’è una manifestazione in zona Stazione Centrale. Stiamo cambiando il servizio di queste linee:\nTram 5. Nelle due direzioni devia e salta le fermate tra viale Tunisia e Centrale Fs M2 M3", n.text(told("off", "5")))
        assertEquals(1, Regex("manifestazione").findAll(n.text(told("off", "5", "60", "4"))).count())
        assertTrue(told("important").isEmpty())
        assertTrue(told("all").none { it.text.contains("Stiamo cambiando") })
        assertEquals(1, Regex("Stiamo cambiando").findAll(n.text(told("all"))).count())
        assertTrue(n.text(told("all")).contains("manifestazione"))
        // A paragraph about a line doesn't introduce the list after it, nor does one past a separator
        fun parse(html: String) = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(org.json.JSONObject().put("alert_text", html).toString())!!.items
        assertTrue(parse("<p><strong>Tram 1.</strong> Devia.</p><ul><li>Tram 5. Devia</li></ul>").none { it.isIntro || it.intro != null })
        assertTrue(parse("<p>Buone feste.</p><p>---</p><ul><li>Tram 5. Devia</li></ul>").none { it.isIntro || it.intro != null })
        // Two lists in a row, each with its own
        val two = parse("<p>Prima:</p><ul><li>Tram 1. Devia</li></ul><p>Seconda:</p><ul><li>Tram 5. Devia</li></ul>")
        assertEquals(listOf(null, "ℹ️ Prima:", null, "ℹ️ Seconda:"), two.map { it.intro })
        assertTrue(two.none { it.closing })
    }

    @Test
    fun boardsKeptForDiagnostics() {
        val file = java.io.File.createTempFile("boards", ".jsonl").apply { delete() }
        val atm = io.github.ljlies.trasportami.realtime.AtmAlerts
        fun board(n: Int) = atm.parse(org.json.JSONObject().put("id", n).put("alert_title", "Avviso $n").put("alert_text", "<p>Tram $n. Dèvia</p>").toString())!!
        val day = 24 * 60 * 60 * 1000L
        val log = io.github.ljlies.trasportami.diag.BoardLog(file)
        fun ids() = log.json().getJSONArray("boards").let { a -> (0 until a.length()).map { a.getJSONObject(it).getInt("id") } }
        assertEquals(0, log.count())
        // The same board again isn't added; one that comes back is
        log.add(board(1), false, day); log.add(board(1), false, day + 1); log.add(board(2), false, 2 * day); log.add(board(1), false, 3 * day)
        assertEquals(listOf(1, 2, 1), ids())
        // Kept as it came: the app reads the same notices from it
        assertEquals(board(2).items, atm.parse(log.json().getJSONArray("boards").getJSONObject(1).toString())!!.items)
        // A line cut short is passed over, and goes with the ones past 60 days
        file.appendText("{\"seenAt\":\n")
        assertEquals(listOf(1, 2, 1), ids())
        log.add(board(3), false, 62 * day)
        assertEquals(listOf(1, 3), ids())
        // Within its size, keeping the latest
        val small = io.github.ljlies.trasportami.diag.BoardLog(file, 2_000)
        for (n in 4..60) small.add(board(n), false, 62 * day + n)
        assertTrue(file.length() <= 2_000)
        assertEquals(60, ids().last()); assertTrue(ids().size > 5)
        file.delete()
    }

    @Test
    fun newBoardNoticesSoundWhileTheOldAreShowing() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        val job = io.github.ljlies.trasportami.news.NewsJob
        job.createChannels(app)
        fun item(n: Int) = io.github.ljlies.trasportami.news.NewsItem("alert:$n", "Tram $n. Devia", false)
        fun quiet(): Boolean = nm.activeNotifications.single { it.id == 4202 }.notification.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0
        job.showBoard(app, 4202, "news", null, listOf(item(1)), emptySet())
        assertFalse(quiet())
        // A second one while the first is still showing
        job.showBoard(app, 4202, "news", null, listOf(item(1), item(2)), setOf("alert:1"))
        assertFalse(quiet())
        // One gone, nothing new
        job.showBoard(app, 4202, "news", null, listOf(item(2)), setOf("alert:1", "alert:2"))
        assertTrue(quiet())
        // Dismissed, it stays so, until Diagnostics asks for everything again
        nm.cancelAll()
        job.showBoard(app, 4202, "news", null, listOf(item(2)), setOf("alert:2"))
        assertTrue(nm.activeNotifications.isEmpty())
        job.forgetTold(app)
        job.showBoard(app, 4202, "news", null, listOf(item(2)), io.github.ljlies.trasportami.Settings(app).newsSeen)
        assertFalse(quiet())
    }

    @Test
    fun plannedChangesFromTheHomepage() {
        val c = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText())
        assertEquals(4, c.size)
        assertEquals("Tram 19: deviazione", c[0].title); assertEquals("01/12", c[0].date); assertEquals(setOf("19"), c[0].lines)
        assertEquals("https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/Tram19deviazione%201_2.aspx", c[0].url)
        assertEquals(setOf("4", "96", "97", "N25"), c[1].lines)
        assertEquals("https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/Linee.aspx", c[1].url)
        // No colon, no lines: "4 dicembre" is not tram 4. A strike concerns every line anyway
        assertTrue(c[2].lines.isEmpty()); assertTrue(c[2].isStrike); assertTrue(c[2].concerns("M3"))
        assertEquals("Sciopero generale nazionale venerdì 4 dicembre", c[2].title)
        assertTrue(c[3].lines.isEmpty()); assertFalse(c[3].concerns("19"))
    }

    @Test
    fun plannedChangesFromTheFullList() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("changes", 0)
        // A new one each time, as after a reboot: all it knows is in the preferences
        fun list() = io.github.ljlies.trasportami.news.ChangeList(prefs)
        fun change(n: Int, title: String = "Tram $n: deviazione") = io.github.ljlies.trasportami.realtime.ServiceChange(
            title, null, "https://www.atm.it/$n.aspx", io.github.ljlies.trasportami.realtime.AtmAlerts.linesIn(title.substringBefore(':')))
        val hour = 3_600_000L
        var now = 1_000 * hour
        fun news(mine: Set<String>, vararg c: io.github.ljlies.trasportami.realtime.ServiceChange, told: List<io.github.ljlies.trasportami.news.NewsItem> = emptyList()) =
            list().news(c.toList(), mine, told, now).map { it.url.substringAfterLast('/').substringBefore('.').toInt() }
        // The first time, nothing is told
        assertTrue(list().due(now))
        assertEquals(emptyList<Int>(), news(setOf("4"), change(4), change(5)))
        assertFalse(list().due(now + 2 * hour)); assertTrue(list().due(now + 3 * hour))
        // Then what's new, once, for the user's lines
        now += 3 * hour
        assertEquals(listOf(40), news(setOf("4"), change(4), change(5), change(7), change(40, "Tram 4 e 5: cambia percorso")))
        now += 3 * hour
        assertEquals(emptyList<Int>(), news(setOf("4"), change(4), change(5), change(7), change(40, "Tram 4 e 5: cambia percorso")))
        // Told from the list, not again from the homepage; one that wasn't is the homepage's to tell
        assertTrue(list().told(change(40))); assertFalse(list().told(change(7)))
        // A line starred later: what was there already isn't news
        assertEquals(emptyList<Int>(), news(setOf("4", "7"), change(4), change(5), change(7)))
        // Missing from one page, then back
        assertEquals(emptyList<Int>(), news(setOf("4"), change(5)))
        assertEquals(emptyList<Int>(), news(setOf("4"), change(4), change(5)))
        // Already told from the homepage, with its shortened title and another address
        val home = io.github.ljlies.trasportami.news.NewsCheck.item(change(90, "Tram 4 e 9: cambiano percorso durante..."), emptySet())
        assertEquals(emptyList<Int>(), news(setOf("4"), change(9, "Tram 4 e 9: cambiano percorso durante i lavori"), told = listOf(home)))
        // Not read for weeks: a fresh start
        now += 21 * 24 * hour
        assertEquals(emptyList<Int>(), news(setOf("4"), change(41, "Tram 4: altro")))
        // Told from the homepage, then gone from it: neither the homepage nor the list tells it again
        list().tell(listOf(io.github.ljlies.trasportami.news.NewsCheck.item(change(42), emptySet())))
        assertTrue(list().told(change(42)))
        assertEquals(emptyList<Int>(), news(setOf("42"), change(42)))
        // Asked for from Diagnostics: all of them, once
        list().forget()
        assertTrue(list().due(now))
        assertEquals(listOf(4, 41), news(setOf("4"), change(4), change(5), change(41, "Tram 4: altro")))
        assertEquals(emptyList<Int>(), news(setOf("4"), change(4), change(5), change(41, "Tram 4: altro")))
    }

    @Test
    fun aPageThatCantBeReadForgetsNothing() {
        val n = io.github.ljlies.trasportami.news.NewsCheck
        val seen = setOf("metro:M1::Rallentata", "change:x", "alert:y", "trenord:z")
        val page = io.github.ljlies.trasportami.realtime.AtmHomepage
        val good = page.parse(javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText())
        val board = io.github.ljlies.trasportami.realtime.AlertBoard(1, "", emptyList())
        assertEquals(seen, n.unread(seen, null, null, null).toSet())
        // The homepage answers, but with something else
        assertEquals(setOf("metro:M1::Rallentata", "change:x", "trenord:z"), n.unread(seen, page.parse("<p>Sito in manutenzione</p>"), board, null).toSet())
        assertEquals(setOf("trenord:z"), n.unread(seen, good, board, null).toSet())
    }

    @Test
    fun backgroundNewsSelection() {
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts.json")!!.readText())!!
        val html = javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
        val m = io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage(html)!!
        val c = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(html)
        val n = io.github.ljlies.trasportami.news.NewsCheck
        // Off, nothing watched: nothing
        assertTrue(n.relevant("off", emptySet(), m, c, b).isEmpty())
        // Off, travelling on M5: the M5 slowdown and the strike, as on your line
        val onM5 = n.relevant("off", setOf("M5"), m, c, b)
        assertEquals(2, onM5.size); assertTrue(onM5.all { it.onWatchedLine })
        assertNotNull(onM5.first { it.key.startsWith("change:") }.url)
        // Important (and the old "metro"): metro disruptions and planned changes, no board notices
        for (mode in listOf("important", "metro")) {
            val imp = n.relevant(mode, emptySet(), m, c, b)
            assertTrue(imp.all { it.key.startsWith("metro:") || it.key.startsWith("change:") })
            assertEquals(4, imp.count { it.key.startsWith("change:") })
        }
        // ...but the board's notices for a watched line still come
        assertTrue(n.relevant("important", setOf("19"), m, c, b).any { it.key.startsWith("alert:") && it.onWatchedLine })
        // Board: the notices, without the car parks
        val board = n.relevant("board", emptySet(), m, c, b).filter { it.key.startsWith("alert:") }
        assertTrue(board.isNotEmpty()); assertTrue(board.none { it.text.contains("parcheggi") })
        // All: the car parks too, the line-19 notice flagged when watching 19
        val all = n.relevant("all", setOf("19"), m, c, b)
        assertTrue(all.any { it.text.contains("parcheggi") })
        assertTrue(all.first { it.key.startsWith("alert:") && it.text.contains("Linee") }.onWatchedLine)
        // A starred line: its news in any mode, at the regular pace (not "on your line")
        val starred = n.relevant("off", emptySet(), m, c, b, favorites = setOf("19"))
        assertTrue(starred.any { it.key.startsWith("alert:") && it.text.contains("Linee") })
        assertTrue(starred.any { it.key.startsWith("change:") && it.text.contains("Tram 19") })
        assertTrue(starred.none { it.onWatchedLine })
        assertTrue(starred.none { it.key.startsWith("metro:") })
        assertTrue(n.relevant("important", emptySet(), m, c, b, favorites = setOf("19")).any { it.key.startsWith("alert:") })
        // The nightly closure: "Chiusa" at night with no reason is no news; with one, or by day, it is
        val rome = java.time.ZoneId.of("Europe/Rome")
        val night = java.time.ZonedDateTime.of(2026, 12, 10, 0, 42, 0, 0, rome)
        val day = java.time.ZonedDateTime.of(2026, 12, 10, 6, 30, 0, 0, rome)
        fun closed(msg: String?) = io.github.ljlies.trasportami.realtime.MetroReport(listOf(io.github.ljlies.trasportami.realtime.MetroLine("M2", listOf(io.github.ljlies.trasportami.realtime.MetroDirection("", "Chiusa")))), msg)
        fun told(msg: String?, at: java.time.ZonedDateTime) = n.relevant("all", setOf("M2"), closed(msg), null, null, now = at).size
        assertEquals(0, told(null, night))
        assertEquals(0, told("M5: circolazione rallentata per un guasto.", night))
        assertEquals(1, told("M2 chiusa per sciopero.", night))
        assertEquals(1, told("Linee chiuse per un allagamento.", night))
        assertEquals(1, told(null, day))
        // In Milan's time, wherever the phone is (23:42 UTC is 00:42 in Milan)
        assertEquals(0, told(null, java.time.ZonedDateTime.of(2026, 12, 9, 23, 42, 0, 0, java.time.ZoneOffset.UTC)))
        assertFalse(n.routineClosure("M2", "Circolazione rallentata", null, night))
    }

    @Test
    fun infoTrafficoArticlesAndList() {
        val it = io.github.ljlies.trasportami.realtime.InfoTraffico
        val html = javaClass.classLoader!!.getResource("atm/article.html")!!.readText()
        val a = it.parseArticle(html)!!
        assertEquals("Tram 19: deviazione", a.title)
        assertEquals(
            "Da lunedì i tram deviano tra Cenisio e Piazza Castelli.\nSono sospese queste fermate:\n" +
                "via Mac Mahon/via Cenisio\nvia Mac Mahon/via Bramante\nVerso Lambrate il percorso non cambia.", a.body,
        )
        // The article's own English version, not the site header's English homepage
        assertEquals("https://www.atm.it/en/ViaggiaConNoi/InfoTraffico/Pages/Tram19diverted.aspx", it.englishUrl(html))
        assertNull(it.englishUrl(html.replace("Tram19diverted", "x").replace(">English</a> <br>", ">Altro</a> <br>")))
        // The full list, merged with the homepage's newest (dates kept, full titles)
        val list = it.parseIndex("""<a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx">Cambiamenti</a>
            <a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/Linee.aspx">Linee 4, 96, 97 e N25: cambiano servizio nei giorni dei mercatini di Natale</a>
            <a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/M2sera.aspx">M2: ultime partenze serali da Gobba e Gessate</a>""")
        assertEquals(2, list.size); assertEquals(setOf("M2"), list[1].lines)
        val home = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText())
        val merged = it.merge(home, list)
        assertEquals(5, merged.size)
        val markets = merged.single { m -> "N25" in m.lines }
        assertEquals("Linee 4, 96, 97 e N25: cambiano servizio nei giorni dei mercatini di Natale", markets.title)
        assertEquals("30/11", markets.date)
        assertEquals("M2: ultime partenze serali da Gobba e Gessate", merged.last().title)
        // GiroMilano's notice is the same article: it gets the address, the list adds no copy;
        // a metro line gets the articles naming it
        val own = listOf(io.github.ljlies.trasportami.realtime.Bulletin("LINEE 4, 96, 97 e N25: cambiano servizio nei giorni dei mercatini di Natale", "Testo"))
        val n = Departures.notices("96", own, merged, null)
        assertEquals(1, n.size); assertEquals("Testo", n[0].body); assertEquals(markets.url, n[0].url)
        assertEquals(listOf("M2: ultime partenze serali da Gobba e Gessate"), Departures.notices("M2", emptyList(), merged, null).map { b -> b.title })
    }

    @Test
    fun articlesRetitledOnOneSide() {
        val it = io.github.ljlies.trasportami.realtime.InfoTraffico
        // Seen in December 2026: GiroMilano and the InfoTraffico list titling the same article differently
        assertTrue(it.sameArticle("Linee 4, 7 e 86: cambia servizio", "Linea 86: cambia servizio"))
        assertTrue(it.sameArticle("Bus 700, 707, 709, 713 e 727: cambiamenti al servizio", "Bus 700, 713, 727, 728 e 729: cambiamenti al servizio"))
        assertTrue(it.sameArticle("Linee 4, B4, 42, 51, 52, 83, 166 e 172: deviano dal 6 ottobre", "Linee 4, B4, 42, 51, 52, 83, 166 e 172: deviazioni"))
        // ...but different articles about the same line stay apart
        assertFalse(it.sameArticle("Bus 44: fermata spostata", "Bus 44 e Q44: fermate sospese"))
        assertFalse(it.sameArticle("Bus 65 e 79: fermata sospesa", "Bus 65: deviazione"))
        assertFalse(it.sameArticle("Bus 47: deviazione", "Bus 47 e 95: deviazioni"))
        // GiroMilano's text can start with a link to the English version
        val b = io.github.ljlies.trasportami.realtime.GiroMilano.bulletins(org.json.JSONArray(
            """[{"Title": "Tram 16: devia e cambia capolinea", "Body": "<p><a href=\"/en/ViaggiaConNoi/InfoTraffico/Pages/Tram16.aspx\">English version</a></p><p>Continuano i lavori.</p>"}]"""))
        assertEquals("Continuano i lavori.", b.single().body)
        assertEquals("https://www.atm.it/en/ViaggiaConNoi/InfoTraffico/Pages/Tram16.aspx", b.single().englishUrl)
    }

    @Test
    fun noticeSurveyHelpers() {
        val html = """<a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx">Cambiamenti programmati al servizio</a>
            <a title="x" href="/it/ViaggiaConNoi/InfoTraffico/Pagine/buscinquanta7.aspx">Bus 57: cambiamenti al servizio</a>
            <a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/Sciopero4dic.aspx">Sciopero generale nazionale venerd&igrave; 4 dicembre</a>
            <a href="/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx#linkbody">1 - Contenuto pagina</a>"""
        val a = io.github.ljlies.trasportami.diag.NoticeSurvey.parseIndex(html)
        assertEquals(listOf("Bus 57: cambiamenti al servizio", "Sciopero generale nazionale venerdì 4 dicembre"), a.map { it.title })
        assertEquals(setOf("57"), a[0].lines); assertTrue(a[1].lines.isEmpty())
        assertEquals("https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/buscinquanta7.aspx", a[0].url)
        assertTrue(io.github.ljlies.trasportami.diag.NoticeSurvey.same("Bus 57: cambiamenti al servizio", "BUS 57 - cambiamenti al servizio "))
        assertFalse(io.github.ljlies.trasportami.diag.NoticeSurvey.same("Bus 57", "Bus 5"))
        // Every ATM bus and tram line, from a few dozen stops
        val cover = TransitDb.get(RuntimeEnvironment.getApplication()).stopsCoveringSurfaceLines()
        assertTrue(cover.size in 20..120)
        assertTrue(cover.flatMap { it.second }.containsAll(listOf("19", "57", "90", "91")))
    }

    @Test
    fun routeNamesTidied() {
        val r = { s: String -> io.github.ljlies.trasportami.ui.routeName(s) }
        assertEquals("Lunigiana - 24 Maggio", r("Lunigiana -24 Maggio"))
        assertEquals("Lambrate - Castelli", r("Lambrate - Castelli"))
        assertEquals("Lambrate - Castelli", r("Lambrate-  Castelli"))
        assertEquals("Sesto-Cinisello - Duomo", r("Sesto-Cinisello - Duomo"))
    }

    @Test
    fun walkingPaceIsLearnedFromTheWalkOnly() {
        val p = io.github.ljlies.trasportami.nearby.PaceLearner()
        p.onDistance(500.0, 0)
        p.onDistance(500.0, 120_000)   // two minutes before setting off: not counted
        p.onDistance(460.0, 180_000)   // set off
        p.onDistance(30.0, 180_000 + 7 * 60_000)
        // 460 m x 1.3 in 7 minutes = about 5.1 km/h
        assertEquals(5.1, p.arrived(180_000 + 7 * 60_000)!!, 0.1)
        // Too short a walk, or never set off: no sample
        assertNull(io.github.ljlies.trasportami.nearby.PaceLearner().apply { onDistance(80.0, 0); onDistance(40.0, 1000) }.arrived(120_000))
        assertNull(io.github.ljlies.trasportami.nearby.PaceLearner().apply { onDistance(400.0, 0) }.arrived(600_000))
        assertEquals(4.5 * 0.6 + 5.5 * 0.4, io.github.ljlies.trasportami.nearby.PaceLearner.blend(4.5, 5.5, 0), 0.001)
    }

    @Test
    fun slowedMetroDoublesTheWait() {
        val db = TransitDb.get(RuntimeEnvironment.getApplication())
        val domo = db.stopsNear(45.4799, 9.1617, 500.0).first { it.name == "Domodossola" }
        val normal = Departures.rows(domo, db.linesAt(domo), wednesday).first()
        val slow = Departures.rows(domo, db.linesAt(domo), wednesday, metro = listOf(io.github.ljlies.trasportami.realtime.MetroLine("M5",
            listOf(io.github.ljlies.trasportami.realtime.MetroDirection("", "Rallentata"))))).first { it.headsign == normal.headsign }
        assertEquals(normal.estimates.single().inMinutes * 2, slow.estimates.single().inMinutes, 0.01)
    }
}
