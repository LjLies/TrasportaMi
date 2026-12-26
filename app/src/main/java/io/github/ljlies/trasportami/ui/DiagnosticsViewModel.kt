// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ljlies.trasportami.diag.AtmProbe
import io.github.ljlies.trasportami.diag.DiagnosticsReport
import io.github.ljlies.trasportami.diag.NoticeSurvey
import io.github.ljlies.trasportami.diag.ProbeRun
import io.github.ljlies.trasportami.diag.SurveyRun
import io.github.ljlies.trasportami.news.NewsJob
import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** The tests run from Diagnostics and their results, there also for the screen that shares them. */
class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    var stop by mutableStateOf("11484")
    var running by mutableStateOf(false)
        private set

    /** The stop [probes] are about: [stop] can be changed after. */
    private var probed = ""
    val probes = mutableStateListOf<ProbeRun>()

    var surveying by mutableStateOf(false)
        private set
    var surveyStep by mutableStateOf("")
        private set
    var survey by mutableStateOf<SurveyRun?>(null)
        private set

    fun report() = getApplication<Application>().let { app ->
        DiagnosticsReport(NewsJob.lastError(app), NewsJob.lastCheck(app), NewsJob.emojiSeen(app), probed, probes.toList(), survey)
    }

    private fun add(kind: ProbeRun.Kind, result: AtmProbe.Result, train: ViaggiaTreno.Method? = null) {
        probes += ProbeRun(kind, LocalDateTime.now(), result, train)
    }

    fun runTests() {
        val app = getApplication<Application>()
        val stop = stop
        running = true
        probed = stop
        probes.clear()
        viewModelScope.launch {
            add(ProbeRun.Kind.PLAIN, withContext(Dispatchers.IO) { AtmProbe.run(stop) })
            add(ProbeRun.Kind.WEBVIEW, AtmProbe.runWebView(app, stop))
            add(ProbeRun.Kind.WEBVIEW_PAGE, AtmProbe.runWebViewPage(app, stop))
            add(ProbeRun.Kind.METRO, withContext(Dispatchers.IO) { AtmProbe.runMetro() })
            add(ProbeRun.Kind.BOARD, withContext(Dispatchers.IO) { AtmProbe.runBoard() })
            add(ProbeRun.Kind.TRENORD, withContext(Dispatchers.IO) { AtmProbe.runTrenord(app.cacheDir) })
            for (m in ViaggiaTreno.Method.entries) {
                val t = ViaggiaTreno.attempt(app, m, "S01067")
                add(
                    ProbeRun.Kind.TRAINS,
                    AtmProbe.Result(t.status ?: if (t.entries != null) 200 else null, null, 0,
                        t.entries?.let { "Milano Domodossola" },
                        t.entries.orEmpty().take(4).map { "${it.category} ${it.number} → ${it.destination}" to (if (it.delayMin > 0) "+${it.delayMin}′" else "") },
                        if (t.entries == null) t.excerpt else "", null),
                    m,
                )
            }
            running = false
        }
    }

    fun runSurvey() {
        surveying = true
        survey = null
        viewModelScope.launch {
            val text = try {
                NoticeSurvey.run(getApplication()) { surveyStep = it }
            } catch (e: Exception) {
                e.toString()
            }
            survey = SurveyRun(LocalDateTime.now(), text)
            surveying = false
        }
    }
}
