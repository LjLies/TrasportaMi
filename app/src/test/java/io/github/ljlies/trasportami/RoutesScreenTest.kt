// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Proposal
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.routes.RoutesState
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.Stop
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

    /** The top scrolls away with the cards, and a small scroll up brings it back. */
    @Test
    @Config(qualifiers = "w411dp-h500dp-xhdpi")
    fun theTopScrollsAway() {
        val stops = (0..6).map { Stop(it.toLong(), Source.ATM, "$it", "Stop $it", 45.46, 9.19, Mode.BUS) }
        val line = Line(1, Source.ATM, "1", "", Mode.BUS, null)
        val legs = stops.zipWithNext { a, b -> Leg.Ride(a, b, listOf(line to "There"), emptyList(), 60, 300, 600) }
        compose.setContent {
            TrasportaMiTheme {
                RoutesContent(RoutesState(to = End.At("Stop 6", 45.46, 9.19, 1), choosing = null, proposals = listOf(Proposal(Route(36_000, legs)))))
            }
        }
        compose.onNodeWithText("Routes").assertIsDisplayed()
        val cards = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Stop 3")) and hasAnyAncestor(hasScrollAction()))
        repeat(2) { cards.performTouchInput { swipeUp(durationMillis = 600) } }
        compose.waitForIdle()
        compose.onNodeWithText("Routes").assertIsNotDisplayed()
        // Not back to the first card: just a little up
        cards.performTouchInput { swipeDown(startY = centerY, endY = centerY + 420f, durationMillis = 600) }
        compose.waitForIdle()
        compose.onNodeWithText("Routes").assertIsDisplayed()
        compose.onNodeWithText("Stop 0").assertIsNotDisplayed()
    }
}
