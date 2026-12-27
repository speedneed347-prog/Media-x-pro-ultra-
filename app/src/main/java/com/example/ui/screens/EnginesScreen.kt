package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.EngineStatus
import com.example.data.model.HealthStatus
import com.example.ui.components.MetaRow
import com.example.ui.components.SettingsSectionLabel
import com.example.ui.components.StatusTag
import com.example.ui.components.statusBg
import com.example.ui.components.statusFg
import com.example.ui.components.statusLabel
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetaStyle
import com.example.ui.theme.segmentedGroupShape
import com.example.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineDetailScreen(
    engine: EngineStatus,
    onBack: () -> Unit,
    onRepairOrUpdate: () -> Unit,
    onRollback: () -> Unit,
    onVerifyScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val sem = LocalSemanticColors.current

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("engine_detail_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                title = {
                    Text(engine.name, style = MaterialTheme.typography.titleLarge)
                },
                actions = {
                    StatusTag(
                        label = statusLabel(engine.status),
                        fg = statusFg(engine.status),
                        bg = statusBg(engine.status),
                        modifier = Modifier.padding(end = 12.dp),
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
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            ) {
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
                                text = engine.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            MetaRow("Active version", engine.activeVersion ?: "None", mono = true)
                            MetaRow("Latest signed", engine.latestVersion, mono = true)
                            MetaRow("Rollback snapshot", engine.previousVersion ?: "None", mono = true)
                            MetaRow("Update mode", engine.updateType, mono = true)
                            MetaRow("Target ABI", engine.abi, mono = true)
                            MetaRow("Package size", Formatters.bytes(engine.packageSizeBytes))
                            MetaRow("Manifest SHA-256", Formatters.shortHash(engine.manifestSha256, 18), mono = true)
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onRepairOrUpdate,
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("detail_repair_button"),
                        ) {
                            Text(if (engine.status == HealthStatus.CRITICAL) "Repair" else "Verify & Reinstall")
                        }
                        FilledTonalButton(
                            onClick = onVerifyScan,
                            shape = CircleShape,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("Scan")
                        }
                        if (engine.previousVersion != null) {
                            FilledTonalButton(
                                onClick = onRollback,
                                shape = CircleShape,
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text("Rollback")
                            }
                        }
                    }
                }

                if (engine.requires.isNotEmpty()) {
                    item { SettingsSectionLabel("Dependencies") }
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                engine.requires.forEach { (dep, rule) ->
                                    MetaRow(dep, rule, mono = true)
                                }
                            }
                        }
                    }
                }

                item { SettingsSectionLabel("On-Disk File Integrity") }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        engine.filesOnDisk.forEachIndexed { idx, df ->
                            Surface(
                                shape = segmentedGroupShape(idx, engine.filesOnDisk.size),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = if (df.integrityOk) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (df.integrityOk) sem.healthyFg else sem.errorFg,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(df.name, style = MonoMetaStyle, color = MaterialTheme.colorScheme.onSurface)
                                        Text(
                                            text = if (df.actualSha256 == "MISSING") {
                                                "MISSING"
                                            } else {
                                                "${Formatters.shortHash(df.actualSha256, 20)} • ${Formatters.bytes(df.sizeBytes)}"
                                            },
                                            style = MonoMetaStyle,
                                            color = if (df.integrityOk) MaterialTheme.colorScheme.onSurfaceVariant else sem.errorFg,
                                        )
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
