package com.osteradamapps.clockin.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import com.osteradamapps.clockin.MainActivity
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Boots the real activity in demo mode and clocks in/out — proves the UI test setup works. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-xxhdpi")
class AppSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun initWork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
    }

    @Test fun demoClockInAndOut() {
        compose.onNodeWithTag("demo_mode").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("skip_notifications") }
        compose.onNodeWithTag("skip_notifications").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("clock_in_button") }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/smoke_1_clock.png")

        compose.onNodeWithTag("clock_out_button").assertIsNotEnabled()
        compose.onNodeWithTag("clock_in_button").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("clock_out_button").assertIsEnabled() }.isSuccess }
        compose.onNodeWithTag("status_line").assertTextContains("Clocked in", substring = true)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/smoke_2_clocked_in.png")
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagExists(tag: String): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
