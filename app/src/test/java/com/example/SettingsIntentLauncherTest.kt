package com.example

import com.example.ui.setup.SettingsIntentLauncher
import com.example.ui.setup.SettingsLaunchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsIntentLauncherTest {

    @Test
    fun returnsOpenedPrimaryWhenPrimaryIntentLaunches() {
        var fallbackCalled = false
        val logs = mutableListOf<String>()

        val result = SettingsIntentLauncher.launchWithFallback(
            label = "Overlay Settings",
            startPrimary = {},
            startFallback = { fallbackCalled = true },
            onFailureLog = { msg, _ -> logs.add(msg) }
        )

        assertEquals(SettingsLaunchResult.OpenedPrimary, result)
        assertTrue(!fallbackCalled)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun fallsBackToAppInfoWhenPrimaryIntentFails() {
        var fallbackCalled = false
        val logs = mutableListOf<String>()

        val result = SettingsIntentLauncher.launchWithFallback(
            label = "Accessibility Settings",
            startPrimary = { throw SecurityException("blocked by OEM ROM") },
            startFallback = { fallbackCalled = true },
            onFailureLog = { msg, _ -> logs.add(msg) }
        )

        assertEquals(SettingsLaunchResult.OpenedFallback, result)
        assertTrue(fallbackCalled)
        assertEquals(1, logs.size)
        assertTrue(logs.first().contains("Accessibility Settings"))
    }

    @Test
    fun returnsActionableFailureWhenBothPrimaryAndFallbackFail() {
        val logs = mutableListOf<String>()

        val result = SettingsIntentLauncher.launchWithFallback(
            label = "Battery Settings",
            startPrimary = { throw IllegalStateException("missing activity") },
            startFallback = { throw SecurityException("fallback denied") },
            onFailureLog = { msg, _ -> logs.add(msg) }
        )

        assertTrue(result is SettingsLaunchResult.Failed)
        val message = (result as SettingsLaunchResult.Failed).userMessage
        assertTrue(message.contains("Battery Settings"))
        assertTrue(message.contains("manually"))
        assertEquals(2, logs.size)
    }
}
