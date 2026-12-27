package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "diagnostic_reports")
data class DiagnosticReportEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val componentId: String,
    val componentName: String,
    val category: String,
    val severity: String,
    val issueTitle: String,
    val technicalDetail: String,
    val rootCause: String,
    val recommendedFix: String,
    val repairability: String,
    val isResolved: Boolean,
    val linkedJobId: String? = null,
)

@Entity(tableName = "repair_history")
data class RepairHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val componentId: String,
    val componentName: String,
    val actionType: String,
    val fromVersion: String?,
    val toVersion: String?,
    val deliverySource: String,
    val sha256Verified: Boolean,
    val signatureVerified: Boolean,
    val smokeTestPassed: Boolean,
    val vaultPreserved: Boolean,
    val retryStatus: String?,
    val outcome: String,
    val details: String,
)

@Entity(tableName = "engine_snapshots")
data class EngineSnapshotEntity(
    @PrimaryKey val snapshotKey: String,
    val componentId: String,
    val version: String,
    val installPath: String,
    val sha256Hash: String,
    val signatureB64: String,
    val abi: String,
    val installedAt: Long,
    val isActive: Boolean,
    val isPrevious: Boolean,
)

@Entity(tableName = "download_jobs")
data class DownloadJobEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceUrl: String,
    val requiredEngineId: String,
    val status: String,
    val lastError: String?,
    val attemptCount: Int,
    val updatedAt: Long,
)

@Entity(tableName = "downloaded_media")
data class DownloadedMediaEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceUrl: String,
    val resolution: String,
    val formatLabel: String,
    val container: String,
    val filePath: String,
    val sizeBytes: Long,
    val sha256Hash: String,
    val thumbnailUrl: String?,
    val exportedToPublic: Boolean,
    val downloadedAt: Long,
)
