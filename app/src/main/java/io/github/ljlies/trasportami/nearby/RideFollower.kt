// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.nearby

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The stop to get off at, and the bus or tram line taken there. */
data class Ride(
    val stopId: Long, val stopName: String, val line: String,
    /** Other lines that do as well, when it's not known which one will be taken. */
    val others: List<String> = emptyList(),
) {
    val lines: List<String> get() = listOf(line) + others
}

/**
 * "Get off here": follows the ride for [service], which shows [notification], and rings once
 * past the stop before (see [RideWatch]). It ends by itself when the stop has been reached. While the departure to catch is still followed
 * ([board]) it's given that one's positions; after that it asks for its own.
 */
class RideFollower(
    private val service: Service,
    val ride: Ride,
    /** The stop the user is getting on at, if it's known. */
    private val board: Long?,
    private val wasAtBoard: Boolean,
    private val onChange: () -> Unit,
    private val onEnd: () -> Unit,
    /** One of a trip's rides: another step may follow. */
    private val inTrip: Boolean = false,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val locations = service.getSystemService(LocationManager::class.java)
    private val alarms = service.getSystemService(AlarmManager::class.java)
    private var watch: RideWatch? = null
    private lateinit var target: Stop
    private var asked: RideWatch.Source? = null
    private var tickAt = Long.MAX_VALUE
    private var endsAt = SystemClock.elapsedRealtime() + MAX_RIDE_MS
    private var shown = "" to ""

    private var closed = false
    private var known = false
    val since = System.currentTimeMillis()

    /** Set once it has rung: from then on it only waits for the user to be off. */
    private var arrival: Arrival? = null

    /** The stops to go, the one to get off at included, if that can be told now. */
    val stopsLeft: Int? get() = watch?.takeUnless { it.lost(SystemClock.elapsedRealtime()) }?.stopsLeft

    /** Whether the stop to get on at leads to the one to get off at; null until that's looked up. */
    var fits: Boolean? = null
        private set

    /** Aboard, or not known to be waiting for a departure. */
    val aboard: Boolean get() = watch?.waiting == false

    /** Positions come from the service, for as long as it follows the departure. */
    var fed = board != null
        set(v) {
            field = v
            asked = null
            if (v) locations.removeUpdates(listener) else step()
        }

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
        if (now >= endsAt) onEnd() else if (arrival != null) step() else watch?.onTick(now)?.let { ring(it) } ?: step()
    }

    fun start() {
        scope.launch {
            val db = TransitDb.get(service)
            val all = withContext(Dispatchers.IO) { paths(db, ride, board) }
            withContext(Dispatchers.IO) { db.stop(ride.stopId) }?.let { target = it }
            val through = all.filter { it.board != null }
            fits = through.isNotEmpty()
            if (all.isEmpty()) {
                onEnd()
                return@launch
            }
            watch = RideWatch(through.ifEmpty { all }).also {
                it.wasAtBoard = wasAtBoard
                if (known) it.board()
            }
            onChange()
            // Where the phone already knows it is; it may ring right away, if the stop is the next one
            Locations.lastKnown(service, maxAgeMs = 30_000)?.let { onFix(it) }
            step()
        }
    }

    /** A ticket's validation says the user has got on. */
    fun board() {
        known = true
        watch?.board()
        onChange()
        step()
    }

    fun close() {
        closed = true
        locations.removeUpdates(listener)
        alarms.cancel(tick)
        scope.cancel()
        // The alert is about this ride: it goes with it
        service.getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
    }

    fun onFix(loc: Location) {
        val w = watch ?: return
        if (closed) return
        val speed = if (loc.hasSpeed()) loc.speed.toDouble() else null
        val was = w.waiting
        val now = SystemClock.elapsedRealtime()
        val alert = w.onFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), now, speed)
        val a = arrival
        if (a != null && a.onFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), now)) {
            onEnd()
            return
        }
        if (alert != null && a == null) ring(alert) else step()
        if (was && !w.waiting && !closed) onChange()
    }

    /** Asks for the positions and the alarm the watch now wants, and brings the notification up to date. */
    private fun step() {
        val w = watch ?: return
        if (closed) return
        if (w.source == RideWatch.Source.NETWORK && !usable(LocationManager.NETWORK_PROVIDER)) w.networkUnavailable()
        if (!fed && w.source != asked) {
            asked = w.source
            request(w.source)
        }
        val now = SystemClock.elapsedRealtime()
        val next = if (arrival != null) endsAt else minOf(w.nextTick(now), endsAt)
        // One that comes too early just looks again: positions keep moving it later
        if (tickAt == Long.MAX_VALUE || next < tickAt - 5_000) {
            tickAt = next
            // With a listener, exact alarms need no permission
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, "ride", tick, Handler(Looper.getMainLooper()))
        }
        if (title() to text() != shown) onChange()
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

    /** The number of stops left comes first: it's what one looks for, also when it's folded. */
    private fun title(): String {
        val w = watch
        val left = w?.stopsLeft?.takeUnless { w.lost(SystemClock.elapsedRealtime()) }
        return if (left != null) service.resources.getQuantityString(R.plurals.ride_stops_left, left, left, ride.stopName)
        else service.getString(R.string.ride_title, ride.lines.joinToString("/"), ride.stopName)
    }

    private fun text(): String {
        val line = service.getString(R.string.line_name, ride.lines.joinToString("/"))
        val w = watch ?: return service.getString(R.string.ride_locating)
        val d = w.distance
        return when {
            batterySaverStopsLocation() -> service.getString(R.string.ride_battery_saver)
            d != null && !w.lost(SystemClock.elapsedRealtime()) -> listOfNotNull(
                line,
                w.nextStop?.takeIf { (w.stopsLeft ?: 0) > 1 }?.let { service.getString(R.string.ride_next, it) },
                metres(d),
            ).joinToString(" · ")
            w.canEstimate -> service.getString(R.string.ride_estimating)
            d != null || !usable(LocationManager.GPS_PROVIDER) -> service.getString(R.string.ride_lost)
            else -> service.getString(R.string.ride_locating)
        }
    }

    private fun batterySaverStopsLocation(): Boolean {
        val power = service.getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT < 28 || !power.isPowerSaveMode) return false
        return power.locationPowerSaveMode.let { it != PowerManager.LOCATION_MODE_NO_CHANGE && it != PowerManager.LOCATION_MODE_FOREGROUND_ONLY }
    }

    private fun ring(alert: RideWatch.Alert) {
        if (closed || arrival != null) return
        val alarm = Settings(service).alightAlarm
        val n = NotificationCompat.Builder(service, if (alarm) CHANNEL_ALARM else CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(service, R.color.notification))
            .setContentTitle(service.getString(R.string.alight_title, ride.stopName))
            .setContentText(
                if (alert == RideWatch.Alert.ESTIMATED) service.getString(R.string.alight_text_estimated)
                else service.getString(R.string.alight_text, ride.lines.joinToString("/")),
            )
            .setCategory(if (alarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(Arrival.ENDS_AFTER_MS)
            // Swiped away, the ride is over too; not a whole trip
            .setDeleteIntent(if (inTrip) null else TrackingService.stopIntent(service))
            .setContentIntent(open())
            .build()
        try {
            service.getSystemService(NotificationManager::class.java).notify(ALERT_ID, n)
        } catch (e: SecurityException) {
        }
        arrival = if (inTrip) Arrival(target.lat, target.lon, Arrival.AT_CHANGE_MS) else Arrival(target.lat, target.lon)
        endsAt = SystemClock.elapsedRealtime() + Arrival.ENDS_AFTER_MS
        step()
    }

    private fun open() = if (inTrip) TrackingService.openTrip(service) else TrackingService.openStop(service, ride.stopId)

    /** The ongoing one, with [stop] to end it. */
    fun notification(channel: String, stop: PendingIntent): Notification {
        shown = title() to text()
        return NotificationCompat.Builder(service, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(service, R.color.notification))
            .setContentTitle(shown.first)
            .setContentText(shown.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shown.second))
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open())
            .addAction(0, service.getString(R.string.track_stop), stop)
            .apply { if (inTrip) addAction(0, service.getString(R.string.trip_next), TrackingService.nextIntent(service)) }
            .build()
    }

    companion object {
        private const val CHANNEL_ALERT = "alight_chime"
        private const val CHANNEL_ALARM = "alight_chime_alarm"
        private const val ALERT_ID = 6

        /** Forgotten, it ends by itself. */
        private const val MAX_RIDE_MS = 3 * 3600_000L

        /** The ways [r]'s line gets to its stop, and where [board] comes in each. */
        fun paths(db: TransitDb, r: Ride, board: Long? = null): List<RidePath> = r.lines.flatMap { db.patternsTo(r.stopId, it) }.mapNotNull { p ->
            val stops = p.stops.map { db.stop(it) ?: return@mapNotNull null }
            RidePath(
                DoubleArray(stops.size) { stops[it].lat }, DoubleArray(stops.size) { stops[it].lon },
                p.hops, p.stops.lastIndexOf(r.stopId), p.trips, stops.map { it.name },
                board?.let { b -> p.stops.take(p.stops.lastIndexOf(r.stopId)).lastIndexOf(b).takeIf { it >= 0 } },
            )
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            for (old in listOf("ride", "alight", "alight_alarm")) nm.deleteNotificationChannel(old)
            for ((id, name, usage) in listOf(
                Triple(CHANNEL_ALERT, R.string.channel_alight, AudioAttributes.USAGE_NOTIFICATION_EVENT),
                Triple(CHANNEL_ALARM, R.string.channel_alight_alarm, AudioAttributes.USAGE_ALARM),
            )) nm.createNotificationChannel(
                NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.channel_alight_desc)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                    setSound(
                        TrackingService.sound(context, R.raw.alight_chime),
                        AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                },
            )
        }
    }
}
