// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.ticket.ScanExport
import io.github.ljlies.trasportami.ticket.ScanLocation
import io.github.ljlies.trasportami.ticket.TicketDump
import io.github.ljlies.trasportami.ticket.toHex
import io.github.ljlies.trasportami.ticket.TicketStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The scan history: what it keeps, removing a ticket and putting it back, exporting. */
@RunWith(RobolectricTestRunner::class)
class TicketStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dump(uid: Int, at: Long, rides: Int = 0) = TicketDump(
        List(16) { p -> ByteArray(4) { if (p == 1 && it == 0) uid.toByte() else 0 } }, listOf(rides, 0, 0), at,
        version = byteArrayOf(0, 4, 3, 1, 1, 0, 0x0e, 3), signature = ByteArray(32) { it.toByte() }, tearing = listOf(0xbd, 0xbd, null),
        location = ScanLocation(45.4642, 9.19, 12f, at - 5000),
    )

    @Test
    fun repeatedScansKeepFirstAndLast() {
        val store = TicketStore(File(tmp.root, "scans.json"))
        // Unchanged five times, then a ride, then unchanged three times
        (1..5).forEach { store.add(dump(1, it * 1000L)) }
        (6..8).forEach { store.add(dump(1, it * 1000L, rides = 1)) }
        assertEquals(listOf(1000L, 5000L, 6000L, 8000L), store.all().map { it.scannedAt })
    }

    @Test
    fun distinctStatesAreAllKept() {
        val store = TicketStore(File(tmp.root, "scans.json"))
        (1..60).forEach { store.add(dump(1, it * 1000L, rides = it)) }
        assertEquals(60, store.all().size)
        val back = store.all().last()
        assertEquals(listOf(0xbd, 0xbd, null), back.tearing)
        assertEquals(32, back.signature!!.size)
        assertEquals("0004030101000e03", back.version!!.toHex())
        assertEquals(45.4642, back.location!!.latitude, 0.0)
        assertEquals(12f, back.location!!.accuracy)
    }

    @Test
    fun exportReadsBackLikeUlDumper() {
        val d = dump(1, 1_797_162_003_189L, rides = 7)
        // Without the location unless asked for
        val bare = ScanExport.json(listOf(d), java.time.ZoneId.of("Europe/Rome")).getJSONArray("scans").getJSONObject(0)
        assertEquals(false, bare.has("location"))
        val o = ScanExport.json(listOf(d), java.time.ZoneId.of("Europe/Rome"), withLocation = true).getJSONArray("scans").getJSONObject(0)
        assertEquals("2026-12-13 12:40:03 +01:00", o.getJSONObject("ulDumper").getString("localTime"))
        val back = TicketDump.fromMetrodroidJson(o)
        assertEquals(d.uidHex, back.uidHex)
        assertEquals(d.scannedAt, back.scannedAt)
        assertEquals(true, d.sameContent(back))
        assertEquals(d.signature!!.toHex(), back.signature!!.toHex())
        assertEquals(d.version!!.toHex(), back.version!!.toHex())
        assertEquals(d.tearing, back.tearing)
        assertEquals(9.19, back.location!!.longitude, 0.0)
    }

    @Test
    fun removeAndRestore() {
        val store = TicketStore(File(tmp.root, "scans.json"))
        val a1 = dump(1, 1000); val a2 = dump(1, 2000); val b = dump(2, 1500)
        listOf(a1, b, a2).forEach(store::add)
        val gone = store.remove(a1.uidHex)
        assertEquals(listOf(1000L, 2000L), gone.map { it.scannedAt })
        assertEquals(listOf(b.uidHex), store.all().map { it.uidHex })
        store.restore(gone)
        assertEquals(listOf(1000L, 1500L, 2000L), store.all().map { it.scannedAt })
        // Restoring twice doesn't duplicate
        store.restore(gone)
        assertEquals(3, store.all().size)
    }
}
