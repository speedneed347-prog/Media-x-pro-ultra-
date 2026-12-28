package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.player.AspectResizeMode
import com.example.core.player.EqPresetData
import com.example.core.player.PlayerOrientationPref
import com.example.core.player.PlayerSettings
import com.example.ui.components.SettingsSectionLabel
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.segmentedGroupShape
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettingsScreen(
    settings: PlayerSettings,
    onUpdateSettings: ((PlayerSettings) -> PlayerSettings) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("player_settings_screen"),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("player_settings_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Player Settings") },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SettingsSectionLabel("Video Defaults") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingSliderCard(
                        index = 0,
                        count = 7,
                        title = "Default playback speed",
                        valueLabel = String.format(java.util.Locale.US, "%.2fx", settings.defaultSpeed),
                        value = settings.defaultSpeed,
                        range = 0.25f..3.0f,
                        onValueChange = { spd ->
                            val snapped = (spd * 20f).roundToInt() / 20f
                            onUpdateSettings { it.copy(defaultSpeed = snapped) }
                        },
                    )
                    SettingSliderCard(
                        index = 1,
                        count = 7,
                        title = "Double-tap seek duration",
                        valueLabel = "${settings.doubleTapSeekSeconds}s",
                        value = settings.doubleTapSeekSeconds.toFloat(),
                        range = 5f..30f,
                        onValueChange = { v -> onUpdateSettings { it.copy(doubleTapSeekSeconds = v.roundToInt()) } },
                    )
                    SettingSliderCard(
                        index = 2,
                        count = 7,
                        title = "Controls auto-hide timeout",
                        valueLabel = "${settings.controlTimeoutSeconds}s",
                        value = settings.controlTimeoutSeconds.toFloat(),
                        range = 2f..12f,
                        onValueChange = { v -> onUpdateSettings { it.copy(controlTimeoutSeconds = v.roundToInt()) } },
                    )
                    Surface(
                        shape = segmentedGroupShape(3, 7),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Default orientation", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PlayerOrientationPref.entries.forEach { pref ->
                                    FilterChip(
                                        selected = settings.defaultOrientation == pref,
                                        onClick = { onUpdateSettings { it.copy(defaultOrientation = pref) } },
                                        label = { Text(pref.label) },
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        shape = segmentedGroupShape(4, 7),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Default aspect ratio", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(AspectResizeMode.ORIGINAL, AspectResizeMode.FIT, AspectResizeMode.FILL, AspectResizeMode.CROP).forEach { mode ->
                                    FilterChip(
                                        selected = settings.defaultAspectRatio == mode,
                                        onClick = { onUpdateSettings { it.copy(defaultAspectRatio = mode) } },
                                        label = { Text(mode.label, maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                    SettingSwitchCard(
                        index = 5,
                        count = 7,
                        title = "Resume video playback",
                        subtitle = "Continue from the last saved position",
                        checked = settings.resumeVideoPlayback,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(resumeVideoPlayback = c) } },
                    )
                    SettingSwitchCard(
                        index = 6,
                        count = 7,
                        title = "Keep screen awake",
                        subtitle = "Prevent display sleep during active video playback",
                        checked = settings.keepScreenOn,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(keepScreenOn = c) } },
                    )
                }
            }

            item { SettingsSectionLabel("Gestures") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingSwitchCard(0, 4, "Brightness swipe", "Vertical drag on left side", settings.brightnessGestureEnabled) { c ->
                        onUpdateSettings { it.copy(brightnessGestureEnabled = c) }
                    }
                    SettingSwitchCard(1, 4, "Volume swipe", "Vertical drag on right side", settings.volumeGestureEnabled) { c ->
                        onUpdateSettings { it.copy(volumeGestureEnabled = c) }
                    }
                    SettingSwitchCard(2, 4, "Horizontal seek swipe", "Drag left/right to scrub", settings.seekGestureEnabled) { c ->
                        onUpdateSettings { it.copy(seekGestureEnabled = c) }
                    }
                    SettingSwitchCard(3, 4, "Pinch to zoom", "Two-finger zoom on video canvas", settings.pinchZoomEnabled) { c ->
                        onUpdateSettings { it.copy(pinchZoomEnabled = c) }
                    }
                }
            }

            item { SettingsSectionLabel("Subtitle Defaults") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingSliderCard(
                        index = 0,
                        count = 2,
                        title = "Default subtitle font size",
                        valueLabel = "${settings.defaultSubtitleSizeSp.roundToInt()} sp",
                        value = settings.defaultSubtitleSizeSp,
                        range = 12f..28f,
                        onValueChange = { v -> onUpdateSettings { it.copy(defaultSubtitleSizeSp = v) } },
                    )
                    SettingSliderCard(
                        index = 1,
                        count = 2,
                        title = "Default vertical position",
                        valueLabel = "${settings.defaultSubtitleBottomDp.roundToInt()} dp",
                        value = settings.defaultSubtitleBottomDp,
                        range = 12f..100f,
                        onValueChange = { v -> onUpdateSettings { it.copy(defaultSubtitleBottomDp = v) } },
                    )
                }
            }

            item { SettingsSectionLabel("Audio Defaults") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Surface(
                        shape = segmentedGroupShape(0, 6),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Default equalizer preset", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Applied automatically when launching playback",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val quickPresets = EqPresetData.BUILT_IN.take(6)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                quickPresets.take(3).forEach { p ->
                                    FilterChip(
                                        selected = settings.defaultEqPresetName == p.name,
                                        onClick = { onUpdateSettings { it.copy(defaultEqPresetName = p.name) } },
                                        label = { Text(p.name, maxLines = 1) },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                quickPresets.drop(3).forEach { p ->
                                    FilterChip(
                                        selected = settings.defaultEqPresetName == p.name,
                                        onClick = { onUpdateSettings { it.copy(defaultEqPresetName = p.name) } },
                                        label = { Text(p.name, maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                    SettingSliderCard(
                        index = 1,
                        count = 6,
                        title = "Default bass boost",
                        valueLabel = "${settings.defaultBassBoost / 10}%",
                        value = settings.defaultBassBoost.toFloat(),
                        range = 0f..1000f,
                        onValueChange = { v -> onUpdateSettings { it.copy(defaultBassBoost = v.roundToInt()) } },
                    )
                    SettingSliderCard(
                        index = 2,
                        count = 6,
                        title = "Default virtualizer",
                        valueLabel = "${settings.defaultVirtualizer / 10}%",
                        value = settings.defaultVirtualizer.toFloat(),
                        range = 0f..1000f,
                        onValueChange = { v -> onUpdateSettings { it.copy(defaultVirtualizer = v.roundToInt()) } },
                    )
                    SettingSwitchCard(
                        index = 3,
                        count = 6,
                        title = "Resume audio playback",
                        subtitle = "Restore last timestamp for audio mode",
                        checked = settings.resumeAudioPlayback,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(resumeAudioPlayback = c) } },
                    )
                    SettingSwitchCard(
                        index = 4,
                        count = 6,
                        title = "Audio mode notification",
                        subtitle = "Show media controls only during Play as Audio",
                        checked = settings.audioNotificationEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(audioNotificationEnabled = c) } },
                    )
                    SettingSwitchCard(
                        index = 5,
                        count = 6,
                        title = "Pause on headphone unplug",
                        subtitle = "Stop playback when wired/Bluetooth audio disconnects",
                        checked = settings.pauseOnHeadphoneUnplug,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(pauseOnHeadphoneUnplug = c) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchCard(
    index: Int,
    count: Int,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = segmentedGroupShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun SettingSliderCard(
    index: Int,
    count: Int,
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Surface(
        shape = segmentedGroupShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(valueLabel, style = TabularNumberStyle, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                modifier = Modifier.height(36.dp),
            )
        }
    }
}
