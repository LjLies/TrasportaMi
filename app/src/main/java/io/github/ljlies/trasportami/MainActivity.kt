// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.MifareUltralight
import android.nfc.tech.NfcA
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableStateOf
import io.github.ljlies.trasportami.ticket.TicketViewModel
import io.github.ljlies.trasportami.ui.AppRoot
import io.github.ljlies.trasportami.ui.TrasportaMiTheme

/** The bus or tram [line] to show, from the stop [next] towards the one it ends at, [last], as far as they're known. */
data class LineToOpen(val line: String, val next: Long?, val last: Long?)

class MainActivity : AppCompatActivity() {
    private val tickets: TicketViewModel by viewModels()
    private val nearby: io.github.ljlies.trasportami.nearby.NearbyViewModel by viewModels()

    /** A stop to show, from a notification. */
    private val openStop = mutableStateOf<Long?>(null)

    /** A line to choose a stop of, from the notification of its next stops. */
    private val openLine = mutableStateOf<LineToOpen?>(null)

    /** An article to show (title, address), from a news notification. */
    private val openNotice = mutableStateOf<Pair<String, String>?>(null)

    /** Whether to show ATM's whole notice board, from its notification. */
    private val openBoard = mutableStateOf(false)

    /** Whether to show Trenord's news, from its notifications. */
    private val openTrenord = mutableStateOf(false)

    /** Whether to show My lines, from a news notification's action. */
    private val openLines = mutableStateOf(false)
    /** Whether to show the route being followed, from its notification. */
    private val openTrip = mutableStateOf(false)
    private val lines: io.github.ljlies.trasportami.ui.LinesViewModel by viewModels()

    private val routes: io.github.ljlies.trasportami.routes.RoutesViewModel by viewModels()

    /** null: no NFC hardware; false: NFC switched off. */
    private val nfcState = mutableStateOf<Boolean?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        io.github.ljlies.trasportami.realtime.AppLanguage.remember(this)
        App.createChannels(this)
        setContent {
            TrasportaMiTheme {
                AppRoot(
                    tickets, nearby, nfcState.value, openStop.value, onStopOpened = { openStop.value = null },
                    openLine = openLine.value, onLineOpened = { openLine.value = null },
                    openNotice = openNotice.value, onNoticeClosed = { openNotice.value = null },
                    openBoard = openBoard.value, onBoardClosed = { openBoard.value = false },
                    openTrenord = openTrenord.value, onTrenordClosed = { openTrenord.value = false },
                    openTrip = openTrip.value, onTripOpened = { openTrip.value = false },
                    openLines = openLines.value, onLinesOpened = { openLines.value = false }, lines = lines, routes = routes,
                )
            }
        }
        handleTagIntent(intent)
        handleStopIntent(intent)
        handleNoticeIntent(intent)
    }

    private fun handleNoticeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_LINES, false) == true) {
            openLines.value = true
            intent.removeExtra(EXTRA_LINES)
        }
        if (intent?.getBooleanExtra(EXTRA_BOARD, false) == true) {
            openBoard.value = true
            intent.removeExtra(EXTRA_BOARD)
        }
        if (intent?.getBooleanExtra(EXTRA_TRENORD, false) == true) {
            openTrenord.value = true
            intent.removeExtra(EXTRA_TRENORD)
        }
        val url = intent?.getStringExtra(EXTRA_NOTICE_URL) ?: return
        openNotice.value = (intent.getStringExtra(EXTRA_NOTICE_TITLE) ?: "") to url
        intent.removeExtra(EXTRA_NOTICE_URL)
    }

    private fun handleStopIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_LINE)?.let { line ->
            fun stop(extra: String) = intent.getLongExtra(extra, -1).takeIf { it >= 0 }
            openLine.value = LineToOpen(line, stop(EXTRA_NEXT_STOP), stop(EXTRA_LAST_STOP))
            intent.removeExtra(EXTRA_LINE)
        }
        if (intent?.getBooleanExtra(EXTRA_TRIP, false) == true) {
            openTrip.value = true
            intent.removeExtra(EXTRA_TRIP)
        }
        val id = intent?.getLongExtra(EXTRA_STOP, -1) ?: -1
        if (id >= 0) {
            openStop.value = id
            intent?.removeExtra(EXTRA_STOP)
        }
    }

    companion object {
        const val EXTRA_STOP = "stop"
        const val EXTRA_NOTICE_URL = "notice_url"
        const val EXTRA_NOTICE_TITLE = "notice_title"
        const val EXTRA_BOARD = "board"
        const val EXTRA_TRENORD = "trenord"
        const val EXTRA_LINES = "lines"
        const val EXTRA_TRIP = "trip"

        /** A bus or tram line to choose a stop of; the next stop and the direction's last, if known. */
        const val EXTRA_LINE = "line"
        const val EXTRA_NEXT_STOP = "next_stop"
        const val EXTRA_LAST_STOP = "last_stop"

        /** Apart from the (immutable) notification intents that open the app. */
        private const val TICKET_REQUEST = 5

        /** What tickets are, for Android: the same as in res/xml/nfc_tech_filter.xml. */
        val TICKET_TECHS = arrayOf(arrayOf(NfcA::class.java.name, MifareUltralight::class.java.name))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTagIntent(intent)
        handleStopIntent(intent)
        handleNoticeIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val nfc = NfcAdapter.getDefaultAdapter(this)
        nfcState.value = nfc?.isEnabled
        // While the app is open, tickets come straight to onNewIntent, without the system's chooser.
        // Not reader mode: that would also take the cards meant for other apps (health cards...)
        val intent = ticketIntent()
        ticketIntent = intent
        dispatch { nfc?.enableForegroundDispatch(this, intent, null, TICKET_TECHS) }
    }

    override fun onPause() {
        super.onPause()
        dispatch { NfcAdapter.getDefaultAdapter(this)?.disableForegroundDispatch(this) }
        // Android ignores the call above if it no longer sees the app in front, and would go on
        // sending tickets here: with the intent cancelled, they go through its normal dispatch
        ticketIntent?.cancel()
        ticketIntent = null
    }

    /** What Android's NFC service is to send tickets with, while the app is in front. */
    private var ticketIntent: PendingIntent? = null

    private fun ticketIntent(): PendingIntent = PendingIntent.getActivity(
        this, TICKET_REQUEST, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        // Mutable, for Android to add the tag to it
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        // The NFC service is in the background: without this, Android can stop it from opening the app
        if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(
            if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
            else @Suppress("DEPRECATION") ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
        ).toBundle() else null,
    )

    /** Android's NFC service can die under a call: tickets then can't be read, but the app goes on. */
    private fun dispatch(call: () -> Unit) {
        try {
            call()
        } catch (e: RuntimeException) {
            Log.w("TrasportaMi", "NFC dispatch", e)
        }
    }

    /** A ticket held to the phone, whether it opened the app or the app was already open. */
    private fun handleTagIntent(intent: Intent?) {
        if (intent?.action != NfcAdapter.ACTION_TECH_DISCOVERED) return
        val tag = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        tag?.let { tickets.onTag(it) }
        setIntent(Intent(this, MainActivity::class.java))
    }
}
