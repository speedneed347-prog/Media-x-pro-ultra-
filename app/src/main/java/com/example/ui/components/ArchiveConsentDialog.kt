package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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

/**
 * Explicit first-time disclosure and authorization confirmation required before
 * enabling automatic uploads to PUBLIC GitHub repositories.
 */
@Composable
fun ArchivePublicConsentDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    var rightsConfirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDecline,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = "Public repository notice",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text("Public Audio Archive Consent")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "MediaX Audio Archive uploads extracted M4A audio, thumbnails, and metadata to PUBLIC GitHub repositories and indexes them in your cloud library.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Anything uploaded to a public repository is publicly accessible online. Only archive content you own or are authorized to reproduce and distribute publicly. Do not upload third-party copyrighted audio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = rightsConfirmed,
                        onCheckedChange = { rightsConfirmed = it },
                        modifier = Modifier.testTag("archive_consent_checkbox"),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "I confirm I will only archive authorized content for public storage.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                enabled = rightsConfirmed,
                modifier = Modifier.testTag("archive_consent_accept_button"),
            ) {
                Text("Enable Archive")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDecline,
                modifier = Modifier.testTag("archive_consent_cancel_button"),
            ) {
                Text("Cancel")
            }
        },
    )
}
