package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.archive.ArchiveState
import com.example.data.local.ArchiveJobEntity
import com.example.data.local.ArchiveSyncEntity
import com.example.data.local.ArchivedChannelEntity
import com.example.ui.viewmodel.ArchiveLibraryTab
import com.example.ui.viewmodel.ArchiveTrackItemUi
import com.example.ui.viewmodel.AudioArchiveUiState
import com.example.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioArchiveLibraryScreen(
    uiState: AudioArchiveUiState,
    tracks: List<ArchiveTrackItemUi>,
    channels: List<ArchivedChannelEntity>,
    jobs: List<ArchiveJobEntity>,
    syncState: ArchiveSyncEntity?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectTab: (ArchiveLibraryTab) -> Unit,
    onSelectChannel: (String?) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onSignInWithGoogle: () -> Unit,
    onPlayTrack: (ArchiveTrackItemUi, List<ArchiveTrackItemUi>) -> Unit,
    onDownloadOffline: (ArchiveTrackItemUi) -> Unit,
    onDeleteOffline: (ArchiveTrackItemUi) -> Unit,
    onRetryJob: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    BackHandler {
        if (uiState.selectedChannelId != null) {
            onSelectChannel(null)
        } else {
            onBack()
        }
    }

    val filteredTracks = remember(tracks, uiState.activeTab, uiState.searchQuery, uiState.selectedChannelId) {
        val q = uiState.searchQuery.trim().lowercase()
        tracks.filter { item ->
            val matchesChannel = uiState.selectedChannelId == null || item.track.channelId == uiState.selectedChannelId
            val matchesTab = when (uiState.activeTab) {
                ArchiveLibraryTab.ALL -> true
                ArchiveLibraryTab.ONLINE -> item.track.isOnlineAvailable
                ArchiveLibraryTab.DOWNLOADED -> item.isOfflineAvailable
                ArchiveLibraryTab.CHANNELS -> true
            }
            val matchesSearch = q.isEmpty() ||
                item.track.title.lowercase().contains(q) ||
                item.track.channelName.lowercase().contains(q) ||
                item.track.videoId.lowercase().contains(q)
            matchesChannel && matchesTab && matchesSearch
        }
    }
    val visibleTracks = filteredTracks.take(uiState.visibleLimit)
    val activeJobs = jobs.filter { it.state != ArchiveState.COMPLETED.name && it.state != ArchiveState.CANCELLED.name }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            TopAppBar(
                title = {
                    val selectedChannel = channels.firstOrNull { it.channelId == uiState.selectedChannelId }
                    Text(
                        text = selectedChannel?.channelName ?: "Audio Archive",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (uiState.selectedChannelId != null) onSelectChannel(null) else onBack()
                        },
                        modifier = Modifier.testTag("archive_library_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("archive_library_sync_button"),
                    ) {
                        if (uiState.isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Sync archive library")
                        }
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("archive_library_settings_button"),
                    ) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Audio Archive settings")
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isSyncing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Google Sign-In prompt when unauthenticated (never blocks offline playback)
                if (uiState.signedInUserUid == null) {
                    item(key = "auth_card") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Connect Cloud Library",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = "Sign in with Google to sync your Firestore Audio Archive catalogue and enable automatic uploads. Downloaded offline tracks remain playable anytime.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                )
                                Button(
                                    onClick = onSignInWithGoogle,
                                    enabled = !uiState.isAuthBusy,
                                    modifier = Modifier.testTag("archive_google_signin_button"),
                                ) {
                                    Text(if (uiState.isAuthBusy) "Signing in…" else "Sign in with Google")
                                }
                            }
                        }
                    }
                }

                // Active / failed archive jobs panel
                if (activeJobs.isNotEmpty()) {
                    item(key = "active_jobs") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Archive Queue (${activeJobs.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            activeJobs.take(5).forEach { job ->
                                ArchiveJobStatusCard(
                                    job = job,
                                    onRetry = { onRetryJob(job.videoId) },
                                    onCancel = { onCancelJob(job.videoId) },
                                )
                            }
                        }
                    }
                }

                // Search bar
                item(key = "search_bar") {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text("Search title, channel, or video ID") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { onSearchQueryChange("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("archive_search_input"),
                    )
                }

                // Filter tabs
                item(key = "filter_tabs") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ArchiveLibraryTab.entries) { tab ->
                            FilterChip(
                                selected = uiState.activeTab == tab,
                                onClick = { onSelectTab(tab) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("archive_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }

                // Last sync caption
                if (syncState != null && syncState.lastSyncedAt > 0L) {
                    item(key = "sync_meta") {
                        val err = syncState.lastError
                        Text(
                            text = if (!err.isNullOrBlank()) {
                                "Sync warning: $err"
                            } else {
                                "Synced • ${tracks.size} track(s) • ${channels.size} channel(s)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (!err.isNullOrBlank()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                // Channels tab view
                if (uiState.activeTab == ArchiveLibraryTab.CHANNELS && uiState.selectedChannelId == null) {
                    if (channels.isEmpty()) {
                        item(key = "empty_channels") {
                            ArchiveEmptyState(
                                title = "No archived channels yet",
                                subtitle = "Once a YouTube audio archive completes or syncs from Firestore, channels will appear here.",
                            )
                        }
                    } else {
                        items(channels, key = { "ch_${it.channelId}" }) { channel ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectChannel(channel.channelId) }
                                    .testTag("archive_channel_card_${channel.channelId}"),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Outlined.LibraryMusic,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = channel.channelName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${channel.repositoryName} • ${channel.trackCount} track(s)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (filteredTracks.isEmpty()) {
                        item(key = "empty_tracks") {
                            ArchiveEmptyState(
                                title = if (uiState.activeTab == ArchiveLibraryTab.DOWNLOADED) {
                                    "No offline tracks downloaded"
                                } else {
                                    "No archived audio tracks yet"
                                },
                                subtitle = if (uiState.activeTab == ArchiveLibraryTab.DOWNLOADED) {
                                    "Tap the Download button on any cloud track to save it for offline playback."
                                } else {
                                    "Enable Audio Archive in Settings and download an authorized YouTube video to build your cloud music library."
                                },
                            )
                        }
                    } else {
                        items(visibleTracks, key = { it.track.videoId }) { item ->
                            ArchiveTrackCard(
                                item = item,
                                onPlay = { onPlayTrack(item, filteredTracks) },
                                onDownload = { onDownloadOffline(item) },
                                onDeleteOffline = { onDeleteOffline(item) },
                            )
                        }
                        if (filteredTracks.size > visibleTracks.size) {
                            item(key = "load_more") {
                                OutlinedButton(
                                    onClick = onLoadMore,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("archive_load_more_button"),
                                ) {
                                    Text("Load more (${filteredTracks.size - visibleTracks.size} remaining)")
                                }
                            }
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ArchiveJobStatusCard(
    job: ArchiveJobEntity,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    val stateEnum = ArchiveState.fromName(job.state)
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${stateEnum.label} • ${job.channelName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (stateEnum == ArchiveState.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                if (stateEnum == ArchiveState.FAILED || stateEnum == ArchiveState.WAITING_FOR_NETWORK) {
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
                IconButton(onClick = onCancel) {
                    Icon(Icons.Outlined.Close, contentDescription = "Cancel archive job")
                }
            }
            if (!job.lastError.isNullOrBlank()) {
                Text(
                    text = job.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (stateEnum != ArchiveState.FAILED && stateEnum != ArchiveState.WAITING_FOR_NETWORK) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ArchiveTrackCard(
    item: ArchiveTrackItemUi,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDeleteOffline: () -> Unit,
) {
    val track = item.track
    val isOffline = item.isOfflineAvailable
    val progress = item.downloadProgressPercent
    val durationLabel = if (track.durationSec > 0L) Formatters.duration(track.durationSec * 1000L) else "—"
    val sizeLabel = if (track.fileSizeBytes > 0L) Formatters.bytes(track.fileSizeBytes) else "—"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .testTag("archive_track_card_${track.videoId}"),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!track.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = track.thumbnailUrl,
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            Icons.Outlined.LibraryMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "$durationLabel • $sizeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isOffline) Icons.Filled.DownloadDone else Icons.Filled.CloudDone,
                                contentDescription = if (isOffline) "Offline ready" else "Online streaming",
                                tint = if (isOffline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = if (isOffline) "Offline" else "Online",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOffline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onPlay,
                    modifier = Modifier.testTag("archive_play_${track.videoId}"),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play ${track.title}")
                }
                if (isOffline) {
                    IconButton(
                        onClick = onDeleteOffline,
                        modifier = Modifier.testTag("archive_delete_offline_${track.videoId}"),
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Remove offline copy",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    IconButton(
                        onClick = onDownload,
                        enabled = progress == null,
                        modifier = Modifier.testTag("archive_download_${track.videoId}"),
                    ) {
                        if (progress != null) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Download, contentDescription = "Download for offline playback")
                        }
                    }
                }
            }
            if (progress != null && progress in 0..100) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ArchiveEmptyState(
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.CloudOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
