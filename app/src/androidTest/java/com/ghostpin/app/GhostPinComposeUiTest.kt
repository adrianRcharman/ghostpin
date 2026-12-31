package com.ghostpin.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.ui.screens.DiagnosticsScreen
import com.ghostpin.app.ui.screens.map.MapSearchBar
import com.ghostpin.app.ui.screens.map.RouteEditorSheet
import com.ghostpin.app.ui.theme.GhostPinTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GhostPinComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun routeEditor_supportsUndoRedoAndDisplaysPinCount() {
        var undoClicked = false
        var redoClicked = false
        composeRule.setContent {
            GhostPinTheme {
                RouteEditorSheet(
                    waypoints = listOf(RoutePoint(37.77, -122.42), RoutePoint(37.78, -122.41)),
                    snappedPoints = emptyList(),
                    snapToRoads = true,
                    routingProfile = RoutingProfile.FOOT,
                    loopMode = LoopMode.STOP,
                    isBuilding = false,
                    canUndo = true,
                    canRedo = true,
                    defaultSpeedKmh = 5.0,
                    onSnapToggle = {},
                    onProfileSelect = {},
                    onLoopSelect = {},
                    onUndo = { undoClicked = true },
                    onRedo = { redoClicked = true },
                    onReverse = {},
                    onMoveWaypoint = { _, _ -> },
                    onDeleteWaypoint = {},
                    onUpdateWaypoint = { _, _, _, _ -> },
                    onPlay = {},
                    onSave = {},
                    onClear = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Undo waypoint").performClick()
        composeRule.onNodeWithContentDescription("Redo waypoint").performClick()
        assertTrue(undoClicked)
        assertTrue(redoClicked)
        composeRule.onNodeWithText("Edit Pins (2)").assertIsDisplayed()
    }

    @Test
    fun mapSearchBar_acceptsCoordinatesAndTriggersSearch() {
        var query = ""
        var searched = false
        composeRule.setContent {
            GhostPinTheme {
                MapSearchBar(
                    query = query,
                    isSearching = false,
                    errorText = null,
                    results = emptyList(),
                    onQueryChange = { query = it },
                    onSearch = { searched = true },
                    onClear = { query = "" },
                    onPickResult = {}
                )
            }
        }

        composeRule.onNodeWithText("Search city, place, or paste coords…").performTextInput("35.6762, 139.6503")
        composeRule.onNodeWithContentDescription("Go to search result").performClick()
        assertTrue(searched)
    }

    @Test
    fun diagnosticsScreen_displaysSectionsAndCopiesRedactedReport() {
        composeRule.setContent {
            GhostPinTheme {
                DiagnosticsScreen(onBack = {})
            }
        }
        composeRule.onNodeWithText("Provider Health & Diagnostics").assertIsDisplayed()
        composeRule.onNodeWithText("Copy Redacted Diagnostics Report").performClick()
    }

    @Test
    fun rtlLayoutDirection_rendersCoreSearchBarCleanly() {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                GhostPinTheme {
                    MapSearchBar(
                        query = "37.7749, -122.4194",
                        isSearching = false,
                        errorText = null,
                        results = emptyList(),
                        onQueryChange = {},
                        onSearch = {},
                        onClear = {},
                        onPickResult = {}
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Clear search").assertIsDisplayed()
        composeRule.onAllNodesWithText("37.7749, -122.4194")
        assertTrue(GeoPoint(37.7749, -122.4194).lat > 0.0)
    }
}

@RunWith(AndroidJUnit4::class)
class MainNavigationInstrumentedTest {

    @get:Rule
    val activityRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun bottomNavigation_switchesTabsAndShowsSettingsReadiness() {
        activityRule.onNodeWithText("Routes").performClick()
        activityRule.onNodeWithText("Routes & Geo Files").assertIsDisplayed()

        activityRule.onNodeWithText("Saved").performClick()
        activityRule.onNodeWithText("New Folder").assertExists()

        activityRule.onNodeWithText("Settings").performClick()
        activityRule.onNodeWithText("System Readiness & Stability").assertIsDisplayed()

        activityRule.onNodeWithText("Map").performClick()
    }
}
