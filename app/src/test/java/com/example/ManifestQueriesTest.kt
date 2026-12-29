package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.perception.JarvisPlatformExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManifestQueriesTest {

    @Test
    fun manifestDeclaresRequiredLeastPrivilegeQueriesWithoutQueryAllPackages() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() } ?: error("Could not locate AndroidManifest.xml")

        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)

        val androidNs = "http://schemas.android.com/apk/res/android"
        val permissions = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permissions.length) {
            val name = (permissions.item(i) as Element).getAttributeNS(androidNs, "name")
            assertFalse("QUERY_ALL_PACKAGES must not be requested", name.endsWith("QUERY_ALL_PACKAGES"))
        }

        val queriesNodes = doc.getElementsByTagName("queries")
        assertTrue("Expected <queries> block in AndroidManifest.xml", queriesNodes.length >= 1)

        val intentSignatures = mutableSetOf<Pair<Set<String>, Set<String>>>()
        val intents = (queriesNodes.item(0) as Element).getElementsByTagName("intent")
        for (i in 0 until intents.length) {
            val intentEl = intents.item(i) as Element
            val actions = mutableSetOf<String>()
            val actionNodes = intentEl.getElementsByTagName("action")
            for (a in 0 until actionNodes.length) {
                actions.add((actionNodes.item(a) as Element).getAttributeNS(androidNs, "name"))
            }
            val categories = mutableSetOf<String>()
            val catNodes = intentEl.getElementsByTagName("category")
            for (c in 0 until catNodes.length) {
                categories.add((catNodes.item(c) as Element).getAttributeNS(androidNs, "name"))
            }
            intentSignatures.add(actions to categories)
        }

        assertTrue(
            "Missing RecognitionService query",
            intentSignatures.contains(setOf("android.speech.RecognitionService") to emptySet())
        )
        assertTrue(
            "Missing TTS_SERVICE query",
            intentSignatures.contains(setOf("android.intent.action.TTS_SERVICE") to emptySet())
        )
        assertTrue(
            "Missing MAIN/LAUNCHER query",
            intentSignatures.contains(setOf("android.intent.action.MAIN") to setOf("android.intent.category.LAUNCHER"))
        )
    }

    @Test
    fun resolveAppVersionCodeReturnsZeroSafelyForMissingPackage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = JarvisPlatformExecutor(context)
        assertEquals(0L, executor.resolveAppVersionCode("com.example.definitely_nonexistent_pkg"))
        assertEquals(0L, executor.resolveAppVersionCode("   "))
    }
}
