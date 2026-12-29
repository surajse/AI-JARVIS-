package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JarvisRepositoryTest {

    private lateinit var database: JarvisDatabase
    private lateinit var repository: JarvisRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, JarvisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = JarvisRepository(
            dao = database.jarvisDao(),
            preferences = JarvisPreferences(context)
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun seedDefaultsIsIdempotent() = runBlocking {
        repository.seedDefaultsIfEmpty()
        val firstBlocked = repository.blockedApps.first()
        val firstMacros = repository.macros.first()

        repository.seedDefaultsIfEmpty()
        val secondBlocked = repository.blockedApps.first()
        val secondMacros = repository.macros.first()

        assertTrue("Expected seeded blocked apps", firstBlocked.isNotEmpty())
        assertTrue("Expected seeded macros", firstMacros.isNotEmpty())
        assertEquals(firstBlocked.size, secondBlocked.size)
        assertEquals(firstMacros.size, secondMacros.size)
    }

    @Test
    fun macroSaveAndDeleteRoundTripCleanly() = runBlocking {
        repository.saveMacro("  Morning Briefing ", "  Check battery ", " ")
        repository.saveMacro("   ", "ignored", "blank trigger must skip")

        val afterInsert = repository.macros.first()
        assertEquals(1, afterInsert.size)
        assertEquals("Morning Briefing", afterInsert.first().triggerPhrase)
        assertEquals("Check battery", afterInsert.first().targetCommand)
        assertEquals("Custom voice macro", afterInsert.first().description)

        repository.deleteMacro(afterInsert.first().id)
        assertTrue(repository.macros.first().isEmpty())
    }

    @Test
    fun contactAliasSaveAndDeleteRoundTripCleanly() = runBlocking {
        repository.saveAlias("  Papa ", " Father ", " +919876543210 ")
        val afterInsert = repository.contactAliases.first()
        assertEquals(1, afterInsert.size)
        assertEquals("Papa", afterInsert.first().alias)
        assertEquals("Father", afterInsert.first().displayName)
        assertEquals("+919876543210", afterInsert.first().phoneNumber)

        repository.deleteAlias(afterInsert.first().id)
        assertTrue(repository.contactAliases.first().isEmpty())
    }

    @Test
    fun blockedAppTogglePersistsAcrossReads() = runBlocking {
        repository.seedDefaultsIfEmpty()
        val gpay = repository.blockedApps.first().first { it.displayName == "Google Pay" }
        assertTrue(gpay.isBlocked)

        repository.setBlockedApp(gpay, isBlocked = false)
        val afterUnblock = repository.blockedApps.first().first { it.packageName == gpay.packageName }
        assertFalse(afterUnblock.isBlocked)

        repository.setBlockedApp(afterUnblock, isBlocked = true)
        val afterReblock = repository.blockedApps.first().first { it.packageName == gpay.packageName }
        assertTrue(afterReblock.isBlocked)
    }

    @Test
    fun auditLogInsertObserveAndClearWorkCleanly() = runBlocking {
        repository.logAction(
            spokenCommand = "Check battery",
            appLabel = "Device Control",
            outcome = "Done",
            riskTier = "TIER_1_INSTANT",
            routeLayer = "Layer 1 (Offline Local)",
            latencyMs = 42L,
            screenEpoch = 3L,
            detail = "Battery is at 88 percent."
        )
        val logs = repository.auditLogs.first()
        assertEquals(1, logs.size)
        assertEquals("Check battery", logs.first().spokenCommand)
        assertEquals(42L, logs.first().latencyMs)

        repository.clearLogs()
        assertTrue(repository.auditLogs.first().isEmpty())
    }

    @Test
    fun iconLabelCacheSaveLookupAndUpsertWorkCleanly() = runBlocking {
        val key = "com.example.chat|0|com.example.chat:id/ic_send"
        assertEquals(null, repository.findCachedIconLabel("   "))
        assertEquals(null, repository.findCachedIconLabel(key))

        repository.saveCachedIconLabel(
            cacheKey = key,
            packageName = "com.example.chat",
            viewId = "com.example.chat:id/ic_send",
            label = "Send message"
        )
        val inserted = repository.findCachedIconLabel(key)
        assertEquals("Send message", inserted?.semanticLabel)
        assertEquals("com.example.chat", inserted?.packageName)

        repository.saveCachedIconLabel(
            cacheKey = key,
            packageName = "com.example.chat",
            viewId = "com.example.chat:id/ic_send",
            label = "Send voice note"
        )
        assertEquals("Send voice note", repository.findCachedIconLabel(key)?.semanticLabel)
    }

    @Test
    fun iconLabelCachePrunesStaleVersionAndRejectsInvalidEntries() = runBlocking {
        // Rejected entries
        repository.saveCachedIconLabel("k1", "com.example.app", "", "Submit", 10L)
        repository.saveCachedIconLabel("k2", "com.example.app", "no_view_id", "Submit", 10L)
        repository.saveCachedIconLabel("k3", "com.example.app", "com.example.app:id/btn", "Unlabeled", 10L)
        repository.saveCachedIconLabel("k4", "   ", "com.example.app:id/btn", "Submit", 10L)
        assertEquals(0, repository.countIconLabels())

        // Insert v1 for target app and v5 for an unrelated package
        repository.saveCachedIconLabel("pkgA|1|id1", "COM.Example.AppA", "id1", "Old Send", 1L)
        repository.saveCachedIconLabel("pkgB|5|id2", "com.example.appb", "id2", "Other App", 5L)
        assertEquals(2, repository.countIconLabels())
        assertEquals("com.example.appa", repository.findCachedIconLabel("pkgA|1|id1")?.packageName)

        // Upgrade target app to v2 -> v1 row for appa pruned, appb untouched
        repository.saveCachedIconLabel("pkgA|2|id1", "com.example.appa", "id1", "New Send", 2L)
        assertEquals(null, repository.findCachedIconLabel("pkgA|1|id1"))
        assertEquals("New Send", repository.findCachedIconLabel("pkgA|2|id1")?.semanticLabel)
        assertEquals("Other App", repository.findCachedIconLabel("pkgB|5|id2")?.semanticLabel)
        assertEquals(2, repository.countIconLabels())

        repository.clearIconLabelCache()
        assertEquals(0, repository.countIconLabels())
    }

    @Test
    fun iconLabelCacheEnforcesMaximumRowCap() = runBlocking {
        val totalToInsert = JarvisRepository.MAX_ICON_CACHE_ROWS + 5
        for (i in 1..totalToInsert) {
            repository.saveCachedIconLabel(
                cacheKey = "pkg$i|1|btn$i",
                packageName = "com.example.pkg$i",
                viewId = "btn$i",
                label = "Action $i",
                appVersionCode = 1L
            )
        }
        assertEquals(JarvisRepository.MAX_ICON_CACHE_ROWS, repository.countIconLabels())
    }
}
