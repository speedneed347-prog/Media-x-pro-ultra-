package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.archive.ArchiveQualityPreset
import com.example.core.archive.AudioArchiveSettings
import com.example.ui.viewmodel.AudioArchiveUiState
import com.example.util.Formatters

/**
 * Full 12-control Audio Archive Settings card embedded cleanly inside RepairCenterScreen.
 */
@Composable
fun AudioArchiveSettingsCard(
    uiState: AudioArchiveUiState,
    onRequestEnable: () -> Unit,
    onUpdateSettings: ((AudioArchiveSettings) -> AudioArchiveSettings) -> Unit,
    onCheckBackend: () -> Unit,
    onSignInWithGoogle: () -> Unit,
    onSignOut: () -> Unit,
    onRetryFailedUploads: () -> Unit,
    onOpenArchiveLibrary: () -> Unit,
) {
    val settings = uiState.settings
    var backendUrlDraft by remember(settings.backendBaseUrl) { mutableStateOf(settings.backendBaseUrl) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Enable Audio Archive (gated by public disclosure consent)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enable Audio Archive", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Public GitHub repositories + cloud music library for authorized YouTube audio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { checked ->
                        if (checked) onRequestEnable() else onUpdateSettings { it.copy(enabled = false) }
                    },
                    modifier = Modifier.testTag("archive_settings_enable_switch"),
                )
            }

            HorizontalDivider()

            // 2. Automatic YouTube Audio Archiving
            ArchiveToggleRow(
                title = "Automatic YouTube archiving",
                subtitle = "Queue background M4A extraction after completed YouTube downloads",
                checked = settings.autoArchiveOnYouTubeDownload,
                onCheckedChange = { c -> onUpdateSettings { it.copy(autoArchiveOnYouTubeDownload = c) } },
            )

            // 3. Audio Quality
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Audio Quality", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArchiveQualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.qualityPreset == preset,
                            onClick = { onUpdateSettings { it.copy(qualityPreset = preset) } },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("archive_quality_${preset.id.lowercase()}"),
                        )
                    }
                }
                Text(
                    text = settings.qualityPreset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 4. Automatic Library Sync
            ArchiveToggleRow(
                title = "Automatic library sync",
                subtitle = "Periodically sync channel & track metadata from Firestore",
                checked = settings.autoLibrarySync,
                onCheckedChange = { c -> onUpdateSettings { it.copy(autoLibrarySync = c) } },
            )

            // 5. Wi-Fi Only Upload
            ArchiveToggleRow(
                title = "Wi-Fi only upload",
                subtitle = "Defer repository uploads until connected to unmetered Wi-Fi",
                checked = settings.wifiOnlyUpload,
                onCheckedChange = { c -> onUpdateSettings { it.copy(wifiOnlyUpload = c) } },
            )

            // 6. Wi-Fi Only Offline Download
            ArchiveToggleRow(
                title = "Wi-Fi only offline download",
                subtitle = "Restrict background offline retries to Wi-Fi networks",
                checked = settings.wifiOnlyOfflineDownload,
                onCheckedChange = { c -> onUpdateSettings { it.copy(wifiOnlyOfflineDownload = c) } },
            )

            // 7. Automatic Thumbnail Upload
            ArchiveToggleRow(
                title = "Automatic thumbnail upload",
                subtitle = "Include permitted track thumbnails alongside archived audio",
                checked = settings.autoThumbnailUpload,
                onCheckedChange = { c -> onUpdateSettings { it.copy(autoThumbnailUpload = c) } },
            )

            HorizontalDivider()

            // 8. Public Repository & Secure Backend API configuration
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Public Repository & Backend API", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "Archived audio and thumbnails are uploaded to PUBLIC GitHub repositories through your authenticated Firebase Cloud Functions backend. No GitHub token is ever stored in this APK.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = backendUrlDraft,
                    onValueChange = { backendUrlDraft = it },
                    label = { Text("Cloud Functions HTTPS URL") },
                    placeholder = { Text("https://asia-southeast1-...cloudfunctions.net/archiveApi") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("archive_backend_url_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onUpdateSettings { it.copy(backendBaseUrl = backendUrlDraft.trim().trimEnd('/')) }
                        },
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text("Save URL")
                    }
                    TextButton(
                        onClick = onCheckBackend,
                        enabled = !uiState.isCheckingBackend,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(if (uiState.isCheckingBackend) "Checking…" else "Test Connection")
                    }
                }
                if (!uiState.backendStatusText.isNullOrBlank()) {
                    Text(
                        text = uiState.backendStatusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // 9. GitHub / Firebase Auth Connection Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Account & Connection Status", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = buildString {
                            append(
                                if (uiState.signedInUserUid != null) {
                                    "Firebase: ${uiState.signedInUserEmail ?: "Signed in"}"
                                } else {
                                    "Firebase: Not signed in"
                                },
                            )
                            append(" • GitHub backend: ")
                            append(if (settings.hasConfiguredBackend) "Configured" else "Not configured")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (uiState.signedInUserUid == null) {
                    Button(
                        onClick = onSignInWithGoogle,
                        enabled = !uiState.isAuthBusy,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text("Sign in")
                    }
                } else {
                    TextButton(
                        onClick = onSignOut,
                        enabled = !uiState.isAuthBusy,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text("Sign out")
                    }
                }
            }

            // 10. Archive Storage Info
            Text(
                text = "Storage — Offline audio: ${Formatters.bytes(uiState.offlineStorageBytes)} • Staging cache: ${Formatters.bytes(uiState.stagingStorageBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 11 & 12. Retry Failed Uploads + Manage Archived Content
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onRetryFailedUploads,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("archive_retry_failed_button"),
                ) {
                    Text("Retry Failed")
                }
                Button(
                    onClick = onOpenArchiveLibrary,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("archive_manage_content_button"),
                ) {
                    Text("Open Library")
                }
            }
        }
    }
}

@Composable
private fun ArchiveToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
