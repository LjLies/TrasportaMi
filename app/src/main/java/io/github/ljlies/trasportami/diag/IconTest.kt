// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.ljlies.trasportami.R

/**
 * Debug builds only: posts a test notification with each candidate notification icon in turn (the
 * drawables are in the debug source set), one at a time, to see each in the status bar.
 */
object IconTest {
    /** Each candidate's drawable name, with a label; the last is the icon in use. */
    val CANDIDATES = listOf(
        "ic_notification_step" to "6 piers, step", "ic_notification_round" to "6 piers, rounded", "ic_notification" to "Current icon",
    )
    private var next = 0

    /** Shows the next candidate, replacing the previous one (Android 16 groups them otherwise). */
    @SuppressLint("MissingPermission", "DiscouragedApi")
    fun post(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        val (name, label) = CANDIDATES[next++ % CANDIDATES.size]
        val icon = context.resources.getIdentifier(name, "drawable", context.packageName).takeIf { it != 0 } ?: return
        nm.notify(4900, NotificationCompat.Builder(context, "news")
            .setSmallIcon(icon)
            .setContentTitle(label)
            .setContentText("Icon test ($name): tap the button again for the next")
            .setColor(context.getColor(R.color.launcher_foreground))
            .setOnlyAlertOnce(true)
            .build())
    }
}
