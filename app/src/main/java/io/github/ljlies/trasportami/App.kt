// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.app.Application
import io.github.ljlies.trasportami.ticket.Reminders

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        io.github.ljlies.trasportami.realtime.AppLanguage.init(this)
        createChannels(io.github.ljlies.trasportami.realtime.AppLanguage.localized(this))
        io.github.ljlies.trasportami.news.NewsJob.schedule(this)
        // Trenord's news name sections by their stations: the timetables say which lines call there
        io.github.ljlies.trasportami.realtime.TrenordNews.stationLines = { io.github.ljlies.trasportami.transit.TransitDb.get(this).trenordLinesAt(it) }
    }

    companion object {
        /** Notification channels, named in [context]'s language (renamed when it changes). */
        fun createChannels(context: android.content.Context) {
            Reminders.createChannels(context)
            io.github.ljlies.trasportami.nearby.TrackingService.createChannel(context)
            io.github.ljlies.trasportami.nearby.LineFollower.createChannel(context)
            io.github.ljlies.trasportami.nearby.RideFollower.createChannels(context)
            io.github.ljlies.trasportami.news.NewsJob.createChannels(context)
        }
    }
}
