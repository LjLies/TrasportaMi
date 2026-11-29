// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import io.github.ljlies.trasportami.transit.TransitDb
import org.json.JSONArray
import org.json.JSONObject

/** How a metro line (or one direction of it) is running. */
enum class Severity { OK, WARN, ALERT }

/** One direction of a metro line, with ATM's own wording of its status ("Regolare", …). */
data class MetroDirection(val label: String, val text: String) {
    val severity: Severity get() = MetroStatus.severity(text)
}

data class MetroLine(val line: String, val directions: List<MetroDirection>) {
    /** The worse of the directions. */
    val severity: Severity get() = directions.maxOfOrNull { it.severity } ?: Severity.OK

    /**
     * The direction towards [headsign] (a timetable destination such as "Abbiategrasso"),
     * matched by name. If none matches, the line's worst direction, unless that one is clearly
     * towards one of [others] (the line's other destinations at the same station).
     */
    fun towards(headsign: String, others: List<String> = emptyList()): MetroDirection? {
        fun matches(d: MetroDirection, h: String): Boolean {
            val l = TransitDb.normalize(d.label)
            val n = TransitDb.normalize(h)
            return l.isNotEmpty() && n.isNotEmpty() && (l.contains(n) || n.contains(l))
        }
        directions.firstOrNull { matches(it, headsign) }?.let { return it }
        val worst = directions.maxByOrNull { it.severity } ?: return null
        return worst.takeIf { w -> others.none { it != headsign && matches(w, it) } }
    }
}

/** The metro lines' status from GiroMilano (the same data as ATM's website). */
object MetroStatus {
    const val PATH = "/proxy.tpportal/api/tpPortal/tpl/atm/sm"

    /** "Regolare" is fine; suspended or interrupted sections are serious; anything else is a warning. */
    fun severity(text: String): Severity {
        val s = text.lowercase()
        return when {
            s.isBlank() || s.contains("regolare") -> Severity.OK
            listOf("sospes", "interrott", "chius", "ferm").any { s.contains(it) } -> Severity.ALERT
            else -> Severity.WARN
        }
    }

    private fun JSONObject.field(name: String): Any? =
        keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) }?.let { opt(it) }

    private fun JSONObject.text(name: String): String = (field(name) as? String)?.trim() ?: ""

    /** Lines in order (M1…M5), or null if [json] isn't the status list. */
    fun parse(json: String): List<MetroLine>? = try {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.text("descrizioneField").uppercase().replace(" ", "")
            if (name.isEmpty()) return@mapNotNull null
            val dirs = (o.field("direzioniField") as? JSONArray)?.let { d ->
                (0 until d.length()).mapNotNull { j ->
                    d.optJSONObject(j)?.let { MetroDirection(GiroMilano.plain(it.text("descrizioneField")), GiroMilano.plain(it.text("statoField"))) }
                }
            } ?: emptyList()
            MetroLine(if (name.startsWith("M")) name else "M$name", dirs)
        }.sortedBy { it.line }
    } catch (e: Exception) {
        null
    }
}
