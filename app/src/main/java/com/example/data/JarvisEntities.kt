package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val spokenCommand: String,
    val appLabel: String,
    val outcome: String,
    val riskTier: String,
    val routeLayer: String,
    val latencyMs: Long,
    val screenEpoch: Long,
    val detail: String = ""
)

@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val triggerPhrase: String,
    val targetCommand: String,
    val description: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "contact_aliases")
data class ContactAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val alias: String,
    val displayName: String,
    val phoneNumber: String
)

@Entity(tableName = "icon_label_cache")
data class IconLabelCacheEntity(
    @PrimaryKey val cacheKey: String,
    val packageName: String,
    val appVersionCode: Long,
    val resourceId: String,
    val semanticLabel: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "blocked_apps")
data class BlockedAppEntity(
    @PrimaryKey val packageName: String,
    val displayName: String,
    val isBlocked: Boolean = true
)
