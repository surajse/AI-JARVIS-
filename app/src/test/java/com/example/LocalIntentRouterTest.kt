package com.example

import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.core.model.ScrollDir
import com.example.voice.ContactAliasRecord
import com.example.voice.LocalIntentRouter
import com.example.voice.LocalRouteResult
import com.example.voice.MacroRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalIntentRouterTest {

    @Test
    fun killSwitchRecognizesEnglishAndHinglishStopWords() {
        assertEquals(LocalRouteResult.KillSwitch, LocalIntentRouter.route("Stop", 1L))
        assertEquals(LocalRouteResult.KillSwitch, LocalIntentRouter.route("Ruko!", 1L))
        assertEquals(LocalRouteResult.KillSwitch, LocalIntentRouter.route("Cancel", 1L))
    }

    @Test
    fun offlineHardwareAndSosRouteLocally() {
        val sos = LocalIntentRouter.route("Jarvis emergency SOS", 1L)
        assertTrue(sos is LocalRouteResult.Matched && sos.action is JarvisAction.EmergencySos)

        val torchOn = LocalIntentRouter.route("Torch jala do", 1L)
        assertTrue(
            torchOn is LocalRouteResult.Matched &&
                torchOn.action == JarvisAction.HardwareControl(HardwareCmd.TORCH_ON)
        )

        val battery = LocalIntentRouter.route("Check battery", 1L)
        assertTrue(
            battery is LocalRouteResult.Matched &&
                battery.action == JarvisAction.HardwareControl(HardwareCmd.BATTERY_STATUS)
        )
    }

    @Test
    fun navigationAndScrollRouteLocally() {
        val back = LocalIntentRouter.route("go back", 3L)
        assertTrue(back is LocalRouteResult.Matched && back.action == JarvisAction.Navigate(NavAction.BACK))

        val scroll = LocalIntentRouter.route("scroll down", 5L)
        assertTrue(scroll is LocalRouteResult.Matched && scroll.action == JarvisAction.Scroll(ScrollDir.DOWN, 5L))
    }

    @Test
    fun fuzzyContactCallingResolvesTypoAndCustomAlias() {
        val custom = listOf(ContactAliasRecord("didi", "Ananya", "+919999999999"))
        val callCustom = LocalIntentRouter.route("Call didi", 1L, customAliases = custom)
        assertTrue(
            callCustom is LocalRouteResult.Matched &&
                callCustom.action is JarvisAction.OpenIntent &&
                (callCustom.action as JarvisAction.OpenIntent).label == "Ananya"
        )

        val callTypo = LocalIntentRouter.route("Call pappa", 1L)
        assertTrue(
            callTypo is LocalRouteResult.Matched &&
                callTypo.action is JarvisAction.OpenIntent &&
                (callTypo.action as JarvisAction.OpenIntent).label == "Dad"
        )
    }

    @Test
    fun customMacroExpandsWithoutLooping() {
        val macros = listOf(MacroRecord("Night mode", "Mute volume"))
        val result = LocalIntentRouter.route("Night mode", 2L, customMacros = macros)
        assertTrue(
            result is LocalRouteResult.Matched &&
                result.action == JarvisAction.HardwareControl(HardwareCmd.VOLUME_MUTE)
        )
    }
}
