package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.core.archive.ArchiveAudioProcessor
import com.example.core.archive.ArchiveAuthManager
import com.example.core.archive.ArchiveBackendClient
import com.example.core.archive.ArchiveBackendResult
import com.example.core.archive.ArchiveScheduler
import com.example.core.archive.ArchiveState
import com.example.core.archive.AudioArchiveSettings
import com.example.core.archive.AudioArchiveSettingsStore
import com.example.core.archive.OfflineAudioDownloader
import com.example.core.archive.workers.OfflineAudioDownloadWorker
import com.example.core.player.PlayerMediaRequest
import com.example.data.local.ArchiveJobEntity
import com.example.data.local.ArchiveSyncEntity
import com.example.data.local.ArchivedChannelEntity
import com.example.data.local.ArchivedTrackEntity
import com.example.data.local.MediaXDatabase
import com.example.data.local.OfflineTrackEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ArchiveLibraryTab(val label: String) {
    ALL("All Songs"),
    ONLINE("Online"),
    DOWNLOADED("Downloaded"),
    CHANNELS("Channels"),
}

data class ArchiveTrackItemUi(
    val track: ArchivedTrackEntity,
    val offline: OfflineTrackEntity?,
    val downloadProgressPercent: Int?,
) {
    val isOfflineAvailable: Boolean
        get() = offline != null && File(offline.localFilePath).exists()
}

data class AudioArchiveUiState(
    val settings: AudioArchiveSettings = AudioArchiveSettings(),
    val signedInUserEmail: String? = null,
    val signedInUserUid: String? = null,
    val isSyncing: Boolean = false,
    val isCheckingBackend: Boolean = false,
    val backendStatusText: String? = null,
    val isAuthBusy: Boolean = false,
    val showPublicConsentDialog: Boolean = false,
    val offlineStorageBytes: Long = 0L,
    val stagingStorageBytes: Long = 0L,
    val statusBanner: String? = null,
    val statusIsError: Boolean = false,
    val searchQuery: String = "",
    val activeTab: ArchiveLibraryTab = ArchiveLibraryTab.ALL,
    val selectedChannelId: String? = null,
    val visibleLimit: Int = 30,
)

class AudioArchiveViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = MediaXDatabase.getInstance(application).archiveDao()
    private val settingsStore = AudioArchiveSettingsStore(application)
    private val offlineDownloader = OfflineAudioDownloader(application)
    private val audioProcessor = ArchiveAudioProcessor(application)
    private val backendClient = ArchiveBackendClient()
    private val auth = Firebase.auth

    private val _uiState = MutableStateFlow(
        AudioArchiveUiState(
            settings = settingsStore.read(),
            signedInUserEmail = auth.currentUser?.email,
            signedInUserUid = auth.currentUser?.uid,
        ),
    )
    val uiState: StateFlow<AudioArchiveUiState> = _uiState.asStateFlow()

    private val _downloadProgressMap = MutableStateFlow<Map<String, Int>>(emptyMap())

    val channels: StateFlow<List<ArchivedChannelEntity>> = dao.observeChannels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val jobs: StateFlow<List<ArchiveJobEntity>> = dao.observeJobs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val syncState: StateFlow<ArchiveSyncEntity?> = dao.observeSyncState()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val libraryTracks: StateFlow<List<ArchiveTrackItemUi>> = combine(
        dao.observeTracks(),
        dao.observeOfflineTracks(),
        _downloadProgressMap,
    ) { tracks, offlines, progress ->
        val offlineById = offlines.associateBy { it.videoId }
        tracks.map { track ->
            ArchiveTrackItemUi(
                track = track,
                offline = offlineById[track.videoId],
                downloadProgressPercent = progress[track.videoId],
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        _uiState.update {
            it.copy(
                signedInUserEmail = user?.email,
                signedInUserUid = user?.uid,
            )
        }
    }

    init {
        auth.addAuthStateListener(authListener)
        val settings = _uiState.value.settings
        ArchiveScheduler.schedulePeriodicLibrarySync(application, settings.enabled && settings.autoLibrarySync)
        refreshStorageInfo()
        observeOfflineWorkProgress()
    }

    override fun onCleared() {
        auth.removeAuthStateListener(authListener)
        super.onCleared()
    }

    private fun observeOfflineWorkProgress() {
        viewModelScope.launch {
            val wm = WorkManager.getInstance(getApplication())
            wm.getWorkInfosByTagFlow("offline_audio_dl").collect { infos ->
                infos.forEach { trackDownloadProgress(it) }
            }
        }
    }

    fun refreshStorageInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            val offlineBytes = offlineDownloader.offlineStorageBytes()
            val stagingBytes = audioProcessor.stagingSizeBytes()
            _uiState.update {
                it.copy(
                    offlineStorageBytes = offlineBytes,
                    stagingStorageBytes = stagingBytes,
                )
            }
        }
    }

    fun requestEnableArchive() {
        val current = _uiState.value.settings
        if (!current.publicConsentAccepted) {
            _uiState.update { it.copy(showPublicConsentDialog = true) }
        } else {
            updateSettings { it.copy(enabled = true) }
        }
    }

    fun acceptPublicConsentAndEnable() {
        updateSettings {
            it.copy(
                enabled = true,
                publicConsentAccepted = true,
                publicConsentAcceptedAtMs = System.currentTimeMillis(),
            )
        }
        _uiState.update {
            it.copy(
                showPublicConsentDialog = false,
                statusBanner = "MediaX Audio Archive enabled for authorized public content.",
                statusIsError = false,
            )
        }
    }

    fun dismissPublicConsentDialog() {
        _uiState.update { it.copy(showPublicConsentDialog = false) }
    }

    fun updateSettings(transform: (AudioArchiveSettings) -> AudioArchiveSettings) {
        val updated = transform(_uiState.value.settings)
        settingsStore.write(updated)
        val persisted = settingsStore.read()
        _uiState.update { it.copy(settings = persisted) }
        ArchiveScheduler.schedulePeriodicLibrarySync(
            getApplication(),
            persisted.enabled && persisted.autoLibrarySync,
        )
    }

    fun checkBackendHealth() {
        val url = _uiState.value.settings.backendBaseUrl
        if (url.isBlank()) {
            _uiState.update {
                it.copy(backendStatusText = "Enter your deployed HTTPS Cloud Functions URL first.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingBackend = true, backendStatusText = "Checking backend…") }
            val result = backendClient.healthCheck(url)
            _uiState.update {
                it.copy(
                    isCheckingBackend = false,
                    backendStatusText = when (result) {
                        is ArchiveBackendResult.Success -> result.data
                        is ArchiveBackendResult.RateLimited -> result.message
                        is ArchiveBackendResult.Conflict -> result.message
                        is ArchiveBackendResult.Error -> result.message
                    },
                )
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        _uiState.update { it.copy(isAuthBusy = true) }
        ArchiveAuthManager.signInWithGoogle(
            context = context,
            scope = viewModelScope,
            onAuthSuccess = {
                _uiState.update {
                    it.copy(
                        isAuthBusy = false,
                        signedInUserEmail = auth.currentUser?.email,
                        signedInUserUid = auth.currentUser?.uid,
                        statusBanner = "Signed in as ${auth.currentUser?.email ?: "Google User"}.",
                        statusIsError = false,
                    )
                }
                syncLibraryNow(forceFull = true)
            },
            onAuthError = { msg ->
                _uiState.update {
                    it.copy(isAuthBusy = false, statusBanner = msg, statusIsError = true)
                }
            },
            onAuthCancelled = {
                _uiState.update { it.copy(isAuthBusy = false) }
            },
        )
    }

    fun signOut(context: Context) {
        _uiState.update { it.copy(isAuthBusy = true) }
        ArchiveAuthManager.signOut(context, viewModelScope) {
            _uiState.update {
                it.copy(
                    isAuthBusy = false,
                    signedInUserEmail = null,
                    signedInUserUid = null,
                    statusBanner = "Signed out. Offline downloaded audio remains available.",
                    statusIsError = false,
                )
            }
        }
    }

    fun syncLibraryNow(forceFull: Boolean = false) {
        if (auth.currentUser == null) {
            _uiState.update {
                it.copy(
                    statusBanner = "Sign in with Google to sync the cloud Audio Archive.",
                    statusIsError = false,
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true) }
            ArchiveScheduler.triggerImmediateLibrarySync(getApplication(), forceFull = forceFull)
            refreshStorageInfo()
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    statusBanner = "Library sync queued.",
                    statusIsError = false,
                )
            }
        }
    }

    fun downloadTrackForOffline(item: ArchiveTrackItemUi) {
        val videoId = item.track.videoId
        if (item.isOfflineAvailable) {
            _uiState.update {
                it.copy(statusBanner = "${item.track.title} is already downloaded offline.", statusIsError = false)
            }
            return
        }
        viewModelScope.launch {
            _downloadProgressMap.update { it + (videoId to 0) }
            val result = offlineDownloader.download(
                channelId = item.track.channelId,
                videoId = videoId,
                audioUrl = item.track.audioUrl,
                expectedSizeBytes = item.track.fileSizeBytes,
                expectedSha256 = item.track.sha256Hash.takeIf { it.isNotBlank() },
                ext = item.track.format.ifBlank { "m4a" },
                onProgress = { downloaded, total ->
                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                    _downloadProgressMap.update { it + (videoId to pct) }
                },
            )
            _downloadProgressMap.update { it - videoId }
            result.fold(
                onSuccess = { out ->
                    dao.upsertOfflineTrack(
                        OfflineTrackEntity(
                            videoId = videoId,
                            channelId = item.track.channelId,
                            localFilePath = out.file.absolutePath,
                            sizeBytes = out.sizeBytes,
                            sha256Hash = out.sha256Hex,
                            downloadedAt = System.currentTimeMillis(),
                            verified = true,
                        ),
                    )
                    refreshStorageInfo()
                    _uiState.update {
                        it.copy(statusBanner = "Downloaded for offline playback: ${item.track.title}", statusIsError = false)
                    }
                },
                onFailure = { err ->
                    // Schedule resilient WorkManager retry on transient network drop
                    ArchiveScheduler.enqueueOfflineDownload(
                        getApplication(),
                        videoId,
                        _uiState.value.settings.wifiOnlyOfflineDownload,
                    )
                    _uiState.update {
                        it.copy(
                            statusBanner = "Download interrupted (${err.message ?: "error"}). Queued for automatic retry.",
                            statusIsError = true,
                        )
                    }
                },
            )
        }
    }

    fun deleteOfflineCopy(item: ArchiveTrackItemUi) {
        val offline = item.offline ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                offlineDownloader.deleteOfflineFile(offline.localFilePath)
                dao.deleteOfflineTrack(item.track.videoId)
            }
            refreshStorageInfo()
            _uiState.update {
                it.copy(statusBanner = "Removed offline file for ${item.track.title}. Cloud entry preserved.", statusIsError = false)
            }
        }
    }

    fun retryJob(videoId: String) {
        viewModelScope.launch {
            val job = dao.getJob(videoId) ?: return@launch
            dao.upsertJob(job.copy(state = ArchiveState.PENDING.name, lastError = null, updatedAt = System.currentTimeMillis()))
            ArchiveScheduler.retryJob(getApplication(), videoId)
            _uiState.update { it.copy(statusBanner = "Retrying archive job for ${job.title}.", statusIsError = false) }
        }
    }

    fun retryAllFailedJobs() {
        viewModelScope.launch {
            val count = ArchiveScheduler.retryAllFailedJobs(getApplication())
            _uiState.update {
                it.copy(
                    statusBanner = if (count > 0) "Retrying $count pending/failed archive job(s)." else "No failed archive jobs to retry.",
                    statusIsError = false,
                )
            }
        }
    }

    fun cancelJob(videoId: String) {
        viewModelScope.launch {
            ArchiveScheduler.cancelArchiveJob(getApplication(), videoId)
            val job = dao.getJob(videoId) ?: return@launch
            dao.upsertJob(job.copy(state = ArchiveState.CANCELLED.name, updatedAt = System.currentTimeMillis()))
            _uiState.update { it.copy(statusBanner = "Cancelled archive job for ${job.title}.", statusIsError = false) }
        }
    }

    fun buildPlayerRequest(item: ArchiveTrackItemUi): PlayerMediaRequest {
        val localFile = item.offline?.let { File(it.localFilePath) }?.takeIf { it.exists() }
        return if (localFile != null) {
            PlayerMediaRequest(
                id = "archive_${item.track.videoId}",
                title = item.track.title,
                uri = Uri.fromFile(localFile),
                subtitle = "${item.track.channelName} · Offline",
                artworkUrl = item.track.thumbnailUrl,
                isLocalFile = true,
                isAudioOnlySource = true,
            )
        } else {
            PlayerMediaRequest(
                id = "archive_${item.track.videoId}",
                title = item.track.title,
                uri = Uri.parse(item.track.audioUrl),
                subtitle = "${item.track.channelName} · Cloud Archive",
                artworkUrl = item.track.thumbnailUrl,
                isLocalFile = false,
                isAudioOnlySource = true,
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, visibleLimit = 30) }
    }

    fun selectTab(tab: ArchiveLibraryTab) {
        _uiState.update { it.copy(activeTab = tab, selectedChannelId = null, visibleLimit = 30) }
    }

    fun selectChannel(channelId: String?) {
        _uiState.update { it.copy(selectedChannelId = channelId, visibleLimit = 30) }
    }

    fun loadMore() {
        _uiState.update { it.copy(visibleLimit = it.visibleLimit + 30) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun trackDownloadProgress(workInfo: WorkInfo) {
        val vid = workInfo.progress.getString(OfflineAudioDownloadWorker.KEY_VIDEO_ID) ?: return
        val pct = workInfo.progress.getInt(OfflineAudioDownloadWorker.KEY_PROGRESS_PERCENT, -1)
        if (workInfo.state == WorkInfo.State.RUNNING && pct >= 0) {
            _downloadProgressMap.update { it + (vid to pct) }
        } else if (workInfo.state.isFinished) {
            _downloadProgressMap.update { it - vid }
        }
    }
}
