// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NfcTest {
    /** Open or closed, the app asks Android for the same tags: tickets only. */
    @Test
    fun sameTagsAsTheManifest() {
        val xml = RuntimeEnvironment.getApplication().resources.getXml(R.xml.nfc_tech_filter)
        val lists = mutableListOf<MutableList<String>>()
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            if (xml.name == "tech-list") lists += mutableListOf<String>()
            if (xml.name == "tech") lists.last() += xml.nextText()
        }
        assertEquals(lists, MainActivity.TICKET_TECHS.map { it.toList() })
    }

    /** While open, only tickets are asked for, and other tags are left to other apps. */
    @Test
    fun onlyTicketsWhileOpen() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        val adapter = shadowOf(NfcAdapter.getDefaultAdapter(app))
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        assertFalse(adapter.isInReaderMode)
        assertNotNull(adapter.intent)
        assertNull(adapter.filters)
        assertEquals(MainActivity.TICKET_TECHS.map { it.toList() }, adapter.techLists.map { it.toList() })
        val intent = adapter.intent
        activity.pause()
        assertEquals(activity.get(), adapter.disabledActivity)
        // Or Android could go on sending tickets to an app that's no longer in front
        assertTrue(shadowOf(intent).isCanceled)
        activity.resume()
        assertFalse(shadowOf(adapter.intent).isCanceled)
    }
}
