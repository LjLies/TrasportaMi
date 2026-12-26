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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.transit.Pattern
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The user is on the bus or tram [line], since [since] (milliseconds), as a ticket's validation or they themselves say. */
data class Aboard(val line: String, val since: Long = System.currentTimeMillis())

/**
 * Says the next stop of the line the user is on, while it isn't known where they get off (see
 * [LineWatch]), for [service], which shows [notification]. Ends by itself once they've left the line.
 */
class LineFollower(
    private val service: Service,
    val aboard: Aboard,
    private val onChange: () -> Unit,
    private val onEnd: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val locations = service.getSystemService(LocationManager::class.java)
    private val alarms = service.getSystemService(AlarmManager::class.java)
    private var patterns: List<Pattern> = emptyList()
    private var stops: Map<Long, Stop> = emptyMap()
    private var watch: LineWatch? = null
    private var provider: String? = null
    private var shown = "" to ""
    private var closed = false

    /** It has popped up at the start, and for these stops: the last two, as a position can waver between them. */
    private var popped = false
    private val told = ArrayDeque<Long>()
    private val endsAt = SystemClock.elapsedRealtime() + MAX_MS

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderDisabled(provider: String) = step()
    }

    /** An alarm, not a delay: with the screen off the processor may sleep between positions. */
    private val tick: AlarmManager.OnAlarmListener = AlarmManager.OnAlarmListener {
        if (SystemClock.elapsedRealtime() >= endsAt) onEnd() else {
            step()
            if (!closed) again()
        }
    }

    // With a listener, exact alarms need no permission
    private fun again() {
        val at = SystemClock.elapsedRealtime() + RideWatch.LOST_MS + 1_000
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, "line", tick, Handler(Looper.getMainLooper()))
    }

    fun start() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val db = TransitDb.get(service)
                val all = db.patternsOf(aboard.line)
                stops = all.flatMap { it.stops.toList() }.distinct().mapNotNull { db.stop(it) }.associateBy { it.id }
                patterns = all.filter { p -> p.stops.size >= 2 && p.stops.all { it in stops } }
            }
            if (patterns.isEmpty()) {
                onEnd()
                return@launch
            }
            watch = LineWatch(patterns.map { p ->
                LinePath(DoubleArray(p.stops.size) { stops.getValue(p.stops[it]).lat }, DoubleArray(p.stops.size) { stops.getValue(p.stops[it]).lon }, p.trips)
            })
            again()
            Locations.lastKnown(service, maxAgeMs = 30_000)?.let { onFix(it) }
            step()
        }
    }

    fun close() {
        closed = true
        locations.removeUpdates(listener)
        alarms.cancel(tick)
        scope.cancel()
    }

    private fun onFix(loc: Location) {
        val w = watch ?: return
        if (closed) return
        val speed = if (loc.hasSpeed()) loc.speed.toDouble() else null
        if (w.onFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), SystemClock.elapsedRealtime(), speed)) onEnd() else step()
    }

    private fun usable(p: String) = p in locations.allProviders && locations.isProviderEnabled(p)

    /** The network's positions while they're enough to tell a stop from the next, otherwise GPS's. */
    @SuppressLint("MissingPermission")
    private fun step() {
        val w = watch ?: return
        if (closed) return
        val gps = usable(LocationManager.GPS_PROVIDER) && (provider == LocationManager.GPS_PROVIDER ||
            !usable(LocationManager.NETWORK_PROVIDER) || provider != null && w.needsGps(SystemClock.elapsedRealtime()))
        val wanted = if (gps) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        if (wanted != provider && wanted in locations.allProviders) {
            provider = wanted
            locations.removeUpdates(listener)
            try {
                locations.requestLocationUpdates(wanted, EVERY_MS, 0f, listener, Looper.getMainLooper())
            } catch (e: SecurityException) {
                // Permission withdrawn
                onEnd()
                return
            }
        }
        if (texts() != shown) onChange()
    }

    private val nextStop: Stop?
        get() = watch?.takeUnless { it.lost(SystemClock.elapsedRealtime()) }?.next?.let { (p, i) -> stops[patterns[p].stops[i]] }

    private fun texts(): Pair<String, String> {
        val line = service.getString(R.string.line_name, aboard.line)
        val w = watch
        val stop = nextStop
        if (w == null || stop == null) return line to service.getString(
            when {
                w == null || provider == null -> R.string.ride_locating
                w.lost(SystemClock.elapsedRealtime()) -> R.string.line_lost
                else -> R.string.line_direction_unknown
            },
        )
        val pattern = patterns[w.next!!.first]
        return service.getString(R.string.line_next_stop, stop.name) to
            listOfNotNull(line, pattern.headsign.takeIf { it.isNotEmpty() }?.let { service.getString(R.string.line_towards, it) }, w.distance?.let { metres(it) }).joinToString(" · ")
    }

    /**
     * The ongoing one, with [stop] to end it. A tap leads to choosing where to get off. It pops up,
     * without a sound, at the start and for each new stop; in between it changes quietly.
     */
    fun notification(stop: PendingIntent): Notification {
        shown = texts()
        val next = nextStop?.id
        val popUp = !popped || next != null && next !in told
        popped = true
        if (next != null && next !in told) {
            told.addLast(next)
            if (told.size > 2) told.removeFirst()
        }
        val last = watch?.next?.let { patterns[it.first].stops.last() }
        return NotificationCompat.Builder(service, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(service, R.color.notification))
            .setContentTitle(shown.first)
            .setContentText(shown.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shown.second))
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(!popUp)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(TrackingService.openLine(service, aboard.line, nextStop?.id, last))
            .addAction(0, service.getString(R.string.track_stop), stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "next_stop"

        /** Its own channel, so that the system's settings can keep it from popping up. */
        fun createChannel(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_next_stop), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_next_stop_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )

        private const val EVERY_MS = 10_000L

        /** Forgotten, it ends by itself. */
        private const val MAX_MS = 2 * 3600_000L

        /** Someone who validated longer ago than this has probably got off. */
        private const val RECENT_MS = 40 * 60_000L

        /** After a ticket is read: the line of its last validation, if it's recent and hasn't been followed yet. */
        fun afterScan(context: Context, line: String, tappedAt: Long) {
            val settings = io.github.ljlies.trasportami.Settings(context)
            val tap = "$line@$tappedAt"
            if (!settings.nextStopAfterScan || settings.followedTap == tap || System.currentTimeMillis() - tappedAt !in 0..RECENT_MS) return
            // Nothing is asked for here: without the precise position, or notifications, it just doesn't start
            val granted = { p: String -> ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED }
            if (!granted(android.Manifest.permission.ACCESS_FINE_LOCATION) || !androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            if (TransitDb.get(context).patternsOf(line).isEmpty()) return
            try {
                TrackingService.start(context, Aboard(line, tappedAt))
                settings.followedTap = tap
            } catch (e: IllegalStateException) {
                // The app is no longer on screen
            }
        }
    }
}

/** A distance as notifications show it, rounded so it doesn't flicker. */
internal fun metres(d: Double): String = if (d < 1000) "${Math.round(d / 50) * 50} m" else "%.1f km".format(d / 1000)
