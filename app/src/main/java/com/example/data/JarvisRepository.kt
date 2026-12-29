package com.example.data

import com.example.core.safety.ActionSafetyGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class JarvisRepository(
    private val dao: JarvisDao,
    val preferences: JarvisPreferences
) {
    val auditLogs: Flow<List<AuditLogEntity>> = dao.observeAuditLogs()
    val macros: Flow<List<MacroEntity>> = dao.observeMacros()
    val contactAliases: Flow<List<ContactAliasEntity>> = dao.observeContactAliases()
    val blockedApps: Flow<List<BlockedAppEntity>> = dao.observeBlockedApps()

    suspend fun seedDefaultsIfEmpty() {
        val existingBlocked = dao.observeBlockedApps().first()
        if (existingBlocked.isEmpty()) {
            val defaults = listOf(
                BlockedAppEntity("com.google.android.apps.nbu.paisa.user", "Google Pay", true),
                BlockedAppEntity("com.phonepe.app", "PhonePe", true),
                BlockedAppEntity("net.one97.paytm", "Paytm", true),
                BlockedAppEntity("in.org.npci.upiapp", "BHIM UPI", true),
                BlockedAppEntity("com.sbi.lotusintouch", "YONO SBI", true),
                BlockedAppEntity("com.snapwork.hdfc", "HDFC Bank", true),
                BlockedAppEntity("com.icicibank.mobile", "iMobile ICICI", true)
            )
            defaults.forEach { dao.upsertBlockedApp(it) }
        }
        val existingMacros = dao.observeMacros().first()
        if (existingMacros.isEmpty()) {
            dao.insertMacro(MacroEntity(triggerPhrase = "Power Check", targetCommand = "Check battery", description = "Instant offline battery report"))
            dao.insertMacro(MacroEntity(triggerPhrase = "Bedside Quiet", targetCommand = "Mute volume", description = "Silences speaker immediately"))
            dao.insertMacro(MacroEntity(triggerPhrase = "Torch", targetCommand = "Turn flashlight on", description = "Offline room flashlight"))
        }
        val sevenDaysAgo = System.currentTimeMillis() - (7L * 86_400_000L)
        dao.pruneAuditLogsOlderThan(sevenDaysAgo)
    }

    suspend fun logAction(
        spokenCommand: String,
        appLabel: String,
        outcome: String,
        riskTier: String,
        routeLayer: String,
        latencyMs: Long,
        screenEpoch: Long,
        detail: String = ""
    ) {
        dao.insertAuditLog(
            AuditLogEntity(
                spokenCommand = spokenCommand,
                appLabel = appLabel,
                outcome = outcome,
                riskTier = riskTier,
                routeLayer = routeLayer,
                latencyMs = latencyMs,
                screenEpoch = screenEpoch,
                detail = detail
            )
        )
    }

    suspend fun clearLogs() = dao.clearAuditLogs()

    suspend fun saveMacro(triggerPhrase: String, targetCommand: String, description: String) {
        if (triggerPhrase.isBlank() || targetCommand.isBlank()) return
        dao.insertMacro(
            MacroEntity(
                triggerPhrase = triggerPhrase.trim(),
                targetCommand = targetCommand.trim(),
                description = description.trim().ifEmpty { "Custom voice macro" }
            )
        )
    }

    suspend fun deleteMacro(id: Long) = dao.deleteMacro(id)

    suspend fun saveAlias(alias: String, displayName: String, phoneNumber: String) {
        if (alias.isBlank() || displayName.isBlank() || phoneNumber.isBlank()) return
        dao.insertContactAlias(
            ContactAliasEntity(
                alias = alias.trim(),
                displayName = displayName.trim(),
                phoneNumber = phoneNumber.trim()
            )
        )
    }

    suspend fun deleteAlias(id: Long) = dao.deleteContactAlias(id)

    suspend fun setBlockedApp(app: BlockedAppEntity, isBlocked: Boolean) {
        dao.upsertBlockedApp(app.copy(isBlocked = isBlocked))
    }

    suspend fun findCachedIconLabel(cacheKey: String): IconLabelCacheEntity? {
        val normalized = cacheKey.trim()
        if (normalized.isEmpty()) return null
        return dao.findCachedIconLabel(normalized)
    }

    suspend fun saveCachedIconLabel(
        cacheKey: String,
        packageName: String,
        viewId: String,
        label: String,
        appVersionCode: Long = 0L
    ) {
        val normalizedKey = cacheKey.trim()
        val normalizedLabel = label.trim()
        if (normalizedKey.isEmpty() || normalizedLabel.isEmpty()) return
        dao.upsertIconLabel(
            IconLabelCacheEntity(
                cacheKey = normalizedKey,
                packageName = packageName.trim(),
                appVersionCode = appVersionCode,
                resourceId = viewId.trim(),
                semanticLabel = normalizedLabel
            )
        )
    }

    fun defaultBlockedPackages(): Set<String> = ActionSafetyGate.DEFAULT_BLOCKED_PACKAGES
}
