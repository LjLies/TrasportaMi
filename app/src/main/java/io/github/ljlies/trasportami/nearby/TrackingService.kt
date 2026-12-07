// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.MainActivity
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import io.github.ljlies.trasportami.transit.Geo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** A departure the user wants to keep an eye on while walking to the stop. */
data class Tracked(
    val stopName: String,
    val stopCode: String?,
    val isTrain: Boolean,
    val lat: Double,
    val lon: Double,
    val line: String,
    val headsign: String,
    val departure: Instant,
    val train: String?,
    val estimated: Boolean,
    /** The stop's id in the transit database, to open it from the notification. */
    val stopId: Long = -1,
)

/**
 * Keeps a tracked departure in an ongoing notification: line, stop, a countdown to the
 * departure and the distance left, refreshing the live time. Ends when the user reaches the
 * stop (if so set), when the departure is past, or from the notification.
 */
class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tracked: Tracked? = null
    private var distance: Double? = null
    /** Arrival only counts after having been away from the stop (not when following from it). */
    private var wasAway = false
    private var hurryCheck = HurryCheck()
    private var pace = PaceLearner()
    private var atStop = false

    override fun attachBaseContext(base: Context) = super.attachBaseContext(io.github.ljlies.trasportami.realtime.AppLanguage.localized(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val t = intent?.let { fromIntent(it) } ?: run { stopSelf(); return START_NOT_STICKY }
        tracked = t
        // News about this line while on the way (and for a while after)
        io.github.ljlies.trasportami.news.NewsJob.watch(this, t.line, t.departure.toEpochMilli() + WATCH_AFTER_DEPARTURE_MS)
        wasAway = false
        distance = null
        hurryCheck = HurryCheck()
        pace = PaceLearner()
        createChannel(this)
        val hasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (hasLocation && Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        if (hasLocation) scope.launch {
            Locations.updates(this@TrackingService, 4_000, 3f).collect { onLocation(it) }
        }
        scope.launch {
            while (true) {
                val tr = tracked ?: break
                if (Instant.now().isAfter(tr.departure.plusSeconds(120))) { stopSelf(); break }
                // More often as the departure gets close, to catch "arriving"
                val left = java.time.Duration.between(Instant.now(), tr.departure).seconds
                delay(if (left < 240) 20_000 else 60_000)
                refreshLive()
                checkHurry()
                update()
            }
        }
        return START_NOT_STICKY
    }

    private fun onLocation(loc: Location) {
        val t = tracked ?: return
        val d = Geo.distance(loc.latitude, loc.longitude, t.lat, t.lon)
        distance = d
        // Within ~35 m (or the fix's own accuracy, up to 60 m) counts as there
        val there = maxOf(35.0, minOf(loc.accuracy.toDouble(), 60.0))
        if (d > there + 15) wasAway = true
        pace.onDistance(d, System.currentTimeMillis())
        if (wasAway && d <= there && !atStop) learnPace()
        if (wasAway && d <= there && Settings(this).dismissOnArrival) {
            stopSelf()
            return
        }
        atStop = d <= there
        checkHurry()
        update()
    }

    /** Updates the departure time from live data, when there is some. */
    private suspend fun refreshLive() {
        val t = tracked ?: return
        val code = t.stopCode ?: return
        if (t.isTrain) {
            val board = ViaggiaTreno.departures(this, code) ?: return
            val e = board.firstOrNull { it.number == t.train } ?: return
            tracked = t.copy(departure = e.scheduled.plusSeconds(e.delayMin * 60L), estimated = false)
        } else {
            val waits = GiroMilano.get(this).waits(code) ?: return
            val w = waits.firstOrNull { it.line.equals(t.line, ignoreCase = true) } ?: return
            val m = w.minutes ?: if (w.arriving) 0 else return
            tracked = t.copy(departure = Instant.now().plusSeconds(m * 60L), estimated = false)
        }
    }

    /**
     * Rings when, at the walking pace, getting to the stop would now take longer than the time
     * left before the departure: it's early, or the walk is slower than planned. Once each time
     * that happens (re-armed with some margin, at most every two minutes). Not for average-based
     * (metro) times, nor at the stop.
     */
    private fun checkHurry() {
        val t = tracked ?: return
        val d = distance ?: return
        val settings = Settings(this)
        if (t.estimated || atStop || !settings.hurrySound) return
        val walkSec = Geo.walkMinutes(d, settings.walkingKmh.toDouble()) * 60
        val leftSec = java.time.Duration.between(Instant.now(), t.departure).seconds.toDouble()
        if (hurryCheck.update(walkSec, leftSec, System.currentTimeMillis())) {
            hurry(t, (leftSec / 60).roundToInt().coerceAtLeast(0), (walkSec / 60).roundToInt().coerceAtLeast(1))
        }
    }

    /** Reached the stop on foot: learn from how long it took. */
    private fun learnPace() {
        val settings = Settings(this)
        if (!settings.learnPace) return
        val sample = pace.arrived(System.currentTimeMillis()) ?: return
        settings.walkingKmh = PaceLearner.blend(settings.walkingKmh.toDouble(), sample, settings.paceSamples).toFloat()
        settings.paceSamples = settings.paceSamples + 1
    }

    private fun hurry(t: Tracked, leavesInMin: Int, walkMin: Int) {
        val n = NotificationCompat.Builder(this, CHANNEL_HURRY)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(R.string.hurry_title, t.line, t.headsign))
            .setContentText(
                if (leavesInMin <= 0) getString(R.string.hurry_text_now, walkMin, t.stopName)
                else getString(R.string.hurry_text, leavesInMin, walkMin, t.stopName),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .setContentIntent(openStop(this, t.stopId))
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(HURRY_ID, n)
        } catch (e: SecurityException) {
        }
    }

    private fun update() {
        val n = notification()
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
        }
    }

    private fun notification(): Notification {
        val t = tracked!!
        val past = !t.departure.isAfter(Instant.now())
        val time = if (past) getString(R.string.track_now)
        else DateTimeFormatter.ofPattern("HH:mm").format(t.departure.atZone(ZoneId.systemDefault()))
        val d = distance
        val walk = d?.let { Geo.walkMinutes(it, Settings(this).walkingKmh.toDouble()).roundToInt().coerceAtLeast(1) }
        val text = buildString {
            append(t.stopName)
            if (d != null && walk != null) append(" · ").append(getString(R.string.track_distance, d.roundToInt(), walk))
        }
        val stop = PendingIntent.getService(this, 2, Intent(this, TrackingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = openStop(this, t.stopId)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(if (t.estimated) R.string.track_title_estimated else R.string.track_title, t.line, t.headsign, time))
            .setContentText(text)
            .setWhen(t.departure.toEpochMilli())
            .setUsesChronometer(!past)
            .setChronometerCountDown(true)
            .setShowWhen(!past)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open)
            .addAction(0, getString(R.string.track_stop), stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /**
         * How long a followed line's news is watched after its departure: the ride itself (most
         * rides on one line in Milan take well under 45 minutes), until another line is followed
         * or a ticket scan shows a different one. Arriving at the stop doesn't end it.
         */
        const val WATCH_AFTER_DEPARTURE_MS = 45 * 60_000L
        private const val CHANNEL = "tracking"
        private const val CHANNEL_HURRY = "hurry_horn"
        private const val HURRY_ID = 4
        private const val NOTIFICATION_ID = 3
        private const val ACTION_STOP = "io.github.ljlies.trasportami.STOP_TRACKING"

        /** Opens the app on [stopId] (or just the app, without one). */
        fun openStop(context: Context, stopId: Long): PendingIntent = PendingIntent.getActivity(
            context, 3,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_STOP, stopId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_tracking_desc); setShowBadge(false) },
            )
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_HURRY, context.getString(R.string.channel_hurry), NotificationManager.IMPORTANCE_HIGH)
                    .apply {
                        description = context.getString(R.string.channel_hurry_desc)
                        // A soft "toot-toot", so it's clear at once what it's about
                        setSound(
                            android.net.Uri.parse("android.resource://${context.packageName}/${R.raw.hurry_toot}"),
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                        )
                    },
            )
            // Channels keep their first sound: the earlier one without the toot goes
            for (old in listOf("hurry", "hurry_toot")) context.getSystemService(NotificationManager::class.java).deleteNotificationChannel(old)
        }

        @SuppressLint("InlinedApi")
        fun start(context: Context, t: Tracked) {
            val i = Intent(context, TrackingService::class.java)
                .putExtra("stopName", t.stopName).putExtra("stopCode", t.stopCode).putExtra("isTrain", t.isTrain)
                .putExtra("lat", t.lat).putExtra("lon", t.lon).putExtra("line", t.line).putExtra("headsign", t.headsign)
                .putExtra("departure", t.departure.toEpochMilli()).putExtra("train", t.train).putExtra("estimated", t.estimated).putExtra("stopId", t.stopId)
            ContextCompat.startForegroundService(context, i)
        }

        private fun fromIntent(i: Intent): Tracked? {
            if (!i.hasExtra("departure")) return null
            return Tracked(
                i.getStringExtra("stopName") ?: "", i.getStringExtra("stopCode"), i.getBooleanExtra("isTrain", false),
                i.getDoubleExtra("lat", 0.0), i.getDoubleExtra("lon", 0.0), i.getStringExtra("line") ?: "",
                i.getStringExtra("headsign") ?: "", Instant.ofEpochMilli(i.getLongExtra("departure", 0)),
                i.getStringExtra("train"), i.getBooleanExtra("estimated", true), i.getLongExtra("stopId", -1),
            )
        }
    }
}
