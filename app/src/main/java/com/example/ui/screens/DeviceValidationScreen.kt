package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.R
import com.example.core.diagnostics.DeviceValidationState
import com.example.core.diagnostics.DiagnosticLogSanitizer
import com.example.core.diagnostics.ValidationCheckItem
import com.example.core.diagnostics.ValidationStatus
import com.example.core.service.MediaDownloadForegroundService
import com.example.ui.components.MetaRow
import com.example.ui.components.SettingsSectionLabel
import com.example.ui.components.StatusTag
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetaStyle
import com.example.ui.theme.segmentedGroupShape
import com.example.ui.viewmodel.MediaXUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceValidationScreen(
    uiState: MediaXUiState,
    validationState: DeviceValidationState,
    onBack: () -> Unit,
    onRunFullValidation: () -> Unit,
    onRunManualUpdateCheck: () -> Unit,
    onTestUrlChange: (String) -> Unit,
    onToggleUseForegroundService: (Boolean) -> Unit,
    onRunSafeDownloadTest: () -> Unit,
    onRunSelfRepairTest: () -> Unit,
    onExportSanitizedLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val sem = LocalSemanticColors.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val fgsStatus by MediaDownloadForegroundService.serviceStatus.collectAsState()

    var hasNotifPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotifPermission = granted
    }

    val probe = uiState.runtimeProbe
    val abis = remember { Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" } }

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
                            .testTag("device_validation_back"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                title = {
                    Text(
                        text = "Device Validation",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(
                        onClick = onExportSanitizedLogs,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("export_sanitized_logs_icon"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Export sanitized diagnostic logs",
                        )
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
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. Device & Build Overview
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${Build.MANUFACTURER} ${Build.MODEL}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            MetaRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                            MetaRow("ABIs", abis)
                            MetaRow("Package", "${BuildConfig.APPLICATION_ID} • v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                            MetaRow(
                                "Last healthy check",
                                DiagnosticLogSanitizer.formatTimestamp(uiState.lastSuccessfulHealthCheckMs),
                            )
                            MetaRow(
                                "External engines",
                                "${uiState.externalEngines.count { it.verifiedExecutable }}/${uiState.externalEngines.size} verified • ${uiState.externalStorageBytes / 1024} KB",
                            )
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = onRunFullValidation,
                                enabled = !validationState.isRunningFullValidation,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("run_full_device_validation_btn"),
                            ) {
                                if (validationState.isRunningFullValidation) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Running Live Probes…")
                                } else {
                                    Icon(Icons.Outlined.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Run Full Device Validation")
                                }
                            }
                        }
                    }
                }

                // 2. Runtime & Native Probe Matrix (explicit PASS / FAIL / PENDING / NOT TESTED)
                item { SettingsSectionLabel("Live Runtime Probe Matrix") }
                item {
                    val items = if (validationState.checks.isNotEmpty()) {
                        validationState.checks
                    } else {
                        buildBaselineProbeItems(probe)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items.forEachIndexed { idx, item ->
                            ValidationRowCard(
                                item = item,
                                shape = segmentedGroupShape(idx, items.size),
                            )
                        }
                    }
                }

                // 3. Manual Engine Update Check (bypasses 24-hour interval)
                item { SettingsSectionLabel("Manual Engine Update Check") }
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Queries official PyPI/GitHub HTTPS metadata immediately without waiting 24 hours.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MetaRow(
                                "Last update check",
                                DiagnosticLogSanitizer.formatTimestamp(
                                    maxOf(validationState.lastUpdateCheckMs, uiState.lastUpdateCheckMs),
                                ),
                            )
                            FilledTonalButton(
                                onClick = onRunManualUpdateCheck,
                                enabled = !validationState.isCheckingUpdates,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("manual_update_check_btn"),
                            ) {
                                if (validationState.isCheckingUpdates) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Checking Official Sources…")
                                } else {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Check Engine Updates Now")
                                }
                            }
                            validationState.updateRows.forEach { row ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(row.displayName, style = MaterialTheme.typography.labelLarge)
                                            Text(
                                                text = "installed=${row.installedVersion ?: "none"} • upstream=${row.availableVersion ?: "n/a"}",
                                                style = MonoMetaStyle.copy(fontSize = 11.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                text = row.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        ValidationStatusBadge(row.status)
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Safe Test Download + FFmpeg Merge + Background Foreground Service Status
                item { SettingsSectionLabel("Test Download, FFmpeg Merge & Foreground Service") }
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Foreground Service Status", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = if (fgsStatus.isRunning) {
                                            "ACTIVE (${fgsStatus.foregroundType}) • ${fgsStatus.text}"
                                        } else {
                                            "STOPPED (type=${fgsStatus.foregroundType})"
                                        },
                                        style = MonoMetaStyle.copy(fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                StatusTag(
                                    label = if (fgsStatus.isRunning) "ACTIVE" else "IDLE",
                                    fg = if (fgsStatus.isRunning) sem.healthyFg else MaterialTheme.colorScheme.onSurfaceVariant,
                                    bg = if (fgsStatus.isRunning) sem.healthyBg else MaterialTheme.colorScheme.surfaceContainerHighest,
                                )
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                                OutlinedButton(
                                    onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Grant Notification Permission for FGS Testing")
                                }
                            }

                            OutlinedTextField(
                                value = validationState.testMediaUrl,
                                onValueChange = onTestUrlChange,
                                label = { Text("Permitted HTTPS Test Media URL") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("safe_test_url_input"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Run via Foreground Service",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Switch(
                                    checked = validationState.useForegroundService,
                                    onCheckedChange = onToggleUseForegroundService,
                                    modifier = Modifier.testTag("toggle_fgs_test"),
                                )
                            }

                            Button(
                                onClick = onRunSafeDownloadTest,
                                enabled = !validationState.isRunningSafeDownload,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("run_safe_download_test_btn"),
                            ) {
                                if (validationState.isRunningSafeDownload) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Testing Download & FFmpeg…")
                                } else {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Run Safe Download & A/V Merge Test")
                                }
                            }

                            val dlRes = validationState.safeDownloadResult
                            if (dlRes != null) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("Output & Integrity", style = MaterialTheme.typography.labelLarge)
                                            ValidationStatusBadge(dlRes.status)
                                        }
                                        Text(dlRes.detail, style = MaterialTheme.typography.bodySmall)
                                        if (dlRes.sha256Hex != null) {
                                            MetaRow("SHA-256", "${dlRes.sha256Hex.take(20)}…")
                                        }
                                        if (dlRes.ffprobeSummary != null) {
                                            MetaRow("FFprobe", dlRes.ffprobeSummary)
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("FFmpeg A/V Merge", style = MaterialTheme.typography.bodySmall)
                                            ValidationStatusBadge(dlRes.ffmpegMergeStatus)
                                        }
                                        if (dlRes.ffmpegMergeDetail != null) {
                                            Text(
                                                dlRes.ffmpegMergeDetail,
                                                style = MonoMetaStyle.copy(fontSize = 11.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Controlled Sandbox Self-Repair Test
                item { SettingsSectionLabel("Controlled Self-Repair Test (Isolated Sandbox)") }
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Tests missing package restore, corrupted SHA-256 rejection, and atomic rollback inside files/mediax/validation_sandbox/. Real user downloads and Room data are never modified.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FilledTonalButton(
                                onClick = onRunSelfRepairTest,
                                enabled = !validationState.isRunningSelfRepairTest,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("run_sandbox_self_repair_btn"),
                            ) {
                                if (validationState.isRunningSelfRepairTest) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Running Sandbox Repair Test…")
                                } else {
                                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Run Controlled Self-Repair Test")
                                }
                            }
                            validationState.selfRepairSteps.forEachIndexed { idx, step ->
                                ValidationRowCard(
                                    item = step,
                                    shape = segmentedGroupShape(idx, validationState.selfRepairSteps.size),
                                )
                            }
                        }
                    }
                }

                // 6. Export Sanitized Logs
                item { SettingsSectionLabel("Sanitized Diagnostic Export") }
                item {
                    OutlinedButton(
                        onClick = onExportSanitizedLogs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_sanitized_logs_btn"),
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Export Redacted Diagnostic Logs")
                    }
                    Text(
                        text = "Cookies, auth tokens, API keys, signatures, and URL query strings are automatically redacted before export.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                    )
                }

                if (!validationState.statusBanner.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Outlined.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(validationState.statusBanner, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ValidationRowCard(
    item: ValidationCheckItem,
    shape: Shape,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                if (!item.versionString.isNullOrBlank()) {
                    Text(
                        text = item.versionString,
                        style = MonoMetaStyle.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = item.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ValidationStatusBadge(item.status)
        }
    }
}

@Composable
private fun ValidationStatusBadge(status: ValidationStatus) {
    val sem = LocalSemanticColors.current
    val (fg, bg) = when (status) {
        ValidationStatus.PASS -> sem.healthyFg to sem.healthyBg
        ValidationStatus.FAIL -> sem.errorFg to sem.errorBg
        ValidationStatus.PENDING -> sem.warningFg to sem.warningBg
        ValidationStatus.NOT_TESTED -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHighest
    }
    StatusTag(label = status.label, fg = fg, bg = bg)
}

private fun buildBaselineProbeItems(probe: com.example.core.runtime.EmbeddedRuntimeProbeResult?): List<ValidationCheckItem> {
    if (probe == null) {
        return listOf(
            ValidationCheckItem("cpython_init", "Python Runtime", "CPython Initialization", ValidationStatus.NOT_TESTED, "Tap Run Full Device Validation to execute live probe"),
            ValidationCheckItem("yt_dlp_import", "Python Engine", "yt-dlp Import", ValidationStatus.NOT_TESTED, "No live runtime probe recorded yet"),
            ValidationCheckItem("yt_dlp_ejs_import", "Python Engine", "yt-dlp-ejs & Solver Scripts", ValidationStatus.NOT_TESTED, "No live runtime probe recorded yet"),
            ValidationCheckItem("ffmpeg_exec", "Native Binary", "FFmpeg Execution & Smoke Test", ValidationStatus.NOT_TESTED, "No live execution recorded yet"),
            ValidationCheckItem("ffprobe_exec", "Native Binary", "FFprobe Execution", ValidationStatus.NOT_TESTED, "No live execution recorded yet"),
            ValidationCheckItem("quickjs_exec", "Native Binary", "QuickJS Execution", ValidationStatus.NOT_TESTED, "No live execution recorded yet"),
        )
    }
    val yt = probe.packages.firstOrNull { it.moduleName == "yt_dlp" }
    val ejs = probe.packages.firstOrNull { it.moduleName == "yt_dlp_ejs" }
    val ff = probe.binaries.firstOrNull { it.key == "ffmpeg" }
    val fp = probe.binaries.firstOrNull { it.key == "ffprobe" }
    val qjs = probe.binaries.firstOrNull { it.key == "quickjs" }
    return listOf(
        ValidationCheckItem(
            "cpython_init", "Python Runtime", "CPython Initialization",
            if (probe.pythonAvailable) ValidationStatus.PASS else ValidationStatus.FAIL,
            probe.initError ?: "CPython ${probe.pythonVersion ?: "3.11"} active",
            probe.pythonVersion,
        ),
        ValidationCheckItem(
            "yt_dlp_import", "Python Engine", "yt-dlp Import",
            if (yt?.available == true) ValidationStatus.PASS else ValidationStatus.FAIL,
            yt?.error ?: "Imported v${yt?.version}",
            yt?.version,
        ),
        ValidationCheckItem(
            "yt_dlp_ejs_import", "Python Engine", "yt-dlp-ejs & Solver Scripts",
            if (ejs?.available == true && ejs.solverAssetsOk != false) ValidationStatus.PASS else ValidationStatus.FAIL,
            ejs?.error ?: "Imported v${ejs?.version} (solver assets verified)",
            ejs?.version,
        ),
        ValidationCheckItem(
            "ffmpeg_exec", "Native Binary", "FFmpeg Execution & Smoke Test",
            if (ff?.available == true && ff.smokeOk == true) ValidationStatus.PASS else ValidationStatus.FAIL,
            ff?.smokeDetail ?: ff?.error ?: "Not executed",
            ff?.version?.take(48),
        ),
        ValidationCheckItem(
            "ffprobe_exec", "Native Binary", "FFprobe Execution",
            if (fp?.available == true) ValidationStatus.PASS else ValidationStatus.FAIL,
            fp?.error ?: fp?.version?.take(64) ?: "Not executed",
            fp?.version?.take(48),
        ),
        ValidationCheckItem(
            "quickjs_exec", "Native Binary", "QuickJS Execution",
            if (qjs?.available == true && qjs.evalOk == true) ValidationStatus.PASS else ValidationStatus.FAIL,
            qjs?.error ?: "eval(1+1)=2 verified",
            qjs?.version,
        ),
    )
}
