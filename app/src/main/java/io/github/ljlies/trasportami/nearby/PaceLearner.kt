// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

/**
 * Measures one walk to a followed stop, to learn the user's pace "as the crow flies" (the same
 * straight-line distance and detour allowance the app uses to estimate walks). The walk starts
 * when the user has clearly set off (got [startMoveM] closer than at first), so time spent
 * before leaving doesn't count; it only yields a pace on reaching the stop.
 */
class PaceLearner(private val detour: Double = 1.3, private val startMoveM: Double = 30.0) {
    private var firstDist: Double? = null
    private var startDist: Double? = null
    private var startMs = 0L

    fun onDistance(d: Double, nowMs: Long) {
        val first = firstDist ?: d.also { firstDist = it }
        if (startDist == null && d < first - startMoveM) {
            startDist = d
            startMs = nowMs
        }
    }

    /** The pace of a walk ending now at the stop, in km/h, or null if it isn't a usable sample. */
    fun arrived(nowMs: Long): Double? {
        val d = startDist ?: return null
        val sec = (nowMs - startMs) / 1000.0
        if (d < 120 || sec < 60) return null
        val kmh = d * detour / sec * 3.6
        return kmh.takeIf { it in 2.5..7.5 }
    }

    companion object {
        /** Blends a new sample into the current pace, a bit at a time. */
        fun blend(current: Double, sample: Double, samples: Int): Double {
            val weight = if (samples < 3) 0.4 else 0.25
            return current * (1 - weight) + sample * weight
        }
    }
}
