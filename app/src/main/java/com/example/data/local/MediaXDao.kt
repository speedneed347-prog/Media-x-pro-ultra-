package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaXDao {
    @Query("SELECT * FROM diagnostic_reports ORDER BY isResolved ASC, timestamp DESC")
    fun observeDiagnosticReports(): Flow<List<DiagnosticReportEntity>>

    @Query("SELECT * FROM diagnostic_reports WHERE isResolved = 0")
    suspend fun getActiveDiagnosticReports(): List<DiagnosticReportEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReports(reports: List<DiagnosticReportEntity>)

    @Query("DELETE FROM diagnostic_reports")
    suspend fun clearReports()

    @Query("UPDATE diagnostic_reports SET isResolved = 1 WHERE componentId = :componentId AND repairability IN ('AUTO_REPAIRABLE', 'CONFIRMATION_REQUIRED')")
    suspend fun markComponentReportsResolved(componentId: String)

    @Query("SELECT * FROM repair_history ORDER BY timestamp DESC")
    fun observeRepairHistory(): Flow<List<RepairHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: RepairHistoryEntity)

    @Query("DELETE FROM repair_history")
    suspend fun clearHistory()

    @Query("SELECT * FROM engine_snapshots ORDER BY componentId ASC, isActive DESC")
    fun observeSnapshots(): Flow<List<EngineSnapshotEntity>>

    @Query("SELECT * FROM engine_snapshots WHERE componentId = :componentId")
    suspend fun getSnapshotsForComponent(componentId: String): List<EngineSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshot(snapshot: EngineSnapshotEntity)

    @Query("DELETE FROM engine_snapshots WHERE componentId = :componentId")
    suspend fun deleteSnapshotsForComponent(componentId: String)

    @Query("SELECT * FROM download_jobs ORDER BY updatedAt DESC")
    fun observeDownloadJobs(): Flow<List<DownloadJobEntity>>

    @Query("SELECT * FROM download_jobs WHERE requiredEngineId = :engineId AND status = 'FAILED_AWAITING_REPAIR'")
    suspend fun getJobsWaitingForEngine(engineId: String): List<DownloadJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJobs(jobs: List<DownloadJobEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: DownloadJobEntity)

    @Query("SELECT * FROM downloaded_media ORDER BY downloadedAt DESC")
    fun observeDownloadedMedia(): Flow<List<DownloadedMediaEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownloadedMedia(item: DownloadedMediaEntity)

    @Query("UPDATE downloaded_media SET exportedToPublic = 1 WHERE id = :id")
    suspend fun markMediaExported(id: String)

    @Query("DELETE FROM downloaded_media WHERE id = :id")
    suspend fun deleteDownloadedMedia(id: String)
}
