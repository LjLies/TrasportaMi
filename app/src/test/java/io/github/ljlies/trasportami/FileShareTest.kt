// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.ljlies.trasportami.ticket.ScanExport
import io.github.ljlies.trasportami.ticket.ScanLocation
import io.github.ljlies.trasportami.ticket.TicketDump
import io.github.ljlies.trasportami.ticket.TicketStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Sharing a report from Diagnostics as a file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileShareTest {
    /** FileProvider remembers its folders, but Robolectric gives each test a new cache folder. */
    @Before
    fun forgetFolders() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    @Test
    @Suppress("DEPRECATION")
    fun sharesTheWholeTextAsAFile() {
        val context = RuntimeEnvironment.getApplication()
        val report = "Linea 1: deviazione così\n".repeat(20_000)
        val send = FileShare.intent(context, "atm-notices", "txt", "text/plain", report)
            .getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("text/plain", send.type)
        assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertTrue(uri.lastPathSegment!!.matches(Regex("trasportami-atm-notices-\\d{4}-\\d{2}-\\d{2}-\\d{6}\\.txt")))
        assertEquals(report, context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    }

    @Test
    fun keepsSharedFilesForADay() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val hour = 60 * 60 * 1000L
        val old = File(dir, "old.txt").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 25 * hour) }
        val recent = File(dir, "recent.txt").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 23 * hour) }
        FileShare.intent(context, "scans", "json", "application/json", "{}")
        assertFalse(old.exists())
        assertTrue(recent.exists())
    }

    @Test
    @Suppress("DEPRECATION")
    fun leavesOutTicketsAndLocations() {
        val context = RuntimeEnvironment.getApplication()
        fun scan(uid: Int) = TicketDump(
            List(16) { p -> ByteArray(4) { if (p == 1 && it == 0) uid.toByte() else 0 } }, listOf(0, 0, 0), 1000L * uid,
            location = ScanLocation(45.4642, 9.19, 12f, 500),
        )
        val store = TicketStore(context)
        store.clear()
        listOf(scan(1), scan(2)).forEach(store::add)
        val settings = Settings(context)
        assertFalse(settings.shareScanLocations)
        val send = ScanExport.shareIntent(context, settings.shareScanLocations, setOf(scan(1).uidHex))!!
            .getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        val scans = JSONObject(context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }).getJSONArray("scans")
        assertEquals(1, scans.length())
        assertEquals(scan(2).uidHex, scans.getJSONObject(0).getString("tagId"))
        assertFalse(scans.getJSONObject(0).has("location"))
        // Still on the phone, with its location
        assertEquals(listOf(true, true), store.all().map { it.location != null })
        assertNull(ScanExport.shareIntent(context, true, setOf(scan(1).uidHex, scan(2).uidHex)))
        store.clear()
    }
}
