// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.RoutesState
import io.github.ljlies.trasportami.ui.RoutesContent
import io.github.ljlies.trasportami.ui.TrasportaMiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class RoutesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Recent places go with a swipe either way, one at a time, and a tap still picks one. */
    @Test
    fun recentPlacesAreSwipedAway() {
        val places = listOf("One", "Two", "Three").map { End.At(it, 45.46, 9.19, 1) }
        var state by mutableStateOf(RoutesState(suggestions = places))
        var picked: End? = null
        compose.setContent {
            TrasportaMiTheme {
                RoutesContent(state, onPick = { picked = it }, onForget = { state = state.copy(suggestions = state.suggestions - it) })
            }
        }
        compose.onNodeWithText("Two").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf(places[0], places[2]), state.suggestions)
        compose.onNodeWithText("One").performTouchInput { swipeRight(startX = 0f, endX = 900f) }
        compose.waitForIdle()
        assertEquals(listOf(places[2]), state.suggestions)
        assertEquals(null, picked)
        compose.onNodeWithText("Three").performClick()
        assertEquals(places[2], picked)
    }
}
