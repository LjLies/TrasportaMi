// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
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
import android.location.LocationManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The stop to get off at, and the bus or tram line taken there. */
data class Ride(val stopId: Long, val stopName: String, val line: String)

/**
 * "Get off here": follows the ride in an ongoing notification and rings once past the stop before
 * (see [RideWatch]). Started by a tap in the app, it keeps its access to the location with the
 * screen off; it's never restarted by itself, as it would have none.
 */
class RideService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var locations: LocationManager
    private lateinit var alarms: AlarmManager
    private var loading: Job? = null
    private var ride: Ride? = null
    private var watch: RideWatch? = null
    private var asked: RideWatch.Source? = null
    private var tickAt = Long.MAX_VALUE
    private var endsAt = 0L
    private var shown = ""

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderDisabled(provider: String) {
            if (provider == LocationManager.NETWORK_PROVIDER) watch?.networkUnavailable()
            step()
        }
    }

    /** An alarm, not a delay: with the screen off the processor may sleep between positions. */
    private val tick = AlarmManager.OnAlarmListener {
        tickAt = Long.MAX_VALUE
        val now = SystemClock.elapsedRealtime()
        if (now >= endsAt) stopSelf() else watch?.onTick(now)?.let { ring(it) } ?: step()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(io.github.ljlies.trasportami.realtime.AppLanguage.localized(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        locations = getSystemService(LocationManager::class.java)
        alarms = getSystemService(AlarmManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val line = intent?.getStringExtra("line")
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (intent?.action == ACTION_STOP || line == null || !granted) {
            stopSelf()
            return START_NOT_STICKY
        }
        val r = Ride(intent.getLongExtra("stopId", -1), intent.getStringExtra("stopName") ?: "", line)
        loading?.cancel()
        locations.removeUpdates(listener)
        ride = r
        watch = null
        asked = null
        endsAt = SystemClock.elapsedRealtime() + MAX_RIDE_MS
        createChannels(this)
        getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(text()),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        loading = scope.launch {
            val paths = withContext(Dispatchers.IO) { paths(TransitDb.get(this@RideService), r) }
            if (paths.isEmpty()) {
                stopSelf()
                return@launch
            }
            watch = RideWatch(paths)
            // Where the phone already knows it is; it may ring right away, if the stop is the next one
            Locations.lastKnown(this@RideService, maxAgeMs = 30_000)?.let { onFix(it) }
            step()
        }
        return START_NOT_STICKY
    }

    private fun onFix(loc: Location) {
        val w = watch ?: return
        w.onFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), SystemClock.elapsedRealtime())?.let { ring(it) } ?: step()
    }

    /** Asks for the positions and the alarm the watch now wants, and brings the notification up to date. */
    private fun step() {
        val w = watch ?: return
        if (ride == null) return
        if (w.source == RideWatch.Source.NETWORK && !usable(LocationManager.NETWORK_PROVIDER)) w.networkUnavailable()
        if (w.source != asked) {
            asked = w.source
            request(w.source)
        }
        val now = SystemClock.elapsedRealtime()
        val next = minOf(w.nextTick(now), endsAt)
        // One that comes too early just looks again: positions keep moving it later
        if (tickAt == Long.MAX_VALUE || next < tickAt - 5_000) {
            tickAt = next
            // With a listener, exact alarms need no permission
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, "ride", tick, Handler(Looper.getMainLooper()))
        }
        val t = text()
        if (t != shown) notify(NOTIFICATION_ID, notification(t))
    }

    private fun usable(provider: String) = provider in locations.allProviders && locations.isProviderEnabled(provider)

    @SuppressLint("MissingPermission")
    private fun request(source: RideWatch.Source) {
        locations.removeUpdates(listener)
        val wanted = when (source) {
            RideWatch.Source.NETWORK -> listOf(LocationManager.NETWORK_PROVIDER to RideWatch.NETWORK_EVERY_MS)
            RideWatch.Source.GPS_FAR -> listOf(LocationManager.GPS_PROVIDER to RideWatch.GPS_FAR_EVERY_MS)
            RideWatch.Source.GPS_NEAR -> listOf(LocationManager.GPS_PROVIDER to RideWatch.GPS_NEAR_EVERY_MS)
        }
        for ((provider, every) in wanted) try {
            if (provider in locations.allProviders) locations.requestLocationUpdates(provider, every, 0f, listener, Looper.getMainLooper())
        } catch (e: SecurityException) {
            // Permission withdrawn: the timetable is what's left
        }
    }

    private fun text(): String {
        val w = watch ?: return getString(R.string.ride_locating)
        val d = w.distance
        return when {
            batterySaverStopsLocation() -> getString(R.string.ride_battery_saver)
            d != null && !w.lost(SystemClock.elapsedRealtime()) ->
                getString(R.string.ride_distance, if (d < 1000) "${(d / 50).roundToInt() * 50} m" else "%.1f km".format(d / 1000))
            w.canEstimate -> getString(R.string.ride_estimating)
            d != null || !usable(LocationManager.GPS_PROVIDER) -> getString(R.string.ride_lost)
            else -> getString(R.string.ride_locating)
        }
    }

    private fun batterySaverStopsLocation(): Boolean {
        val power = getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT < 28 || !power.isPowerSaveMode) return false
        return power.locationPowerSaveMode.let { it != PowerManager.LOCATION_MODE_NO_CHANGE && it != PowerManager.LOCATION_MODE_FOREGROUND_ONLY }
    }

    private fun ring(alert: RideWatch.Alert) {
        val r = ride ?: return
        ride = null
        val alarm = Settings(this).alightAlarm
        notify(
            ALERT_ID,
            NotificationCompat.Builder(this, if (alarm) CHANNEL_ALARM else CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(this, R.color.notification))
                .setContentTitle(getString(R.string.alight_title, r.stopName))
                .setContentText(
                    if (alert == RideWatch.Alert.ESTIMATED) getString(R.string.alight_text_estimated)
                    else getString(R.string.alight_text, r.line),
                )
                .setCategory(if (alarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setTimeoutAfter(5 * 60_000)
                .setContentIntent(TrackingService.openStop(this, r.stopId))
                .build(),
        )
        stopSelf()
    }

    private fun notify(id: Int, n: Notification) {
        try {
            getSystemService(NotificationManager::class.java).notify(id, n)
        } catch (e: SecurityException) {
        }
    }

    private fun notification(text: String): Notification {
        shown = text
        val r = ride!!
        val stop = PendingIntent.getService(this, 5, Intent(this, RideService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(R.string.ride_title, r.line, r.stopName))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(TrackingService.openStop(this, r.stopId))
            .addAction(0, getString(R.string.track_stop), stop)
            .build()
    }

    override fun onDestroy() {
        locations.removeUpdates(listener)
        alarms.cancel(tick)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ride"
        private const val CHANNEL_ALERT = "alight"
        private const val CHANNEL_ALARM = "alight_alarm"
        private const val NOTIFICATION_ID = 5
        private const val ALERT_ID = 6
        private const val ACTION_STOP = "io.github.ljlies.trasportami.STOP_RIDE"

        /** Forgotten, it ends by itself. */
        private const val MAX_RIDE_MS = 3 * 3600_000L

        /** The ways [r]'s line gets to its stop. */
        fun paths(db: TransitDb, r: Ride): List<RidePath> = db.patternsTo(r.stopId, r.line).mapNotNull { p ->
            val stops = p.stops.map { db.stop(it) ?: return@mapNotNull null }
            RidePath(
                DoubleArray(stops.size) { stops[it].lat }, DoubleArray(stops.size) { stops[it].lon },
                p.hops, p.stops.lastIndexOf(r.stopId), p.trips,
            )
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_ride), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_ride_desc); setShowBadge(false) },
            )
            for ((id, name, usage) in listOf(
                Triple(CHANNEL_ALERT, R.string.channel_alight, AudioAttributes.USAGE_NOTIFICATION_EVENT),
                Triple(CHANNEL_ALARM, R.string.channel_alight_alarm, AudioAttributes.USAGE_ALARM),
            )) nm.createNotificationChannel(
                NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.channel_alight_desc)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                    setSound(
                        Uri.parse("android.resource://${context.packageName}/${R.raw.alight_chime}"),
                        AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                },
            )
        }

        fun start(context: Context, r: Ride) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RideService::class.java).putExtra("stopId", r.stopId).putExtra("stopName", r.stopName).putExtra("line", r.line),
            )
        }
    }
}
