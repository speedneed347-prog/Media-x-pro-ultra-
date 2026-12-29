package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.example.core.player.PlaybackUiState
import com.example.core.player.PlayerMediaRequest
import com.example.data.local.FavoriteTrackEntity
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.PlaylistEntity
import com.example.ui.theme.BottomSheetTopShape
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.util.Formatters

/**
 * Compact docked audio bar shown when the user minimizes Audio Mode while browsing MediaX.
 */
@Composable
fun MiniAudioPlayerBar(
    state: PlaybackUiState,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSwitchToVideo: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cur = state.currentMedia ?: return
    val progress = if (state.durationMs > 0L) {
        (state.currentPosMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .clickable(onClick = onExpand)
            .testTag("mini_audio_player_bar"),
    ) {
        Column {
            LinearProgressIndicator(
                progress = { progress },
                color = VlcAccent,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(44.dp),
                ) {
                    if (!cur.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = cur.artworkUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = VlcAccent)
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(cur.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = cur.subtitle ?: "Playing as audio",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onSwitchToVideo) {
                    Icon(Icons.Outlined.OndemandVideo, contentDescription = "Return to video")
                }
                IconButton(onClick = onPlayPause, modifier = Modifier.testTag("mini_audio_play_pause")) {
                    Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = "Play or pause")
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next track")
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close audio player")
                }
            }
        }
    }
}

/**
 * Full-screen human-crafted Audio Player screen backed by the shared ExoPlayer
 * and AudioPlaybackService (MediaSessionService).
 */
@Composable
fun ExpandedAudioPlayerScreen(
    state: PlaybackUiState,
    isFavorite: Boolean,
    playlists: List<PlaylistEntity>,
    favorites: List<FavoriteTrackEntity>,
    history: List<PlaybackHistoryEntity>,
    onMinimize: () -> Unit,
    onSwitchToVideo: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenMediaItem: (PlayerMediaRequest, List<PlayerMediaRequest>) -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onSaveQueue: () -> Unit,
    onRestoreQueue: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddCurrentToPlaylist: (String) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onClearHistory: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onMinimize)

    val cur = state.currentMedia ?: return
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showLibrarySheet by remember { mutableStateOf(false) }

    val bg = Color(0xFF101114)
    val surfaceElev = Color(0xFF1A1C21)
    val textMuted = Color(0xFF9AA0A6)

    Surface(
        color = bg,
        contentColor = Color.White,
        modifier = Modifier
            .fillMaxSize()
            .testTag("expanded_audio_player_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onMinimize, modifier = Modifier.testTag("audio_minimize_button")) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Minimize audio player", tint = Color.White)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("AUDIO MODE", style = MaterialTheme.typography.labelSmall, color = textMuted)
                    if (state.audioServiceActive) {
                        Text("Background controls active", style = MaterialTheme.typography.labelSmall, color = VlcAccent)
                    }
                }
                TextButton(onClick = onSwitchToVideo, modifier = Modifier.testTag("audio_return_video_button")) {
                    Icon(Icons.Outlined.OndemandVideo, contentDescription = null, modifier = Modifier.size(18.dp), tint = VlcAccent)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Video", color = VlcAccent)
                }
            }

            // Artwork
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = surfaceElev,
                    modifier = Modifier
                        .fillMaxWidth(0.84f)
                        .aspectRatio(1f),
                ) {
                    if (!cur.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = cur.artworkUrl,
                            contentDescription = cur.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.MusicNote,
                                contentDescription = null,
                                tint = VlcAccent,
                                modifier = Modifier.size(72.dp),
                            )
                        }
                    }
                }
            }

            // Track meta + Favorite
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = cur.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = cur.subtitle ?: "MediaX Audio",
                        style = MaterialTheme.typography.bodyMedium,
                        color = textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.testTag("audio_favorite_button")) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (isFavorite) "Remove favorite" else "Add favorite",
                        tint = if (isFavorite) VlcAccent else Color(0xFFD0D4DA),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Seek slider + tabular timestamps
            Column {
                Slider(
                    value = (if (isScrubbing) scrubPosMs else state.currentPosMs).toFloat(),
                    onValueChange = {
                        isScrubbing = true
                        scrubPosMs = it.toLong()
                    },
                    onValueChangeFinished = {
                        onSeekTo(scrubPosMs)
                        isScrubbing = false
                    },
                    valueRange = 0f..state.durationMs.coerceAtLeast(1L).toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = VlcAccent,
                        activeTrackColor = VlcAccent,
                        inactiveTrackColor = Color(0xFF2E3138),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(Formatters.duration(if (isScrubbing) scrubPosMs else state.currentPosMs), style = TabularNumberStyle.copy(color = textMuted))
                    Text(Formatters.duration(state.durationMs), style = TabularNumberStyle.copy(color = textMuted))
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Transport controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Toggle shuffle",
                        tint = if (state.shuffleEnabled) VlcAccent else textMuted,
                    )
                }
                IconButton(onClick = onPrevious) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = { onSeekBy(-10_000L) }) {
                    Icon(Icons.Outlined.Replay10, contentDescription = "Rewind 10 seconds", tint = Color.White)
                }
                FilledIconButton(
                    onClick = onPlayPause,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = VlcAccent, contentColor = Color.Black),
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("audio_play_pause_button"),
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(onClick = { onSeekBy(10_000L) }) {
                    Icon(Icons.Outlined.Forward10, contentDescription = "Forward 10 seconds", tint = Color.White)
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = "Cycle repeat mode",
                        tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) VlcAccent else textMuted,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Quick utility bar: Equalizer, Queue, Library (Playlists/History/Favorites), Close
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = surfaceElev,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onOpenEqualizer, modifier = Modifier.testTag("audio_eq_button")) {
                        Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("EQ", color = Color.White)
                    }
                    TextButton(onClick = { showQueueSheet = true }, modifier = Modifier.testTag("audio_queue_button")) {
                        Icon(Icons.AutoMirrored.Outlined.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Queue (${state.queue.size})", color = Color.White)
                    }
                    TextButton(onClick = { showLibrarySheet = true }, modifier = Modifier.testTag("audio_playlists_button")) {
                        Icon(Icons.Outlined.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Library", color = Color.White)
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, contentDescription = "Stop and close player", tint = textMuted)
                    }
                }
            }
        }
    }

    if (showQueueSheet) {
        QueueBottomSheet(
            queue = state.queue,
            currentIndex = state.currentIndex,
            onPlayIndex = onPlayQueueIndex,
            onRemoveIndex = onRemoveQueueIndex,
            onMoveItem = onMoveQueueItem,
            onSaveQueue = onSaveQueue,
            onRestoreQueue = onRestoreQueue,
            onDismiss = { showQueueSheet = false },
        )
    }

    if (showLibrarySheet) {
        AudioLibraryBottomSheet(
            playlists = playlists,
            favorites = favorites,
            history = history,
            onPlayRequest = { req, list ->
                onOpenMediaItem(req, list)
                showLibrarySheet = false
            },
            onCreatePlaylist = onCreatePlaylist,
            onAddCurrentToPlaylist = onAddCurrentToPlaylist,
            onPlayPlaylist = { id ->
                onPlayPlaylist(id)
                showLibrarySheet = false
            },
            onDeletePlaylist = onDeletePlaylist,
            onClearHistory = onClearHistory,
            onDismiss = { showLibrarySheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueBottomSheet(
    queue: List<PlayerMediaRequest>,
    currentIndex: Int,
    onPlayIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onSaveQueue: () -> Unit,
    onRestoreQueue: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = BottomSheetTopShape,
        containerColor = Color(0xFF141517),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Playing Queue", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Row {
                    TextButton(onClick = onSaveQueue) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Save")
                    }
                    TextButton(onClick = onRestoreQueue) { Text("Restore") }
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(queue, key = { idx, item -> "${item.id}_$idx" }) { idx, item ->
                    val active = idx == currentIndex
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) VlcAccent.copy(alpha = 0.14f) else Color(0xFF1E2024),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlayIndex(idx) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (active) VlcAccent else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!item.subtitle.isNullOrBlank()) {
                                    Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6), maxLines = 1)
                                }
                            }
                            if (idx > 0) {
                                IconButton(onClick = { onMoveItem(idx, idx - 1) }) {
                                    Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", tint = Color(0xFFD0D4DA), modifier = Modifier.size(18.dp))
                                }
                            }
                            if (idx < queue.lastIndex) {
                                IconButton(onClick = { onMoveItem(idx, idx + 1) }) {
                                    Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", tint = Color(0xFFD0D4DA), modifier = Modifier.size(18.dp))
                                }
                            }
                            if (queue.size > 1) {
                                IconButton(onClick = { onRemoveIndex(idx) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove", tint = Color(0xFFE57373), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioLibraryBottomSheet(
    playlists: List<PlaylistEntity>,
    favorites: List<FavoriteTrackEntity>,
    history: List<PlaybackHistoryEntity>,
    onPlayRequest: (PlayerMediaRequest, List<PlayerMediaRequest>) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onAddCurrentToPlaylist: (String) -> Unit,
    onPlayPlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableIntStateOf(0) } // 0=Playlists, 1=Favorites, 2=Recent

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = BottomSheetTopShape,
        containerColor = Color(0xFF141517),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Playlists (${playlists.size})") })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Favorites (${favorites.size})") })
                FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Recent (${history.size})") })
            }
            HorizontalDivider(color = Color(0xFF2C2F35))
            when (tab) {
                0 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Saved Playlists", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        TextButton(onClick = { onCreatePlaylist("Playlist ${playlists.size + 1}") }) {
                            Text("+ New")
                        }
                    }
                    LazyColumn(modifier = Modifier.height(300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(playlists, key = { _, p -> p.id }) { _, p ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF1E2024),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPlayPlaylist(p.id) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(p.name, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                        Text(p.mediaKind, style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA0A6))
                                    }
                                    TextButton(onClick = { onAddCurrentToPlaylist(p.id) }) { Text("+ Add") }
                                    IconButton(onClick = { onDeletePlaylist(p.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete playlist", tint = Color(0xFFE57373))
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    val reqs = favorites.map {
                        PlayerMediaRequest(it.mediaId, it.title, android.net.Uri.parse(it.uriString), it.subtitle, it.artworkUrl, it.isLocalFile, it.mediaKind == "AUDIO")
                    }
                    LazyColumn(modifier = Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(reqs, key = { _, r -> r.id }) { _, r ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF1E2024),
                                modifier = Modifier.fillMaxWidth().clickable { onPlayRequest(r, reqs) },
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(r.title, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(r.subtitle ?: "Favorite", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6), maxLines = 1)
                                }
                            }
                        }
                    }
                }
                else -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Recently Played", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        if (history.isNotEmpty()) {
                            TextButton(onClick = onClearHistory) { Text("Clear") }
                        }
                    }
                    val reqs = history.map {
                        PlayerMediaRequest(it.mediaId, it.title, android.net.Uri.parse(it.uriString), it.subtitle, it.artworkUrl, it.isLocalFile, it.mediaKind == "AUDIO")
                    }
                    LazyColumn(modifier = Modifier.height(300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(reqs, key = { _, r -> r.id }) { _, r ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF1E2024),
                                modifier = Modifier.fillMaxWidth().clickable { onPlayRequest(r, reqs) },
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(r.title, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(r.subtitle ?: "History", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
