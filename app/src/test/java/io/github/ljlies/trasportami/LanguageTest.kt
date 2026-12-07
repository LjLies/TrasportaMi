// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.ljlies.trasportami.realtime.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Background work (no activity) still speaks the language chosen in the app, not the phone's. */
@RunWith(RobolectricTestRunner::class)
class LanguageTest {
    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [32], qualifiers = "en")
    fun backgroundUsesStoredChoiceBeforeAndroid13() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("app_language", "it").commit()
        assertEquals("it", AppLanguage.tag(app))
        assertEquals("Tocca per vedere tutta la bacheca", AppLanguage.localized(app).getString(R.string.news_board_tap))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en")
    fun backgroundUsesSystemRecordFromAndroid13() {
        app.getSystemService(android.app.LocaleManager::class.java).applicationLocales = android.os.LocaleList.forLanguageTags("it")
        assertEquals("it", AppLanguage.tag(app))
        assertEquals("Tocca per vedere tutta la bacheca", AppLanguage.localized(app).getString(R.string.news_board_tap))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en")
    fun followsPhoneWhenNothingChosen() {
        assertEquals("Tap to see the whole board", AppLanguage.localized(app).getString(R.string.news_board_tap))
    }
}
