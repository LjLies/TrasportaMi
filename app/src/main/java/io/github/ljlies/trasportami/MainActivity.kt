// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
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
        // While the app is open, read any ticket held to the phone, without the system's chooser
        nfc?.enableReaderMode(
            this, { tag -> runOnUiThread { tickets.onTag(tag) } },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null,
        )
    }

    override fun onPause() {
        super.onPause()
        NfcAdapter.getDefaultAdapter(this)?.disableReaderMode(this)
    }

    /** A ticket held to the phone while the app was closed opens it with the tag. */
    private fun handleTagIntent(intent: Intent?) {
        if (intent?.action != NfcAdapter.ACTION_TECH_DISCOVERED) return
        val tag = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        tag?.let { tickets.onTag(it) }
        setIntent(Intent(this, MainActivity::class.java))
    }
}
