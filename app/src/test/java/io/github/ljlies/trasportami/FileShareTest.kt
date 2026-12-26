// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Sharing a report from Diagnostics as a file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileShareTest {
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
        assertTrue(uri.lastPathSegment!!.matches(Regex("trasportami-atm-notices-\\d{8}-\\d{6}\\.txt")))
        assertEquals(report, context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    }
}
