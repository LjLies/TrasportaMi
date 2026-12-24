// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.nearby.Aboard
import io.github.ljlies.trasportami.nearby.Ride
import io.github.ljlies.trasportami.nearby.Tracked
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.news.NewsJob

/** Following a departure or a ride from a button: to a stop, or just along the line. */
class RideActions(val follow: (Tracked) -> Unit, val alight: (Ride) -> Unit, val aboard: (Aboard) -> Unit)

/**
 * Asks before following a ride to a stop, telling what will happen; [onRoute], if given, is
 * offered too, for who isn't on the way yet.
 */
@Composable
fun rememberRideActions(onRoute: ((Long) -> Unit)? = null): RideActions {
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
    fun start(told: String, action: () -> Unit) {
        // An approximate position can't tell one stop from the next: say so rather than stay silent later
        val precise = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        Toast.makeText(context, if (precise) told else resources.getString(R.string.ride_needs_precise), Toast.LENGTH_LONG).show()
        if (precise) notified(action)
    }
    var asked by remember { mutableStateOf<Ride?>(null) }
    asked?.let { ride ->
        val riding by TrackingService.riding.collectAsStateWithLifecycle()
        RideDialog(
            ride, precise = granted(Manifest.permission.ACCESS_FINE_LOCATION),
            onDismiss = { asked = null },
            onAlert = { asked = null; notified { TrackingService.start(context, ride) } },
            // Already on that line: there's nothing to get to
            onRoute = onRoute?.takeIf { !ride.line.equals(riding, ignoreCase = true) }?.let { { asked = null; it(ride.stopId) } },
        )
    }
    return RideActions(
        follow = { t ->
            Toast.makeText(context, resources.getString(R.string.track_started, t.line, t.headsign), Toast.LENGTH_SHORT).show()
            notified { TrackingService.start(context, t) }
        },
        alight = { asked = it },
        aboard = { a -> start(resources.getString(R.string.line_aboard_started, a.line)) { TrackingService.start(context, a) } },
    )
}

@Composable
fun RideDialog(ride: Ride, precise: Boolean, onDismiss: () -> Unit, onAlert: () -> Unit, onRoute: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.NotificationsActive, null) },
        title = { Text(stringResource(R.string.ride_dialog_title, ride.stopName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (precise) R.string.ride_dialog_body else R.string.ride_needs_precise, ride.line))
                if (onRoute != null) {
                    Text(stringResource(R.string.ride_dialog_route))
                    OpenButton(stringResource(R.string.route_open), onRoute)
                }
            }
        },
        confirmButton = { if (precise) TextButton(onAlert) { Text(stringResource(R.string.ride_dialog_ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
