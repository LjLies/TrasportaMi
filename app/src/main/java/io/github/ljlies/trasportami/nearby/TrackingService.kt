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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.MainActivity
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.realtime.GiroMilano
import io.github.ljlies.trasportami.realtime.ViaggiaTreno
import io.github.ljlies.trasportami.routes.Leg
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

    /** The route followed, if any, and its step: [tracked], [ride] and [rail] are that step's. */
    private var trip: Trip? = null
    private var step = 0
    private var stepSince = 0L
    private var rail: kotlinx.coroutines.Job? = null
    /** When the metro or train ride should end. */
    private var railDue = Instant.EPOCH
    private var firstFix: Location? = null
    private var lastFixAt: Long? = null
    private var setOff = false
    /** Put back a step by hand: until then, what had made it go on doesn't do it again. */
    private var heldUntil = 0L
    private val held get() = SystemClock.elapsedRealtime() < heldUntil

    override fun attachBaseContext(base: Context) = super.attachBaseContext(io.github.ljlies.trasportami.realtime.AppLanguage.localized(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_NEXT) {
            if (trip != null) {
                setOff = true
                heldUntil = 0
                enter(step + 1)
            } else if (tracked == null && ride == null && line == null) stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PREVIOUS) {
            if (trip != null && step > 0) {
                // It's being used: not to be given up as if nobody had left
                setOff = true
                heldUntil = SystemClock.elapsedRealtime() + HOLD_MS
                enter(step - 1)
            } else if (trip == null && tracked == null && ride == null && line == null) stopSelf()
            return START_NOT_STICKY
        }
        val whole = if (intent?.getBooleanExtra("trip", false) == true) asked.also { asked = null } else null
        val r = intent?.let { rideFrom(it) }
        val t = intent?.let { fromIntent(it) }
        val a = intent?.let { aboardFrom(it) }
        createChannel(this)
        LineFollower.createChannel(this)
        // The latest thing asked for takes the place of a trip
        if (trip != null && (t != null || r != null || whole != null)) dropTrip()
        when {
            whole != null -> begin(whole)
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
        trip?.let { tr ->
            fun on(i: Int) = tr.route.rides.getOrNull(i)?.takeIf { it.onSurface }?.lines.orEmpty().any { it.first.short.equals(a.line, ignoreCase = true) }
            // The line one is going to take, or has just changed to
            val at = listOf(step / 2, step / 2 + 1).firstOrNull(::on)
            if (at != null) {
                if (at * 2 + 1 > step) enter(at * 2 + 1)
                foreground()
                return
            }
            if (a.since < tripSince) {
                foreground()
                return
            }
            dropTrip()
        }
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

    private var tripSince = 0L

    private fun begin(t: Trip) {
        dropLine()
        dropRide()
        dropDeparture()
        trip = t
        tripSince = System.currentTimeMillis()
        firstFix = null
        setOff = false
        heldUntil = 0
        enter(0)
    }

    private fun dropTrip() {
        trip = null
        rail?.cancel()
        rail = null
        dropRide()
        dropDeparture()
    }

    /** Goes to a [step][s] of the trip; past the last one, it's over. */
    private fun enter(s: Int) {
        val tr = trip ?: return
        if (s >= tr.steps) {
            stopSelf()
            return
        }
        // From waiting for a vehicle to being on it, the ride is the one already followed
        val sameRide = s == step + 1 && s % 2 == 1
        step = s
        stepSince = SystemClock.elapsedRealtime()
        rail?.cancel()
        rail = null
        val leg = tr.route.rides[s / 2]
        if (!sameRide) dropRide()
        if (s % 2 == 0) {
            follow(tracked(tr, leg))
            if (leg.onSurface) plan(ride(leg))
            return
        }
        dropDeparture()
        if (leg.onSurface) {
            if (ride == null) plan(ride(leg))
            ride?.let {
                if (it.fed) it.fed = false
                if (!it.aboard) it.board()
            }
        } else ride(tr, leg)
        foreground()
    }

    private fun ride(leg: Leg.Ride) =
        Ride(leg.alight.id, leg.alight.name, leg.lines[0].first.short, leg.lines.drop(1).map { it.first.short }.distinct())

    private fun tracked(tr: Trip, leg: Leg.Ride): Tracked {
        val (l, headsign) = leg.lines[0]
        return Tracked(
            stopName = leg.board.name, stopCode = leg.board.code.takeUnless { leg.byMetro }, isTrain = leg.train != null,
            lat = leg.board.lat, lon = leg.board.lon, line = l.short, headsign = headsign,
            departure = tr.departure(leg, if (step == 0) tr.base else Instant.now(), start = step == 0),
            train = leg.train?.number, estimated = leg.train == null, stopId = leg.board.id,
        )
    }

    /** A metro or train ride: how many stops to count, until the phone's position says it's over. */
    private fun ride(tr: Trip, leg: Leg.Ride) {
        val now = Instant.now()
        val left = if (leg.train != null) maxOf(now, tr.departure(leg, now)) else now.plusSeconds(leg.waitSeconds.toLong())
        railDue = left.plusSeconds(leg.rideSeconds.toLong())
        val expected = java.time.Duration.between(now, railDue).toMillis()
        val next = tr.route.rides.getOrNull(step / 2 + 1)?.board
        val watch = RailWatch(leg.alight.lat to leg.alight.lon, next?.let { it.lat to it.lon }, leg.rideSeconds)
        rail = scope.launch {
            fun watch(gps: Boolean) = launch {
                Locations.updates(this@TrackingService, if (gps) 10_000 else 30_000, 0f, gps).collect { l ->
                    // Not one from before the ride
                    val at = l.elapsedRealtimeNanos / 1_000_000
                    if (at > stepSince && watch.over(l.latitude, l.longitude, l.accuracy.toDouble(), (at - stepSince) / 1000)) enter(step + 1)
                }
            }
            // GPS has nothing to say underground: only when the ride should be nearing its end
            var positions = if (hasLocation()) watch(gps = false) else null
            var gps = false
            while (true) {
                delay(30_000)
                val passed = SystemClock.elapsedRealtime() - stepSince
                if (!gps && passed > expected * 0.7 && hasLocation()) {
                    gps = true
                    positions?.cancel()
                    positions = watch(gps = true)
                }
                if (passed > expected + RIDE_OVERDUE_MS) {
                    enter(step + 1)
                    break
                }
                update()
            }
        }
    }

    /** A ride followed on the surface is over. */
    private fun rideOver() {
        if (trip == null) stopSelf() else enter((step / 2 + 1) * 2)
    }

    /** Nobody has set off: it was only a look, or a change of mind. */
    private fun givenUp(): Boolean {
        val tr = trip ?: return false
        if (step > 0 || setOff) return false
        val late = java.time.Duration.between(tr.firstDeparture, Instant.now()).seconds
        // At the stop, it's the vehicle that's late
        return late > if (tr.auto && !atStop) 120 else 45 * 60
    }

    /** The vehicle to take should have left by now. True if there's nothing more to wait for. */
    private fun departed(): Boolean {
        val leg = trip!!.route.rides[step / 2]
        val seen = SystemClock.elapsedRealtime() - maxOf(lastFixAt ?: 0, stepSince) < 3 * 60_000L
        // With no position, it's taken as gone with the user; so is a train left from close by
        if (!held && (!seen || leg.train != null && (distance ?: 0.0) < 400)) {
            enter(step + 1)
            return true
        }
        if (SystemClock.elapsedRealtime() - stepSince > MAX_WAIT_MS) {
            stopSelf()
            return true
        }
        // Missed, or late: the next one, by how often they run
        if (leg.train == null) tracked = tracked?.copy(departure = Instant.now().plusSeconds((leg.headway ?: 600).toLong()), estimated = true)
        return false
    }

    /** Follows the ride to the stop to get off at, from the departure's stop if one is followed. */
    private fun plan(r: Ride, older: Boolean = false) {
        rideIsOlder = older
        dropLine()
        val f = RideFollower(this, r, tracked?.stopId, tracked != null && wasAtStop, onChange = ::onRide, onEnd = ::rideOver, inTrip = trip != null)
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
            if (trip != null && step % 2 == 0) {
                step++
                stepSince = SystemClock.elapsedRealtime()
            }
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
                // On a trip also when standing still: no position at all means being underground
                Locations.updates(this@TrackingService, 4_000, if (trip != null) 0f else 3f).collect { onLocation(it) }
            }
            while (true) {
                val tr = tracked ?: break
                if (givenUp()) {
                    stopSelf()
                    break
                }
                if (trip != null && Instant.now().isAfter(tr.departure.plusSeconds(120))) {
                    if (departed()) break
                } else if (Instant.now().isAfter(tr.departure.plusSeconds(120))) {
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
        lastFixAt = SystemClock.elapsedRealtime()
        val start = firstFix ?: loc.also { firstFix = it }
        if (Geo.distance(start.latitude, start.longitude, loc.latitude, loc.longitude) > 100 + start.accuracy + loc.accuracy) setOff = true
        val leg = trip?.route?.rides?.get(step / 2)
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
        // Down to the platforms there are no more positions: from here on, it's the stops to count
        if (leg != null && ride == null && !held && (left || leg.byMetro && d <= METRO_ENTRANCE_M)) {
            enter(step + 1)
            return
        }
        if (left && ride == null) {
            stopSelf()
            return
        }
        if (d > there + 15) wasAway = true
        pace.onDistance(d, System.currentTimeMillis())
        if (wasAway && d <= there && !atStop) learnPace()
        // With a ride to follow, the wait at the stop is part of it
        if (wasAway && d <= there && ride == null && leg == null && Settings(this).dismissOnArrival) {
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
            val leg = trip?.route?.rides?.get(step / 2)
            if (leg != null) {
                nextOf(leg, waits, t)?.let { tracked = it }
                return
            }
            val w = waits.firstOrNull { it.line.equals(t.line, ignoreCase = true) } ?: return
            val m = w.minutes ?: if (w.arriving) 0 else return
            tracked = t.copy(departure = Instant.now().plusSeconds(m * 60L), estimated = false)
        }
    }

    /** The vehicle to take for [leg] among those on their way, of any of its lines: the nearest to the one [t] expects. */
    private fun nextOf(leg: Leg.Ride, waits: List<io.github.ljlies.trasportami.realtime.AtmWait>, t: Tracked): Tracked? {
        val now = Instant.now()
        val walk = distance?.takeUnless { atStop }?.let { Geo.walkMinutes(it, Settings(this).walkingKmh.toDouble()) * 60 } ?: 0.0
        return waits.filter { !it.cancelled }.mapNotNull { w ->
            val (l, headsign) = leg.lines.firstOrNull { it.first.short.equals(w.line, ignoreCase = true) } ?: return@mapNotNull null
            val seconds = (w.minutes ?: if (w.arriving) 0 else return@mapNotNull null) * 60L
            val at = now.plusSeconds(seconds)
            // One that was never going to be caught isn't the one to hurry for
            if (seconds + 60 < walk && at.isBefore(t.departure.minusSeconds(180))) return@mapNotNull null
            t.copy(line = l.short, headsign = headsign, departure = at, estimated = false)
        }.minByOrNull { java.time.Duration.between(it.departure, t.departure).abs() }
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
        _alighting.value = ride?.ride?.takeIf { trip == null }
        _active.value = true
        _trip.value = trip?.let { TripState(it, step, ride?.stopsLeft?.takeIf { step % 2 == 1 }, t?.departure, arrival(it)) }
    }

    /** When the trip should end, from how far it has got. */
    private fun arrival(tr: Trip): Instant {
        val i = step / 2
        val leg = tr.route.rides[i]
        val now = Instant.now()
        val off = when {
            step % 2 == 0 -> (tracked?.departure ?: now).plusSeconds(leg.rideSeconds.toLong())
            leg.onSurface -> ride?.stopsLeft?.let { now.plusSeconds((leg.rideSeconds.toLong() * it / (leg.through.size + 1)).coerceAtMost(leg.rideSeconds.toLong())) }
                ?: now.plusSeconds((leg.rideSeconds - (SystemClock.elapsedRealtime() - stepSince) / 1000).coerceAtLeast(0))
            else -> maxOf(now, railDue)
        }
        return off.plusSeconds(tr.secondsAfter(i).toLong())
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
        val t = tracked ?: return ride?.notification(CHANNEL, stop) ?: line?.notification(stop) ?: count(trip!!, stop)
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
        val open = if (trip != null) openTrip(this) else openStop(this, t.stopId)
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
            .also { if (trip != null) addSteps(it) }
            .build()
    }

    /** On the metro or a train: the stops to count. */
    private fun count(tr: Trip, stop: PendingIntent): Notification {
        val leg = tr.route.rides[step / 2]
        val stops = leg.through.size + 1
        val (l, headsign) = leg.lines[0]
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(resources.getQuantityString(R.plurals.trip_count, stops, stops, leg.alight.name))
            .setContentText(getString(R.string.track_title_estimated, lineName(this, l.short), headsign, DateTimeFormatter.ofPattern("HH:mm").format(railDue.atZone(ZoneId.of("Europe/Rome")))))
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(openTrip(this))
            .addAction(0, getString(R.string.track_stop), stop)
            .also(::addSteps)
            .build()
    }

    /** Moving on a trip by hand, not past its ends: "stop" is there for that. */
    fun addSteps(n: NotificationCompat.Builder) {
        val tr = trip ?: return
        if (step > 0) n.addAction(0, getString(R.string.trip_back), previousIntent(this))
        if (step < tr.steps - 1) n.addAction(0, getString(R.string.trip_next), nextIntent(this))
    }

    override fun onDestroy() {
        _riding.value = null
        _alighting.value = null
        _trip.value = null
        _active.value = false
        dropRide()
        dropLine()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val _riding = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

        /** The number of the bus or tram line the user is on, or has reached the stop of to get on; null otherwise. */
        val riding: kotlinx.coroutines.flow.StateFlow<String?> = _riding.asStateFlow()

        private val _alighting = kotlinx.coroutines.flow.MutableStateFlow<Ride?>(null)

        /** The stop asked to be told to get off at, on its own rather than as part of a trip. */
        val alighting: kotlinx.coroutines.flow.StateFlow<Ride?> = _alighting.asStateFlow()

        private val _trip = kotlinx.coroutines.flow.MutableStateFlow<TripState?>(null)

        /** The route being followed. */
        val following: kotlinx.coroutines.flow.StateFlow<TripState?> = _trip.asStateFlow()

        private val _active = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** Whether anything at all is followed. */
        val active: kotlinx.coroutines.flow.StateFlow<Boolean> = _active.asStateFlow()

        /** The trip to begin: too much for an intent, and of no use to another process. */
        private var asked: Trip? = null

        /** A metro or train ride this late is over, whatever the position says. */
        private const val RIDE_OVERDUE_MS = 30 * 60_000L

        /** The longest wait for a vehicle. */
        private const val MAX_WAIT_MS = 90 * 60_000L
        private const val METRO_ENTRANCE_M = 120.0
        private const val ACTION_NEXT = "io.github.ljlies.trasportami.NEXT_STEP"
        private const val ACTION_PREVIOUS = "io.github.ljlies.trasportami.PREVIOUS_STEP"
        private const val HOLD_MS = 2 * 60_000L

        /** Goes to the trip's next step, when the app hasn't noticed. */
        fun nextIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 5, Intent(context, TrackingService::class.java).setAction(ACTION_NEXT), PendingIntent.FLAG_IMMUTABLE,
        )

        /** Goes back to the trip's previous step, when it has gone on too soon. */
        fun previousIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 7, Intent(context, TrackingService::class.java).setAction(ACTION_PREVIOUS), PendingIntent.FLAG_IMMUTABLE,
        )

        /** Opens the app on the route being followed. */
        fun openTrip(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 6,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_TRIP, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun start(context: Context, t: Trip) {
            asked = t
            ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java).putExtra("trip", true))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
        }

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
