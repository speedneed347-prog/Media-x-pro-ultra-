package com.example.core.archive

import android.util.Base64
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class EnsureRepoResponse(
    val owner: String,
    val repositoryName: String,
    val repositoryUrl: String,
    val defaultBranch: String,
    val created: Boolean,
)

data class UploadAssetResponse(
    val path: String,
    val rawUrl: String,
    val sha: String,
)

data class UpdateIndexResponse(
    val libraryJsonUrl: String,
    val trackCount: Int,
)

/**
 * Authenticated HTTP client communicating strictly with the trusted server-side
 * Audio Archive backend API (Firebase Cloud Functions).
 *
 * SECURITY:
 * - Zero GitHub tokens are ever stored or sent from the Android app.
 * - Every mutating request includes the signed-in user's Firebase Auth ID token.
 * - Never logs bearer tokens or raw response secrets.
 */
class ArchiveBackendClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun healthCheck(baseUrl: String): ArchiveBackendResult<String> = withContext(Dispatchers.IO) {
        if (!AudioArchiveSettings.isValidHttpsBackendUrl(baseUrl)) {
            return@withContext ArchiveBackendResult.Error(null, "Configure a valid HTTPS backend URL first.", retryable = false)
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trim().trimEnd('/')}/health")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    ArchiveBackendResult.Success("Backend reachable (HTTP ${resp.code})")
                } else {
                    ArchiveBackendResult.Error(resp.code, "Backend returned HTTP ${resp.code}", retryable = resp.code >= 500)
                }
            }
        }.getOrElse { e ->
            ArchiveBackendResult.Error(null, e.message ?: "Unable to reach archive backend.", retryable = true)
        }
    }

    suspend fun ensureRepository(
        baseUrl: String,
        channelId: String,
        channelName: String,
        suggestedRepoName: String,
        userAuthorizedPublic: Boolean,
    ): ArchiveBackendResult<EnsureRepoResponse> {
        val body = JSONObject().apply {
            put("channelId", channelId)
            put("channelName", channelName)
            put("suggestedRepoName", suggestedRepoName)
            put("userAuthorizedPublic", userAuthorizedPublic)
        }
        return postAuthed(baseUrl, "/ensureRepository", body) { json ->
            EnsureRepoResponse(
                owner = json.getString("owner"),
                repositoryName = json.getString("repositoryName"),
                repositoryUrl = json.getString("repositoryUrl"),
                defaultBranch = json.optString("defaultBranch", "main"),
                created = json.optBoolean("created", false),
            )
        }
    }

    suspend fun uploadAssetFile(
        baseUrl: String,
        repositoryName: String,
        relativePath: String,
        file: File,
        contentType: String,
        commitMessage: String,
        userAuthorizedPublic: Boolean,
    ): ArchiveBackendResult<UploadAssetResponse> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) {
            return@withContext ArchiveBackendResult.Error(null, "Local file missing or empty: ${file.name}", retryable = false)
        }
        if (file.length() > MAX_GITHUB_CONTENTS_BYTES) {
            return@withContext ArchiveBackendResult.Error(
                httpCode = null,
                message = "File exceeds safe GitHub Contents API upload limit (${file.length() / (1024 * 1024)} MB > 45 MB). Local audio is preserved.",
                retryable = false,
            )
        }
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val body = JSONObject().apply {
            put("repositoryName", repositoryName)
            put("relativePath", relativePath)
            put("contentBase64", b64)
            put("contentType", contentType)
            put("commitMessage", commitMessage)
            put("userAuthorizedPublic", userAuthorizedPublic)
        }
        postAuthed(baseUrl, "/uploadAsset", body) { json ->
            UploadAssetResponse(
                path = json.optString("path", relativePath),
                rawUrl = json.getString("rawUrl"),
                sha = json.optString("sha", ""),
            )
        }
    }

    suspend fun uploadTextAsset(
        baseUrl: String,
        repositoryName: String,
        relativePath: String,
        textContent: String,
        contentType: String,
        commitMessage: String,
        userAuthorizedPublic: Boolean,
    ): ArchiveBackendResult<UploadAssetResponse> {
        val b64 = Base64.encodeToString(textContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = JSONObject().apply {
            put("repositoryName", repositoryName)
            put("relativePath", relativePath)
            put("contentBase64", b64)
            put("contentType", contentType)
            put("commitMessage", commitMessage)
            put("userAuthorizedPublic", userAuthorizedPublic)
        }
        return postAuthed(baseUrl, "/uploadAsset", body) { json ->
            UploadAssetResponse(
                path = json.optString("path", relativePath),
                rawUrl = json.getString("rawUrl"),
                sha = json.optString("sha", ""),
            )
        }
    }

    suspend fun finalizeTrackAndIndex(
        baseUrl: String,
        repositoryName: String,
        repositoryUrl: String,
        channelId: String,
        channelName: String,
        videoId: String,
        title: String,
        originalUrl: String,
        audioRelPath: String,
        audioUrl: String,
        thumbnailRelPath: String?,
        thumbnailUrl: String?,
        metadataRelPath: String,
        metadataUrl: String,
        durationSec: Long,
        fileSizeBytes: Long,
        format: String,
        codec: String,
        bitrateKbps: Int,
        sha256Hash: String,
        userAuthorizedPublic: Boolean,
    ): ArchiveBackendResult<UpdateIndexResponse> {
        val body = JSONObject().apply {
            put("repositoryName", repositoryName)
            put("repositoryUrl", repositoryUrl)
            put("channelId", channelId)
            put("channelName", channelName)
            put("videoId", videoId)
            put("title", title)
            put("originalUrl", originalUrl)
            put("audioFile", audioRelPath)
            put("audioUrl", audioUrl)
            if (!thumbnailRelPath.isNullOrBlank()) put("thumbnail", thumbnailRelPath)
            if (!thumbnailUrl.isNullOrBlank()) put("thumbnailUrl", thumbnailUrl)
            put("metadataFile", metadataRelPath)
            put("metadataUrl", metadataUrl)
            put("durationSec", durationSec)
            put("fileSizeBytes", fileSizeBytes)
            put("format", format)
            put("codec", codec)
            put("bitrateKbps", bitrateKbps)
            put("sha256Hash", sha256Hash)
            put("userAuthorizedPublic", userAuthorizedPublic)
        }
        return postAuthed(baseUrl, "/updateIndex", body) { json ->
            UpdateIndexResponse(
                libraryJsonUrl = json.optString("libraryJsonUrl", ""),
                trackCount = json.optInt("trackCount", 1),
            )
        }
    }

    private suspend fun <T> postAuthed(
        baseUrl: String,
        endpoint: String,
        payload: JSONObject,
        parser: (JSONObject) -> T,
    ): ArchiveBackendResult<T> = withContext(Dispatchers.IO) {
        if (!AudioArchiveSettings.isValidHttpsBackendUrl(baseUrl)) {
            return@withContext ArchiveBackendResult.Error(
                httpCode = null,
                message = "Archive backend HTTPS URL is not configured in Audio Archive Settings.",
                retryable = false,
            )
        }
        val user = Firebase.auth.currentUser
            ?: return@withContext ArchiveBackendResult.Error(
                httpCode = 401,
                message = "Sign in with Google to use the Audio Archive backend.",
                retryable = false,
            )
        val idToken = runCatching { user.getIdToken(false).await().token }.getOrNull()
            ?: return@withContext ArchiveBackendResult.Error(
                httpCode = 401,
                message = "Could not obtain Firebase authentication token.",
                retryable = true,
            )

        val targetUrl = "${baseUrl.trim().trimEnd('/')}$endpoint"
        val req = Request.Builder()
            .url(targetUrl)
            .addHeader("Authorization", "Bearer $idToken")
            .addHeader("Accept", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val json = runCatching { if (rawBody.isNotBlank()) JSONObject(rawBody) else JSONObject() }
                    .getOrElse { JSONObject() }
                val errMsg = json.optString("error").takeIf { it.isNotBlank() }
                    ?: "Backend request failed (HTTP ${resp.code})"
                when {
                    resp.isSuccessful -> ArchiveBackendResult.Success(parser(json))
                    resp.code == 429 -> {
                        val retryAfter = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(10L, 3600L) ?: 60L
                        ArchiveBackendResult.RateLimited(retryAfter, errMsg)
                    }
                    resp.code == 409 -> ArchiveBackendResult.Conflict(errMsg)
                    resp.code in 500..599 -> ArchiveBackendResult.Error(resp.code, errMsg, retryable = true)
                    else -> ArchiveBackendResult.Error(resp.code, errMsg, retryable = false)
                }
            }
        }.getOrElse { e ->
            ArchiveBackendResult.Error(null, e.message ?: "Network error contacting archive backend.", retryable = true)
        }
    }

    companion object {
        // Safe ceiling well below GitHub Contents API limits to preserve memory & reliability.
        const val MAX_GITHUB_CONTENTS_BYTES: Long = 45L * 1024L * 1024L
    }
}
