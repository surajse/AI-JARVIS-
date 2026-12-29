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
                callCustom.action.label == "Ananya"
        )

        val callTypo = LocalIntentRouter.route("Call pappa", 1L)
        assertTrue(
            callTypo is LocalRouteResult.Matched &&
                callTypo.action is JarvisAction.OpenIntent &&
                callTypo.action.label == "Dad"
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

    @Test
    fun videoBug_youtubeQueryStripsWakePhraseAndPreservesSongWord() {
        val result = LocalIntentRouter.route("hey jarvis open YouTube and play Arijit Singh song", 1L)
        assertTrue("Expected Matched OpenIntent, got $result", result is LocalRouteResult.Matched)
        val action = (result as LocalRouteResult.Matched).action as JarvisAction.OpenIntent
        assertEquals("YouTube: arijit singh song", action.label)
        assertEquals("https://www.youtube.com/results?search_query=arijit+singh+song", action.uri)

        val bieber = LocalIntentRouter.route("open YouTube and play Justin Bieber song", 1L)
        val bieberAction = (bieber as LocalRouteResult.Matched).action as JarvisAction.OpenIntent
        assertEquals("YouTube: justin bieber song", bieberAction.label)
    }

    @Test
    fun videoBug_compoundWhatsappAndHinglishCommandsEscalateToCloudBrain() {
        assertEquals(
            LocalRouteResult.NeedsCloudBrain,
            LocalIntentRouter.route("open WhatsApp and send message to my mummy how are you", 1L)
        )
        assertEquals(
            LocalRouteResult.NeedsCloudBrain,
            LocalIntentRouter.route("he Jarvis YouTube on kar aur Justin Bieber ka gana chala", 1L)
        )
        assertEquals(
            LocalRouteResult.NeedsCloudBrain,
            LocalIntentRouter.route("play the next song", 1L)
        )
    }

    @Test
    fun videoBug_plainWhatsappUsesPackageLaunchAndWordBoundariesPreventFalseMatches() {
        val whatsapp = LocalIntentRouter.route("open WhatsApp", 1L)
        assertTrue("Expected Matched OpenIntent, got $whatsapp", whatsapp is LocalRouteResult.Matched)
        val waAction = (whatsapp as LocalRouteResult.Matched).action as JarvisAction.OpenIntent
        assertEquals("WhatsApp", waAction.label)
        assertEquals("com.whatsapp", waAction.packageName)
        assertTrue("Must not emit broken empty wa.me link", !waAction.uri.contains("wa.me"))

        assertEquals(
            LocalRouteResult.NeedsCloudBrain,
            LocalIntentRouter.route("open snapchat", 1L)
        )
        assertEquals(
            LocalRouteResult.NeedsCloudBrain,
            LocalIntentRouter.route("open chatgpt", 1L)
        )
    }

    @Test
    fun videoBug_openBrowserAndChromeRouteStrictlyToBrowser() {
        val browser = LocalIntentRouter.route("hey Jarvis open browser", 1L)
        assertTrue("Expected Matched OpenIntent, got $browser", browser is LocalRouteResult.Matched)
        val browserAction = (browser as LocalRouteResult.Matched).action as JarvisAction.OpenIntent
        assertEquals("Browser", browserAction.label)
        assertEquals("https://www.google.com", browserAction.uri)

        val chrome = LocalIntentRouter.route("open chrome", 1L)
        val chromeAction = (chrome as LocalRouteResult.Matched).action as JarvisAction.OpenIntent
        assertEquals("Chrome", chromeAction.label)
        assertEquals("https://www.google.com", chromeAction.uri)
    }
}
