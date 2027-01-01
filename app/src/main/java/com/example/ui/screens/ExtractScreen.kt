package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.extractor.ActiveDownloadState
import com.example.core.extractor.DownloadTaskStatus
import com.example.core.extractor.ExtractedMedia
import com.example.core.extractor.ExtractionState
import com.example.core.extractor.MediaFormatOption
import com.example.core.extractor.PlaylistTrackItem
import com.example.core.extractor.StreamKind
import com.example.data.local.DownloadedMediaEntity
import com.example.data.model.HealthStatus
import com.example.data.model.RuntimeHealthLevel
import com.example.ui.components.Http403DiagnosticCard
import com.example.ui.components.MetaRow
import com.example.ui.components.SettingsSectionLabel
import com.example.ui.components.StatusTag
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetaStyle
import com.example.ui.theme.TabularNumberStyle
import com.example.ui.theme.VlcAccent
import com.example.ui.theme.segmentedGroupShape
import com.example.ui.viewmodel.MediaXUiState
import com.example.util.Formatters

private fun resolveDisplayName(context: Context, uri: Uri): String {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Local Media"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtractScreen(
    uiState: MediaXUiState,
    downloadedItems: List<DownloadedMediaEntity>,
    onUrlChange: (String) -> Unit,
    onExtract: () -> Unit,
    onSelectFormat: (String) -> Unit,
    onDownloadSelected: () -> Unit,
    onPreviewFormat: (String, MediaFormatOption) -> Unit,
    onOpenLocalMedia: (Uri, String) -> Unit,
    onCancelDownload: () -> Unit,
    onDismissDownload: () -> Unit,
    onRepairAndRetry: (String, String) -> Unit,
    onPlayMedia: (DownloadedMediaEntity) -> Unit,
    onExportToPublic: (DownloadedMediaEntity) -> Unit,
    onDeleteItem: (DownloadedMediaEntity) -> Unit,
    onOpenRepairCenter: () -> Unit,
    onRunHttp403Recovery: () -> Unit,
    onDismissHttpDiagnostic: () -> Unit,
    onReportCopied: () -> Unit,
    onDownloadPlaylistAudio: (ExtractedMedia, List<PlaylistTrackItem>) -> Unit = { _, _ -> },
    onOpenArchiveLibrary: () -> Unit = {},
    archiveEnabled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val sem = LocalSemanticColors.current
    val manualIssueCount = uiState.summary.realManualIssueCount
    val attentionCount = if (uiState.isAutoHealing) {
        manualIssueCount
    } else {
        uiState.summary.autoRepairableCount + manualIssueCount
    }
    var pendingDeleteItem by remember { mutableStateOf<DownloadedMediaEntity?>(null) }
    var pendingDownloadAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val currentSuccessUrl = (uiState.extractionState as? ExtractionState.Success)?.media?.sourceUrl
    var formatFilter by remember(currentSuccessUrl) { mutableStateOf(FormatListFilter.ALL) }

    val localMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            onOpenLocalMedia(uri, resolveDisplayName(context, uri))
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Always proceed with download even if notification permission is denied.
        val action = pendingDownloadAction
        pendingDownloadAction = null
        action?.invoke()
    }

    val runWithOptionalNotifPrompt: (() -> Unit) -> Unit = { action ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = context.getSharedPreferences("mediax_prefs", Context.MODE_PRIVATE)
            val alreadyGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            val alreadyAsked = prefs.getBoolean("notif_permission_asked", false)
            if (!alreadyGranted && !alreadyAsked) {
                prefs.edit().putBoolean("notif_permission_asked", true).apply()
                pendingDownloadAction = action
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                action()
            }
        } else {
            action()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (uiState.setupProgress?.isRunning == true) {
                            StatusTag(
                                label = "Installing…",
                                fg = MaterialTheme.colorScheme.primary,
                                bg = MaterialTheme.colorScheme.primaryContainer,
                            )
                        } else if (uiState.isAutoHealing && attentionCount == 0) {
                            StatusTag(
                                label = "Auto-healing…",
                                fg = MaterialTheme.colorScheme.primary,
                                bg = MaterialTheme.colorScheme.primaryContainer,
                            )
                        } else if (uiState.summary.overallHealthLevel == RuntimeHealthLevel.PENDING) {
                            StatusTag(
                                label = "Setup pending",
                                fg = sem.warningFg,
                                bg = sem.warningBg,
                            )
                        } else if (attentionCount == 0 && uiState.summary.overallHealthLevel == RuntimeHealthLevel.HEALTHY) {
                            StatusTag(
                                label = "Ready",
                                fg = sem.healthyFg,
                                bg = sem.healthyBg,
                            )
                        } else if (attentionCount == 0 && uiState.summary.overallHealthLevel == RuntimeHealthLevel.UNHEALTHY) {
                            StatusTag(
                                label = "Unhealthy",
                                fg = sem.errorFg,
                                bg = sem.errorBg,
                            )
                        } else if (attentionCount > 0) {
                            StatusTag(
                                label = if (attentionCount == 1) "1 issue" else "$attentionCount issues",
                                fg = if (manualIssueCount > 0) sem.errorFg else sem.warningFg,
                                bg = if (manualIssueCount > 0) sem.errorBg else sem.warningBg,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenArchiveLibrary,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("open_archive_library_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LibraryMusic,
                            contentDescription = "Open Audio Archive Library",
                            tint = if (archiveEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(
                        onClick = onOpenRepairCenter,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("open_repair_center_button"),
                    ) {
                        BadgedBox(
                            badge = {
                                if (attentionCount > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError,
                                        modifier = Modifier.testTag("settings_issue_badge"),
                                    ) {
                                        Text(
                                            text = if (attentionCount > 99) "99+" else attentionCount.toString(),
                                            style = TabularNumberStyle.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onError,
                                            ),
                                        )
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = if (attentionCount > 0) {
                                    "${stringResource(R.string.cd_open_repair_center)} ($attentionCount issue${if (attentionCount > 1) "s" else ""})"
                                } else {
                                    stringResource(R.string.cd_open_repair_center)
                                },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Clean Link Input Card
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = uiState.inputUrl,
                                onValueChange = onUrlChange,
                                placeholder = {
                                    Text(
                                        text = "Paste media link (.mp4, .m3u8, or page URL)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Link,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                trailingIcon = {
                                    if (uiState.inputUrl.isNotEmpty()) {
                                        IconButton(
                                            onClick = { onUrlChange("") },
                                            modifier = Modifier.testTag("clear_url_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Clear,
                                                contentDescription = stringResource(R.string.cd_clear_url),
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                                                if (clip.isNotEmpty()) onUrlChange(clip)
                                            },
                                            modifier = Modifier.testTag("paste_url_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ContentPaste,
                                                contentDescription = stringResource(R.string.cd_paste_url),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        focusManager.clearFocus()
                                        onExtract()
                                    },
                                ),
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("extract_url_input"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onExtract()
                                    },
                                    enabled = uiState.extractionState !is ExtractionState.Extracting && uiState.inputUrl.isNotBlank(),
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("extract_media_button"),
                                ) {
                                    if (uiState.extractionState is ExtractionState.Extracting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Extracting…")
                                    } else {
                                        Text("Extract Media")
                                    }
                                }
                                FilledTonalButton(
                                    onClick = {
                                        localMediaPicker.launch(arrayOf("video/*", "audio/*"))
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("open_local_media_button"),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.FolderOpen,
                                        contentDescription = stringResource(R.string.action_open_local_media),
                                        tint = VlcAccent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open File")
                                }
                            }

                            AnimatedVisibility(visible = uiState.playlistAudioSettings.enabled) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable(onClick = onOpenRepairCenter)
                                        .testTag("playlist_mode_active_pill"),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.LibraryMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "Playlist Audio ON • ${uiState.playlistAudioSettings.shortSummary()}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "Settings",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Active Download Card
                item {
                    AnimatedVisibility(visible = uiState.activeDownload != null) {
                        if (uiState.activeDownload != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            ActiveDownloadTile(
                                download = uiState.activeDownload,
                                onCancel = onCancelDownload,
                                onDismiss = onDismissDownload,
                            )
                        }
                    }
                }

                // YouTube HTTP 403 / 429 Self-Repair Diagnostic Card
                val httpDiag = uiState.lastHttpDiagnostic
                if (httpDiag != null) {
                    item {
                        Http403DiagnosticCard(
                            report = httpDiag,
                            isRecovering = uiState.isRecoveringHttp403,
                            onRunRecovery = onRunHttp403Recovery,
                            onOpenSettings = onOpenRepairCenter,
                            onDismiss = onDismissHttpDiagnostic,
                            onCopied = onReportCopied,
                        )
                    }
                }

                // Extraction State Output
                when (val ext = uiState.extractionState) {
                    is ExtractionState.Idle -> Unit

                    is ExtractionState.Extracting -> {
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
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.5.dp,
                                    )
                                    Text(
                                        text = ext.stage,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    is ExtractionState.EngineFault -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = sem.errorBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = sem.errorFg)
                                        Text(ext.title, style = MaterialTheme.typography.titleMedium, color = sem.errorFg)
                                    }
                                    Text(ext.detail, style = MaterialTheme.typography.bodySmall, color = sem.errorFg)
                                    Button(
                                        onClick = { onRepairAndRetry(ext.engineId, ext.url) },
                                        shape = CircleShape,
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Repair & Retry")
                                    }
                                }
                            }
                        }
                    }

                    is ExtractionState.Error -> {
                        if (ext.diagnosticReport == null || uiState.lastHttpDiagnostic == null) {
                            item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (ext.isDrmOrUnsupported) MaterialTheme.colorScheme.surfaceContainer else sem.errorBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Icon(
                                        imageVector = if (ext.isDrmOrUnsupported) Icons.Outlined.Info else Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (ext.isDrmOrUnsupported) MaterialTheme.colorScheme.onSurfaceVariant else sem.errorFg,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = ext.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (ext.isDrmOrUnsupported) MaterialTheme.colorScheme.onSurface else sem.errorFg,
                                        )
                                        Text(
                                            text = ext.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        val pr = ext.platformReport
                                        if (pr != null) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("platform_diagnostic_report"),
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    MetaRow("Platform", pr.platformName)
                                                    MetaRow("Extractor", pr.extractorName, mono = true)
                                                    MetaRow("Engine", pr.engineVersion, mono = true)
                                                    MetaRow("Failure stage", pr.failureStage)
                                                    MetaRow(
                                                        "HTTP status",
                                                        pr.httpStatus?.toString() ?: "N/A (not HTTP error)",
                                                    )
                                                    if (pr.missingDependencies.isNotEmpty()) {
                                                        Text(
                                                            text = "Missing: ${pr.missingDependencies.joinToString("; ")}",
                                                            style = MonoMetaStyle,
                                                            color = sem.errorFg,
                                                        )
                                                    }
                                                    Text(
                                                        text = "Suggested repair: ${pr.suggestedRepair}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.End,
                                                    ) {
                                                        TextButton(
                                                            onClick = {
                                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                                cm.setPrimaryClip(ClipData.newPlainText("MediaX Platform Diagnostic", pr.toFormattedText()))
                                                                onReportCopied()
                                                            },
                                                            modifier = Modifier
                                                                .height(48.dp)
                                                                .testTag("copy_platform_report_button"),
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.ContentCopy,
                                                                contentDescription = "Copy platform diagnostic report",
                                                                modifier = Modifier.size(16.dp),
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Text("Copy Report")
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
                    }

                    is ExtractionState.Success -> {
                        val media = ext.media
                        item {
                            SettingsSectionLabel("Metadata")
                            MediaMetadataTile(media)
                        }

                        if (!media.notice.isNullOrBlank()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = sem.warningBg,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Outlined.Info, contentDescription = null, tint = sem.warningFg, modifier = Modifier.size(20.dp))
                                        Text(media.notice, style = MaterialTheme.typography.bodySmall, color = sem.warningFg)
                                    }
                                }
                            }
                        }

                        if (media.hasPlaylistParam && !uiState.playlistAudioSettings.enabled) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("playlist_enable_hint_card"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.LibraryMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "Playlist link detected",
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            Text(
                                                text = "Enable YouTube Playlist Audio in Settings to download every track in this playlist as audio.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(
                                            onClick = onOpenRepairCenter,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("playlist_hint_open_settings"),
                                        ) {
                                            Text("Settings")
                                        }
                                    }
                                }
                            }
                        }

                        if (uiState.playlistAudioSettings.enabled && media.playlistEntries.isNotEmpty()) {
                            item {
                                SettingsSectionLabel("Playlist Audio (${media.playlistEntries.size} tracks)")
                                val isBatchBusy = uiState.activeDownload?.status == DownloadTaskStatus.DOWNLOADING ||
                                    uiState.activeDownload?.status == DownloadTaskStatus.TRANSCODING ||
                                    uiState.activeDownload?.status == DownloadTaskStatus.SAVING
                                PlaylistAudioBatchCard(
                                    media = media,
                                    settingsSummary = uiState.playlistAudioSettings.shortSummary(),
                                    isDownloadBusy = isBatchBusy,
                                    onOpenSettings = onOpenRepairCenter,
                                    onDownloadTracks = { selectedTracks ->
                                        runWithOptionalNotifPrompt {
                                            onDownloadPlaylistAudio(media, selectedTracks)
                                        }
                                    },
                                )
                            }
                        }

                        if (media.formats.isNotEmpty()) {
                            val videoCount = media.formats.count { !it.isAudioOnly }
                            val audioCount = media.formats.count { it.isAudioOnly }
                            val visibleFormats = when (formatFilter) {
                                FormatListFilter.ALL -> media.formats
                                FormatListFilter.VIDEO -> media.formats.filter { !it.isAudioOnly }
                                FormatListFilter.AUDIO -> media.formats.filter { it.isAudioOnly }
                            }

                            item {
                                SettingsSectionLabel("Select Resolution (${media.formats.size})")
                            }
                            if (videoCount > 0 && audioCount > 0) {
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        val filters = listOf(
                                            FormatListFilter.ALL to "All (${media.formats.size})",
                                            FormatListFilter.VIDEO to "Video ($videoCount)",
                                            FormatListFilter.AUDIO to "Audio ($audioCount)",
                                        )
                                        filters.forEach { (filter, label) ->
                                            FilterChip(
                                                selected = formatFilter == filter,
                                                onClick = {
                                                    formatFilter = filter
                                                    val filtered = when (filter) {
                                                        FormatListFilter.ALL -> media.formats
                                                        FormatListFilter.VIDEO -> media.formats.filter { !it.isAudioOnly }
                                                        FormatListFilter.AUDIO -> media.formats.filter { it.isAudioOnly }
                                                    }
                                                    val currentValid = filtered.any { it.id == uiState.selectedFormatId }
                                                    if (!currentValid && filtered.isNotEmpty()) {
                                                        onSelectFormat(filtered.first().id)
                                                    }
                                                },
                                                label = { Text(label) },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("format_filter_${filter.name.lowercase()}"),
                                            )
                                        }
                                    }
                                }
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    visibleFormats.forEachIndexed { idx, format ->
                                        val isSelected = format.id == uiState.selectedFormatId ||
                                            (uiState.selectedFormatId == null && idx == 0)
                                        ResolutionGroupRow(
                                            format = format,
                                            selected = isSelected,
                                            index = idx,
                                            count = visibleFormats.size,
                                            onSelect = { onSelectFormat(format.id) },
                                        )
                                    }
                                }
                            }
                            item {
                                val chosen = visibleFormats.firstOrNull { it.id == uiState.selectedFormatId }
                                    ?: visibleFormats.firstOrNull()
                                    ?: media.formats.first()
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Button(
                                        onClick = { runWithOptionalNotifPrompt(onDownloadSelected) },
                                        enabled = uiState.activeDownload?.status != DownloadTaskStatus.DOWNLOADING &&
                                            uiState.activeDownload?.status != DownloadTaskStatus.TRANSCODING &&
                                            uiState.activeDownload?.status != DownloadTaskStatus.SAVING,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp)
                                            .testTag("download_selected_button"),
                                    ) {
                                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (chosen.isAudioOnly) "Download Audio (${chosen.container})" else "Download ${chosen.label.substringBefore(" (")}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { onPreviewFormat(media.title, chosen) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .height(50.dp)
                                            .testTag("preview_selected_button"),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            tint = VlcAccent,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.action_preview))
                                    }
                                }
                            }
                        }
                    }
                }

                // Downloaded Media Vault (Built-in Player)
                item {
                    SettingsSectionLabel("Downloads (${downloadedItems.size})")
                }

                if (downloadedItems.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Movie,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(28.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "No downloads yet",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Downloaded videos play right inside MediaX with gestures, speed, audio boost, and subtitles.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(downloadedItems, key = { _, it -> it.id }) { idx, item ->
                        DownloadedItemTile(
                            item = item,
                            index = idx,
                            count = downloadedItems.size,
                            onPlay = { onPlayMedia(item) },
                            onExport = { onExportToPublic(item) },
                            onDelete = { pendingDeleteItem = item },
                        )
                    }
                }
            }
        }
    }

    // Delete Confirmation Warning Dialog
    val itemToDelete = pendingDeleteItem
    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = sem.errorFg,
                )
            },
            title = {
                Text(text = stringResource(R.string.dialog_delete_title))
            },
            text = {
                Text(
                    text = "“${itemToDelete.title}” (${itemToDelete.resolution} • ${itemToDelete.container} • ${Formatters.bytes(itemToDelete.sizeBytes)}) will be permanently deleted from MediaX downloads. This action cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteItem(itemToDelete)
                        pendingDeleteItem = null
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_delete_media_button"),
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteItem = null },
                    modifier = Modifier.testTag("cancel_delete_media_button"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun MediaMetadataTile(media: ExtractedMedia) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("extracted_metadata_card"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (!media.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = media.thumbnailUrl,
                    contentDescription = stringResource(R.string.cd_media_thumbnail),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (media.description.isNotBlank()) {
                    Text(
                        text = media.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                MetaRow("Source", media.siteName)
                MetaRow("Duration", Formatters.duration(media.durationMs))
                MetaRow("Extractor", media.extractorUsed, mono = true)
            }
        }
    }
}

@Composable
private fun ResolutionGroupRow(
    format: MediaFormatOption,
    selected: Boolean,
    index: Int,
    count: Int,
    onSelect: () -> Unit,
) {
    Surface(
        shape = segmentedGroupShape(index, count),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("format_option_${format.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Icon(
                imageVector = if (format.isAudioOnly) Icons.Outlined.AudioFile else Icons.Outlined.Movie,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = format.label,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val info = buildList {
                    add(format.resolution)
                    add(format.container)
                    if (format.frameRate != null && format.frameRate > 30.0) {
                        add("${format.frameRate.toInt()}fps")
                    }
                    if (format.isAudioOnly && format.bitrateBps != null && format.bitrateBps > 0L) {
                        add("${format.bitrateBps / 1000L} kbps")
                    }
                    if (!format.sourceTag.isNullOrBlank()) add(format.sourceTag)
                }.joinToString(" • ")
                Text(
                    text = info,
                    style = TabularNumberStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (format.estimatedSizeBytes != null && format.estimatedSizeBytes > 0L) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ) {
                    Text(
                        text = (if (format.isTranscodeRequired || format.kind == StreamKind.HLS_VARIANT || format.kind == StreamKind.DASH_VARIANT) "~" else "") +
                            Formatters.bytes(format.estimatedSizeBytes),
                        style = TabularNumberStyle.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadTile(
    download: ActiveDownloadState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sem = LocalSemanticColors.current
    val running = download.status == DownloadTaskStatus.DOWNLOADING ||
        download.status == DownloadTaskStatus.TRANSCODING ||
        download.status == DownloadTaskStatus.SAVING
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_download_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = download.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${download.formatLabel} • ${download.stageNote ?: download.status.name.lowercase().replaceFirstChar { it.uppercase() }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (download.batchTotalCount > 0) {
                        val stats = buildList {
                            add("Track ${download.batchCurrentIndex}/${download.batchTotalCount}")
                            add("${download.batchCompletedCount} saved")
                            if (download.batchSkippedCount > 0) add("${download.batchSkippedCount} skipped")
                            if (download.batchFailedCount > 0) add("${download.batchFailedCount} failed")
                        }.joinToString(" • ")
                        Text(
                            text = stats,
                            style = TabularNumberStyle.copy(
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("download_batch_summary"),
                        )
                    }
                }
                if (running) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.StopCircle, contentDescription = "Cancel download", tint = sem.errorFg)
                    }
                } else {
                    TextButton(onClick = onDismiss) { Text("Dismiss") }
                }
            }

            if (running) {
                val p = download.progress
                val percentLabel = if (p != null) "${(p * 100f).toInt().coerceIn(0, 100)}%" else null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (p != null) {
                        LinearProgressIndicator(
                            progress = { p },
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                    }
                    if (percentLabel != null) {
                        Text(
                            text = percentLabel,
                            style = TabularNumberStyle.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }

                val etaText = when {
                    download.status == DownloadTaskStatus.SAVING -> "Verifying…"
                    download.status == DownloadTaskStatus.TRANSCODING -> {
                        val prog = download.progress ?: 0f
                        if (prog > 0.02f && prog < 0.99f) {
                            val elapsedMs = (System.currentTimeMillis() - download.startedAtMs).coerceAtLeast(1L)
                            val remMs = ((elapsedMs / prog) * (1f - prog)).toLong()
                            Formatters.etaFromMs(remMs)
                        } else {
                            "Converting…"
                        }
                    }
                    download.segmentsTotal > 0 && download.segmentsDone > 0 -> {
                        val elapsedMs = (System.currentTimeMillis() - download.startedAtMs).coerceAtLeast(1L)
                        val remainingSegs = (download.segmentsTotal - download.segmentsDone).coerceAtLeast(0)
                        val avgPerSeg = elapsedMs / download.segmentsDone.toLong()
                        Formatters.etaFromMs(avgPerSeg * remainingSegs)
                    }
                    download.totalBytes != null && download.totalBytes > 0L -> {
                        val remainingBytes = (download.totalBytes - download.bytesDownloaded).coerceAtLeast(0L)
                        Formatters.eta(remainingBytes, download.speedBytesPerSec)
                    }
                    else -> "Calculating…"
                }

                val sizeText = buildString {
                    append(Formatters.bytes(download.bytesDownloaded))
                    if (download.totalBytes != null && download.totalBytes > 0L) {
                        append(" / ${Formatters.bytes(download.totalBytes)}")
                    } else {
                        append(" / Size unknown")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = sizeText,
                        style = TabularNumberStyle.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                        ),
                        modifier = Modifier.testTag("download_size_text"),
                    )
                    Text(
                        text = etaText,
                        style = TabularNumberStyle.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        ),
                        modifier = Modifier.testTag("download_eta_text"),
                    )
                }

                val secondaryStats = buildString {
                    if (download.status == DownloadTaskStatus.TRANSCODING) {
                        append("Media3 on-device resize")
                    } else {
                        append("Speed: ${Formatters.speed(download.speedBytesPerSec)}")
                        if (download.segmentsTotal > 0) {
                            append(" • Seg ${download.segmentsDone}/${download.segmentsTotal}")
                        }
                    }
                }
                Text(
                    text = secondaryStats,
                    style = TabularNumberStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (download.status == DownloadTaskStatus.COMPLETED) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = sem.healthyFg, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Saved • ${Formatters.bytes(download.bytesDownloaded)}",
                        style = TabularNumberStyle,
                        color = sem.healthyFg,
                    )
                }
            } else if (!download.errorMessage.isNullOrBlank()) {
                Text(download.errorMessage, style = MaterialTheme.typography.bodySmall, color = sem.errorFg)
            }
        }
    }
}

@Composable
private fun DownloadedItemTile(
    item: DownloadedMediaEntity,
    index: Int,
    count: Int,
    onPlay: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = segmentedGroupShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("downloaded_item_${item.id}"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!item.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = stringResource(R.string.cd_media_thumbnail),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(52.dp),
                    ) {
                        val isAudioFile = item.container.lowercase() in setOf("mp3", "m4a", "opus", "flac", "aac", "ogg", "wav")
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isAudioFile) Icons.Outlined.AudioFile else Icons.Outlined.Movie,
                                contentDescription = null,
                                tint = if (isAudioFile) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.resolution} • ${item.container} • ${Formatters.bytes(item.sizeBytes)}",
                        style = TabularNumberStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "SHA-256 ${Formatters.shortHash(item.sha256Hash, 14)}",
                        style = MonoMetaStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete download", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onPlay,
                    shape = CircleShape,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("play_media_${item.id}"),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = VlcAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_play))
                }

                TextButton(
                    onClick = onExport,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("export_media_${item.id}"),
                ) {
                    Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (item.exportedToPublic) "Saved" else "Save")
                }
            }
        }
    }
}

private enum class FormatListFilter {
    ALL,
    VIDEO,
    AUDIO,
}

@Composable
private fun PlaylistAudioBatchCard(
    media: ExtractedMedia,
    settingsSummary: String,
    isDownloadBusy: Boolean,
    onOpenSettings: () -> Unit,
    onDownloadTracks: (List<PlaylistTrackItem>) -> Unit,
) {
    val entries = media.playlistEntries
    var selectedIds by remember(media.sourceUrl, entries.size) {
        mutableStateOf(entries.map { it.url }.toSet())
    }
    var showAllTracks by remember(media.sourceUrl) { mutableStateOf(entries.size <= 12) }

    val selectedTracks = entries.filter { selectedIds.contains(it.url) }
    val allSelected = entries.isNotEmpty() && selectedIds.size == entries.size
    val displayedEntries = if (showAllTracks) entries else entries.take(12)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("playlist_batch_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.LibraryMusic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = media.playlistTitle?.takeIf { it.isNotBlank() } ?: media.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = settingsSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("playlist_card_settings_button"),
                ) {
                    Text("Settings")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${selectedTracks.size} of ${entries.size} selected",
                    style = TabularNumberStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                )
                TextButton(
                    onClick = {
                        selectedIds = if (allSelected) emptySet() else entries.map { it.url }.toSet()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("playlist_toggle_select_all"),
                ) {
                    Text(if (allSelected) "Clear" else "Select all")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                displayedEntries.forEachIndexed { idx, track ->
                    val checked = selectedIds.contains(track.url)
                    Surface(
                        shape = segmentedGroupShape(idx, displayedEntries.size),
                        color = if (checked) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable {
                                selectedIds = if (checked) selectedIds - track.url else selectedIds + track.url
                            }
                            .testTag("playlist_track_${track.index}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIds = if (isChecked) selectedIds + track.url else selectedIds - track.url
                                },
                            )
                            Text(
                                text = "${track.index}.",
                                style = TabularNumberStyle.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                ),
                                modifier = Modifier.width(28.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = buildList {
                                    if (!track.uploader.isNullOrBlank()) add(track.uploader)
                                    if (track.durationMs != null && track.durationMs > 0L) {
                                        add(Formatters.duration(track.durationMs))
                                    }
                                }.joinToString(" • ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = TabularNumberStyle.copy(
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (entries.size > 12) {
                TextButton(
                    onClick = { showAllTracks = !showAllTracks },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("playlist_toggle_show_all_tracks"),
                ) {
                    Text(if (showAllTracks) "Show fewer tracks" else "Show all ${entries.size} tracks")
                }
            }

            Button(
                onClick = { onDownloadTracks(selectedTracks) },
                enabled = !isDownloadBusy && selectedTracks.isNotEmpty(),
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("download_playlist_audio_button"),
            ) {
                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Download All Audio (${selectedTracks.size})",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

