// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.transit

/**
 * What a search found. [stops] in [servedBy] were found through a line in the search, and are
 * about those lines only.
 */
class Found(val lines: List<Line>, val stops: List<Stop>, val servedBy: Map<Long, Set<String>>)

/** Listing a line's stops in order. */
object LineStops {
    /**
     * The sequences of stops to show out of all those a line has: usually the two directions, plus
     * a branch or detour only if it has stops the ones before it lack. Short runs add nothing.
     */
    fun directions(patterns: List<Pattern>): List<Pattern> {
        val kept = mutableListOf<Pattern>()
        for (p in patterns.sortedByDescending { it.trips.toLong() * it.stops.size }) {
            val covered = mutableSetOf<Long>()
            for (k in kept) {
                val common = p.stops.filter { it in k.stops }
                // The metro has the same stops both ways: only the same way counts
                if (common.size >= 2 && k.stops.indexOf(common.first()) < k.stops.indexOf(common.last())) covered += common
            }
            if (p.stops.any { it !in covered }) kept += p
        }
        return kept
    }

    /**
     * Which of [directions] goes through [from], and on to [towards] if that's known (the last stop
     * of a short run is on the way of a longer one). Null if none does.
     */
    fun directionFrom(directions: List<Pattern>, from: Long?, towards: Long?): Int? {
        if (from == null) return null
        val through = directions.indices.filter { directions[it].stops.indexOf(from) in 0 until directions[it].stops.size }
        if (towards != null) return through.firstOrNull { i -> directions[i].stops.let { it.lastIndexOf(towards) >= it.indexOf(from) } }
        // One can't go anywhere from the last stop: the other direction, if it starts there
        return through.firstOrNull { directions[it].stops.last() != from } ?: through.firstOrNull()
    }
}
