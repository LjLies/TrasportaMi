// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.app.Application
import android.nfc.Tag
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the ticket screen shows. */
data class TicketState(
    val ticket: StibmTicket? = null,
    val journey: JourneyTimes? = null,
    val reading: Boolean = false,
    /** A read problem, shown once. */
    val error: ReadError? = null,
    /** Unknown station/sale point codes to ask about, one at a time. */
    val toAsk: List<UnknownCode> = emptyList(),
    /** Bumped on each successful scan, for a small animation. */
    val scanCount: Int = 0,
    val names: StationNames? = null,
)

enum class ReadError { NOT_A_TICKET, READ_FAILED }

class TicketViewModel(app: Application) : AndroidViewModel(app) {
    private val store = TicketStore(app)
    private val settings = Settings(app)
    private val _state = MutableStateFlow(TicketState())
    val state: StateFlow<TicketState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) { store.latest() }
            val names = withContext(Dispatchers.IO) { StationNames.load(app) }
            _state.update { it.copy(names = names) }
            if (latest != null && StibmTicket.isStibm(latest)) show(StibmTicket(latest), fresh = false)
        }
    }

    fun onTag(tag: Tag) {
        _state.update { it.copy(reading = true, error = null) }
        viewModelScope.launch {
            val dump = withContext(Dispatchers.IO) {
                try {
                    TicketReader.read(tag)
                } catch (e: Exception) {
                    null
                }
            }
            when {
                dump == null -> _state.update { it.copy(reading = false, error = ReadError.READ_FAILED) }
                !StibmTicket.isStibm(dump) -> _state.update { it.copy(reading = false, error = ReadError.NOT_A_TICKET) }
                else -> {
                    withContext(Dispatchers.IO) { store.add(dump) }
                    show(StibmTicket(dump), fresh = true)
                }
            }
        }
    }

    private suspend fun show(ticket: StibmTicket, fresh: Boolean) {
        val app = getApplication<Application>()
        val journey = withContext(Dispatchers.IO) { store.journeyTimes(ticket, settings.validityMinutes) }
        val names = withContext(Dispatchers.IO) { StationNames.load(app) }
        val toAsk = if (fresh && settings.askStationNames) {
            val asked = settings.askedCodes
            ticket.unknownCodes(names).filter { it.kind.key(it.code) !in asked }
        } else emptyList()
        if (fresh) Reminders.update(app, journey)
        _state.update {
            it.copy(
                ticket = ticket, journey = journey, reading = false, error = null, toAsk = toAsk, names = names,
                scanCount = it.scanCount + if (fresh) 1 else 0,
            )
        }
    }

    /** Re-dates the journey after a settings change (e.g. validity) and updates reminders. */
    fun refresh() {
        val t = _state.value.ticket ?: return
        viewModelScope.launch {
            show(t, fresh = false)
            Reminders.update(getApplication(), _state.value.journey)
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** The user answered (or skipped) the question about [code]. */
    fun answered(code: UnknownCode, name: String?) {
        settings.askedCodes = settings.askedCodes + code.kind.key(code.code)
        if (!name.isNullOrBlank()) settings.userNames = settings.userNames + (code.kind.key(code.code) to name.trim())
        val names = StationNames.load(getApplication())
        _state.update { s -> s.copy(toAsk = s.toAsk.filter { it != code }, names = names) }
    }

    fun neverAsk() {
        settings.askStationNames = false
        _state.update { it.copy(toAsk = emptyList()) }
    }

    fun clearHistory() {
        store.clear()
        Reminders.cancel(getApplication())
        _state.update { TicketState(names = it.names) }
    }
}
