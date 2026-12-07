// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.ljlies.trasportami.R

/**
 * Debug builds only: posts a test notification with each candidate notification icon (the
 * drawables are in the debug source set), so they can be compared in the status bar. Only so
 * many fit there: the rest show in the notification shade.
 */
object IconTest {
    private val CANDIDATES = listOf(
        "ic_notification_step" to "6 piers, step", "ic_notification_round" to "6 piers, rounded",
        "ic_notification_4_step" to "4 piers, step", "ic_notification_4_round" to "4 piers, rounded",
        "ic_notification_4b_step" to "4 piers, level roof, step", "ic_notification_4b_round" to "4 piers, level roof, rounded",
        "ic_notification" to "Current icon",
    )

    @SuppressLint("MissingPermission", "DiscouragedApi")
    fun post(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        CANDIDATES.forEachIndexed { i, (name, label) ->
            val icon = context.resources.getIdentifier(name, "drawable", context.packageName).takeIf { it != 0 } ?: return@forEachIndexed
            nm.notify(4900 + i, NotificationCompat.Builder(context, "news")
                .setSmallIcon(icon)
                .setContentTitle(label)
                .setContentText("Icon test ($name)")
                .setColor(context.getColor(R.color.launcher_foreground))
                .setAutoCancel(true)
                // a group each, or Android bundles them under one icon
                .setGroup("icon_test_$i")
                .build())
        }
    }
}
