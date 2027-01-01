// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.click
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.assertIsDisplayed
import io.github.ljlies.trasportami.ticket.StationNames
import io.github.ljlies.trasportami.ticket.StibmTicket
import io.github.ljlies.trasportami.ticket.TicketDump
import io.github.ljlies.trasportami.ticket.TicketState
import io.github.ljlies.trasportami.ticket.TicketStore
import io.github.ljlies.trasportami.ticket.unknownCodes
import io.github.ljlies.trasportami.ui.AboutScreen
import io.github.ljlies.trasportami.ui.ContributeContent
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import io.github.ljlies.trasportami.ui.DiagnosticsScreen
import io.github.ljlies.trasportami.ui.ShareDiagnosticsScreen
import io.github.ljlies.trasportami.ui.ShareScansScreen
import io.github.ljlies.trasportami.ui.SettingsScreen
import io.github.ljlies.trasportami.ui.TicketScaffold
import io.github.ljlies.trasportami.ui.TrasportaMiTheme
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/** Renders the screens to PNGs for a look; only when -Pscreenshots=DIR is given. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @org.junit.Before
    fun milanTime() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Rome"))
    }

    private fun dump(name: String): TicketDump =
        TicketDump.fromMetrodroidJson(JSONObject(javaClass.classLoader!!.getResource("milan/$name.json")!!.readText()))

    private fun shoot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")
        assumeTrue(dir != null)
        // Fixed frames: the pulsing scan prompt and dialogs never go idle on their own
        compose.mainClock.autoAdvance = false
        compose.setContent { TrasportaMiTheme(dark = dark) { content() } }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir!!).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val names by lazy { StationNames.load(RuntimeEnvironment.getApplication()) }

    /** The ticket screen as it looks [minutesLater] after reading [name]. */
    private fun ticketState(name: String, history: List<String> = emptyList()) = ticketState(dump(name), history.map(::dump))

    private fun ticketState(dump: TicketDump, history: List<TicketDump>): TicketState {
        val store = TicketStore(File.createTempFile("scans", ".json").apply { delete() })
        for (h in history) store.add(h)
        val t = StibmTicket(dump)
        store.add(t.dump)
        return TicketState(ticket = t, journey = store.journeyTimes(t, 90), names = names)
    }

    private fun ticketScreen(file: String, state: TicketState, minutesLater: Long, dark: Boolean = false, nfc: Boolean? = true) =
        shoot(file, dark) {
            TicketScaffold(
                state, nfc, Instant.ofEpochMilli(state.ticket?.dump?.scannedAt ?: 0).plusSeconds(minutesLater * 60),
                reminderOn = true, snackbar = SnackbarHostState(), onSettings = {}, onReminder = {},
            )
        }

    @Test fun empty() = ticketScreen("01-scan", TicketState(), 0)

    @Test fun nfcOff() = ticketScreen("02-nfc-off", TicketState(), 0, nfc = false)

    @Test fun active() = ticketScreen("03-active", ticketState("a_after_tapout", listOf("a_after_topup", "a_after_tapin")), 3)

    @Test fun assumed() = ticketScreen("04-active-assumed", ticketState("a_trip1_after_tapout"), 2)

    @Test fun nearlyOver() = ticketScreen("05-nearly-over-dark", ticketState("a_after_tapin"), 83, dark = true)

    @Test fun expired() = ticketScreen("06-expired", ticketState("used_after_topup"), 0)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun twoTripsItalian() = ticketScreen("06f-two-trips-it",
        ticketState("b_trip2_after_tapout", listOf("b_trip1_after_tapin", "b_trip1_after_tapout", "b_trip2_after_reentry")), 1)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun busTramItalian() = ticketScreen("06g-bus-tram-it", ticketState("b_ticket_bus_tram"), 0)

    /** The same bus/tram validation as if read right after it, while the ticket is valid. */
    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun busTramActiveItalian() {
        val d = dump("b_ticket_bus_tram")
        val at = java.time.ZonedDateTime.of(2026, 11, 3, 18, 27, 0, 0, java.time.ZoneId.of("Europe/Rome")).toInstant().toEpochMilli()
        val t = StibmTicket(TicketDump(d.pages, d.counters, at))
        val state = TicketState(ticket = t, journey = io.github.ljlies.trasportami.ticket.JourneyClock.resolve(t, 90, null, null), names = names)
        ticketScreen("06h-bus-tram-active-it", state, 0)
    }

    @Test fun ticketHistory() {
        val entries = listOf("a_after_tapout", "used_after_topup", "mi1mi3_loaded_b").map { n ->
            val t = StibmTicket(dump(n)); io.github.ljlies.trasportami.ticket.HistoryEntry(t, JourneyClockFor(t))
        }
        ticketScreen("06c-history", TicketState(history = entries, names = names), 0)
    }

    private fun JourneyClockFor(t: StibmTicket) = io.github.ljlies.trasportami.ticket.JourneyClock.resolve(t, 90, null, null)

    @Test fun justExpiredWithNews() {
        val st = ticketState("a_after_tapout", listOf("a_after_topup", "a_after_tapin"))
        ticketScreen("06d-just-expired", st, 80)
    }

    @Test fun activeWithLineNews() {
        val st = ticketState("a_after_tapout", listOf("a_after_topup", "a_after_tapin"))
        val news = io.github.ljlies.trasportami.ticket.LineNews(listOf("M5"),
            listOf("M5" to io.github.ljlies.trasportami.realtime.MetroDirection("", "Circolazione rallentata")), emptyList())
        ticketScreen("06e-line-news", st.copy(lineNews = news), 3)
    }

    /** A journey read again two days later (date unknown, first tap-in overwritten). */
    @Test fun finishedJourney() {
        val d = dump("a_after_topup_mid_journey")
        val later = TicketDump(d.pages, d.counters, d.scannedAt + 2 * 86_400_000L - 3_600_000L)
        val t = StibmTicket(later)
        val store = TicketStore(File.createTempFile("scans", ".json").apply { delete() })
        store.add(later)
        ticketScreen("06b-finished", TicketState(ticket = t, journey = store.journeyTimes(t, 90), names = names), 0, dark = true)
    }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun activeItalian() = ticketScreen("07-active-it", ticketState("a_after_tapout", listOf("a_after_topup", "a_after_tapin")), 3)

    @Test fun contribute() {
        val code = StibmTicket(dump("a_trip1_after_tapout")).unknownCodes(StationNames(emptyMap(), emptyMap())).first()
        // Robolectric never idles with a text field inside a dialog window: render the content alone
        shoot("08-contribute") {
            androidx.compose.material3.Surface(shape = androidx.compose.material3.MaterialTheme.shapes.extraLarge,
                color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = androidx.compose.ui.Modifier.padding(24.dp)) {
                ContributeContent(code, androidx.compose.ui.Modifier.padding(24.dp), { _, _, _ -> }, {}, {})
            }
        }
    }

    /** Around Domodossola on a weekday evening, with made-up live times. */
    /**
     * Trenord's news on the afternoon of 5 December 2026 (police checks between Bovisa and
     * Cadorna, real), with a made-up strike notice.
     */
    private fun trenordReport(): io.github.ljlies.trasportami.realtime.TrenordReport {
        val lines = io.github.ljlies.trasportami.realtime.TrenordNews.parseLines(javaClass.classLoader!!.getResource("trenord/linee.json")!!.readText())!!
        val a = org.json.JSONArray(javaClass.classLoader!!.getResource("trenord/direttrici_disruption.json")!!.readText())
        for (i in 0 until a.length()) {
            val d = a.getJSONObject(i)
            val news = d.getJSONArray("news")
            news.put(org.json.JSONObject()
                .put("description", "Gentili Clienti, per uno sciopero nazionale da venerdì 11 dicembre alle 21:00 a sabato 12 alle 21:00 i treni potranno subire cancellazioni. Sono garantiti i treni in partenza dalle 6:00 alle 9:00 e dalle 18:00 alle 21:00: https://example.org/sciopero.pdf")
                .put("date", "2026-11-25T09:00:00.000Z").put("severity_code", 1).put("severity_description", "info"))
        }
        return io.github.ljlies.trasportami.realtime.TrenordNews.parse(a.toString(), lines)!!
    }

    private fun nearbyState(soonest: Boolean, homepageHtml: String? = null, alertsFile: String = "atm/alerts.json", trenord: io.github.ljlies.trasportami.realtime.TrenordReport? = null,
        extraAlerts: List<io.github.ljlies.trasportami.realtime.AlertItem> = emptyList(), lat: Double = 45.4806, lon: Double = 9.1628): io.github.ljlies.trasportami.nearby.NearbyState {
        val app = RuntimeEnvironment.getApplication()
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(app)
        // A Wednesday within the timetables in transit.db: before they start, no train is found
        val now = java.time.ZonedDateTime.of(2027, 1, 20, 18, 30, 0, 0, java.time.ZoneId.of("Europe/Rome"))
        val homepage = homepageHtml ?: javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
        val report = io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage(homepage)!!
        val changes = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(homepage)
        val alerts = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource(alertsFile)!!.readText())
            ?.let { it.copy(items = extraAlerts + it.items) }
        val metro = report.lines
        val loc = android.location.Location("test").apply { latitude = lat; longitude = lon }
        val views = db.stopsNear(lat, lon, 700.0).filter { it.mode != io.github.ljlies.trasportami.transit.Mode.BUS || it.code in setOf("12110", "12111", "11040") }
            .take(6).map { s ->
                val d = io.github.ljlies.trasportami.transit.Geo.distance(lat, lon, s.lat, s.lon)
                val lines = db.linesAt(s)
                val notice = io.github.ljlies.trasportami.realtime.Bulletin("Linea 19: deviazione",
                    "Per lavori in via Mac Mahon, fino al 14 dicembre il tram è deviato tra Cenisio e Piazza Castelli.")
                val atm = lines.mapIndexed { i, l -> io.github.ljlies.trasportami.realtime.AtmWait(l.line.short, l.headsign, listOf(4, 11, 7, 2)[i % 4], false, false,
                    if (l.line.short == "19") listOf(notice) else emptyList()) }
                val sec = now.toLocalTime().toSecondOfDay()
                val sched = db.trainsFrom(s, now.toLocalDate(), sec, sec + 5400)
                val board = sched.mapIndexed { i, t -> io.github.ljlies.trasportami.realtime.TrainBoardEntry(t.train, "REG", t.headsign.uppercase(),
                    now.toLocalDate().atStartOfDay(now.zone).plusSeconds(t.departureSec.toLong()).toInstant(), listOf(0, 3, 0, 7)[i % 4], "1", false) }
                val rows = io.github.ljlies.trasportami.nearby.Departures.rows(s, lines, now, atm, if (sched.isEmpty()) null else board, sched, metro, alerts, changes, trenord)
                io.github.ljlies.trasportami.nearby.StopView(s, d, io.github.ljlies.trasportami.transit.Geo.bearing(lat, lon, s.lat, s.lon),
                    io.github.ljlies.trasportami.transit.Geo.walkMinutes(d, 4.5), rows,
                    io.github.ljlies.trasportami.nearby.Live.OK,
                    if (s.mode and io.github.ljlies.trasportami.transit.Mode.TRAIN != 0) io.github.ljlies.trasportami.nearby.Departures.stationNotices(lines, rows, trenord) else emptyList(),
                    db.linesReaching(s).map { it.short }.toSet())
            }.filter { it.rows.isNotEmpty() }
        return io.github.ljlies.trasportami.nearby.NearbyState(loc, if (soonest) views.sortedBy { it.soonest } else views.sortedBy { it.distanceM }, soonest, 1, metro = report, alerts = alerts,
            trenord = trenord)
    }

    private fun nearby(file: String, soonest: Boolean, dark: Boolean = false, riding: String? = null) = shoot(file, dark) {
        io.github.ljlies.trasportami.ui.NearbyScaffold(nearbyState(soonest), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> }, riding = riding)
    }

    /** The stops of a tram, with one unfolded: just looked up, or while riding it. */
    private fun lineStops(file: String, aboard: Boolean, dark: Boolean = false, line: String = "14") {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
        val stops = db.directionsOf(line).first().stops
        val here = db.stop(stops[5])!!
        val request = io.github.ljlies.trasportami.ui.LineRequest(line, if (aboard) here.id else null, if (aboard) stops.last() else null, aboard)
        val view = io.github.ljlies.trasportami.ui.lineView(db, request, here.lat, here.lon)
        shoot(file, dark) {
            io.github.ljlies.trasportami.ui.LineContent(request, view, true, initiallyOpen = stops[9])
        }
    }

    @Test fun lineStops() = lineStops("21-line-stops", false)
    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi") fun lineStopsBranches() = lineStops("21c-line-stops-branches-it", false, line = "80")
    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi") fun lineStopsTwo() = lineStops("21d-line-stops-two-it", false, line = "90")
    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi") fun lineStopsAboard() = lineStops("21b-line-stops-aboard-it", true, dark = true)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi") fun lineSearch() = shoot("22-line-search-it") {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
        val now = java.time.ZonedDateTime.of(2027, 1, 20, 18, 30, 0, 0, java.time.ZoneId.of("Europe/Rome"))
        val found = db.find("14 cantore", 45.4642, 9.19)
        val views = found.stops.map { s ->
            val only = found.servedBy[s.id]
            val rows = io.github.ljlies.trasportami.nearby.Departures.rows(s, db.linesAt(s), now).filter { only == null || it.line.short in only }
            io.github.ljlies.trasportami.nearby.StopView(s, 900.0, 0.0, 14.0, rows, io.github.ljlies.trasportami.nearby.Live.NONE)
        }
        io.github.ljlies.trasportami.ui.NearbyScaffold(
            io.github.ljlies.trasportami.nearby.NearbyState(stops = views, query = "14 cantore", lines = found.lines, updatedAt = 1), true, null,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test fun nearbyClosest() = nearby("12-nearby", false)

    @Test fun nearbyExpanded() {
        nearby("12b-nearby-expanded", false)
        compose.mainClock.autoAdvance = true
        compose.onAllNodesWithText("S4")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Get on here").assertExists()
        val dir = System.getProperty("screenshots")!!
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "12b-nearby-expanded.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "it-w360dp-h891dp-xhdpi")
    fun nearbyRideItalian() = nearbyRide("12r-nearby-ride-it", null)

    @Test @Config(qualifiers = "it-w360dp-h891dp-xhdpi")
    fun nearbyRidingItalian() = nearbyRide("12s-nearby-riding-it", "19")

    private fun nearbyRide(file: String, riding: String?) {
        nearby(file, false, riding = riding)
        compose.mainClock.autoAdvance = true
        compose.onAllNodesWithText("19")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Salgo qui").assertIsDisplayed()
        compose.onNodeWithText("Scendo qui").assertIsDisplayed()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(System.getProperty("screenshots")!!, "$file.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun nearbyNotice() {
        nearby("12c-nearby-notice", false)
        compose.mainClock.autoAdvance = true
        // The line's notices show folded under it: unfold the stop's own article
        compose.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Linea 19: deviazione"))
        compose.onAllNodesWithText("Linea 19: deviazione")[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Per lavori in via Mac Mahon", substring = true)[0].assertExists()
        save(File(System.getProperty("screenshots")!!, "12c-nearby-notice.png"))
    }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun metroAllRegularItalian() = shoot("12d-metro-ok-it", dark = true) {
        val html = javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
            .replace("Circolazione rallentata", "Regolare").replace(Regex("Messaggio\"> <td colspan=\"2\">.*?</td>", RegexOption.DOT_MATCHES_ALL), "Messaggio\"> <td colspan=\"2\"> </td>")
        val st = nearbyState(false)
        io.github.ljlies.trasportami.ui.NearbyScaffold(st.copy(metro = io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage(html)), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    /** A strike: the board says M1–M3 close, the status table has only caught up on M5 (made up). */
    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun metroStrikeItalian() {
        metroStrike()
        // ...and the closed line's rows, further down: not running, no wait
        compose.mainClock.autoAdvance = true
        compose.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("non in servizio"))
        compose.waitForIdle()
        save(File(System.getProperty("screenshots")!!, "12f-metro-closed-it.png"))
    }

    @Test fun metroStrikeLight() = metroStrike("12g-metro-strike-light", false)

    private fun metroStrike(file: String = "12e-metro-strike-it", dark: Boolean = true) = shoot(file, dark) {
        val html = javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
            .replace(Regex("Circolazione rallentata\\s*"), "Regolare")
            .replace(Regex("(_lb_M[35]_Stato\"[^>]*>)Regolare"), "$1Chiusa")
            .replace(Regex("Messaggio\"> <td colspan=\"2\">.*?</td>", RegexOption.DOT_MATCHES_ALL), "Messaggio\"> <td colspan=\"2\"> </td>")
        io.github.ljlies.trasportami.ui.NearbyScaffold(nearbyState(false, html, "atm/alerts_strike.json"), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    /** Marks not in the recorded boards: 🎄 in colour, 🟢 as a tick like ✅, an unknown one as "i". */
    @Test fun boardMarks() = shoot("16b-board-marks") {
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp)) {
            for (t in listOf("🎄Metro, bus e tram sono in servizio dalle 7 alle 19:30 circa.", "🟢 M3. La circolazione è regolare.",
                "✅ Tram 1. La circolazione è regolare.", "🚧 Tram 4. È sostituito dal bus B4.", "🦄 Tram 5. Devia."))
                io.github.ljlies.trasportami.ui.BoardNote(t, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
        }
    }

    /** The board's notices, as in its dialog: every mark an icon in the same style. */
    @Test fun boardNotes() = shoot("16-board-notes") {
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts.json")!!.readText())!!
        val strike = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts_strike.json")!!.readText())!!
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp)) {
            for (i in b.items + strike.items) io.github.ljlies.trasportami.ui.BoardNote(i.text,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
        }
    }

    /** The board's dialog, with ATM's introductions over their lists and over the user's lines. */
    private fun boardIntroductions(file: String, dark: Boolean, mine: Set<String>) = shoot(file, dark) {
        val b = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts_demonstration.json")!!.readText())!!
        androidx.compose.material3.Surface(shape = androidx.compose.material3.MaterialTheme.shapes.extraLarge,
            color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = androidx.compose.ui.Modifier.padding(24.dp)) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                io.github.ljlies.trasportami.ui.BoardNotices(b, mine)
            }
        }
    }

    @Test @Config(qualifiers = "it-w411dp-h1500dp-xhdpi")
    fun boardIntroductionsDark() = boardIntroductions("16c-board-introductions-dark", true, setOf("5", "4"))
    @Test @Config(qualifiers = "it-w411dp-h1500dp-xhdpi")
    fun boardIntroductionsNoLines() = boardIntroductions("16d-board-introductions", false, emptySet())

    private fun linesState(): io.github.ljlies.trasportami.ui.LinesState {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
        val homepage = javaClass.classLoader!!.getResource("atm/homepage_status.html")!!.readText()
        return io.github.ljlies.trasportami.ui.LinesState(
            starred = listOf("M5", "19", "4", "57").mapNotNull { db.atmLine(it) },
            watched = listOfNotNull(db.atmLine("M2")),
            watchUntil = java.time.ZonedDateTime.of(2026, 11, 25, 19, 15, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            metro = io.github.ljlies.trasportami.realtime.MetroStatus.parseHomepage(homepage),
            alerts = io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts.json")!!.readText()),
            changes = io.github.ljlies.trasportami.realtime.AtmHomepage.parseChanges(homepage),
            loaded = true,
        )
    }

    @Test fun myLines() = shoot("15-my-lines") {
        io.github.ljlies.trasportami.ui.LinesContent(linesState(), androidx.compose.foundation.layout.WindowInsets(0))
    }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun myLinesEmptyItalian() = shoot("15b-my-lines-empty-it", dark = true) {
        io.github.ljlies.trasportami.ui.LinesContent(io.github.ljlies.trasportami.ui.LinesState(loaded = true), androidx.compose.foundation.layout.WindowInsets(0))
    }

    @Test fun nearbySoonestDark() = nearby("13-nearby-soonest-dark", true, dark = true)

    /** Trains: the starred S4 not running normally (made up), at the top and at its station. */
    private fun nearbyTrains(file: String, dark: Boolean = false) = shoot(file, dark) {
        io.github.ljlies.trasportami.Settings(RuntimeEnvironment.getApplication()).favoriteLines = setOf("S4")
        io.github.ljlies.trasportami.ui.NearbyScaffold(nearbyState(false, trenord = trenordReport()), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test fun nearbyTrains() {
        nearbyTrains("18-nearby-trains")
        compose.mainClock.autoAdvance = true
        // The station's other notices, folded, then unfolded
        compose.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Trenord:", substring = true))
        compose.waitForIdle()
        save(File(System.getProperty("screenshots")!!, "18b-nearby-trains-station.png"))
        compose.onAllNodesWithText("Trenord:", substring = true)[0].performClick()
        compose.waitForIdle()
        save(File(System.getProperty("screenshots")!!, "18c-nearby-trains-notices.png"))
    }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun nearbyTrainsItalianDark() = nearbyTrains("18d-nearby-trains-it-dark", dark = true)

    /**
     * A stop's notices about several of its lines, in a box under its name: a made-up board
     * notice for trams 1 and 19 at Domodossola FN; Trenord's real items of the afternoon.
     */
    private fun shared(file: String, dark: Boolean = false) = shoot(file, dark) {
        val extra = io.github.ljlies.trasportami.realtime.AlertItem("🚧 Tram 1 e 19. Rallentamenti in corso Sempione per un incidente: considerate tempi di percorrenza più lunghi.", setOf("1", "19"))
        val st = nearbyState(false, trenord = trenordReport(), extraAlerts = listOf(extra))
        io.github.ljlies.trasportami.ui.NearbyScaffold(
            st.copy(stops = st.stops.filter { it.stop.code == "10960" || it.stop.mode and io.github.ljlies.trasportami.transit.Mode.TRAIN != 0 }
                .sortedByDescending { it.stop.mode }, metro = null, alerts = null),
            true, 40f, androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test @Config(qualifiers = "it-w411dp-h1900dp-xhdpi") fun sharedNoticesItalian() = shared("18e-shared-notices-it")
    @Test @Config(qualifiers = "en-w411dp-h1900dp-xhdpi") fun sharedNoticesDark() = shared("18f-shared-notices-dark", dark = true)

    @Test fun myLinesTrains() = shoot("19-my-lines-trains") {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
        io.github.ljlies.trasportami.ui.LinesContent(
            listOfNotNull(db.atmLine("M5"), db.trenordLine("S4"), db.trenordLine("S11"), db.trenordLine("R11")).let { starred ->
                linesState().copy(starred = starred, starredNow = starred.map { it.short }.toSet(), watched = emptyList(), trenord = trenordReport())
            },
            androidx.compose.foundation.layout.WindowInsets(0),
        )
    }

    @Test fun trenordNews() = shoot("20-trenord-news") {
        androidx.compose.material3.Surface(shape = androidx.compose.material3.MaterialTheme.shapes.extraLarge,
            color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = androidx.compose.ui.Modifier.padding(16.dp)) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(20.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
                io.github.ljlies.trasportami.ui.TrenordNewsList(trenordReport(), db.trenordMilanLines, setOf("S4"))
            }
        }
    }

    @Test fun oneRideLeft() = ticketScreen("06i-one-ride", ticketState("found_ticket_one_ride"), 0)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun oneRideLeftItalian() = ticketScreen("06j-one-ride-it", ticketState("found_ticket_one_ride"), 0)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun oneRideExpiredItalian() = ticketScreen("06k-one-ride-expired-it", ticketState("found_ticket_one_ride"), 4L * 366 * 1440)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun liveNotice() = shoot("14-live-notice-it") { io.github.ljlies.trasportami.ui.LiveNotice(androidx.compose.foundation.layout.WindowInsets(0), {}, {}) }

    // Store listing screenshots (fastlane), 1233 × 2673 like the other apps': written to
    // DIR/store/<locale>/N.png, to be copied to fastlane/metadata/android/<locale>/images/phoneScreenshots/

    private fun store(locale: String, n: Int, dark: Boolean = false, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")
        assumeTrue(dir != null)
        compose.mainClock.autoAdvance = false
        compose.setContent { TrasportaMiTheme(dark = dark) { content() } }
        compose.mainClock.advanceTimeBy(500)
        save(File(dir, "store/$locale/$n.png"))
    }

    private fun save(file: File) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The store screenshots are set around Cadorna. */
    private fun storeNearby(soonest: Boolean) = nearbyState(soonest, lat = 45.4683, lon = 9.1756)

    /** The dump [name] with a made-up date, stations, machine and times, for the store screenshots. */
    private fun madeUpJourney(name: String): TicketDump {
        val d = dump(name)
        val pages = d.pages.map { it.copyOf() }
        fun get(page: Int, start: Int, length: Int) = (start until start + length).fold(0) { v, b ->
            (v shl 1) or ((pages[page + b / 32][b % 32 / 8].toInt() shr (7 - b % 8)) and 1)
        }
        fun set(page: Int, start: Int, length: Int, value: Int) = (0 until length).forEach { i ->
            val b = start + i
            val p = pages[page + b / 32]
            val mask = 1 shl (7 - b % 8)
            val on = (value shr (length - 1 - i)) and 1 == 1
            p[b % 32 / 8] = (if (on) p[b % 32 / 8].toInt() or mask else p[b % 32 / 8].toInt() and mask.inv()).toByte()
        }
        val earlier = 8 * 60 + 23
        val daysEarlier = 17
        for (t in StibmTicket(d).taps) {
            val area = if (t.area == 'A') 24 else 30
            set(area, 11, 11, get(area, 11, 11) - earlier)
            set(area, 72, 11, get(area, 72, 11) - earlier)
            set(area, 57, 11, if (t.type == io.github.ljlies.trasportami.ticket.TapType.OUT) 0x365 else 0x361)
        }
        for (slot in listOf(10, 17)) if (get(slot, 128, 16) != 0) {
            set(slot, 56, 12, get(slot, 56, 12) - daysEarlier)
            set(slot, 128, 16, 0x3b56)
        }
        return TicketDump(pages, d.counters, d.scannedAt - earlier * 60_000L - daysEarlier * 86_400_000L)
    }

    private fun storeSet(locale: String, follow: String) {
        store(locale, 1) {
            io.github.ljlies.trasportami.ui.NearbyScaffold(storeNearby(false), true, 40f,
                androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
        }
        compose.mainClock.autoAdvance = true
        compose.onAllNodesWithText("S4")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(follow).assertExists()
        save(File(System.getProperty("screenshots")!!, "store/$locale/2.png"))
        compose.mainClock.autoAdvance = false
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
    fun storeEnglish() = storeAll("en-US", "Get on here")

    @Test @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    fun storeItalian() = storeAll("it-IT", "Salgo qui")

    private fun storeAll(locale: String, follow: String) {
        storeSet(locale, follow)
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
    fun storeEnglishMore() = storeMore("en-US")

    @Test @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    fun storeItalianMore() = storeMore("it-IT")

    private fun storeMore(locale: String) {
        val state = ticketState(madeUpJourney("a_after_tapout"), listOf(madeUpJourney("a_after_topup"), madeUpJourney("a_after_tapin")))
        store(locale, 3) {
            TicketScaffold(state, true, Instant.ofEpochMilli(state.ticket!!.dump.scannedAt).plusSeconds(180),
                reminderOn = true, snackbar = SnackbarHostState(), onSettings = {}, onReminder = {})
        }
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
    fun storeEnglishDark() = store("en-US", 4, dark = true) {
        io.github.ljlies.trasportami.ui.NearbyScaffold(storeNearby(true), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    fun storeItalianDark() = store("it-IT", 4, dark = true) {
        io.github.ljlies.trasportami.ui.NearbyScaffold(storeNearby(true), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
    fun storeEnglishFinished() = storeFinished("en-US")

    @Test @Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
    fun storeItalianFinished() = storeFinished("it-IT")

    private fun storeFinished(locale: String) {
        val d = madeUpJourney("a_after_topup_mid_journey")
        val later = TicketDump(d.pages, d.counters, d.scannedAt + 2 * 86_400_000L - 3_600_000L)
        val t = StibmTicket(later)
        val st = TicketStore(File.createTempFile("scans", ".json").apply { delete() })
        st.add(later)
        val state = TicketState(ticket = t, journey = st.journeyTimes(t, 90), names = names)
        store(locale, 5, dark = true) {
            TicketScaffold(state, true, Instant.ofEpochMilli(later.scannedAt), reminderOn = true,
                snackbar = SnackbarHostState(), onSettings = {}, onReminder = {})
        }
    }

    @Test fun settings() = shoot("09-settings") { SettingsScreen({}, {}, {}) }

    @Test fun diagnostics() = diagnostics("en")

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun diagnosticsItalian() = diagnostics("it")

    @Test fun clearError() = clearError("en", "Clear")

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun clearErrorItalian() = clearError("it", "Cancella")

    @Test fun shareDiagnostics() = shoot("10c-share-diagnostics-en") { ShareDiagnosticsScreen {} }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun shareDiagnosticsItalian() = shoot("10c-share-diagnostics-it") { ShareDiagnosticsScreen {} }

    @Test fun shareScans() = withScans { shoot("10d-share-scans-en") { ShareScansScreen {} } }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun shareScansItalian() = withScans { shoot("10d-share-scans-it") { ShareScansScreen {} } }

    @Test fun shareBoards() = shoot("10e-share-boards-en") { io.github.ljlies.trasportami.ui.ShareBoardsScreen {} }

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun shareBoardsItalian() = shoot("10e-share-boards-it") { io.github.ljlies.trasportami.ui.ShareBoardsScreen {} }

    /** Tickets read before, with one left out of what's shared. */
    private fun withScans(block: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val names = listOf("a_after_tapout", "used_after_topup", "mi1mi3_loaded_b")
        names.forEach { TicketStore(app).add(dump(it)) }
        io.github.ljlies.trasportami.Settings(app).unsharedTickets = setOf(dump(names[1]).uidHex)
        block()
    }

    private fun diagnostics(language: String) = withScans {
        io.github.ljlies.trasportami.news.NewsJob.recordError(RuntimeEnvironment.getApplication(), Exception("Example").apply { stackTrace = emptyArray() })
        io.github.ljlies.trasportami.diag.BoardLog(RuntimeEnvironment.getApplication()).add(
            io.github.ljlies.trasportami.realtime.AtmAlerts.parse(javaClass.classLoader!!.getResource("atm/alerts.json")!!.readText())!!, language == "en")
        shoot("10-diagnostics-$language") { DiagnosticsScreen(onShare = {}, onShareScans = {}, onShareBoards = {}, onBack = {}) }
    }

    private fun clearError(language: String, clear: String) {
        diagnostics(language)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(clear).performClick()
        compose.waitForIdle()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        // The dialog is a window of its own
        val bitmap = compose.onNode(androidx.compose.ui.test.isDialog()).captureToImage().asAndroidBitmap()
        File(System.getProperty("screenshots")!!, "10b-clear-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun about() = shoot("11-about") { AboutScreen {} }

    /** Made-up trips, for a look at the cards. */
    private fun routes(from: String, to: String, hour: Int, page: Int = 0): io.github.ljlies.trasportami.routes.RoutesState {
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication())
        fun end(n: String) = io.github.ljlies.trasportami.routes.RoutesViewModel.places(db.search(n, 45.4642, 9.19, 10)).first()
        fun place(e: io.github.ljlies.trasportami.routes.End.At) = io.github.ljlies.trasportami.routes.Place(e.lat, e.lon, db.network.stops.filter { it.name == e.name }.map { it.id }.toSet())
        val start = hour * 3600 + 900
        val found = io.github.ljlies.trasportami.routes.Router(db.network, db.trainsRunning(java.time.LocalDate.of(2027, 1, 20), start, start + 14_400), 0, 4.5)
            .routes(place(end(from)), place(end(to)), start)
        return io.github.ljlies.trasportami.routes.RoutesState(
            end(from), end(to), choosing = null, proposals = found.drop(page).map { io.github.ljlies.trasportami.routes.Proposal(it) },
        )
    }

    @Test
    @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun routesItalian() = shoot("routes-it") { io.github.ljlies.trasportami.ui.RoutesContent(routes("Udine", "Bocconi", 8, 1)) }

    @Test
    fun routesDark() = shoot("routes-dark", dark = true) { io.github.ljlies.trasportami.ui.RoutesContent(routes("Bovisa", "Porta Romana", 18)) }

    @Test
    fun routesChoosing() = shoot("routes-choosing") {
        io.github.ljlies.trasportami.ui.RoutesContent(routes("Bovisa", "Porta Romana", 18).copy(choosing = false, query = "Duomo",
            suggestions = io.github.ljlies.trasportami.routes.RoutesViewModel.places(io.github.ljlies.trasportami.transit.TransitDb.get(RuntimeEnvironment.getApplication()).search("Duomo", 45.4642, 9.19, 40))))
    }

    @Test
    @Config(qualifiers = "it-w360dp-h740dp-xhdpi")
    fun routesRecentItalian() = shoot("routes-recent-it") {
        io.github.ljlies.trasportami.ui.RoutesContent(io.github.ljlies.trasportami.routes.RoutesState(
            suggestions = listOf("Duomo", "Loreto", "Milano Cadorna").map { io.github.ljlies.trasportami.routes.End.At(it, 45.46, 9.19, 1) },
        ))
    }

    @Test
    @Config(qualifiers = "it-w360dp-h740dp-xhdpi")
    fun lineStopsNarrow() = lineStops("21e-line-stops-narrow-it", false, line = "90")

    private fun alerts(name: String, dark: Boolean = false, make: (io.github.ljlies.trasportami.routes.RoutesState) -> Pair<io.github.ljlies.trasportami.routes.RoutesState, io.github.ljlies.trasportami.ui.RouteAlerts>) {
        val (state, alerts) = make(routes("Udine", "Bocconi", 8))
        shoot(name, dark) { io.github.ljlies.trasportami.ui.RoutesContent(state, alerts = alerts) }
    }

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesAlertsOffered() = alerts("routes-alerts-offered-it") { it to io.github.ljlies.trasportami.ui.RouteAlerts() }

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesAlertsClosed() = alerts("routes-alerts-closed-it") { it to io.github.ljlies.trasportami.ui.RouteAlerts(card = false) }

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesFollowed() = followedAt("routes-followed-it", 1)

    @Test
    @Config(qualifiers = "it-w320dp-h1100dp-xhdpi")
    fun routesFollowedNarrow() = followedAt("routes-followed-narrow-it", 0)

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesOtherFollowed() = followedAt("routes-followed-other-it", 1, moved = true)

    @Test
    @Config(qualifiers = "it-w320dp-h1100dp-xhdpi")
    fun routesOtherFollowedNarrow() = followedAt("routes-followed-other-narrow-it", 1, moved = true)

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesFollowedAlone() = followedAt("routes-followed-alone-it", 1, alone = true)

    /** The first route found, followed as far as [step]; or [moved], one to elsewhere; or [alone], with nothing searched for. */
    private fun followedAt(name: String, step: Int, moved: Boolean = false, alone: Boolean = false) = alerts(name) { s ->
        val route = s.proposals[0].route
        val base = java.time.Instant.now()
        val trip = io.github.ljlies.trasportami.nearby.Trip(route, if (moved) "Porta Romana" else (s.to as io.github.ljlies.trasportami.routes.End.At).name, base)
        val following = io.github.ljlies.trasportami.nearby.TripState(
            trip, step, if (step == 1) 2 else null, if (step == 0) trip.firstDeparture else null, base.plusSeconds(route.seconds + 120L),
        )
        (if (alone) io.github.ljlies.trasportami.routes.RoutesState() else s) to io.github.ljlies.trasportami.ui.RouteAlerts(following = following)
    }

    @Test
    @Config(qualifiers = "it-w360dp-h1100dp-xhdpi")
    fun routesAlighting() = shoot("routes-alighting-it") {
        val all = routes("Cantore", "Zara", 8)
        // To the stop where the last bus or tram is left
        val route = all.proposals.map { it.route }.first { r -> r.rides.last().lines[0].first.mode != io.github.ljlies.trasportami.transit.Mode.METRO }
            .let { r -> io.github.ljlies.trasportami.routes.Route(r.start, r.legs.dropLastWhile { it is io.github.ljlies.trasportami.routes.Leg.Walk }) }
        val last = route.rides.last()
        val s = all.copy(to = io.github.ljlies.trasportami.routes.End.At(last.alight.name, last.alight.lat, last.alight.lon, last.alight.mode), proposals = listOf(io.github.ljlies.trasportami.routes.Proposal(route)))
        val line = last.lines[0].first.short
        io.github.ljlies.trasportami.ui.RoutesContent(s, alerts = io.github.ljlies.trasportami.ui.RouteAlerts(
            alighting = io.github.ljlies.trasportami.nearby.Ride(1, (s.to as io.github.ljlies.trasportami.routes.End.At).name, line),
        ))
    }
}
