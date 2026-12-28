package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.player.AudioEffectUiState
import com.example.core.player.EqPresetData
import com.example.ui.theme.BottomSheetTopShape
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import kotlin.math.roundToInt

private val EqSheetBg = Color(0xFF141517)
private val EqCardBg = Color(0xFF1E2024)
private val EqDivider = Color(0xFF2C2F35)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerBottomSheet(
    effectState: AudioEffectUiState,
    customPresets: List<EqPresetData>,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (EqPresetData) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onPreampChange: (Int) -> Unit,
    onBassBoostChange: (Int) -> Unit,
    onVirtualizerChange: (Int) -> Unit,
    onSaveCustomPreset: (String) -> Unit,
    onRenameCustomPreset: (String, String) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetNameDraft by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<EqPresetData?>(null) }

    val allPresets = remember(customPresets) { EqPresetData.BUILT_IN + customPresets }
    val activeCustom = customPresets.firstOrNull { it.id == effectState.activePresetId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = BottomSheetTopShape,
        containerColor = EqSheetBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header row with real power switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = VlcAccent)
                    Column {
                        Text("Equalizer", style = MaterialTheme.typography.titleLarge, color = Color.White)
                        Text(
                            text = if (effectState.eqSupported) {
                                "${effectState.hardwareBandCount} hardware bands · ${effectState.activePresetName}"
                            } else {
                                "Limited hardware effect support"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9AA0A6),
                        )
                    }
                }
                Switch(
                    checked = effectState.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("eq_enable_switch"),
                )
            }

            if (effectState.statusNote != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = EqCardBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = effectState.statusNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD0D4DA),
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Preset chips (9 built-in + custom saved)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PRESETS", style = MaterialTheme.typography.labelMedium, color = Color(0xFF9AA0A6))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (activeCustom != null) {
                            IconButton(
                                onClick = {
                                    presetNameDraft = activeCustom.name
                                    renameTarget = activeCustom
                                },
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename preset", tint = Color(0xFFD0D4DA))
                            }
                            IconButton(onClick = { onDeleteCustomPreset(activeCustom.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete preset", tint = Color(0xFFE57373))
                            }
                        }
                        TextButton(onClick = {
                            presetNameDraft = ""
                            showSaveDialog = true
                        }) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    allPresets.forEach { preset ->
                        FilterChip(
                            selected = effectState.activePresetId == preset.id,
                            onClick = { onSelectPreset(preset) },
                            label = { Text(preset.name, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VlcAccent.copy(alpha = 0.22f),
                                selectedLabelColor = VlcAccent,
                                labelColor = Color(0xFFD0D4DA),
                            ),
                        )
                    }
                }
            }

            // 10-band horizontal-scrollable sliders (compact, readable, 31Hz..16kHz)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EqCardBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val minMb = effectState.minBandMb.toFloat()
                    val maxMb = effectState.maxBandMb.toFloat().coerceAtLeast(minMb + 100f)
                    EqPresetData.FREQ_LABELS.forEachIndexed { idx, freq ->
                        val levelMb = effectState.bandLevelsMb.getOrElse(idx) { 0 }
                        val db = levelMb / 100f
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (freq.endsWith("k")) "${freq}Hz" else "$freq Hz",
                                style = TabularNumberStyle.copy(color = Color(0xFFD0D4DA), fontSize = 11.sp),
                                modifier = Modifier.width(48.dp),
                            )
                            Slider(
                                value = levelMb.toFloat().coerceIn(minMb, maxMb),
                                onValueChange = { onBandChange(idx, it.roundToInt()) },
                                valueRange = minMb..maxMb,
                                enabled = effectState.enabled && effectState.eqSupported,
                                colors = SliderDefaults.colors(
                                    thumbColor = VlcAccent,
                                    activeTrackColor = VlcAccent,
                                    inactiveTrackColor = EqDivider,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp),
                            )
                            Text(
                                text = String.format(java.util.Locale.US, "%+.1f", db),
                                style = TabularNumberStyle.copy(
                                    color = if (levelMb == 0) Color(0xFF9AA0A6) else VlcAccent,
                                    fontSize = 11.sp,
                                ),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(42.dp),
                            )
                        }
                    }
                }
            }

            // Preamp, Bass Boost, Virtualizer
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EqCardBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EffectSliderRow(
                        label = "Preamp",
                        valueLabel = String.format(java.util.Locale.US, "%+.1f dB", effectState.preampMb / 100f),
                        value = effectState.preampMb.toFloat(),
                        range = -600f..1200f,
                        enabled = effectState.enabled && effectState.preampSupported,
                        onValueChange = { onPreampChange(it.roundToInt()) },
                    )
                    HorizontalDivider(color = EqDivider, thickness = 1.dp)
                    EffectSliderRow(
                        label = "Bass Boost",
                        valueLabel = if (effectState.bassBoostSupported) "${effectState.bassBoostStrength / 10}%" else "Unsupported",
                        value = effectState.bassBoostStrength.toFloat(),
                        range = 0f..1000f,
                        enabled = effectState.enabled && effectState.bassBoostSupported,
                        onValueChange = { onBassBoostChange(it.roundToInt()) },
                    )
                    HorizontalDivider(color = EqDivider, thickness = 1.dp)
                    EffectSliderRow(
                        label = "Virtualizer",
                        valueLabel = if (effectState.virtualizerSupported) "${effectState.virtualizerStrength / 10}%" else "Unsupported",
                        value = effectState.virtualizerStrength.toFloat(),
                        range = 0f..1000f,
                        enabled = effectState.enabled && effectState.virtualizerSupported,
                        onValueChange = { onVirtualizerChange(it.roundToInt()) },
                    )
                }
            }

            OutlinedButton(
                onClick = onResetDefaults,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("eq_reset_button"),
            ) {
                Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Restore Flat Defaults")
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save Custom Preset") },
            text = {
                OutlinedTextField(
                    value = presetNameDraft,
                    onValueChange = { presetNameDraft = it },
                    label = { Text("Preset name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveCustomPreset(presetNameDraft.ifBlank { "My Preset" })
                        showSaveDialog = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Cancel") }
            },
        )
    }

    val target = renameTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Preset") },
            text = {
                OutlinedTextField(
                    value = presetNameDraft,
                    onValueChange = { presetNameDraft = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameCustomPreset(target.id, presetNameDraft)
                        renameTarget = null
                    },
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EffectSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(valueLabel, style = TabularNumberStyle.copy(color = if (enabled) VlcAccent else Color(0xFF80868B)))
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = VlcAccent,
                activeTrackColor = VlcAccent,
                inactiveTrackColor = EqDivider,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
