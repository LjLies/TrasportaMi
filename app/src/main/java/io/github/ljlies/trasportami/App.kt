package io.github.ljlies.trasportami

import android.app.Application
import io.github.ljlies.trasportami.ticket.Reminders

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Reminders.createChannels(this)
    }
}
