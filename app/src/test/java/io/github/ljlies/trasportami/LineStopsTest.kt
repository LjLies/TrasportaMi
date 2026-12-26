// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.transit.LineStops
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.TransitDb
import io.github.ljlies.trasportami.ui.LineRequest
import io.github.ljlies.trasportami.ui.lineView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Searching for lines, and listing a line's stops. */
@RunWith(RobolectricTestRunner::class)
class LineStopsTest {
    private val db by lazy { TransitDb.get(RuntimeEnvironment.getApplication()) }
    private val duomo = 45.4642 to 9.1900

    @Test
    fun lineAlone() {
        val f = db.find("14", duomo.first, duomo.second)
        assertEquals("14", f.lines.first().short)
        assertTrue(f.lines.drop(1).all { it.short.startsWith("14") })
        // Its nearest stops first, about that line only
        val first = f.stops.first()
        assertEquals(setOf("14"), f.servedBy[first.id])
        assertTrue(db.linesAt(first).any { it.line.short == "14" })
        // Without a position there's no nearest stop, but still the line
        assertEquals("14", db.find("14", null, null).lines.first().short)
        assertTrue(db.find("14", null, null).servedBy.isEmpty())
    }

    @Test
    fun lineAndStop() {
        val last = db.stop(db.directionsOf("14").first().stops.last())!!
        val word = TransitDb.normalize(last.name).split(' ').maxBy { it.length }
        for (q in listOf("14 $word", "$word 14", "linea 14 $word", "Tram 14 $word")) {
            val f = db.find(q, null, null)
            assertEquals(q, listOf("14"), f.lines.map { it.short })
            assertTrue(q, f.servedBy.isNotEmpty())
            assertTrue(q, f.stops.take(f.servedBy.size).all { it.id in f.servedBy && word in TransitDb.normalize(it.name) })
            // The stop it ends at too, where nobody boards
            assertTrue(q, last.id in f.servedBy)
        }
        // While the stop's name is being typed
        assertTrue(db.find("14 ${word.take(3)}", null, null).stops.any { it.id == last.id })
    }

    @Test
    fun stopsAreStillFoundByName() {
        for (q in listOf("domodossola", "centrale", "p.ta romana", "loreto")) {
            val f = db.find(q, 45.48, 9.16)
            assertEquals(q, db.search(q, 45.48, 9.16).map { it.id }, f.stops.map { it.id })
            assertTrue(q, f.lines.isEmpty() && f.servedBy.isEmpty())
        }
        // Trains narrow the stations, but have no list of stops
        val s5 = db.find("s5 garibaldi", null, null)
        assertTrue(s5.lines.isEmpty())
        assertTrue(s5.servedBy.isNotEmpty() && s5.stops.first().source == Source.TRENORD)
        assertTrue(db.find(" ", null, null).stops.isEmpty())
    }

    @Test
    fun directionsCoverEveryStop() {
        val lines = db.stopsNear(duomo.first, duomo.second, 30_000.0, 100_000)
            .flatMap { s -> db.linesAt(s).map { it.line } }.filter { it.source == Source.ATM }.distinctBy { it.short }
        assertTrue(lines.size > 100)
        for (l in lines) {
            val d = db.directionsOf(l.short)
            assertTrue(l.short, d.isNotEmpty() && db.hasStopOrder(l))
            val shown = d.flatMap { it.stops.toList() }.toSet()
            assertTrue(l.short, db.patternsOf(l.short).all { p -> p.stops.all { it in shown } })
        }
        assertEquals(2, db.directionsOf("M5").size)
        // Two branches, both ways
        assertEquals(4, db.directionsOf("M1").size)
        assertTrue(db.patternsOf("M1").isEmpty())
    }

    @Test
    fun opensOnTheWayBeingRidden() {
        for (short in listOf("14", "15", "90", "16")) {
            for (p in db.patternsOf(short)) {
                val from = p.stops[p.stops.size / 2 - 1]
                val v = lineView(db, LineRequest(short, from, p.stops.last(), aboard = true), null, null)!!
                val stops = v.directions[v.initial].stops.map { it.id }
                assertTrue("$short ${p.headsign}", from in stops)
                assertTrue("$short ${p.headsign}", stops.lastIndexOf(p.stops.last()) >= stops.indexOf(from))
            }
        }
        val d = db.directionsOf("15")
        // From where a direction ends, the one that starts there, if it's the same stop
        assertEquals(1, LineStops.directionFrom(d, d[1].stops[0], null))
        assertNull(LineStops.directionFrom(d, null, null))
        assertNull(LineStops.directionFrom(d, -5, null))
        assertNull(lineView(db, LineRequest("nothing"), null, null))
    }

    @Test
    fun directionsCanBeToldApart() {
        for (short in listOf("14", "16", "55", "327", "M1", "M2", "90")) {
            val d = lineView(db, LineRequest(short), null, null)!!.directions
            assertEquals(short, d.size, d.map { it.headsign to it.via(d) }.toSet().size)
        }
    }

    @Test
    fun accentsAreReadable() {
        // Some names come garbled in the timetable ("CefalÃ¹"): build.py puts them right
        assertTrue(db.search("cefalu", null, null).any { it.name.contains("Cefalù") })
        assertTrue(db.search("liberta cesano", null, null).isNotEmpty())
        assertTrue(db.stopsNear(duomo.first, duomo.second, 60_000.0, 100_000).none { 'Ã' in it.name })
    }

    @Test
    fun marksTheStopNearby() {
        val stop = db.stop(db.directionsOf("14")[0].stops[10])!!
        val v = lineView(db, LineRequest("14"), stop.lat, stop.lon)!!
        assertTrue(stop.id in v.near)
        assertTrue(lineView(db, LineRequest("14"), 45.0, 9.0)!!.near.isEmpty())
        assertNotNull(v.line.mode.takeIf { it == Mode.TRAM })
        assertFalse(v.directions.any { it.stops.isEmpty() })
    }
}
