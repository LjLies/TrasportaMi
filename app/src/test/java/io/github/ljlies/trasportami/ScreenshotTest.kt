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

    @Test fun settings() = shoot("09-settings") { SettingsScreen({}, {}, {}, {}) }

    @Test fun diagnostics() = shoot("10-diagnostics") { DiagnosticsScreen {} }

    @Test fun about() = shoot("11-about") { AboutScreen {} }
}
