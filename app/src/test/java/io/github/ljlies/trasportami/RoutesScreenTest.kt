// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.Looper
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
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import io.github.ljlies.trasportami.nearby.TrackingService
import io.github.ljlies.trasportami.routes.End
import io.github.ljlies.trasportami.routes.Leg
import io.github.ljlies.trasportami.routes.Proposal
import io.github.ljlies.trasportami.routes.Route
import io.github.ljlies.trasportami.routes.RoutesState
import io.github.ljlies.trasportami.routes.RoutesViewModel
import io.github.ljlies.trasportami.transit.Line
import io.github.ljlies.trasportami.transit.Mode
import io.github.ljlies.trasportami.transit.Source
import io.github.ljlies.trasportami.transit.Stop
import io.github.ljlies.trasportami.transit.TransitDb
import io.github.ljlies.trasportami.ui.RoutesContent
import io.github.ljlies.trasportami.ui.RoutesScreen
import io.github.ljlies.trasportami.ui.TrasportaMiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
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

    /** With the switch on, leaving the app with a route on screen follows it; off, or once stopped, it doesn't. */
    @Test
    fun leavingTheAppFollowsTheRoute() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        Settings(app).apply { liveTimes = false; routeAlerts = false }
        val db = TransitDb.get(app)
        // Between two places with a metro line that runs all day, and a bus all night
        val from = db.search("Duomo", 45.4642, 9.19, 1).first()
        val to = db.search("Loreto", 45.4642, 9.19, 1).first()
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(LocationManager.GPS_PROVIDER, Location(LocationManager.GPS_PROVIDER).apply {
            latitude = from.lat; longitude = from.lon; accuracy = 10f; time = System.currentTimeMillis()
        })
        val vm = RoutesViewModel(app)
        compose.setContent { TrasportaMiTheme { RoutesScreen(vm) {} } }
        fun search() {
            val before = vm.state.value.searches
            vm.goTo(to.id)
            compose.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idle(); vm.state.value.searches > before && vm.state.value.proposals.isNotEmpty() }
            compose.waitForIdle()
        }
        fun leave(): Boolean {
            while (shadowOf(app).nextStartedService != null) Unit
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            val started = shadowOf(app).nextStartedService?.component?.className == TrackingService::class.java.name
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitForIdle()
            return started
        }
        search()
        assertFalse(leave())
        compose.onAllNodes(isToggleable())[0].performClick()
        assertEquals("asked for now, it starts now", TrackingService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        assertTrue(Settings(app).routeAlerts)
        search()
        assertTrue(leave())
        vm.decline()
        compose.waitForIdle()
        assertFalse(leave())
    }
}
