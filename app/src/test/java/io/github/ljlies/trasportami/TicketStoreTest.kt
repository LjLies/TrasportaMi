// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.ticket.TicketDump
import io.github.ljlies.trasportami.ticket.TicketStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Removing a ticket from the history, and putting it back. */
@RunWith(RobolectricTestRunner::class)
class TicketStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dump(uid: Int, at: Long) = TicketDump(
        List(16) { p -> ByteArray(4) { if (p == 1 && it == 0) uid.toByte() else 0 } }, listOf(0, 0, 0), at,
    )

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
