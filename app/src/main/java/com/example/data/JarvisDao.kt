package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface JarvisDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT 200")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(entry: AuditLogEntity)

    @Query("DELETE FROM audit_logs WHERE timestampMs < :cutoffMs")
    suspend fun pruneAuditLogsOlderThan(cutoffMs: Long)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAuditLogs()

    @Query("SELECT * FROM macros ORDER BY triggerPhrase ASC")
    fun observeMacros(): Flow<List<MacroEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMacro(macro: MacroEntity)

    @Query("DELETE FROM macros WHERE id = :id")
    suspend fun deleteMacro(id: Long)

    @Query("SELECT * FROM contact_aliases ORDER BY alias ASC")
    fun observeContactAliases(): Flow<List<ContactAliasEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContactAlias(alias: ContactAliasEntity)

    @Query("DELETE FROM contact_aliases WHERE id = :id")
    suspend fun deleteContactAlias(id: Long)

    @Query("SELECT * FROM blocked_apps ORDER BY displayName ASC")
    fun observeBlockedApps(): Flow<List<BlockedAppEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBlockedApp(app: BlockedAppEntity)

    @Query("SELECT * FROM icon_label_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun findCachedIconLabel(cacheKey: String): IconLabelCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIconLabel(entry: IconLabelCacheEntity)

    @Query("DELETE FROM icon_label_cache WHERE packageName = :packageName AND appVersionCode < :minVersionCode")
    suspend fun pruneOldIconLabelsForPackage(packageName: String, minVersionCode: Long)

    @Query(
        "DELETE FROM icon_label_cache WHERE cacheKey NOT IN " +
            "(SELECT cacheKey FROM icon_label_cache ORDER BY updatedAtMs DESC LIMIT :maxRows)"
    )
    suspend fun trimIconLabelCache(maxRows: Int)

    @Query("DELETE FROM icon_label_cache")
    suspend fun clearIconLabelCache()

    @Query("SELECT COUNT(*) FROM icon_label_cache")
    suspend fun countIconLabels(): Int
}
