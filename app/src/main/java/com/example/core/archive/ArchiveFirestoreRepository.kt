package com.example.core.archive

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.example.R
import com.example.data.local.ArchiveJobEntity
import com.example.data.local.ArchivedChannelEntity
import com.example.data.local.ArchivedTrackEntity
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

enum class FirestoreOperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleArchiveFirestoreError(
    exception: Throwable,
    operationType: FirestoreOperationType,
    path: String?,
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

@Keep
@IgnoreExtraProperties
data class FirestoreArchiveChannel(
    val channelId: String = "",
    val channelName: String = "",
    val repositoryName: String = "",
    val repositoryUrl: String = "",
    val trackCount: Long = 0L,
    val lastSyncedAt: Timestamp? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreArchiveTrack(
    val videoId: String = "",
    val channelId: String = "",
    val channelName: String = "",
    val title: String = "",
    val originalUrl: String = "",
    val audioUrl: String = "",
    val thumbnailUrl: String? = null,
    val metadataUrl: String? = null,
    val durationSec: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val format: String = "m4a",
    val codec: String = "AAC-LC",
    val bitrateKbps: Long = 96L,
    val sha256Hash: String = "",
    val archiveStatus: String = "completed",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

/**
 * Firestore repository strictly using the provisioned named database
 * (R.string.firestore_database_id) and aligning 1:1 with firestore.rules.
 */
class ArchiveFirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id),
        ),
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Sign in with Google before syncing the Audio Archive.")

    suspend fun fetchChannelsPage(pageSize: Long = 50L): Result<List<ArchivedChannelEntity>> {
        val path = COLLECTION_CHANNELS
        return try {
            requireUserId()
            val snap = db.collection(COLLECTION_CHANNELS)
                .orderBy("channelName", Query.Direction.ASCENDING)
                .limit(pageSize)
                .get()
                .await()
            val now = System.currentTimeMillis()
            val list = snap.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                val cid = (data["channelId"] as? String)?.takeIf { it.isNotBlank() } ?: doc.id
                ArchivedChannelEntity(
                    channelId = cid,
                    channelName = (data["channelName"] as? String).orEmpty().ifBlank { cid },
                    repositoryName = (data["repositoryName"] as? String).orEmpty(),
                    repositoryUrl = (data["repositoryUrl"] as? String).orEmpty(),
                    trackCount = (data["trackCount"] as? Number)?.toInt() ?: 0,
                    lastSyncedAt = now,
                    updatedAt = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.toDate()?.time ?: now,
                )
            }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleArchiveFirestoreError(e, FirestoreOperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchCompletedTracksPage(
        updatedAfterMs: Long = 0L,
        pageSize: Long = 50L,
    ): Result<List<ArchivedTrackEntity>> {
        val path = COLLECTION_TRACKS
        return try {
            requireUserId()
            var query: Query = db.collection(COLLECTION_TRACKS)
                .whereEqualTo("archiveStatus", "completed")
            if (updatedAfterMs > 0L) {
                query = query.whereGreaterThan("updatedAt", Timestamp(java.util.Date(updatedAfterMs)))
            }
            val snap = query
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(pageSize)
                .get()
                .await()
            val now = System.currentTimeMillis()
            val list = snap.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                val vid = (data["videoId"] as? String)?.takeIf { it.isNotBlank() } ?: doc.id
                val audioUrl = (data["audioUrl"] as? String)?.takeIf { it.startsWith("https://") }
                    ?: return@mapNotNull null
                ArchivedTrackEntity(
                    videoId = vid,
                    channelId = (data["channelId"] as? String).orEmpty().ifBlank { "unknown" },
                    channelName = (data["channelName"] as? String).orEmpty().ifBlank { "Unknown Channel" },
                    title = (data["title"] as? String).orEmpty().ifBlank { vid },
                    originalUrl = (data["originalUrl"] as? String).orEmpty(),
                    audioUrl = audioUrl,
                    thumbnailUrl = (data["thumbnailUrl"] as? String)?.takeIf { it.startsWith("https://") },
                    metadataUrl = (data["metadataUrl"] as? String)?.takeIf { it.startsWith("https://") },
                    durationSec = (data["durationSec"] as? Number)?.toLong() ?: 0L,
                    fileSizeBytes = (data["fileSizeBytes"] as? Number)?.toLong() ?: 0L,
                    format = (data["format"] as? String).orEmpty().ifBlank { "m4a" },
                    codec = (data["codec"] as? String).orEmpty().ifBlank { "AAC-LC" },
                    bitrateKbps = (data["bitrateKbps"] as? Number)?.toInt() ?: 96,
                    sha256Hash = (data["sha256Hash"] as? String).orEmpty(),
                    archiveStatus = (data["archiveStatus"] as? String).orEmpty().ifBlank { "completed" },
                    isOnlineAvailable = true,
                    createdAt = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.toDate()?.time ?: now,
                    updatedAt = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.toDate()?.time ?: now,
                )
            }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleArchiveFirestoreError(e, FirestoreOperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun upsertUserArchiveJob(job: ArchiveJobEntity): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/archive_jobs/${job.videoId}"
        return try {
            val uid = requireUserId()
            val safeVideoId = job.videoId.take(64).replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val ref = db.collection("users").document(uid)
                .collection("archive_jobs").document(safeVideoId)
            docPath = ref.path
            val existing = ref.get().await()
            if (existing.exists()) {
                val updatePayload = mutableMapOf<String, Any?>(
                    "channelId" to job.channelId.take(128),
                    "channelName" to job.channelName.take(200),
                    "title" to job.title.take(300),
                    "state" to job.state,
                    "qualityPreset" to job.qualityPreset,
                    "publicAuthorized" to job.userAuthorizedPublic,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                job.originalUrl.takeIf { it.startsWith("https://") }?.let { updatePayload["originalUrl"] = it.take(1024) }
                job.repositoryName?.takeIf { it.isNotBlank() }?.let { updatePayload["repositoryName"] = it.take(120) }
                job.repositoryUrl?.takeIf { it.startsWith("https://") }?.let { updatePayload["repositoryUrl"] = it.take(1024) }
                job.audioUrl?.takeIf { it.startsWith("https://") }?.let { updatePayload["audioUrl"] = it.take(1024) }
                job.thumbnailUrl?.takeIf { it.startsWith("https://") }?.let { updatePayload["thumbnailUrl"] = it.take(1024) }
                job.metadataUrl?.takeIf { it.startsWith("https://") }?.let { updatePayload["metadataUrl"] = it.take(1024) }
                job.lastError?.takeIf { it.isNotBlank() }?.let { updatePayload["lastError"] = it.take(1000) }
                ref.update(updatePayload.filterValues { it != null }).await()
            } else {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "videoId" to safeVideoId,
                    "channelId" to job.channelId.take(128),
                    "channelName" to job.channelName.take(200),
                    "title" to job.title.take(300),
                    "state" to job.state,
                    "qualityPreset" to job.qualityPreset,
                    "publicAuthorized" to job.userAuthorizedPublic,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                job.originalUrl.takeIf { it.startsWith("https://") }?.let { createPayload["originalUrl"] = it.take(1024) }
                job.repositoryName?.takeIf { it.isNotBlank() }?.let { createPayload["repositoryName"] = it.take(120) }
                job.repositoryUrl?.takeIf { it.startsWith("https://") }?.let { createPayload["repositoryUrl"] = it.take(1024) }
                job.audioUrl?.takeIf { it.startsWith("https://") }?.let { createPayload["audioUrl"] = it.take(1024) }
                job.thumbnailUrl?.takeIf { it.startsWith("https://") }?.let { createPayload["thumbnailUrl"] = it.take(1024) }
                job.metadataUrl?.takeIf { it.startsWith("https://") }?.let { createPayload["metadataUrl"] = it.take(1024) }
                job.lastError?.takeIf { it.isNotBlank() }?.let { createPayload["lastError"] = it.take(1000) }
                ref.set(createPayload.filterValues { it != null }).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleArchiveFirestoreError(e, FirestoreOperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        const val COLLECTION_CHANNELS = "audio_archive_channels"
        const val COLLECTION_TRACKS = "audio_archive_tracks"
    }
}
