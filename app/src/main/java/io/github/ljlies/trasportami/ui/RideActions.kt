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
import io.github.ljlies.trasportami.news.NewsJob

/** Following a departure or a ride from a button: to a stop, or just along the line. */
class RideActions(val follow: (Tracked) -> Unit, val alight: (Ride) -> Unit, val aboard: (Aboard) -> Unit)

@Composable
fun rememberRideActions(): RideActions {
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
    return RideActions(
        follow = { t ->
            Toast.makeText(context, resources.getString(R.string.track_started, t.line, t.headsign), Toast.LENGTH_SHORT).show()
            notified { TrackingService.start(context, t) }
        },
        alight = { r -> start(resources.getString(R.string.ride_started, r.stopName, r.line)) { TrackingService.start(context, r) } },
        aboard = { a -> start(resources.getString(R.string.line_aboard_started, a.line)) { TrackingService.start(context, a) } },
    )
}
