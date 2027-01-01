package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.core.engine.EngineInstallState
import com.example.core.extractor.PlaylistAudioFormat
import com.example.core.extractor.PlaylistAudioQuality
import com.example.core.extractor.PlaylistAudioSettings
import com.example.core.extractor.PlaylistDownloadBehavior
import com.example.core.extractor.PlaylistMaxItems
import com.example.core.manifest.UpstreamDeliveryMode
import com.example.core.manifest.UpstreamEngineSources
import com.example.core.security.TrustedKeyPin
import com.example.data.local.DiagnosticReportEntity
import com.example.data.local.RepairHistoryEntity
import com.example.data.model.EngineStatus
import com.example.data.model.HealthStatus
import com.example.data.model.RepairOutcome
import com.example.data.model.Repairability
import com.example.data.model.RuntimeHealthLevel
import com.example.ui.components.MetaRow
import com.example.ui.components.SettingsSectionLabel
import com.example.ui.components.SetupProgressCard
import com.example.ui.components.StatusTag
import com.example.ui.components.statusBg
import com.example.ui.components.statusFg
import com.example.ui.components.statusLabel
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetaStyle
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.VlcAccent
import com.example.ui.theme.segmentedGroupShape
import com.example.ui.viewmodel.MediaXUiState
import com.example.util.Formatters

private fun engineRowIcon(category: String): ImageVector = when (category) {
    "RUNTIME" -> Icons.Outlined.Memory
    "EXTRACTOR" -> Icons.Outlined.Extension
    "MEDIA" -> Icons.Outlined.VideoSettings
    "CONFIG" -> Icons.Outlined.Settings
    else -> Icons.Outlined.Build
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RepairCenterScreen(
    uiState: MediaXUiState,
    reports: List<DiagnosticReportEntity>,
    history: List<RepairHistoryEntity>,
    onBack: () -> Unit,
    onToggleAutoRepair: (Boolean) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onScanNow: () -> Unit,
    onRepairAll: () -> Unit,
    onRepairComponent: (String) -> Unit,
    onRollbackComponent: (String) -> Unit,
    onOpenEngineDetail: (String) -> Unit,
    onProbeNetwork: () -> Unit,
    onRunTamperedTest: () -> Unit,
    onInjectFault: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onImportYouTubeCookies: (Uri) -> Unit,
    onClearYouTubeCookies: () -> Unit,
    onSavePoTokenProvider: (String) -> Unit,
    onClearHttpDiagnostic: () -> Unit,
    onReportCopied: () -> Unit,
    onRunRuntimeSelfTest: () -> Unit,
    onOpenSetupConsent: () -> Unit = {},
    onRetryCoreSetup: () -> Unit = {},
    onDismissSetupProgress: () -> Unit = {},
    onInstallOptionalEngine: (String) -> Unit = {},
    onOpenDeviceValidation: () -> Unit = {},
    onUpdatePlaylistAudioSettings: ((PlaylistAudioSettings) -> PlaylistAudioSettings) -> Unit = {},
    archiveSettingsSection: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val sem = LocalSemanticColors.current
    var showSelfTest by remember { mutableStateOf(false) }
    var showPoTokenDialog by remember { mutableStateOf(false) }
    var poTokenDraft by remember(uiState.youtubeAuthConfig.poTokenProviderUrl) {
        mutableStateOf(uiState.youtubeAuthConfig.poTokenProviderUrl.orEmpty())
    }
    var poTokenValidationError by remember { mutableStateOf<String?>(null) }

    val cookiePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            onImportYouTubeCookies(uri)
        }
    }

    val nonRepairableReports = remember(reports) {
        reports.filter {
            !it.isResolved && (
                it.repairability == Repairability.MANUAL_ACTION_REQUIRED.name ||
                    it.repairability == Repairability.UNSUPPORTED_EXTERNAL.name
                )
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("repair_center_back"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                title = {
                    Text(
                        text = "System Health & Repair",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 36.dp),
            ) {
                // 1. Top Health Summary Card
                item {
                    HealthSummaryCard(
                        uiState = uiState,
                        onScanNow = onScanNow,
                        onRepairAll = onRepairAll,
                    )
                }

                // 1b. Prominent Device Validation Suite shortcut
                item {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenDeviceValidation)
                            .testTag("open_device_validation_card"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Science,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Device Validation Suite",
                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                )
                                Text(
                                    text = "Live probes, update check, safe download & FFmpeg merge, sandbox repair, sanitized log export",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 2. Preferences (Auto-Repair + VLC + Theme)
                item { SettingsSectionLabel("Automation & Player") }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Auto-repair switch
                        Surface(
                            shape = segmentedGroupShape(0, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoFixHigh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Automatic Self-Repair", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Silently diagnose, verify, and repair engines on launch",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = uiState.autoRepairEnabled,
                                    onCheckedChange = onToggleAutoRepair,
                                    modifier = Modifier.testTag("auto_repair_switch"),
                                )
                            }
                        }

                        // Built-in Media3 VLC-Style Player row
                        Surface(
                            shape = segmentedGroupShape(1, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(Icons.Outlined.PlayCircle, contentDescription = null, tint = VlcAccent)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Built-in Media Player", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Media3 engine • gestures, speed, audio boost & subtitles",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                StatusTag("Ready", sem.healthyFg, sem.healthyBg)
                            }
                        }

                        // Theme mode row
                        Surface(
                            shape = segmentedGroupShape(2, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ThemeMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = uiState.themeMode == mode,
                                            onClick = { onSelectThemeMode(mode) },
                                            label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2a. YouTube Playlist Audio Batch Download Settings
                item { SettingsSectionLabel("YouTube Playlist Audio") }
                item {
                    val pl = uiState.playlistAudioSettings
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Surface(
                            shape = if (pl.enabled) segmentedGroupShape(0, 2) else RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onUpdatePlaylistAudioSettings { s -> s.copy(enabled = !s.enabled) } }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.LibraryMusic,
                                    contentDescription = null,
                                    tint = if (pl.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Enable Playlist Audio Download",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = if (pl.enabled) {
                                            "Active • ${pl.shortSummary()}"
                                        } else {
                                            "When enabled, pasting a YouTube playlist link extracts & downloads every track as audio"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (pl.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = pl.enabled,
                                    onCheckedChange = { checked ->
                                        onUpdatePlaylistAudioSettings { it.copy(enabled = checked) }
                                    },
                                    modifier = Modifier.testTag("playlist_audio_enable_switch"),
                                )
                            }
                        }

                        AnimatedVisibility(visible = pl.enabled) {
                            Surface(
                                shape = segmentedGroupShape(1, 2),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    // Audio Format
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Audio Format", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            PlaylistAudioFormat.entries.forEach { fmt ->
                                                FilterChip(
                                                    selected = pl.format == fmt,
                                                    onClick = { onUpdatePlaylistAudioSettings { it.copy(format = fmt) } },
                                                    label = { Text(fmt.label) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("playlist_format_chip_${fmt.id}"),
                                                )
                                            }
                                        }
                                    }

                                    // Audio Quality / Bitrate
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Audio Quality", style = MaterialTheme.typography.labelLarge)
                                        if (pl.format.supportsBitrate) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                PlaylistAudioQuality.entries.forEach { q ->
                                                    FilterChip(
                                                        selected = pl.quality == q,
                                                        onClick = { onUpdatePlaylistAudioSettings { it.copy(quality = q) } },
                                                        label = { Text(q.label) },
                                                        shape = RoundedCornerShape(10.dp),
                                                        modifier = Modifier
                                                            .defaultMinSize(minHeight = 48.dp)
                                                            .testTag("playlist_quality_chip_${q.kbps}"),
                                                    )
                                                }
                                            }
                                        } else {
                                            Text(
                                                text = if (pl.format == PlaylistAudioFormat.FLAC) {
                                                    "Lossless FLAC output (original stream bitrate preserved)"
                                                } else {
                                                    "Best original audio stream without re-encoding"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }

                                    // Max Tracks
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Max Tracks per Playlist", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            PlaylistMaxItems.entries.forEach { max ->
                                                FilterChip(
                                                    selected = pl.maxItems == max,
                                                    onClick = { onUpdatePlaylistAudioSettings { it.copy(maxItems = max) } },
                                                    label = { Text(max.label) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("playlist_max_chip_${max.limit}"),
                                                )
                                            }
                                        }
                                    }

                                    // Behavior on Extract
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("When Playlist Link is Extracted", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            PlaylistDownloadBehavior.entries.forEach { b ->
                                                FilterChip(
                                                    selected = pl.behavior == b,
                                                    onClick = { onUpdatePlaylistAudioSettings { it.copy(behavior = b) } },
                                                    label = { Text(b.label) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("playlist_behavior_chip_${b.id}"),
                                                )
                                            }
                                        }
                                        Text(
                                            text = pl.behavior.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }

                                    // Toggle options
                                    PlaylistOptionSwitchRow(
                                        title = "Create playlist subfolder",
                                        subtitle = "Group downloaded tracks inside a folder named after the playlist",
                                        checked = pl.createSubfolder,
                                        onCheckedChange = { c -> onUpdatePlaylistAudioSettings { it.copy(createSubfolder = c) } },
                                        testTag = "playlist_subfolder_switch",
                                    )
                                    PlaylistOptionSwitchRow(
                                        title = "Number track filenames",
                                        subtitle = "Prefix files with track order (01_, 02_, …)",
                                        checked = pl.numberFilenames,
                                        onCheckedChange = { c -> onUpdatePlaylistAudioSettings { it.copy(numberFilenames = c) } },
                                        testTag = "playlist_number_files_switch",
                                    )
                                    PlaylistOptionSwitchRow(
                                        title = "Skip already downloaded",
                                        subtitle = "Avoid re-downloading tracks already saved in Vault",
                                        checked = pl.skipExisting,
                                        onCheckedChange = { c -> onUpdatePlaylistAudioSettings { it.copy(skipExisting = c) } },
                                        testTag = "playlist_skip_existing_switch",
                                    )
                                    PlaylistOptionSwitchRow(
                                        title = "Embed cover art (thumbnail)",
                                        subtitle = if (pl.format.supportsCoverEmbed) {
                                            "Write video thumbnail as album artwork"
                                        } else {
                                            "Not supported when keeping Best raw container"
                                        },
                                        checked = pl.embedThumbnail && pl.format.supportsCoverEmbed,
                                        enabled = pl.format.supportsCoverEmbed,
                                        onCheckedChange = { c -> onUpdatePlaylistAudioSettings { it.copy(embedThumbnail = c) } },
                                        testTag = "playlist_embed_thumb_switch",
                                    )
                                    PlaylistOptionSwitchRow(
                                        title = "Embed track metadata",
                                        subtitle = "Write title, artist, and album tags via FFmpeg",
                                        checked = pl.embedMetadata,
                                        onCheckedChange = { c -> onUpdatePlaylistAudioSettings { it.copy(embedMetadata = c) } },
                                        testTag = "playlist_embed_meta_switch",
                                    )
                                }
                            }
                        }
                    }
                }

                if (archiveSettingsSection != null) {
                    item {
                        SettingsSectionLabel("Audio Archive (Cloud Music Library)")
                    }
                    item {
                        archiveSettingsSection()
                    }
                }

                // 2b. Live Embedded Python Runtime & Native Binary Self-Test
                val runtimeCaps = uiState.runtimeCapabilities
                val runtimeProbe = uiState.runtimeProbe
                if (runtimeCaps != null || runtimeProbe != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            SettingsSectionLabel("Embedded Runtime Status")
                            TextButton(
                                onClick = onRunRuntimeSelfTest,
                                enabled = !uiState.isProbingRuntime,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("run_runtime_selftest_button"),
                            ) {
                                if (uiState.isProbingRuntime) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Testing…")
                                } else {
                                    Text("Run Self-Test")
                                }
                            }
                        }
                    }
                    item {
                        data class RuntimeStatusRow(
                            val label: String,
                            val detail: String,
                            val badge: String,
                            val ok: Boolean,
                            val isError: Boolean = false,
                            val actionEngineId: String? = null,
                            val actionLabel: String = "Install",
                        )
                        val coreRows = buildList {
                            val pyVerified = runtimeProbe?.pythonAvailable == true
                            val pyDetected = runtimeCaps?.hasEmbeddedPython == true
                            add(
                                RuntimeStatusRow(
                                    label = "CPython Runtime",
                                    detail = runtimeCaps?.pythonDetail ?: "Pending runtime probe…",
                                    badge = when {
                                        pyVerified -> "Verified"
                                        runtimeProbe != null && !pyVerified -> "Failed"
                                        pyDetected -> "Detected"
                                        else -> "Missing"
                                    },
                                    ok = pyVerified || (runtimeProbe == null && pyDetected),
                                    isError = runtimeProbe != null && !pyVerified,
                                ),
                            )
                            val ytVerified = runtimeProbe?.isYtDlpReady == true
                            val ytDetected = runtimeCaps?.hasExecutableYtDlp == true
                            add(
                                RuntimeStatusRow(
                                    label = "yt-dlp Engine",
                                    detail = runtimeCaps?.ytDlpDetail ?: "Pending runtime probe…",
                                    badge = when {
                                        ytVerified -> "Verified"
                                        runtimeProbe != null && !ytVerified -> "Failed"
                                        ytDetected -> "Detected"
                                        else -> "Missing"
                                    },
                                    ok = ytVerified || (runtimeProbe == null && ytDetected),
                                    isError = runtimeProbe != null && !ytVerified,
                                ),
                            )
                            val qjsBin = runtimeProbe?.binaries?.firstOrNull { it.key == "quickjs" }
                            val qjsVerified = qjsBin?.available == true && (qjsBin.evalOk != false)
                            val qjsDetected = runtimeCaps?.hasJsRuntime == true
                            add(
                                RuntimeStatusRow(
                                    label = "QuickJS Runtime",
                                    detail = runtimeCaps?.jsRuntimeDetail ?: "Pending runtime probe…",
                                    badge = when {
                                        qjsVerified -> "Verified"
                                        runtimeProbe != null && !qjsVerified -> "Failed"
                                        qjsDetected -> "Detected"
                                        else -> "Missing"
                                    },
                                    ok = qjsVerified || (runtimeProbe == null && qjsDetected),
                                    isError = runtimeProbe != null && !qjsVerified,
                                ),
                            )
                            val ffBin = runtimeProbe?.binaries?.firstOrNull { it.key == "ffmpeg" }
                            val ffVerified = ffBin?.available == true && (ffBin.smokeOk != false)
                            val ffDetected = runtimeCaps?.hasNativeFfmpeg == true
                            add(
                                RuntimeStatusRow(
                                    label = "FFmpeg",
                                    detail = buildString {
                                        append(runtimeCaps?.ffmpegDetail ?: "Pending runtime probe…")
                                        val smoke = ffBin?.smokeDetail
                                        if (!smoke.isNullOrBlank()) {
                                            append(" • ")
                                            append(smoke)
                                        }
                                    },
                                    badge = when {
                                        ffVerified -> "Verified"
                                        runtimeProbe != null && !ffVerified -> "Failed"
                                        ffDetected -> "Detected"
                                        else -> "Missing"
                                    },
                                    ok = ffVerified || (runtimeProbe == null && ffDetected),
                                    isError = runtimeProbe != null && !ffVerified,
                                ),
                            )
                            val optionalModuleIds = setOf("gallery_dl", "streamlink", "you_get")
                            runtimeProbe?.packages?.filter { it.moduleName != "yt_dlp" }?.forEach { pkg ->
                                val isOptional = pkg.moduleName in optionalModuleIds
                                val extRec = if (isOptional) {
                                    uiState.externalEngines.firstOrNull { it.id == pkg.moduleName }
                                } else {
                                    null
                                }
                                val solverSuffix = if (pkg.moduleName == "yt_dlp_ejs") {
                                    when (pkg.solverAssetsOk) {
                                        true -> " • JS solver OK"
                                        false -> " • JS solver missing"
                                        null -> ""
                                    }
                                } else {
                                    ""
                                }
                                val pkgOk = pkg.available && (pkg.moduleName != "yt_dlp_ejs" || pkg.solverAssetsOk != false)
                                val isOptionalUninstalled = isOptional && !pkg.available &&
                                    (extRec == null || extRec.state == EngineInstallState.NOT_INSTALLED)
                                val isPendingRestart = isOptional && extRec?.state == EngineInstallState.PENDING_RESTART
                                add(
                                    RuntimeStatusRow(
                                        label = pkg.displayName,
                                        detail = when {
                                            pkg.available -> "Imported v${pkg.version ?: "ok"}$solverSuffix"
                                            isPendingRestart -> "Updated — restart MediaX to activate & verify"
                                            isOptionalUninstalled -> "Optional engine • tap Install to download from official PyPI"
                                            else -> pkg.error ?: "Import failed"
                                        },
                                        badge = when {
                                            pkgOk -> "Verified"
                                            isPendingRestart -> "Restart required"
                                            isOptionalUninstalled -> "Optional"
                                            else -> "Failed"
                                        },
                                        ok = pkgOk,
                                        isError = !pkgOk && !isOptionalUninstalled && !isPendingRestart,
                                        actionEngineId = when {
                                            isOptionalUninstalled -> pkg.moduleName
                                            isOptional && !pkg.available && !isPendingRestart -> pkg.moduleName
                                            else -> null
                                        },
                                        actionLabel = if (isOptionalUninstalled) "Install" else "Retry",
                                    ),
                                )
                            }
                            runtimeProbe?.binaries?.filter { it.key == "ffprobe" }?.forEach { bin ->
                                add(
                                    RuntimeStatusRow(
                                        label = bin.displayName,
                                        detail = if (bin.available) {
                                            buildString {
                                                append(bin.version?.take(72) ?: "Executed ok")
                                                if (!bin.arch.isNullOrBlank()) append(" • ${bin.arch}")
                                            }
                                        } else {
                                            bin.error ?: "Binary unavailable"
                                        },
                                        badge = if (bin.available) "Verified" else "Failed",
                                        ok = bin.available,
                                        isError = !bin.available,
                                    ),
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            coreRows.forEachIndexed { idx, row ->
                                val tagFg = when {
                                    row.ok -> sem.healthyFg
                                    row.isError -> sem.errorFg
                                    else -> sem.warningFg
                                }
                                val tagBg = when {
                                    row.ok -> sem.healthyBg
                                    row.isError -> sem.errorBg
                                    else -> sem.warningBg
                                }
                                Surface(
                                    shape = segmentedGroupShape(idx, coreRows.size),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Memory,
                                            contentDescription = null,
                                            tint = tagFg,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(row.label, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
                                            Text(
                                                text = row.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (row.actionEngineId != null) {
                                            FilledTonalButton(
                                                onClick = { onInstallOptionalEngine(row.actionEngineId) },
                                                enabled = uiState.installingOptionalEngineId == null,
                                                shape = CircleShape,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("health_install_${row.actionEngineId}"),
                                            ) {
                                                Text(
                                                    if (uiState.installingOptionalEngineId == row.actionEngineId) {
                                                        "Installing…"
                                                    } else {
                                                        row.actionLabel
                                                    },
                                                )
                                            }
                                        } else {
                                            StatusTag(
                                                label = row.badge,
                                                fg = tagFg,
                                                bg = tagBg,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Runtime & Engines (Settings-style grouped list)
                item { SettingsSectionLabel("Runtime & Engines") }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        uiState.engines.forEachIndexed { idx, engine ->
                            EngineSettingsRow(
                                engine = engine,
                                index = idx,
                                count = uiState.engines.size,
                                onRowClick = { onOpenEngineDetail(engine.id) },
                                onRepairClick = { onRepairComponent(engine.id) },
                            )
                        }
                    }
                }

                // 4. Storage & Network
                item { SettingsSectionLabel("Storage & Network") }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val storage = uiState.storage
                        val net = uiState.network
                        val groupCount = 3

                        // Storage bar
                        Surface(
                            shape = segmentedGroupShape(0, groupCount),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Outlined.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("App-Private Storage", style = MaterialTheme.typography.titleMedium)
                                        if (storage != null) {
                                            Text(
                                                "${Formatters.bytes(storage.deviceFreeBytes)} free of ${Formatters.bytes(storage.deviceTotalBytes)}",
                                                style = TabularNumberStyle,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                if (storage != null && storage.deviceTotalBytes > 0L) {
                                    val usedRatio = ((storage.deviceTotalBytes - storage.deviceFreeBytes).toFloat() /
                                        storage.deviceTotalBytes.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { usedRatio },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape),
                                    )
                                    MetaRow("Active engines", Formatters.bytes(storage.activeEngineBytes))
                                    MetaRow("Rollback snapshots", Formatters.bytes(storage.previousBackupBytes))
                                }
                            }
                        }

                        // Vault Preservation
                        Surface(
                            shape = segmentedGroupShape(1, groupCount),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.FolderSpecial, contentDescription = null, tint = sem.healthyFg)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Downloads Vault", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (storage != null) "${storage.vaultFileCount} file(s) protected during repairs" else "Checking…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                StatusTag(
                                    label = if (storage?.vaultIntact == false) "Changed" else "Intact",
                                    fg = if (storage?.vaultIntact == false) sem.errorFg else sem.healthyFg,
                                    bg = if (storage?.vaultIntact == false) sem.errorBg else sem.healthyBg,
                                )
                            }
                        }

                        // HTTPS Manifest Connectivity
                        Surface(
                            shape = segmentedGroupShape(2, groupCount),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.NetworkCheck, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Manifest Connectivity", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = when {
                                            net == null -> "Pending probe"
                                            net.tlsReachable -> "HTTPS connected (${net.latencyMs ?: 0}ms)"
                                            else -> "${net.transportType} • Offline vault active"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = onProbeNetwork,
                                    enabled = !uiState.isProbingNetwork,
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    if (uiState.isProbingNetwork) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("Probe")
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Updates, Trust & Safety
                item { SettingsSectionLabel("Updates & Safety") }
                item {
                    val manifest = uiState.manifest
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Surface(
                            shape = segmentedGroupShape(0, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Outlined.Key, contentDescription = null, tint = sem.healthyFg)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Signed Package Manifest", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "Pinned key • ${TrustedKeyPin.ALGORITHM}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    StatusTag(
                                        label = if (manifest?.signatureValid == true) "Verified" else "Invalid",
                                        fg = if (manifest?.signatureValid == true) sem.healthyFg else sem.errorFg,
                                        bg = if (manifest?.signatureValid == true) sem.healthyBg else sem.errorBg,
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                MetaRow("Manifest", manifest?.manifestVersion ?: "—", mono = true)
                                MetaRow("Key ID", TrustedKeyPin.KEY_ID, mono = true)
                                MetaRow("Transport", "HTTPS only")
                            }
                        }

                        Surface(
                            shape = segmentedGroupShape(1, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Offline Backup Packages", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${uiState.engines.count { it.offlineBackupAvailable }} signed bundle(s) ready offline",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = onRunTamperedTest, modifier = Modifier.height(48.dp)) {
                                    Text("Test Sig")
                                }
                            }
                        }

                        Surface(
                            shape = segmentedGroupShape(2, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Dynamic Code Guardrails", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Blocks .dex, .jar, .so, .apk inside engine updates",
                                        style = MonoMetaStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // 5b. YouTube Access & 403 Recovery
                item { SettingsSectionLabel("YouTube Access & 403 Recovery") }
                item {
                    val authCfg = uiState.youtubeAuthConfig
                    val lastDiag = uiState.lastHttpDiagnostic
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Optional YouTube Cookies row
                        Surface(
                            shape = segmentedGroupShape(0, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Cookie,
                                    contentDescription = null,
                                    tint = if (authCfg.hasCookies) sem.healthyFg else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Optional YouTube Cookies", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = if (authCfg.hasCookies) {
                                            "Saved for ${authCfg.cookieDomainCount} YouTube domain(s) (redacted)"
                                        } else {
                                            "Import Netscape cookies.txt for authorized content"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (authCfg.hasCookies) {
                                    TextButton(
                                        onClick = onClearYouTubeCookies,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("clear_yt_cookies_button"),
                                    ) {
                                        Text("Clear")
                                    }
                                }
                                TextButton(
                                    onClick = { cookiePicker.launch(arrayOf("text/plain", "*/*")) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("import_yt_cookies_button"),
                                ) {
                                    Text("Import")
                                }
                            }
                        }

                        // Optional PO Token Provider row
                        Surface(
                            shape = segmentedGroupShape(1, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = if (authCfg.hasPoTokenProvider) sem.healthyFg else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("PO Token Provider (Optional)", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = authCfg.poTokenProviderUrl?.let { "HTTPS endpoint configured" }
                                            ?: "Legitimate HTTPS provider only (never forged)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (authCfg.hasPoTokenProvider) {
                                    TextButton(
                                        onClick = { onSavePoTokenProvider("") },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("clear_po_token_button"),
                                    ) {
                                        Text("Clear")
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        poTokenDraft = authCfg.poTokenProviderUrl.orEmpty()
                                        poTokenValidationError = null
                                        showPoTokenDialog = true
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("configure_po_token_button"),
                                ) {
                                    Text(if (authCfg.hasPoTokenProvider) "Edit" else "Set")
                                }
                            }
                        }

                        // Last HTTP 403/429 Diagnostic status row
                        Surface(
                            shape = segmentedGroupShape(2, 3),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.NetworkCheck,
                                    contentDescription = null,
                                    tint = when {
                                        lastDiag == null || lastDiag.verifiedWorking -> sem.healthyFg
                                        lastDiag.httpStatusCode == 429 -> sem.warningFg
                                        else -> sem.errorFg
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Last HTTP 403/429 Diagnostic", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = if (lastDiag != null) {
                                            "HTTP ${lastDiag.httpStatusCode ?: "—"} • ${lastDiag.stage.label}${if (lastDiag.verifiedWorking) " • Verified fixed" else ""}"
                                        } else {
                                            "No recent 403/429 errors"
                                        },
                                        style = MonoMetaStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (lastDiag != null) {
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("MediaX HTTP Diagnostic", lastDiag.toSanitizedReportText()))
                                            onReportCopied()
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("settings_copy_403_report_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = "Copy sanitized diagnostic report",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        onClick = onClearHttpDiagnostic,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("settings_clear_403_report_button"),
                                    ) {
                                        Text("Clear")
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Failure Transparency
                if (nonRepairableReports.isNotEmpty()) {
                    item { SettingsSectionLabel("Manual Action & Limits") }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            nonRepairableReports.forEach { report ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = report.issueTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = report.recommendedFix,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (report.componentId == "storage_system" || report.componentId == "core_host_runtime") {
                                            TextButton(
                                                onClick = onOpenAppSettings,
                                                contentPadding = PaddingValues(horizontal = 0.dp),
                                            ) {
                                                Text(stringResource(R.string.action_open_settings))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 7. Repair History
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        SettingsSectionLabel("Repair History (${history.size})")
                        if (history.isNotEmpty()) {
                            IconButton(
                                onClick = onClearHistory,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteSweep,
                                    contentDescription = "Clear history",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                if (history.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = "No repairs recorded yet.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            history.take(20).forEachIndexed { idx, entry ->
                                val fg = when (entry.outcome) {
                                    RepairOutcome.SUCCESS.name -> sem.healthyFg
                                    RepairOutcome.ROLLED_BACK.name -> sem.warningFg
                                    else -> sem.errorFg
                                }
                                val bg = when (entry.outcome) {
                                    RepairOutcome.SUCCESS.name -> sem.healthyBg
                                    RepairOutcome.ROLLED_BACK.name -> sem.warningBg
                                    else -> sem.errorBg
                                }
                                Surface(
                                    shape = segmentedGroupShape(idx, minOf(history.size, 20)),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = entry.componentName,
                                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            StatusTag(
                                                label = entry.actionType.lowercase().replaceFirstChar { it.uppercase() },
                                                fg = fg,
                                                bg = bg,
                                            )
                                        }
                                        Text(
                                            text = "${entry.fromVersion ?: "—"} → ${entry.toVersion ?: "—"} • ${Formatters.timestamp(entry.timestamp)}",
                                            style = MonoMetaStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = entry.details,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (entry.actionType != "ROLLBACK" && entry.outcome == RepairOutcome.SUCCESS.name) {
                                            TextButton(
                                                onClick = { onRollbackComponent(entry.componentId) },
                                                contentPadding = PaddingValues(horizontal = 0.dp),
                                            ) {
                                                Text("Roll back")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 7b. External Engines & On-Demand Downloads
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        SettingsSectionLabel("External Engines & Updates")
                        TextButton(
                            onClick = {
                                if (uiState.consentState == com.example.core.engine.SetupConsentState.ACCEPTED) {
                                    onRetryCoreSetup()
                                } else {
                                    onOpenSetupConsent()
                                }
                            },
                            enabled = uiState.setupProgress?.isRunning != true,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("check_external_updates_button"),
                        ) {
                            Text(
                                if (uiState.consentState == com.example.core.engine.SetupConsentState.ACCEPTED) "Check Updates" else "Run Setup",
                            )
                        }
                    }
                }
                val activeSetup = uiState.setupProgress
                if (activeSetup != null) {
                    item {
                        SetupProgressCard(
                            progress = activeSetup,
                            onRetry = onRetryCoreSetup,
                            onDismiss = onDismissSetupProgress,
                        )
                    }
                }
                if (uiState.externalEngines.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            uiState.externalEngines.forEachIndexed { idx, rec ->
                                val badgeFg = when (rec.state) {
                                    EngineInstallState.READY -> sem.healthyFg
                                    EngineInstallState.FAILED -> sem.errorFg
                                    EngineInstallState.PENDING_RESTART -> sem.warningFg
                                    EngineInstallState.UPDATE_AVAILABLE,
                                    EngineInstallState.DOWNLOADING,
                                    EngineInstallState.VERIFYING,
                                    EngineInstallState.INSTALLING,
                                    -> MaterialTheme.colorScheme.primary
                                    else -> sem.warningFg
                                }
                                val badgeBg = when (rec.state) {
                                    EngineInstallState.READY -> sem.healthyBg
                                    EngineInstallState.FAILED -> sem.errorBg
                                    EngineInstallState.PENDING_RESTART -> sem.warningBg
                                    EngineInstallState.UPDATE_AVAILABLE,
                                    EngineInstallState.DOWNLOADING,
                                    EngineInstallState.VERIFYING,
                                    EngineInstallState.INSTALLING,
                                    -> MaterialTheme.colorScheme.primaryContainer
                                    else -> sem.warningBg
                                }
                                Surface(
                                    shape = segmentedGroupShape(idx, uiState.externalEngines.size),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rec.displayName, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
                                            Text(
                                                text = rec.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val canInstallOptional = !rec.isCore &&
                                            rec.deliveryMode == UpstreamDeliveryMode.RUNTIME_PYTHON_WHEEL &&
                                            rec.state != EngineInstallState.READY &&
                                            rec.state != EngineInstallState.PENDING_RESTART
                                        if (canInstallOptional) {
                                            FilledTonalButton(
                                                onClick = { onInstallOptionalEngine(rec.id) },
                                                enabled = uiState.installingOptionalEngineId == null,
                                                shape = CircleShape,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("install_optional_${rec.id}"),
                                            ) {
                                                Text(
                                                    if (uiState.installingOptionalEngineId == rec.id) "Installing…" else "Install",
                                                )
                                            }
                                        } else {
                                            StatusTag(
                                                label = rec.state.label,
                                                fg = badgeFg,
                                                bg = badgeBg,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 7c. Diagnostics Info
                item { SettingsSectionLabel("Diagnostics Info") }
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MetaRow("App version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", mono = true)
                            MetaRow("Supported ABIs", android.os.Build.SUPPORTED_ABIS.joinToString(", "), mono = true)
                            MetaRow("External storage", Formatters.bytes(uiState.externalStorageBytes), mono = true)
                            MetaRow(
                                "Last update check",
                                if (uiState.lastUpdateCheckMs > 0L) Formatters.timestamp(uiState.lastUpdateCheckMs) else "Not checked yet",
                            )
                            MetaRow(
                                "Last healthy check",
                                if (uiState.lastSuccessfulHealthCheckMs > 0L) Formatters.timestamp(uiState.lastSuccessfulHealthCheckMs) else "Not verified yet",
                            )
                            MetaRow(
                                "Upstream sources",
                                UpstreamEngineSources.all.joinToString(", ") { it.displayName },
                            )
                        }
                    }
                }

                // 8. Collapsible Sandbox Self-Test Lab
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSelfTest = !showSelfTest }
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Outlined.Science, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Diagnostic Self-Test", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Inject a sandbox fault to verify detection & repair",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    imageVector = if (showSelfTest) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AnimatedVisibility(visible = showSelfTest) {
                                Column(
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = { onInjectFault("corrupt_extractor") },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Corrupt Extractor", maxLines = 1)
                                        }
                                        FilledTonalButton(
                                            onClick = { onInjectFault("missing_python") },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Drop Py Module", maxLines = 1)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = { onInjectFault("ffmpeg_fault") },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("FFmpeg Fault", maxLines = 1)
                                        }
                                        FilledTonalButton(
                                            onClick = onRunTamperedTest,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Tampered Sig", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPoTokenDialog) {
        AlertDialog(
            onDismissRequest = { showPoTokenDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Key,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text("PO Token Provider") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter an optional, legitimate HTTPS PO Token provider endpoint. MediaX never fabricates tokens or allows plain HTTP endpoints.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = poTokenDraft,
                        onValueChange = {
                            poTokenDraft = it
                            poTokenValidationError = null
                        },
                        label = { Text("HTTPS Provider URL") },
                        placeholder = { Text("https://provider.example/token") },
                        singleLine = true,
                        isError = poTokenValidationError != null,
                        supportingText = poTokenValidationError?.let { err -> { Text(err) } },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("po_token_url_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = poTokenDraft.trim()
                        if (trimmed.isNotEmpty() && !trimmed.startsWith("https://", ignoreCase = true)) {
                            poTokenValidationError = "Endpoint must start with https://"
                            return@Button
                        }
                        onSavePoTokenProvider(trimmed)
                        showPoTokenDialog = false
                    },
                    shape = CircleShape,
                    modifier = Modifier.testTag("save_po_token_button"),
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPoTokenDialog = false },
                    modifier = Modifier.testTag("cancel_po_token_button"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun HealthSummaryCard(
    uiState: MediaXUiState,
    onScanNow: () -> Unit,
    onRepairAll: () -> Unit,
) {
    val summary = uiState.summary
    val sem = LocalSemanticColors.current
    val repairableIssues = summary.autoRepairableCount
    val manualIssues = summary.realManualIssueCount
    val totalIssues = repairableIssues + manualIssues
    val healthLevel = when {
        uiState.setupProgress?.isRunning == true -> RuntimeHealthLevel.INSTALLING
        uiState.isAutoHealing || uiState.isRepairRunning -> RuntimeHealthLevel.REPAIRING
        else -> summary.overallHealthLevel
    }
    val iconFg = when (healthLevel) {
        RuntimeHealthLevel.HEALTHY -> sem.healthyFg
        RuntimeHealthLevel.DEGRADED -> sem.warningFg
        RuntimeHealthLevel.UNHEALTHY -> sem.errorFg
        RuntimeHealthLevel.INSTALLING, RuntimeHealthLevel.REPAIRING -> MaterialTheme.colorScheme.primary
        RuntimeHealthLevel.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconBg = when (healthLevel) {
        RuntimeHealthLevel.HEALTHY -> sem.healthyBg
        RuntimeHealthLevel.DEGRADED -> sem.warningBg
        RuntimeHealthLevel.UNHEALTHY -> sem.errorBg
        RuntimeHealthLevel.INSTALLING, RuntimeHealthLevel.REPAIRING -> MaterialTheme.colorScheme.primaryContainer
        RuntimeHealthLevel.PENDING -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val headline = when {
        healthLevel == RuntimeHealthLevel.INSTALLING -> "Installing engines…"
        healthLevel == RuntimeHealthLevel.REPAIRING && manualIssues == 0 -> "Repairing engines…"
        healthLevel == RuntimeHealthLevel.PENDING -> "Setup pending consent"
        healthLevel == RuntimeHealthLevel.HEALTHY && totalIssues == 0 -> "All engines healthy"
        healthLevel == RuntimeHealthLevel.UNHEALTHY && summary.criticalRuntimeMissingCount > 0 ->
            "${summary.criticalRuntimeMissingCount} critical engine(s) failed"
        totalIssues == 1 -> "1 issue needs attention"
        totalIssues > 1 -> "$totalIssues issues need attention"
        healthLevel == RuntimeHealthLevel.DEGRADED -> "Runtime check incomplete"
        else -> "Runtime needs attention"
    }
    val issues = repairableIssues

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = iconBg,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (uiState.isScanning || uiState.isAutoHealing || uiState.isRepairRunning || healthLevel == RuntimeHealthLevel.INSTALLING) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp, color = iconFg)
                    } else {
                        Icon(
                            imageVector = when (healthLevel) {
                                RuntimeHealthLevel.HEALTHY -> Icons.Outlined.CheckCircle
                                RuntimeHealthLevel.DEGRADED, RuntimeHealthLevel.UNHEALTHY -> Icons.Outlined.WarningAmber
                                RuntimeHealthLevel.INSTALLING, RuntimeHealthLevel.REPAIRING, RuntimeHealthLevel.PENDING -> Icons.Outlined.Info
                            },
                            contentDescription = null,
                            tint = iconFg,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Checked ${Formatters.timestamp(summary.lastScanEpochMs)}",
                    style = TabularNumberStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (issues > 0 && !uiState.isAutoHealing) {
                Button(
                    onClick = onRepairAll,
                    shape = CircleShape,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("repair_all_button"),
                ) {
                    Text("Repair All")
                }
            } else {
                FilledTonalButton(
                    onClick = onScanNow,
                    enabled = !uiState.isScanning && !uiState.isAutoHealing,
                    shape = CircleShape,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("scan_system_button"),
                ) {
                    Text("Scan Now")
                }
            }
        }
    }
}

@Composable
private fun EngineSettingsRow(
    engine: EngineStatus,
    index: Int,
    count: Int,
    onRowClick: () -> Unit,
    onRepairClick: () -> Unit,
) {
    val fg = statusFg(engine.status)
    val needsAction = engine.status == HealthStatus.CRITICAL || engine.hasUpdate

    Surface(
        shape = segmentedGroupShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRowClick)
            .testTag("engine_row_${engine.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = engineRowIcon(engine.category),
                contentDescription = stringResource(R.string.cd_engine_icon),
                tint = if (needsAction) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = engine.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = engine.activeVersion ?: "none",
                            style = MonoMetaStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(fg),
                        )
                        Text(
                            text = statusLabel(engine.status),
                            style = MaterialTheme.typography.bodySmall,
                            color = fg,
                        )
                    }
                }
            }
            if (needsAction) {
                FilledTonalButton(
                    onClick = onRepairClick,
                    shape = CircleShape,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("repair_button_${engine.id}"),
                ) {
                    Text(if (engine.status == HealthStatus.CRITICAL) "Repair" else "Update")
                }
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlaylistOptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

