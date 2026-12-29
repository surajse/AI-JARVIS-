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
}
