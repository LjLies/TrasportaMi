// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

/**
 * Decides when to ring "hurry" while following a departure: when the walk to the stop becomes
 * longer than the time left before it leaves. Rings once each time that happens, re-arms only
 * after getting back ahead with some margin (so a walk hovering at the limit doesn't keep
 * ringing), and never more often than every [minGapMs].
 */
class HurryCheck(private val toleranceSec: Double = 15.0, private val marginSec: Double = 30.0, private val minGapMs: Long = 120_000) {
    private var late = false
    private var lastRing = Long.MIN_VALUE / 2

    /** True if it should ring now. */
    fun update(walkSec: Double, leftSec: Double, nowMs: Long): Boolean {
        if (leftSec < -30) return false // already gone
        if (walkSec > leftSec + toleranceSec) {
            val ring = !late && nowMs - lastRing > minGapMs
            if (ring) lastRing = nowMs
            late = true
            return ring
        }
        if (walkSec < leftSec - marginSec) late = false
        return false
    }
}
