// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.app.Application
import io.github.ljlies.trasportami.ticket.Reminders

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Reminders.createChannels(this)
        io.github.ljlies.trasportami.nearby.TrackingService.createChannel(this)
        io.github.ljlies.trasportami.news.NewsJob.createChannels(this)
        io.github.ljlies.trasportami.news.NewsJob.schedule(this)
        // Trenord's news name sections by their stations: the timetables say which lines call there
        io.github.ljlies.trasportami.realtime.TrenordNews.stationLines = { io.github.ljlies.trasportami.transit.TransitDb.get(this).trenordLinesAt(it) }
    }
}
