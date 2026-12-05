// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.transit

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZonedDateTime

/** How a departure time is known. */
enum class Kind {
    /** ATM's live waiting time. */
    LIVE,

    /** Average wait from the timetable's departures per hour (metro, or no live data). */
    AVERAGE,

    /** A train's scheduled time, with its live delay when [Estimate.delayMin] is set. */
    TRAIN,
}

/**
 * A departure, [inMinutes] from now (expected). For [Kind.AVERAGE] it is the average wait for
 * someone arriving at the stop now, and [headwayMin] is the average time between departures.
 */
data class Estimate(
    val inMinutes: Double,
    val kind: Kind,
    val headwayMin: Double? = null,
    val clock: LocalTime? = null,
    val delayMin: Int? = null,
    val train: String? = null,
    val platform: String? = null,
    val arriving: Boolean = false,
    val cancelled: Boolean = false,
    /** No service in the current hour: the average applies from [clock]. */
    val laterService: Boolean = false,
    /** The line isn't running (a metro line ATM says is closed): no wait to show. */
    val noService: Boolean = false,
)

/** One line towards one destination at a stop, with its next departures. */
data class DepartureRow(
    val line: Line,
    val headsign: String,
    val estimates: List<Estimate>,
    /** Average minutes between departures now, from the timetable. */
    val headwayMin: Double?,
    /** ATM's current notices for this line. */
    val notices: List<io.github.ljlies.trasportami.realtime.Bulletin> = emptyList(),
    /** Metro: this direction's status, when it isn't running normally. */
    val status: io.github.ljlies.trasportami.realtime.MetroDirection? = null,
    /** Train: the line's status from Trenord, when it isn't running normally. */
    val trainStatus: io.github.ljlies.trasportami.realtime.TrenordNotice? = null,
    /**
     * Train: Trenord's news to show with the row: the line not running normally, a strike,
     * or a notice naming one of the row's trains.
     */
    val trainNotices: List<io.github.ljlies.trasportami.realtime.TrenordNotice> = emptyList(),
) {
    /**
     * The first departure someone walking [walkMin] minutes can catch, in minutes from now:
     * a live or scheduled one they can reach, else (for frequent lines) the expected one after
     * they get there.
     */
    fun catchable(walkMin: Double): Estimate? {
        if (estimates.any { it.noService }) return null
        estimates.filter { !it.cancelled && it.kind != Kind.AVERAGE }.firstOrNull { it.inMinutes >= walkMin }?.let { return it }
        val avg = estimates.firstOrNull { it.kind == Kind.AVERAGE }
        if (avg != null) {
            val wait = if (avg.laterService) avg.inMinutes else walkMin + (avg.headwayMin ?: 0.0) / 2
            return avg.copy(inMinutes = maxOf(wait, walkMin))
        }
        // Live times all too soon: the next one is about a headway after the last
        val lastLive = estimates.lastOrNull { it.kind == Kind.LIVE && !it.cancelled } ?: return null
        val h = headwayMin ?: return null
        var t = lastLive.inMinutes + h
        while (t < walkMin) t += h
        return Estimate(t, Kind.AVERAGE, headwayMin = h)
    }
}

object Schedules {
    /** 0 weekday, 1 Saturday, 2 Sunday or public holiday (Milan's included). */
    fun dayType(date: LocalDate): Int = when {
        isHoliday(date) || date.dayOfWeek == DayOfWeek.SUNDAY -> 2
        date.dayOfWeek == DayOfWeek.SATURDAY -> 1
        else -> 0
    }

    private val FIXED_HOLIDAYS = listOf(
        MonthDay.of(1, 1), MonthDay.of(1, 6), MonthDay.of(4, 25), MonthDay.of(5, 1), MonthDay.of(6, 2),
        MonthDay.of(8, 15), MonthDay.of(11, 1), MonthDay.of(12, 7), MonthDay.of(12, 8), MonthDay.of(12, 25),
        MonthDay.of(12, 26),
    )

    fun isHoliday(date: LocalDate): Boolean =
        MonthDay.from(date) in FIXED_HOLIDAYS || date == easter(date.year).plusDays(1)

    /** Easter Sunday (anonymous Gregorian algorithm). */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /**
     * Average wait at a stop served [StopLine.hourly] times an hour: half the time between
     * departures. If the line doesn't run this hour, the wait until it starts again (looking up
     * to 3 hours ahead). Null: no service soon.
     */
    fun average(sl: StopLine, now: ZonedDateTime): Estimate? {
        val type = dayType(now.toLocalDate())
        val minuteOfHour = now.minute + now.second / 60.0
        val n = sl.tripsAt(type, now.hour)
        if (n > 0) {
            val headway = 60.0 / n
            return Estimate(headway / 2, Kind.AVERAGE, headwayMin = headway)
        }
        for (ahead in 1..3) {
            val t = now.plusHours(ahead.toLong())
            val m = sl.tripsAt(dayType(t.toLocalDate()), t.hour)
            if (m > 0) {
                val headway = 60.0 / m
                val until = ahead * 60 - minuteOfHour
                return Estimate(until + headway / 2, Kind.AVERAGE, headwayMin = headway,
                    clock = LocalTime.of(t.hour, 0), laterService = true)
            }
        }
        return null
    }

    fun headway(sl: StopLine, now: ZonedDateTime): Double? =
        sl.tripsAt(dayType(now.toLocalDate()), now.hour).takeIf { it > 0 }?.let { 60.0 / it }
}
