package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.core.player.MediaTrackInfo
import com.example.core.player.PlayerMediaDetails
import com.example.ui.components.MetaRow
import com.example.ui.theme.BottomSheetTopShape
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.util.Formatters

private val PlayerSheetBg = Color(0xFF1C1C1E)
private val PlayerCardBg = Color(0xFF28282B)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracksBottomSheet(
    audioTracks: List<MediaTrackInfo>,
    subtitleTracks: List<MediaTrackInfo>,
    subtitlesDisabled: Boolean,
    onSelectAudio: (MediaTrackInfo) -> Unit,
    onSelectSubtitle: (MediaTrackInfo) -> Unit,
    onDisableSubtitles: () -> Unit,
    onLoadExternalSubtitle: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = BottomSheetTopShape,
        containerColor = PlayerSheetBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = VlcAccent)
                Text("Audio & Subtitles", style = MaterialTheme.typography.titleLarge, color = Color.White)
            }

            Text("AUDIO TRACK", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))
            if (audioTracks.isEmpty()) {
                Text("Default embedded audio", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6))
            } else {
                audioTracks.forEach { track ->
                    TrackOptionRow(
                        label = track.label,
                        selected = track.isSelected,
                        onClick = { onSelectAudio(track) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("SUBTITLES", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))
                FilledTonalButton(
                    onClick = onLoadExternalSubtitle,
                    shape = CircleShape,
                ) {
                    Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Load .srt / .vtt")
                }
            }

            TrackOptionRow(
                label = "Subtitles off",
                selected = subtitlesDisabled || subtitleTracks.none { it.isSelected },
                onClick = onDisableSubtitles,
            )
            subtitleTracks.forEach { track ->
                TrackOptionRow(
                    label = track.label,
                    selected = !subtitlesDisabled && track.isSelected,
                    onClick = { onSelectSubtitle(track) },
                )
            }
        }
    }
}

@Composable
private fun TrackOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) VlcAccent.copy(alpha = 0.16f) else PlayerCardBg,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ClosedCaption,
                    contentDescription = null,
                    tint = if (selected) VlcAccent else Color(0xFF9AA0A6),
                    modifier = Modifier.size(18.dp),
                )
                Text(label, color = if (selected) VlcAccent else Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerOptionsBottomSheet(
    playbackSpeed: Float,
    audioBoostPercent: Int,
    repeatModeLabel: String,
    abStartMs: Long?,
    abEndMs: Long?,
    sleepTimerMinutes: Int?,
    mediaDetails: PlayerMediaDetails,
    onSelectSpeed: (Float) -> Unit,
    onChangeAudioBoost: (Int) -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleAbPoint: () -> Unit,
    onClearAbLoop: () -> Unit,
    onSelectSleepTimer: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
    val sleepOptions = listOf(null to "Off", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = BottomSheetTopShape,
        containerColor = PlayerSheetBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Speed selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Outlined.Speed, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(20.dp))
                    Text("Playback Speed (${playbackSpeed}x)", style = TabularNumberStyle.copy(color = Color.White))
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    speeds.forEach { spd ->
                        val active = playbackSpeed == spd
                        FilterChip(
                            selected = active,
                            onClick = { onSelectSpeed(spd) },
                            label = { Text("${spd}x") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VlcAccent.copy(alpha = 0.24f),
                                selectedLabelColor = VlcAccent,
                                labelColor = Color.White,
                            ),
                        )
                    }
                }
            }

            // VLC Audio Boost (LoudnessEnhancer 100%..200%)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.VolumeUp, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(20.dp))
                        Text("Audio Boost", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    }
                    Text(
                        text = "$audioBoostPercent%",
                        style = TabularNumberStyle.copy(color = if (audioBoostPercent > 100) VlcAccent else Color(0xFF9AA0A6)),
                    )
                }
                Slider(
                    value = audioBoostPercent.toFloat(),
                    onValueChange = { onChangeAudioBoost(it.toInt()) },
                    valueRange = 100f..200f,
                    colors = SliderDefaults.colors(
                        thumbColor = VlcAccent,
                        activeTrackColor = VlcAccent,
                        inactiveTrackColor = Color(0xFF3A3A3D),
                    ),
                )
            }

            // A-B Repeat & Loop Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onCycleRepeatMode,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Repeat, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Loop: $repeatModeLabel", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = { if (abStartMs != null && abEndMs != null) onClearAbLoop() else onToggleAbPoint() },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = when {
                            abStartMs == null -> "A–B: Set A"
                            abEndMs == null -> "A–B: Set B"
                            else -> "A–B: Clear"
                        },
                        maxLines = 1,
                    )
                }
            }
            if (abStartMs != null) {
                Text(
                    text = "Loop range: ${Formatters.duration(abStartMs)} → ${if (abEndMs != null) Formatters.duration(abEndMs) else "…"}",
                    style = TabularNumberStyle.copy(color = VlcAccent),
                )
            }

            // Sleep timer
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Outlined.Bedtime, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(20.dp))
                    Text("Sleep Timer", style = MaterialTheme.typography.titleSmall, color = Color.White)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sleepOptions.forEach { (mins, lbl) ->
                        FilterChip(
                            selected = sleepTimerMinutes == mins,
                            onClick = { onSelectSleepTimer(mins) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VlcAccent.copy(alpha = 0.24f),
                                selectedLabelColor = VlcAccent,
                                labelColor = Color.White,
                            ),
                        )
                    }
                }
            }

            // Real Media Codec / Stream Info
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PlayerCardBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(16.dp))
                        Text("Media Information", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    }
                    MetaRow("Video codec", mediaDetails.videoCodec, mono = true)
                    MetaRow("Resolution", mediaDetails.resolution, mono = true)
                    MetaRow("Frame rate", mediaDetails.frameRate, mono = true)
                    MetaRow("Video bitrate", mediaDetails.videoBitrate, mono = true)
                    MetaRow("Audio codec", mediaDetails.audioCodec, mono = true)
                    MetaRow("Audio channels", mediaDetails.audioChannels, mono = true)
                    MetaRow("Sample rate", mediaDetails.sampleRate, mono = true)
                }
            }
        }
    }
}
