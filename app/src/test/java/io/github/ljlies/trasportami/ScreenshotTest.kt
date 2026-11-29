package io.github.ljlies.trasportami

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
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
    private fun ticketState(name: String, history: List<String> = emptyList()): TicketState {
        val store = TicketStore(File.createTempFile("scans", ".json").apply { delete() })
        for (h in history) store.add(dump(h))
        val t = StibmTicket(dump(name))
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

    /** The journey of 27 Nov read again two days later (date unknown, first tap-in overwritten). */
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
                ContributeContent(code, androidx.compose.ui.Modifier.padding(24.dp), {}, {}, {})
            }
        }
    }

    /** Around Domodossola on a weekday evening, with made-up live times. */
    private fun nearbyState(soonest: Boolean): io.github.ljlies.trasportami.nearby.NearbyState {
        val app = RuntimeEnvironment.getApplication()
        val db = io.github.ljlies.trasportami.transit.TransitDb.get(app)
        val now = java.time.ZonedDateTime.of(2026, 11, 25, 18, 30, 0, 0, java.time.ZoneId.of("Europe/Rome"))
        val lat = 45.4806; val lon = 9.1628
        val loc = android.location.Location("test").apply { latitude = lat; longitude = lon }
        val views = db.stopsNear(lat, lon, 700.0).filter { it.mode != io.github.ljlies.trasportami.transit.Mode.BUS || it.code in setOf("12110", "12111", "11040") }
            .take(6).map { s ->
                val d = io.github.ljlies.trasportami.transit.Geo.distance(lat, lon, s.lat, s.lon)
                val lines = db.linesAt(s)
                val atm = lines.mapIndexed { i, l -> io.github.ljlies.trasportami.realtime.AtmWait(l.line.short, l.headsign, listOf(4, 11, 7, 2)[i % 4], false, false) }
                val sec = now.toLocalTime().toSecondOfDay()
                val sched = db.trainsFrom(s, now.toLocalDate(), sec, sec + 5400)
                val board = sched.mapIndexed { i, t -> io.github.ljlies.trasportami.realtime.TrainBoardEntry(t.train, "REG", t.headsign.uppercase(),
                    now.toLocalDate().atStartOfDay(now.zone).plusSeconds(t.departureSec.toLong()).toInstant(), listOf(0, 3, 0, 7)[i % 4], "1", false) }
                io.github.ljlies.trasportami.nearby.StopView(s, d, io.github.ljlies.trasportami.transit.Geo.bearing(lat, lon, s.lat, s.lon),
                    io.github.ljlies.trasportami.transit.Geo.walkMinutes(d, 4.5),
                    io.github.ljlies.trasportami.nearby.Departures.rows(s, lines, now, atm, if (sched.isEmpty()) null else board, sched),
                    io.github.ljlies.trasportami.nearby.Live.OK)
            }.filter { it.rows.isNotEmpty() }
        return io.github.ljlies.trasportami.nearby.NearbyState(loc, if (soonest) views.sortedBy { it.soonest } else views.sortedBy { it.distanceM }, soonest, 1)
    }

    private fun nearby(file: String, soonest: Boolean, dark: Boolean = false) = shoot(file, dark) {
        io.github.ljlies.trasportami.ui.NearbyScaffold(nearbyState(soonest), true, 40f,
            androidx.compose.foundation.layout.WindowInsets(0), {}, {}, {}, { _, _ -> })
    }

    @Test fun nearbyClosest() = nearby("12-nearby", false)

    @Test fun nearbySoonestDark() = nearby("13-nearby-soonest-dark", true, dark = true)

    @Test @Config(qualifiers = "it-w411dp-h891dp-xhdpi")
    fun liveNotice() = shoot("14-live-notice-it") { io.github.ljlies.trasportami.ui.LiveNotice(androidx.compose.foundation.layout.WindowInsets(0), {}, {}) }

    @Test fun settings() = shoot("09-settings") { SettingsScreen({}, {}, {}, {}) }

    @Test fun diagnostics() = shoot("10-diagnostics") { DiagnosticsScreen {} }

    @Test fun about() = shoot("11-about") { AboutScreen {} }
}
