// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.MainActivity
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Expiry reminder (an alarm a few minutes before the journey's end) and the optional ongoing
 * notification counting down to it.
 */
object Reminders {
    private const val CHANNEL_REMINDER = "expiry_reminder"
    private const val CHANNEL_COUNTDOWN = "countdown"
    private const val ID_REMINDER = 1
    private const val ID_COUNTDOWN = 2
    private const val EXTRA_END = "end"
    const val ACTION_REMIND = "io.github.ljlies.trasportami.REMIND"
    const val ACTION_STOP = "io.github.ljlies.trasportami.STOP_COUNTDOWN"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDER, context.getString(R.string.channel_reminder), NotificationManager.IMPORTANCE_HIGH)
                .apply { description = context.getString(R.string.channel_reminder_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_COUNTDOWN, context.getString(R.string.channel_countdown), NotificationManager.IMPORTANCE_LOW)
                .apply { description = context.getString(R.string.channel_countdown_desc); setShowBadge(false) }
        )
    }

    /** When the reminder for a journey ending at [end] fires, or null if it's already past. */
    fun reminderTime(end: Instant, minutesBefore: Int, now: Instant): Instant? =
        end.minusSeconds(minutesBefore * 60L).takeIf { it.isAfter(now) }

    /** Sets up (or clears) the reminder and countdown for the journey just scanned. */
    fun update(context: Context, journey: JourneyTimes?, now: Instant = Instant.now()) {
        val settings = Settings(context)
        cancel(context)
        if (journey == null || !journey.isActive(now)) return
        val end = journey.end.toInstant()
        if (settings.reminderEnabled) {
            reminderTime(end, settings.reminderMinutes, now)?.let { schedule(context, it, end) }
        }
        if (settings.countdownNotification) showCountdown(context, end)
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context, 0L))
        NotificationManagerCompat.from(context).cancel(ID_COUNTDOWN)
        NotificationManagerCompat.from(context).cancel(ID_REMINDER)
    }

    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun alarmIntent(context: Context, end: Long): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ReminderReceiver::class.java).setAction(ACTION_REMIND).putExtra(EXTRA_END, end),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun schedule(context: Context, at: Instant, end: Instant) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(context, end.toEpochMilli())
        if (canScheduleExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pi)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun hhmm(t: Instant): String = DateTimeFormatter.ofPattern("HH:mm").format(t.atZone(ZoneId.systemDefault()))

    private fun canNotify(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun showCountdown(context: Context, end: Instant) {
        if (!canNotify(context)) return
        val stop = PendingIntent.getBroadcast(
            context, 1, Intent(context, ReminderReceiver::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_COUNTDOWN)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification))
            .setContentTitle(context.getString(R.string.countdown_title, hhmm(end)))
            .setContentText(context.getString(R.string.countdown_text))
            .setWhen(end.toEpochMilli())
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setTimeoutAfter((end.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1000))
            .setContentIntent(openApp(context))
            .addAction(0, context.getString(R.string.countdown_stop), stop)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_COUNTDOWN, n)
        } catch (e: SecurityException) {
            // Notification permission withdrawn meanwhile
        }
    }

    internal fun showReminder(context: Context, end: Instant) {
        if (!canNotify(context)) return
        val minutes = ((end.toEpochMilli() - System.currentTimeMillis() + 30_000) / 60_000).coerceAtLeast(0).toInt()
        val n = NotificationCompat.Builder(context, CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification))
            .setContentTitle(context.resources.getQuantityString(R.plurals.reminder_title, minutes, minutes))
            .setContentText(context.getString(R.string.reminder_text, hhmm(end)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter((end.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1000))
            .setContentIntent(openApp(context))
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_REMINDER, n)
        } catch (e: SecurityException) {
        }
    }

    internal fun stopCountdown(context: Context) = NotificationManagerCompat.from(context).cancel(ID_COUNTDOWN)

    internal fun endFrom(intent: Intent): Instant? = intent.getLongExtra(EXTRA_END, 0L).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(base: Context, intent: Intent) {
        val context = io.github.ljlies.trasportami.realtime.AppLanguage.localized(base)
        when (intent.action) {
            Reminders.ACTION_REMIND -> Reminders.endFrom(intent)?.let { Reminders.showReminder(context, it) }
            Reminders.ACTION_STOP -> Reminders.stopCountdown(context)
        }
    }
}
