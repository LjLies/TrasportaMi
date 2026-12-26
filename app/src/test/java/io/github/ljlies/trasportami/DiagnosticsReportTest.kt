// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.diag.AtmProbe
import io.github.ljlies.trasportami.diag.DiagnosticsReport
import io.github.ljlies.trasportami.diag.ProbeRun
import io.github.ljlies.trasportami.diag.SurveyRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The text Diagnostics shares: its order, and what it leaves out. */
class DiagnosticsReportTest {
    private val rome = ZoneId.of("Europe/Rome")
    private val now = LocalDateTime.of(2026, 12, 26, 15, 0, 0)

    private fun failed(error: String?, excerpt: String) = AtmProbe.Result(403, "text/html", 90, null, emptyList(), excerpt, error)

    private val report = DiagnosticsReport(
        newsError = "2026-12-26T12:30:00.123Z: java.io.IOException: failed to connect to example/192.0.2.7 (port 443) from /2001:db8:1:2::9",
        lastCheck = "2026-12-26T14:10:00 (quick, 19 M1): homepage HTTP 200; board HTTP 200 (3 notices)",
        emoji = setOf("🎄"),
        stop = "12345",
        probes = listOf(
            ProbeRun(ProbeRun.Kind.PLAIN, now.minusMinutes(20), failed("no answer from /stops/12345", "")),
            ProbeRun(ProbeRun.Kind.WEBVIEW, now.minusMinutes(19), AtmProbe.Result(200, null, 800, "Piazza Prova", listOf("19 Capolinea" to "4 min"), "{}", null)),
            ProbeRun(ProbeRun.Kind.WEBVIEW_PAGE, now.minusMinutes(18), failed(null, "{\"Code\":\"x\",\"Address\":\"Via Prova\"}")),
            ProbeRun(ProbeRun.Kind.METRO, now.minusMinutes(17), AtmProbe.Result(200, "text/html", 300, "Metro", listOf("M1" to "Regolare"), "", null)),
        ),
        survey = SurveyRun(now.minusMinutes(5), "GiroMilano: 60 of 60 stops asked\n"),
    )

    @Test
    fun leavesOutStopsAndLines() {
        val text = report.text(withStopsAndLines = false, now, rome)
        for (hidden in listOf("12345", "Piazza Prova", "Capolinea", "Via Prova", "19 M1", "192.0.2.7", "2001:db8")) assertFalse(hidden, hidden in text)
        // What the tests found is still there
        for (kept in listOf("(quick): homepage HTTP 200", "Didn't work · HTTP 403", "Works · HTTP 200", "M1: Regolare", "🎄")) assertTrue(kept, kept in text)
    }

    @Test
    fun includesThemWhenAsked() {
        val text = report.text(withStopsAndLines = true, now, rome)
        for (shown in listOf("stop 12345", "Piazza Prova", "19 Capolinea: 4 min", "Via Prova", "(quick, 19 M1)")) assertTrue(shown, shown in text)
        assertFalse("192.0.2.7" in text)
    }

    @Test
    fun oldestFirstWithTimes() {
        val times = Regex("(?m)^2026-12-26 (\\d{2}:\\d{2}:\\d{2}) ").findAll(report.text(false, now, rome)).map { it.groupValues[1] }.toList()
        assertEquals(listOf("13:30:00", "14:10:00", "14:40:00", "14:41:00", "14:42:00", "14:43:00", "14:55:00", "15:00:00"), times)
    }
}
