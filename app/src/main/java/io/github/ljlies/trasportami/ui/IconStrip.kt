// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ljlies.trasportami.diag.IconTest

/**
 * Debug builds only: the candidate notification icons at status-bar size, side by side, among
 * a few system-style icons, on a dark and a light strip.
 */
@SuppressLint("DiscouragedApi")
@Composable
fun IconStrip() {
    val context = LocalContext.current
    val ids = IconTest.CANDIDATES.map { (name, _) -> context.resources.getIdentifier(name, "drawable", context.packageName) }.filter { it != 0 }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((bg, fg) in listOf(Color.Black to Color.White, Color(0xFFF3F3F3) to Color.Black)) {
            Row(
                Modifier.background(bg).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("18:07", color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                for (v in listOf(Icons.Filled.Notifications, Icons.Filled.Email, Icons.Filled.Train)) Icon(v, null, Modifier.size(24.dp), tint = fg)
                for (id in ids) Icon(painterResource(id), null, Modifier.size(24.dp), tint = fg)
            }
        }
    }
}
