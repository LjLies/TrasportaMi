// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.transit

/** Transport modes, as bit flags (a stop can serve several). */
object Mode {
    const val BUS = 1
    const val TRAM = 2
    const val METRO = 4
    const val TRAIN = 8
}

/** Where the stop's data comes from: ATM/AMAT timetables or Trenord's. */
enum class Source { ATM, TRENORD }

data class Line(val id: Long, val source: Source, val short: String, val long: String, val mode: Int, val color: String?)

/**
 * A stop pole (bus/tram, with its ATM stop code), a metro station, or a train station (with
 * its RFI/ViaggiaTreno code).
 */
data class Stop(
    val id: Long,
    val source: Source,
    val code: String?,
    val name: String,
    val lat: Double,
    val lon: Double,
    val mode: Int,
)

/** A line calling at a stop towards [headsign], with departures per hour by day type. */
data class StopLine(val line: Line, val headsign: String, val hourly: ByteArray?) {
    /** Departures in [hour] (0-23) of [dayType] (0 weekday, 1 Saturday, 2 Sunday/holiday). */
    fun tripsAt(dayType: Int, hour: Int): Int = hourly?.let { it[dayType * 24 + hour].toInt() and 0xff } ?: 0
}

/**
 * A sequence of stops one of ATM's lines runs through, last one included, with the typical
 * [hops] (seconds) between each and the next. A line has several: directions, short runs, variants.
 */
class Pattern(val line: Line, val headsign: String, val trips: Int, val stops: LongArray, val hops: IntArray)

/** A scheduled train departure (from the timetable, when no live board is available). */
data class TrainDeparture(val line: Line, val departureSec: Int, val headsign: String, val train: String, val service: Long)
