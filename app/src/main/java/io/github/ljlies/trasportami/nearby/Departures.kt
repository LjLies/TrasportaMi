// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import io.github.ljlies.trasportami.realtime.AtmWait
import io.github.ljlies.trasportami.realtime.MetroLine
import io.github.ljlies.trasportami.realtime.MetroStatus
import io.github.ljlies.trasportami.realtime.Severity
import io.github.ljlies.trasportami.realtime.TrainBoardEntry
import io.github.ljlies.trasportami.transit.DepartureRow
import io.github.ljlies.trasportami.transit.Estimate
import io.github.ljlies.trasportami.transit.Kind
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Schedules
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.StopLine
import io.github.ljlies.trasportami.transit.TrainDeparture
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime

/** Turns timetable data and whatever live data there is into departure rows for a stop. */
object Departures {
    /** How far ahead train departures are listed. */
    const val TRAIN_WINDOW_MIN = 90

    /** Where a line that isn't running sorts: after everything that is. */
    const val NO_SERVICE_MIN = 100_000.0

    fun rows(
        stop: Stop,
        lines: List<StopLine>,
        now: ZonedDateTime,
        atm: List<AtmWait>? = null,
        board: List<TrainBoardEntry>? = null,
        schedule: List<TrainDeparture> = emptyList(),
        metro: List<MetroLine>? = null,
        alerts: io.github.ljlies.trasportami.realtime.AlertBoard? = null,
        changes: List<io.github.ljlies.trasportami.realtime.ServiceChange>? = null,
        trenord: io.github.ljlies.trasportami.realtime.TrenordReport? = null,
    ): List<DepartureRow> = when {
        stop.mode and Mode.TRAIN != 0 -> trainRows(lines, now, board, schedule).map { trainNews(it, trenord) }
        stop.mode and Mode.METRO != 0 -> lines.mapNotNull { sl ->
            val others = lines.filter { it.line.short == sl.line.short }.map { it.headsign }
            val status = metro?.firstOrNull { it.line.equals(sl.line.short, ignoreCase = true) }
                ?.towards(sl.headsign, others)?.takeIf { it.severity != Severity.OK }
            Schedules.average(sl, now)?.let { e ->
                // A closed line has no wait at all: listed last, as not running
                if (status != null && MetroStatus.closed(status.text)) return@let DepartureRow(
                    sl.line, sl.headsign, listOf(Estimate(NO_SERVICE_MIN, Kind.AVERAGE, noService = true)), null, status = status,
                )
                // A disrupted line runs less often than the timetable: count on twice the wait
                val f = if (status != null) 2.0 else 1.0
                val est = e.copy(inMinutes = e.inMinutes * f, headwayMin = e.headwayMin?.times(f))
                DepartureRow(sl.line, sl.headsign, listOf(est), est.headwayMin, status = status)
            }
        }
        else -> surfaceRows(lines, now, atm)
    }.map { row -> if (row.line.mode == Mode.TRAIN) row else row.copy(notices = notices(row.line.short, row.notices, changes, alerts)) }
        .sortedWith(compareBy({ it.estimates.firstOrNull()?.inMinutes ?: Double.MAX_VALUE }, { it.line.short }))

    /**
     * A line's notices: the board's (short, for the coming minutes) first, then the articles
     * about changes to its service. GiroMilano's own notices ([own]) are articles from ATM's
     * InfoTraffico list: they get the article's address, and the list adds the ones GiroMilano
     * didn't give (metro lines, stops without live data). Strikes name no line: not here.
     */
    fun notices(
        line: String,
        own: List<io.github.ljlies.trasportami.realtime.Bulletin>,
        changes: List<io.github.ljlies.trasportami.realtime.ServiceChange>?,
        alerts: io.github.ljlies.trasportami.realtime.AlertBoard?,
    ): List<io.github.ljlies.trasportami.realtime.Bulletin> {
        val same = io.github.ljlies.trasportami.realtime.InfoTraffico::sameArticle
        val articles = changes.orEmpty().filter { c -> c.lines.any { it.equals(line, ignoreCase = true) } }
        val mine = own.map { b -> articles.firstOrNull { same(it.title, b.title) }?.let { b.copy(url = it.url) } ?: b }
        val more = articles.filter { a -> mine.none { same(it.title, a.title) } }
            .map { io.github.ljlies.trasportami.realtime.Bulletin(it.title, "", it.url) }
        val board = alerts?.forLine(line).orEmpty().map { io.github.ljlies.trasportami.realtime.Bulletin("", it.text, board = true) }
        return (board + mine + more).distinctBy { it.title + "\n" + it.body }
    }

    /** A train row with Trenord's news for it (see [DepartureRow.trainNotices]). */
    fun trainNews(row: DepartureRow, trenord: io.github.ljlies.trasportami.realtime.TrenordReport?): DepartureRow {
        if (trenord == null) return row
        val line = row.line.short
        val named = io.github.ljlies.trasportami.realtime.TrenordNews.isLine(line)
        val forLine = if (named) trenord.forLine(line).filter { it.disruption || it.strike } else emptyList()
        val forTrains = row.estimates.mapNotNull { it.train }.flatMap { trenord.forTrain(it) }
        return row.copy(
            trainStatus = if (named) trenord.status(line) else null,
            trainNotices = (forLine + forTrains).distinctBy { it.key },
        )
    }

    /**
     * The rest of Trenord's news for the lines at a station (works, timetable changes): what
     * [rows] don't already show.
     */
    fun stationNotices(
        lines: List<StopLine>,
        rows: List<DepartureRow>,
        trenord: io.github.ljlies.trasportami.realtime.TrenordReport?,
    ): List<io.github.ljlies.trasportami.realtime.TrenordNotice> {
        if (trenord == null) return emptyList()
        val here = (lines.map { it.line.short } + rows.map { it.line.short }).map { it.uppercase() }.toSet()
        val shown = rows.flatMap { r -> r.trainNotices.map { it.key } }.toSet()
        return trenord.notices.filter { n -> n.key !in shown && n.lines.any { it in here } }
    }

    /** Bus and tram poles: one row per line, live time if ATM gave one, else the average. */
    private fun surfaceRows(lines: List<StopLine>, now: ZonedDateTime, atm: List<AtmWait>?): List<DepartureRow> =
        lines.groupBy { it.line.short }.mapNotNull { (short, group) ->
            val line = group.first().line
            val tripsNow = group.sumOf { it.tripsAt(Schedules.dayType(now.toLocalDate()), now.hour) }
            val headway = if (tripsNow > 0) 60.0 / tripsNow else null
            val live = atm?.firstOrNull { it.line.equals(short, ignoreCase = true) }
            // ATM's "Direction" is often just 0 or 1: only a real name beats the timetable's
            val headsign = live?.direction?.takeIf { d -> d.any { it.isLetter() } }
                ?: group.maxBy { it.tripsAt(Schedules.dayType(now.toLocalDate()), now.hour) }.headsign
            val liveEstimate = live?.let {
                when {
                    it.cancelled -> Estimate(0.0, Kind.LIVE, cancelled = true)
                    it.arriving -> Estimate(0.0, Kind.LIVE, arriving = true)
                    it.minutes != null -> Estimate(it.minutes.toDouble(), Kind.LIVE)
                    else -> null
                }
            }
            val estimates = when {
                liveEstimate != null && !liveEstimate.cancelled -> listOf(liveEstimate)
                else -> {
                    // Average over the line's destinations at this pole
                    val avg = if (headway != null) Estimate(headway / 2, Kind.AVERAGE, headwayMin = headway)
                    else group.firstNotNullOfOrNull { Schedules.average(it, now) }
                    listOfNotNull(liveEstimate, avg)
                }
            }
            // Notices from any of the line's entries at this stop
            val notices = atm.orEmpty().filter { it.line.equals(short, ignoreCase = true) }.flatMap { it.bulletins }.distinct()
            if (estimates.isEmpty()) null else DepartureRow(line, headsign, estimates, headway, notices)
        }

    /**
     * Train stations: departures in the next [TRAIN_WINDOW_MIN] minutes grouped by line and
     * destination, live from the board when there is one, else from the timetable.
     */
    private fun trainRows(
        lines: List<StopLine>,
        now: ZonedDateTime,
        board: List<TrainBoardEntry>?,
        schedule: List<TrainDeparture>,
    ): List<DepartureRow> {
        val byNumber = schedule.associateBy { it.train }
        if (board != null) {
            val upcoming = board.mapNotNull { e ->
                val expected = e.scheduled.plusSeconds(e.delayMin * 60L)
                val inMin = Duration.between(now.toInstant(), expected).seconds / 60.0
                if (inMin < -1 || inMin > TRAIN_WINDOW_MIN) return@mapNotNull null
                // The board gives the category ("REG"); the timetable knows the line ("S5")
                val line = byNumber[e.number]?.line ?: Line(-1, Source.TRENORD, e.category, "", Mode.TRAIN, null)
                Triple(line, titleCase(e.destination), Estimate(
                    inMin.coerceAtLeast(0.0), Kind.TRAIN, clock = e.scheduled.atZone(now.zone).toLocalTime(),
                    delayMin = e.delayMin, train = e.number, platform = e.platform, cancelled = e.cancelled,
                ))
            }
            return upcoming.groupBy { it.first.short to it.second.lowercase() }.map { (_, v) ->
                DepartureRow(v.first().first, v.first().second, v.map { it.third }.sortedBy { it.inMinutes }, null)
            }
        }
        // No live board: the timetable
        val nowSec = now.toLocalTime().toSecondOfDay()
        return schedule.filter { it.departureSec in nowSec..(nowSec + TRAIN_WINDOW_MIN * 60) }
            .groupBy { it.line.short to it.headsign }
            .map { (_, v) ->
                DepartureRow(v.first().line, v.first().headsign, v.map {
                    Estimate(
                        (it.departureSec - nowSec) / 60.0, Kind.TRAIN,
                        clock = LocalTime.ofSecondOfDay((it.departureSec % 86400).toLong()), train = it.train,
                    )
                }, null)
            }
    }

    /** ViaggiaTreno writes destinations in capitals: "CAMNAGO-LENTATE" -> "Camnago-Lentate". */
    fun titleCase(s: String): String = if (s != s.uppercase()) s else
        s.lowercase().replace(Regex("""(^|[\s\-'(./])(\p{L})""")) { it.groupValues[1] + it.groupValues[2].uppercase() }
}
