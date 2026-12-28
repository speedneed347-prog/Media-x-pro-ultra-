package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Loop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.player.MediaTrackInfo
import com.example.core.player.PlayerMediaDetails
import com.example.core.player.SubtitleStyleConfig
import com.example.data.local.MediaBookmarkEntity
import com.example.ui.components.MetaRow
import com.example.ui.theme.BottomSheetTopShape
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.util.Formatters
import kotlin.math.roundToInt

private val PlayerSheetBg = Color(0xFF141517)
private val PlayerCardBg = Color(0xFF1E2024)
private val PlayerDivider = Color(0xFF2C2F35)

/**
 * Full 14-item Video Player Three-Dot Menu rendered as a sleek, translucent right-side
 * floating panel so the playing video stays clearly visible beside and behind the controls.
 */
@Composable
fun VideoThreeDotMenuSheet(
    speedLabel: String,
    repeatLabel: String,
    sleepLabel: String?,
    abSummary: String?,
    onLock: () -> Unit,
    onSleepTimer: () -> Unit,
    onSpeed: () -> Unit,
    onJumpToTime: () -> Unit,
    onEqualizer: () -> Unit,
    onPlayAsAudio: () -> Unit,
    onPictureInPicture: () -> Unit,
    onRepeatMode: () -> Unit,
    onVideoInfo: () -> Unit,
    onBookmarks: () -> Unit,
    onAbRepeat: () -> Unit,
    onSavePlaylist: () -> Unit,
    onControlSettings: () -> Unit,
    onTips: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)

    val panelBg = Color(0xBD151619) // Translucent neutral charcoal (~74% opacity)
    val borderColor = Color.White.copy(alpha = 0.08f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.16f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .testTag("video_three_dot_side_menu"),
    ) {
        Surface(
            color = panelBg,
            contentColor = Color.White,
            shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(244.dp)
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(vertical = 8.dp)
                .border(
                    width = 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                )
                // Consume clicks inside the panel so they don't dismiss via backdrop
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SideMenuActionRow(Icons.Outlined.Lock, "Lock", null, onLock)
                SideMenuActionRow(Icons.Outlined.Bedtime, "Sleep timer", sleepLabel, onSleepTimer)
                SideMenuActionRow(
                    Icons.Outlined.Speed,
                    "Playback speed",
                    speedLabel.takeIf { it != "1.00x" },
                    onSpeed,
                )
                SideMenuActionRow(Icons.Outlined.Timer, "Jump to Time", null, onJumpToTime)
                SideMenuActionRow(Icons.Outlined.Tune, "Equalizer", null, onEqualizer)
                SideMenuActionRow(Icons.Outlined.Audiotrack, "Play as audio", null, onPlayAsAudio)
                SideMenuActionRow(Icons.Outlined.PictureInPictureAlt, "Pop-Up player", null, onPictureInPicture)
                SideMenuActionRow(
                    Icons.Outlined.Repeat,
                    "Repeat mode",
                    repeatLabel.takeIf { it != "Off" }?.removePrefix("Repeat "),
                    onRepeatMode,
                )
                SideMenuActionRow(Icons.Outlined.Info, "Video information", null, onVideoInfo)
                SideMenuActionRow(Icons.Outlined.BookmarkBorder, "Bookmarks", null, onBookmarks)
                SideMenuActionRow(
                    Icons.Outlined.Loop,
                    "A–B repeat",
                    abSummary?.let { if (it.contains("→")) "On" else "A" },
                    onAbRepeat,
                )
                SideMenuActionRow(Icons.AutoMirrored.Outlined.PlaylistAdd, "Save Playlist", null, onSavePlaylist)
                SideMenuActionRow(Icons.Outlined.Settings, "Control settings", null, onControlSettings)
                SideMenuActionRow(Icons.Outlined.AutoAwesome, "Video player tips", null, onTips)
            }
        }
    }
}

@Composable
private fun SideMenuActionRow(
    icon: ImageVector,
    title: String,
    badge: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = Color.White.copy(alpha = 0.94f),
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
            color = Color.White.copy(alpha = 0.96f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!badge.isNullOrBlank()) {
            Text(
                text = badge,
                style = TabularNumberStyle.copy(color = VlcAccent, fontSize = 11.5.sp),
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TracksAndSubtitleSheet(
    audioTracks: List<MediaTrackInfo>,
    subtitleTracks: List<MediaTrackInfo>,
    subtitlesDisabled: Boolean,
    subtitleStyle: SubtitleStyleConfig,
    hasExternalSubtitle: Boolean,
    onSelectAudio: (MediaTrackInfo) -> Unit,
    onSelectSubtitle: (MediaTrackInfo) -> Unit,
    onDisableSubtitles: () -> Unit,
    onLoadExternalSubtitle: () -> Unit,
    onUpdateSubtitleStyle: ((SubtitleStyleConfig) -> SubtitleStyleConfig) -> Unit,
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = VlcAccent)
                Text("Audio & Subtitles", style = MaterialTheme.typography.titleLarge, color = Color.White)
            }

            Text("AUDIO TRACK", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))
            if (audioTracks.isEmpty()) {
                Text("Default embedded audio", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6))
            } else {
                audioTracks.forEach { track ->
                    val meta = listOfNotNull(
                        track.codec?.substringAfter('/'),
                        track.channels.takeIf { it > 0 }?.let { "${it}ch" },
                        track.language?.uppercase(),
                    ).joinToString(" · ")
                    TrackOptionRow(
                        label = track.label,
                        meta = meta.ifBlank { null },
                        selected = track.isSelected,
                        onClick = { onSelectAudio(track) },
                    )
                }
            }

            HorizontalDivider(color = PlayerDivider, modifier = Modifier.padding(vertical = 4.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("SUBTITLES", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))
                FilledTonalButton(onClick = onLoadExternalSubtitle, shape = CircleShape) {
                    Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Load .srt / .vtt")
                }
            }

            TrackOptionRow(
                label = "Subtitles off",
                meta = null,
                selected = subtitlesDisabled || subtitleTracks.none { it.isSelected },
                onClick = onDisableSubtitles,
            )
            subtitleTracks.forEach { track ->
                TrackOptionRow(
                    label = track.label,
                    meta = track.language?.uppercase(),
                    selected = !subtitlesDisabled && track.isSelected,
                    onClick = { onSelectSubtitle(track) },
                )
            }

            HorizontalDivider(color = PlayerDivider, modifier = Modifier.padding(vertical = 4.dp))
            Text("SUBTITLE SYNC & APPEARANCE", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))

            // Delay (+/- offset)
            Surface(shape = RoundedCornerShape(12.dp), color = PlayerCardBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Sync Delay", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text(
                            text = "${if (subtitleStyle.delayMs >= 0) "+" else ""}${subtitleStyle.delayMs} ms",
                            style = TabularNumberStyle.copy(color = VlcAccent),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(-500L, -100L, 0L, 100L, 500L).forEach { delta ->
                            FilterChip(
                                selected = delta == 0L && subtitleStyle.delayMs == 0L,
                                onClick = {
                                    onUpdateSubtitleStyle {
                                        val next = if (delta == 0L) 0L else (it.delayMs + delta).coerceIn(-10_000L, 10_000L)
                                        it.copy(delayMs = next)
                                    }
                                },
                                label = { Text(if (delta == 0L) "Reset" else "${if (delta > 0) "+" else ""}${delta}") },
                            )
                        }
                    }
                    if (!hasExternalSubtitle) {
                        Text(
                            "Negative sync offset applies to external .srt/.vtt files; embedded tracks support positive delay.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9AA0A6),
                        )
                    }
                }
            }

            // Font size & vertical position
            Surface(shape = RoundedCornerShape(12.dp), color = PlayerCardBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Font Size", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text("${subtitleStyle.fontSizeSp.roundToInt()} sp", style = TabularNumberStyle.copy(color = VlcAccent))
                    }
                    Slider(
                        value = subtitleStyle.fontSizeSp,
                        onValueChange = { s -> onUpdateSubtitleStyle { it.copy(fontSizeSp = s) } },
                        valueRange = 12f..30f,
                        colors = SliderDefaults.colors(thumbColor = VlcAccent, activeTrackColor = VlcAccent),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Vertical Position", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text("${subtitleStyle.bottomPaddingDp.roundToInt()} dp", style = TabularNumberStyle.copy(color = VlcAccent))
                    }
                    Slider(
                        value = subtitleStyle.bottomPaddingDp,
                        onValueChange = { p -> onUpdateSubtitleStyle { it.copy(bottomPaddingDp = p) } },
                        valueRange = 8f..120f,
                        colors = SliderDefaults.colors(thumbColor = VlcAccent, activeTrackColor = VlcAccent),
                    )
                    Text("Text & Background Color", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0xFFFFFFFFL to "White", 0xFFFFEB3BL to "Yellow", 0xFFB0BEC5L to "Soft Grey").forEach { (col, lbl) ->
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(col))
                                    .border(
                                        width = if (subtitleStyle.textColorArgb == col) 2.5.dp else 1.dp,
                                        color = if (subtitleStyle.textColorArgb == col) VlcAccent else Color(0xFF5F6368),
                                        shape = CircleShape,
                                    )
                                    .clickable { onUpdateSubtitleStyle { it.copy(textColorArgb = col) } },
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        listOf(0x00000000L to "Clear", 0x80000000L to "Dim", 0xCC000000L to "Solid").forEach { (bgCol, lbl) ->
                            FilterChip(
                                selected = subtitleStyle.bgColorArgb == bgCol,
                                onClick = { onUpdateSubtitleStyle { it.copy(bgColorArgb = bgCol) } },
                                label = { Text(lbl) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = VlcAccent.copy(alpha = 0.2f),
                                    selectedLabelColor = VlcAccent,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackOptionRow(
    label: String,
    meta: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = Icons.Outlined.ClosedCaption,
                    contentDescription = null,
                    tint = if (selected) VlcAccent else Color(0xFF9AA0A6),
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(label, color = if (selected) VlcAccent else Color.White, style = MaterialTheme.typography.bodyMedium)
                    if (!meta.isNullOrBlank()) {
                        Text(meta, color = Color(0xFF9AA0A6), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = VlcAccent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepTimerSheet(
    activeRemainingMs: Long?,
    onSelectMinutes: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customMinutes by remember { mutableStateOf("20") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = BottomSheetTopShape, containerColor = PlayerSheetBg, contentColor = Color.White) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sleep Timer", style = MaterialTheme.typography.titleLarge, color = Color.White)
            if (activeRemainingMs != null) {
                Text("Remaining: ${Formatters.duration(activeRemainingMs)}", style = TabularNumberStyle.copy(color = VlcAccent))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to "Off", 5 to "5m", 10 to "10m", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m").forEach { (m, label) ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            onSelectMinutes(m)
                            onDismiss()
                        },
                        label = { Text(label) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = customMinutes,
                    onValueChange = { customMinutes = it.filter(Char::isDigit).take(3) },
                    label = { Text("Custom min") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = {
                        customMinutes.toIntOrNull()?.takeIf { it > 0 }?.let { onSelectMinutes(it) }
                        onDismiss()
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text("Start") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaybackSpeedSheet(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = BottomSheetTopShape, containerColor = PlayerSheetBg, contentColor = Color.White) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Playback Speed", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(String.format(java.util.Locale.US, "%.2fx", currentSpeed), style = TabularNumberStyle.copy(color = VlcAccent))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f).forEach { spd ->
                    FilterChip(
                        selected = kotlin.math.abs(currentSpeed - spd) < 0.01f,
                        onClick = { onSelectSpeed(spd) },
                        label = { Text("${spd}x") },
                    )
                }
            }
            Slider(
                value = currentSpeed,
                onValueChange = { s -> onSelectSpeed((s * 20f).roundToInt() / 20f) },
                valueRange = 0.25f..3.0f,
                colors = SliderDefaults.colors(thumbColor = VlcAccent, activeTrackColor = VlcAccent),
            )
        }
    }
}

@Composable
fun JumpToTimeDialog(
    durationMs: Long,
    onJump: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var minutes by remember { mutableStateOf("0") }
    var seconds by remember { mutableStateOf("0") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to Time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (durationMs > 0L) {
                    Text("Total: ${Formatters.duration(durationMs)}", style = TabularNumberStyle)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                        label = { Text("Minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = seconds,
                        onValueChange = { seconds = it.filter(Char::isDigit).take(2) },
                        label = { Text("Seconds") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val target = ((minutes.toLongOrNull() ?: 0L) * 60L + (seconds.toLongOrNull() ?: 0L)) * 1000L
                onJump(target)
                onDismiss()
            }) { Text("Jump") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoInfoSheet(
    details: PlayerMediaDetails,
    isProbing: Boolean,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = BottomSheetTopShape, containerColor = PlayerSheetBg, contentColor = Color.White) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Video Information", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text(
                if (isProbing) "Inspecting with FFprobe…" else "Source: ${details.source}",
                style = MaterialTheme.typography.labelSmall,
                color = VlcAccent,
            )
            Surface(shape = RoundedCornerShape(12.dp), color = PlayerCardBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetaRow("File name", details.fileName)
                    MetaRow("Size", details.fileSize, mono = true)
                    MetaRow("Container", details.container)
                    MetaRow("Duration", details.duration, mono = true)
                    MetaRow("Resolution", details.resolution, mono = true)
                    MetaRow("Frame rate", details.frameRate, mono = true)
                    MetaRow("Video codec", details.videoCodec, mono = true)
                    MetaRow("Video bitrate", details.videoBitrate, mono = true)
                    MetaRow("Audio codec", details.audioCodec, mono = true)
                    MetaRow("Audio bitrate", details.audioBitrate, mono = true)
                    MetaRow("Channels", details.audioChannels, mono = true)
                    MetaRow("Sample rate", details.sampleRate, mono = true)
                    MetaRow("Subtitles", details.subtitleCount.toString(), mono = true)
                    MetaRow("Path", details.filePath, mono = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksBottomSheet(
    bookmarks: List<MediaBookmarkEntity>,
    currentPosMs: Long,
    onAddBookmark: (String) -> Unit,
    onRenameBookmark: (Long, String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onJumpToBookmark: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var labelDraft by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<MediaBookmarkEntity?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = BottomSheetTopShape, containerColor = PlayerSheetBg, contentColor = Color.White) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Bookmarks", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = labelDraft,
                    onValueChange = { labelDraft = it },
                    label = { Text("Label at ${Formatters.duration(currentPosMs)}") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = {
                        onAddBookmark(labelDraft.ifBlank { "At ${Formatters.duration(currentPosMs)}" })
                        labelDraft = ""
                    },
                    modifier = Modifier.height(48.dp).testTag("bookmark_add_button"),
                ) {
                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            if (bookmarks.isEmpty()) {
                Text("No bookmarks saved for this video yet.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9AA0A6))
            } else {
                bookmarks.forEach { bm ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = PlayerCardBg,
                        modifier = Modifier.fillMaxWidth().clickable {
                            onJumpToBookmark(bm.positionMs)
                            onDismiss()
                        },
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bm.label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                Text(Formatters.duration(bm.positionMs), style = TabularNumberStyle.copy(color = VlcAccent))
                            }
                            IconButton(onClick = {
                                labelDraft = bm.label
                                renameTarget = bm
                            }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename bookmark", tint = Color(0xFFD0D4DA))
                            }
                            IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete bookmark", tint = Color(0xFFE57373))
                            }
                        }
                    }
                }
            }
        }
    }

    val target = renameTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Bookmark") },
            text = {
                OutlinedTextField(value = labelDraft, onValueChange = { labelDraft = it }, label = { Text("Label") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameBookmark(target.id, labelDraft)
                    renameTarget = null
                    labelDraft = ""
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun SavePlaylistDialog(
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Playlist") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Playlist name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(name.ifBlank { "My Playlist" })
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun VideoPlayerTipsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Video Player Tips") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• Double-tap left or right edge to skip backward or forward.")
                Text("• Swipe vertically on the left side for brightness, right side for volume.")
                Text("• Swipe horizontally anywhere to scrub with live time preview.")
                Text("• Pinch with two fingers to zoom smoothly on the video canvas.")
                Text("• Tap \"Play as Audio\" in the menu to continue in the background with lock-screen controls.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
    )
}
