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
import kotlinx.coroutines.flow.asStateFlow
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
 * stop (if so set), when the departure is past, when it's clear the user has left on it, or from
 * the notification.
 *
 * It also follows the ride to a stop to get off at ([RideFollower]). There's one notification for
 * both: the departure until the user is aboard, then the ride. If the two don't belong together
 * (another line, or the other way) the latest one asked for stays.
 *
 * With neither, it can say the next stop of the line a ticket was validated on ([LineFollower]).
 */
class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tracked: Tracked? = null
    private var ride: RideFollower? = null
    /** The ride was asked for before the departure. */
    private var rideIsOlder = false
    private var line: LineFollower? = null
    private var trackedSince = 0L
    private var following: kotlinx.coroutines.Job? = null
    private var motion = Motion()
    /** Has been at the stop: moving off fast from there means having got on. */
    private var wasAtStop = false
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
        val r = intent?.let { rideFrom(it) }
        val t = intent?.let { fromIntent(it) }
        val a = intent?.let { aboardFrom(it) }
        createChannel(this)
        LineFollower.createChannel(this)
        when {
            t != null -> {
                // Same line as the ride under way or planned: this is where it starts, if it's on the way there
                val planned = ride?.ride?.takeIf { !t.isTrain && it.line.equals(t.line, ignoreCase = true) }
                dropRide()
                follow(t)
                planned?.let { plan(it, older = true) }
            }
            r != null -> {
                if (tracked?.let { !it.isTrain && it.line.equals(r.line, ignoreCase = true) } != true) dropDeparture()
                dropRide()
                plan(r)
            }
            a != null -> board(a)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    /** The user is on [a]'s line: anything followed on it goes on from there, or its next stops are shown. */
    private fun board(a: Aboard) {
        val r = ride
        val t = tracked
        val sameRide = r != null && r.ride.line.equals(a.line, ignoreCase = true)
        val newer = a.since >= maxOf(if (r != null) r.since else 0, if (t != null) trackedSince else 0)
        when {
            sameRide -> {
                dropDeparture()
                r.fed = false
                r.board()
            }
            // An old validation doesn't undo what was asked for since; one on the followed line is that departure
            !newer && (r != null || t != null && (t.isTrain || !t.line.equals(a.line, ignoreCase = true))) -> Unit
            else -> {
                dropRide()
                dropDeparture()
                line = LineFollower(this, a, onChange = ::update, onEnd = ::stopSelf)
                foreground()
                line?.start()
                return
            }
        }
        foreground()
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasLocation() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun foreground() {
        publish()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (hasLocation() && Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
    }

    private fun dropLine() {
        line?.close()
        line = null
    }

    private fun dropRide() {
        ride?.close()
        ride = null
    }

    private fun dropDeparture() {
        tracked = null
        following?.cancel()
        following = null
    }

    /** Follows the ride to the stop to get off at, from the departure's stop if one is followed. */
    private fun plan(r: Ride, older: Boolean = false) {
        rideIsOlder = older
        dropLine()
        val f = RideFollower(this, r, tracked?.stopId, tracked != null && wasAtStop, onChange = ::onRide, onEnd = ::stopSelf)
        ride = f
        foreground()
        f.start()
    }

    private fun onRide() {
        val f = ride ?: return
        // The line doesn't go from one stop to the other: the latest asked for stays
        if (tracked != null && f.fits == false && rideIsOlder) dropRide()
        // Aboard, the departure is no longer of interest
        else if (tracked != null && (f.fits == false || f.aboard)) {
            dropDeparture()
            f.fed = false
        }
        if (tracked != null || ride != null) update()
    }

    private fun follow(t: Tracked) {
        dropDeparture()
        dropLine()
        tracked = t
        trackedSince = System.currentTimeMillis()
        motion = Motion()
        wasAtStop = false
        atStop = false
        // News about this line while on the way (and for a while after)
        io.github.ljlies.trasportami.news.NewsJob.watch(this, t.line, t.departure.toEpochMilli() + WATCH_AFTER_DEPARTURE_MS)
        wasAway = false
        distance = null
        hurryCheck = HurryCheck()
        pace = PaceLearner()
        foreground()
        following = scope.launch {
            if (hasLocation()) launch {
                Locations.updates(this@TrackingService, 4_000, 3f).collect { onLocation(it) }
            }
            while (true) {
                val tr = tracked ?: break
                if (Instant.now().isAfter(tr.departure.plusSeconds(120))) {
                    val f = ride
                    if (f == null) stopSelf() else {
                        // It has left: with the user, as far as can be told
                        dropDeparture()
                        f.fed = false
                        update()
                    }
                    break
                }
                // More often as the departure gets close, to catch "arriving"
                val left = java.time.Duration.between(Instant.now(), tr.departure).seconds
                delay(if (left < 240) 20_000 else 60_000)
                refreshLive()
                checkHurry()
                update()
            }
        }
    }

    private fun onLocation(loc: Location) {
        val t = tracked ?: return
        val d = Geo.distance(loc.latitude, loc.longitude, t.lat, t.lon)
        distance = d
        // Within ~35 m (or the fix's own accuracy, up to 60 m) counts as there
        val there = maxOf(35.0, minOf(loc.accuracy.toDouble(), 60.0))
        motion.onFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), if (loc.hasSpeed()) loc.speed.toDouble() else null, System.currentTimeMillis())
        val left = wasAtStop && d > there + 100 && motion.inVehicle(System.currentTimeMillis())
        if (d <= there) wasAtStop = true
        ride?.let { f ->
            f.onFix(loc)
            // It may have found the user aboard
            if (tracked == null) return
        }
        if (left && ride == null) {
            stopSelf()
            return
        }
        if (d > there + 15) wasAway = true
        pace.onDistance(d, System.currentTimeMillis())
        if (wasAway && d <= there && !atStop) learnPace()
        // With a ride to follow, the wait at the stop is part of it
        if (wasAway && d <= there && ride == null && Settings(this).dismissOnArrival) {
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
        // Moving off from the stop on something isn't being late for it, and at first it can't be told
        if (wasAtStop && (d < 250 || motion.inVehicle(System.currentTimeMillis()))) return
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
            .setContentTitle(getString(R.string.hurry_title, lineName(this, t.line), t.headsign))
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

    /** The line the user is on, or at the stop to get on. */
    private fun publish() {
        val t = tracked
        _riding.value = line?.aboard?.line ?: ride?.takeIf { t == null || it.aboard }?.ride?.line
            ?: t?.takeIf { wasAtStop && !it.isTrain }?.line
    }

    private fun update() {
        publish()
        val n = notification()
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
        }
    }

    private fun notification(): Notification {
        val stop = stopIntent(this)
        val t = tracked ?: return ride?.notification(CHANNEL, stop) ?: line!!.notification(stop)
        val past = !t.departure.isAfter(Instant.now())
        val time = if (past) getString(R.string.track_now)
        else DateTimeFormatter.ofPattern("HH:mm").format(t.departure.atZone(ZoneId.systemDefault()))
        val d = distance
        val walk = d?.let { Geo.walkMinutes(it, Settings(this).walkingKmh.toDouble()).roundToInt().coerceAtLeast(1) }
        val text = buildString {
            append(t.stopName)
            if (d != null && walk != null) append(" · ").append(getString(R.string.track_distance, d.roundToInt(), walk))
            ride?.let { append("\n").append(getString(R.string.track_then_alight, it.ride.stopName)) }
        }
        val open = openStop(this, t.stopId)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(if (t.estimated) R.string.track_title_estimated else R.string.track_title, lineName(this, t.line), t.headsign, time))
            .setContentText(text.replace("\n", " · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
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
        _riding.value = null
        dropRide()
        dropLine()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val _riding = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

        /** The number of the bus or tram line the user is on, or has reached the stop of to get on; null otherwise. */
        val riding: kotlinx.coroutines.flow.StateFlow<String?> = _riding.asStateFlow()

        /**
         * How long a followed line's news is watched after its departure: the ride itself (most
         * rides on one line in Milan take well under 45 minutes), until another line is followed
         * or a ticket scan shows a different one. Arriving at the stop doesn't end it.
         */
        const val WATCH_AFTER_DEPARTURE_MS = 45 * 60_000L
        private const val CHANNEL = "tracking"
        private const val CHANNEL_HURRY = "hurry_toot_toot"
        private const val HURRY_ID = 4
        private const val NOTIFICATION_ID = 3
        private const val ACTION_STOP = "io.github.ljlies.trasportami.STOP_TRACKING"

        fun stopIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 2, Intent(context, TrackingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )

        /** Opens the app on [stopId] (or just the app, without one). */
        fun openStop(context: Context, stopId: Long): PendingIntent = PendingIntent.getActivity(
            context, 3,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_STOP, stopId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /**
         * Opens the app on [line], to choose where to get off: from the stop [next], towards the
         * one it ends at, [last], as far as they're known.
         */
        fun openLine(context: Context, line: String, next: Long?, last: Long?): PendingIntent = PendingIntent.getActivity(
            context, 4,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_LINE, line)
                .apply {
                    next?.let { putExtra(MainActivity.EXTRA_NEXT_STOP, it) }
                    last?.let { putExtra(MainActivity.EXTRA_LAST_STOP, it) }
                },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /**
         * The address of a sound, by its name: a channel keeps the address it was made with, while
         * the resources' numbers change from one version to the next.
         */
        fun sound(context: Context, resource: Int): android.net.Uri =
            android.net.Uri.parse("android.resource://${context.packageName}/raw/${context.resources.getResourceEntryName(resource)}")

        /** "Line 1": a number alone can be taken for something else. Some trains have no line's name. */
        private fun lineName(context: Context, line: String) = if (line.isEmpty()) "" else context.getString(R.string.line_name, line)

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
                            sound(context, R.raw.hurry_toot),
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                        )
                    },
            )
            // Channels keep their first sound: those without the toot, or with its number, go
            for (old in listOf("hurry", "hurry_toot", "hurry_horn")) context.getSystemService(NotificationManager::class.java).deleteNotificationChannel(old)
        }

        @SuppressLint("InlinedApi")
        fun start(context: Context, t: Tracked) {
            val i = Intent(context, TrackingService::class.java)
                .putExtra("stopName", t.stopName).putExtra("stopCode", t.stopCode).putExtra("isTrain", t.isTrain)
                .putExtra("lat", t.lat).putExtra("lon", t.lon).putExtra("line", t.line).putExtra("headsign", t.headsign)
                .putExtra("departure", t.departure.toEpochMilli()).putExtra("train", t.train).putExtra("estimated", t.estimated).putExtra("stopId", t.stopId)
            ContextCompat.startForegroundService(context, i)
        }

        fun start(context: Context, r: Ride) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrackingService::class.java).putExtra("rideStopId", r.stopId).putExtra("stopName", r.stopName).putExtra("line", r.line),
            )
        }

        fun start(context: Context, a: Aboard) {
            ContextCompat.startForegroundService(
                context, Intent(context, TrackingService::class.java).putExtra("aboardLine", a.line).putExtra("since", a.since),
            )
        }

        private fun aboardFrom(i: Intent): Aboard? = i.getStringExtra("aboardLine")?.let { Aboard(it, i.getLongExtra("since", 0)) }

        private fun rideFrom(i: Intent): Ride? {
            if (!i.hasExtra("rideStopId")) return null
            return Ride(i.getLongExtra("rideStopId", -1), i.getStringExtra("stopName") ?: "", i.getStringExtra("line") ?: "")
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
