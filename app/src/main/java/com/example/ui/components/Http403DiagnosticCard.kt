package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.recovery.Http403DiagnosticReport
import com.example.core.recovery.HttpRestrictionType
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoMetaStyle

@Composable
fun Http403DiagnosticCard(
    report: Http403DiagnosticReport,
    isRecovering: Boolean,
    onRunRecovery: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sem = LocalSemanticColors.current

    val is429 = report.restrictionType == HttpRestrictionType.HTTP_429_RATE_LIMITED
    val fg = when {
        report.verifiedWorking -> sem.healthyFg
        is429 -> sem.warningFg
        else -> sem.errorFg
    }
    val bg = when {
        report.verifiedWorking -> sem.healthyBg
        is429 -> sem.warningBg
        else -> sem.errorBg
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bg,
        modifier = modifier
            .fillMaxWidth()
            .testTag("http_403_diagnostic_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = when {
                        report.verifiedWorking -> Icons.Outlined.CheckCircle
                        is429 -> Icons.Outlined.HourglassBottom
                        else -> Icons.Outlined.ErrorOutline
                    },
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (report.verifiedWorking) {
                            "Access verified & recovered"
                        } else {
                            report.restrictionType.label
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = fg,
                    )
                    Text(
                        text = "${report.stage.label} • ${report.domain}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fg.copy(alpha = 0.85f),
                    )
                }
                StatusTag(
                    label = report.httpStatusCode?.let { "HTTP $it" } ?: "Probe",
                    fg = fg,
                    bg = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                )
            }

            Text(
                text = report.rootCause,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MetaRow("Domain", report.domain, mono = true)
                    MetaRow(
                        "yt-dlp",
                        report.ytDlpVersion + if (report.ytDlpOutdated) " (outdated)" else "",
                        mono = true,
                    )
                    MetaRow("Extractor", report.extractorVersion, mono = true)
                    MetaRow("URL expired", if (report.urlExpired) "Yes — refresh needed" else "No")
                    MetaRow("Header check", if (report.headerIssues.isEmpty()) "Valid" else "${report.headerIssues.size} issue(s)")
                    MetaRow(
                        "PO Token",
                        when {
                            report.poTokenDetected && report.poTokenProviderConfigured -> "Required • Provider set"
                            report.poTokenDetected -> "Required • No provider"
                            else -> "Not detected"
                        },
                    )
                    MetaRow(
                        "Auth cookies",
                        if (report.cookieSupplied) "Supplied (redacted)" else "None",
                    )
                    if (report.retryAfterSec != null) {
                        MetaRow("Retry-After", "${report.retryAfterSec}s")
                    }
                    MetaRow("Correction", report.correctionApplied.label)
                    MetaRow(
                        "Sanitized URL",
                        report.sanitizedUrl.take(48) + if (report.sanitizedUrl.length > 48) "…" else "",
                        mono = true,
                    )
                }
            }

            Text(
                text = "Recommended: ${report.recommendedAction}",
                style = MonoMetaStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!report.verifiedWorking) {
                    Button(
                        onClick = onRunRecovery,
                        enabled = !isRecovering,
                        shape = CircleShape,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("http403_repair_button"),
                    ) {
                        if (isRecovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Verifying…")
                        } else {
                            Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Diagnose & Repair")
                        }
                    }
                }
                FilledTonalButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MediaX HTTP Diagnostic", report.toSanitizedReportText()))
                        onCopied()
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("http403_copy_report_button"),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy sanitized report", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy")
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("http403_open_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Open YouTube access settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(48.dp),
                ) {
                    Text("Dismiss")
                }
            }
        }
    }
}
