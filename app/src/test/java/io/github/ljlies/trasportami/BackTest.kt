// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.graphics.Bitmap
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import io.github.ljlies.trasportami.ui.Screen
import io.github.ljlies.trasportami.ui.ScreenHost
import io.github.ljlies.trasportami.ui.TrasportaMiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The predictive back gesture between the app's screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class BackTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun event(progress: Float) = BackEventCompat(200f, 800f, progress, BackEventCompat.EDGE_LEFT)

    @Test
    fun gestureFollowsCancelsAndCompletes() {
        var screen by mutableStateOf(Screen.DIAGNOSTICS)
        var backs = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TrasportaMiTheme {
                ScreenHost(screen, { backs++; screen = screen.parent }) { s ->
                    Box(
                        Modifier.fillMaxSize().background(
                            if (s == Screen.SETTINGS) MaterialTheme.colorScheme.surfaceContainer
                            else MaterialTheme.colorScheme.primaryContainer,
                        ),
                        contentAlignment = Alignment.Center,
                    ) { Text(s.name, style = MaterialTheme.typography.headlineLarge) }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        val back = compose.activity.onBackPressedDispatcher

        // Halfway through: both screens are drawn, nothing has changed yet
        compose.runOnIdle { back.dispatchOnBackStarted(event(0f)); back.dispatchOnBackProgressed(event(0.5f)) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("DIAGNOSTICS").assertExists()
        compose.onNodeWithText("SETTINGS").assertExists()
        System.getProperty("screenshots")?.let { dir ->
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(dir).mkdirs()
            File(dir, "17-predictive-back.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        // Cancelled: back where it was
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(0, backs)
        assertEquals(Screen.DIAGNOSTICS, screen)
        compose.onNodeWithText("SETTINGS").assertDoesNotExist()

        // Completed: one step back, to Settings, then to the main screen
        compose.runOnIdle { back.dispatchOnBackStarted(event(0f)); back.dispatchOnBackProgressed(event(0.8f)); back.onBackPressed() }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(Screen.SETTINGS, screen)
        compose.onNodeWithText("DIAGNOSTICS").assertDoesNotExist()
        compose.runOnIdle { back.onBackPressed() }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(Screen.MAIN, screen)
        assertEquals(2, backs)

        // On the main screen, back is left to the system (leaving the app)
        compose.runOnIdle { assertEquals(false, back.hasEnabledCallbacks()) }
    }
}
