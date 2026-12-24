// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.nearby.Aboard
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.Tracked
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.nearby.Trip
import io.github.ljlies.trasportami.news.NewsJob

/** Following a departure or a ride from a button: to a stop, or just along the line. */
class RideActions(
    val follow: (Tracked) -> Unit,
    /** Follows a whole route; false if it can't be. */
    val trip: (Trip) -> Boolean,
    val alight: (Ride) -> Unit,
    val aboard: (Aboard) -> Unit,
)

/**
 * Getting off at a stop is followed at once and, for who isn't on that line yet, [onRoute] shows
 * how to get there (the stop, and the line).
 */
@Composable
fun rememberRideActions(onRoute: ((Long, String) -> Unit)? = null): RideActions {
    val context = LocalContext.current
    val resources = LocalResources.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        NewsJob.schedule(context)
        // Anyway: without the permission it's still followed, and rings if it can
        pending?.invoke()
        pending = null
    }
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    fun notified(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            pending = action
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else action()
    }
    fun precise(): Boolean {
        // An approximate position can't tell one stop from the next: say so rather than stay silent later
        val precise = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!precise) Toast.makeText(context, resources.getString(R.string.ride_needs_precise), Toast.LENGTH_LONG).show()
        return precise
    }
    fun start(told: String, action: () -> Unit) {
        if (!precise()) return
        Toast.makeText(context, told, Toast.LENGTH_LONG).show()
        notified(action)
    }
    return RideActions(
        follow = { t ->
            Toast.makeText(context, resources.getString(R.string.track_started, t.line, t.headsign), Toast.LENGTH_SHORT).show()
            notified { TrackingService.start(context, t) }
        },
        trip = { t -> precise().also { if (it) notified { TrackingService.start(context, t) } } },
        alight = { r ->
            val route = onRoute?.takeIf { !r.line.equals(TrackingService.riding.value, ignoreCase = true) }
            if (route == null) start(resources.getString(R.string.ride_started, r.stopName)) { TrackingService.start(context, r) }
            else if (precise()) {
                notified { TrackingService.start(context, r) }
                route(r.stopId, r.line)
            }
        },
        aboard = { a -> start(resources.getString(R.string.line_aboard_started, a.line)) { TrackingService.start(context, a) } },
    )
}
