// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import io.github.ljlies.trasportami.news.NewsJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Turning background news on must not crash, at once or at the next start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NewsJobTest {
    @Test
    fun schedulingWithEveryMode() {
        val app = RuntimeEnvironment.getApplication()
        val s = Settings(app)
        for (mode in listOf("all", "metro", "off", "all")) {
            s.newsMode = mode
            NewsJob.schedule(app)
        }
        s.watchLines = setOf("M5"); s.watchUntil = System.currentTimeMillis() + 600_000
        NewsJob.schedule(app)
        NewsJob.watch(app, "19", System.currentTimeMillis() + 600_000)
    }

    @Test
    fun aRealCheck() {
        val app = RuntimeEnvironment.getApplication()
        NewsJob.createChannels(app)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val s = Settings(app)
        for (mode in listOf("all", "metro")) {
            s.newsMode = mode
            s.newsSeen = emptySet()
            NewsJob.check(app)
        }
    }
}
