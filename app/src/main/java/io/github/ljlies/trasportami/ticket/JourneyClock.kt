// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

val MILAN: ZoneId = ZoneId.of("Europe/Rome")

/**
 * When the ticket's last journey started and until when it is valid.
 *
 * The ticket stores the time of day of the journey's first tap-in, and its date relative to the
 * latest product ([StibmTicket.journeyDate]). The journey is placed at the latest such time
 * before it was first seen on a scan. That is certain when an earlier scan of the same ticket,
 * less than a day before, didn't have the journey yet, or when the ticket's date agrees; a
 * ticket's date that is earlier is used instead (if wrong, it could only be later). Otherwise
 * it is an assumption ("within the last 24 hours").
 */
data class JourneyTimes(
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val lastTapAt: ZonedDateTime,
    val lastTapType: TapType,
    val certain: Boolean,
) {
    fun isActive(now: Instant): Boolean = now.isBefore(end.toInstant())
    fun remaining(now: Instant): Duration = Duration.between(now, end.toInstant()).coerceAtLeast(Duration.ZERO)
}

object JourneyClock {
    /** Ticket validity by zone range, minutes (Mi1-Mi3 90, then 20 more for each zone). */
    val VALIDITY_CHOICES = listOf(90, 110, 130, 150, 170, 190, 210)
    const val DEFAULT_VALIDITY = 90

    /**
     * True if [a] and [b] are scans of the same ticket showing the same last journey: same
     * start time and date. A top-up keeps the record but adds one to its journey number (and
     * to the ticket's base day): without dates, a difference of one still matches.
     */
    fun sameJourney(a: StibmTicket, b: StibmTicket): Boolean {
        val ta = a.lastTap ?: return false
        val tb = b.lastTap ?: return false
        if (a.dump.uidHex != b.dump.uidHex || ta.journeyStartMinute != tb.journeyStartMinute) return false
        val da = a.journeyDate(ta)
        val db = b.journeyDate(tb)
        return if (da != null && db != null) da == db else kotlin.math.abs(ta.journeyNumber - tb.journeyNumber) <= 1
    }

    /**
     * @param firstSeenWith earliest scan that already had this journey (null: this one)
     * @param lastSeenWithout latest earlier scan of the same ticket without this journey
     */
    fun resolve(
        ticket: StibmTicket,
        validityMinutes: Int,
        firstSeenWith: Instant?,
        lastSeenWithout: Instant?,
        zone: ZoneId = MILAN,
    ): JourneyTimes? {
        val tap = ticket.lastTap ?: return null
        val seen = firstSeenWith ?: Instant.ofEpochMilli(ticket.dump.scannedAt)
        val assumed = latestAtOrBefore(seen, tap.journeyStartMinute, zone)
        val dated = ticket.journeyDate(tap)?.atTime(tap.journeyStartMinute / 60 % 24, tap.journeyStartMinute % 60)?.atZone(zone)
        val start = if (dated != null && dated.isBefore(assumed)) dated else assumed
        val certain = (dated != null && !dated.isAfter(assumed)) || (
            lastSeenWithout != null &&
                !start.toInstant().isBefore(lastSeenWithout) &&
                Duration.between(lastSeenWithout, seen) < Duration.ofDays(1)
            )
        return JourneyTimes(
            start = start,
            end = start.plusMinutes(validityMinutes.toLong()),
            lastTapAt = start.plusMinutes(tap.minutesIntoJourney.toLong()),
            lastTapType = tap.type,
            certain = certain,
        )
    }

    /** The latest moment at or before [t] whose local time of day is [minuteOfDay]. */
    fun latestAtOrBefore(t: Instant, minuteOfDay: Int, zone: ZoneId): ZonedDateTime {
        val local = t.atZone(zone)
        val time = LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60)
        var candidate = local.with(time).withSecond(0).withNano(0)
        // Taps are minute-resolved: a tap at 16:29:40 is stored as 16:29, so still "before"
        if (candidate.toInstant().isAfter(t)) candidate = candidate.minusDays(1).with(time)
        return candidate
    }
}
