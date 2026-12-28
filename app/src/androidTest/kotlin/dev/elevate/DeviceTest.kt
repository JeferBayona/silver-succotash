package dev.elevate

import android.content.*
import android.content.pm.PackageManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.elevate.sensors.DeviceSensors
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule val app = createAndroidComposeRule<MainActivity>()

    @Test fun dashboardAndNavigation() {
        app.onNodeWithText("Set Reference Point").assertExists()
        app.onNodeWithText("Sensors").performClick()
        app.onNodeWithText("Sensor diagnostics").assertExists()
        app.onNodeWithText("Traces").performClick()
        app.onNodeWithText("Live traces").assertExists()
        app.onNodeWithText("History").performClick()
        app.onNodeWithText("Measurement history").assertExists()
        app.onNodeWithText("Measure").performClick()
        app.onNodeWithText("Calibrate").performScrollTo().performClick()
        app.onNodeWithText("Calibration").assertExists()
    }
    @Test fun inventoryPrivacyAndRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Assert.assertEquals(PackageManager.PERMISSION_DENIED,context.checkSelfPermission(android.Manifest.permission.INTERNET))
        Assert.assertEquals(13,DeviceSensors(context) {}.report().size)
        app.activityRule.scenario.recreate()
        app.onNodeWithText("Measure").assertExists()
    }
    @Test fun settingsAndModes() {
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNodeWithText("Survey settings").assertExists()
        app.onNodeWithText("Back").performClick()
        app.onNodeWithText("Point to point",substring=true).performClick()
        app.onNodeWithText("Building").performClick()
        app.onNodeWithText("Keep away from vents",substring=true).assertExists()
        app.onNodeWithText("Building",substring=true).performClick()
        app.onNodeWithText("Point to point").performClick()
    }
}
