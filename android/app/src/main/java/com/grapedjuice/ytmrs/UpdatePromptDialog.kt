package com.grapedjuice.ytmrs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun UpdatePromptDialog(
    release: AppReleaseInfo,
    updateState: AppUpdateState,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
) {
    val context = LocalContext.current
    val installedVer = remember(context) { AppUpdater.installedVersionName(context) }
    val progressFrac = if (updateState.totalBytes > 0L) {
        (updateState.bytesRead.toFloat() / updateState.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else null
    val notesPreview = remember(release.notes) {
        release.notes
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("## ") }
            .take(5)
            .joinToString("\n")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YtmPalette.SurfaceElevated,
        titleContentColor = YtmPalette.TextPrimary,
        textContentColor = YtmPalette.TextSecondary,
        title = { Text("Update available (${release.tagName})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "You have v$installedVer installed. Update directly to ${release.tagName}?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = YtmPalette.TextPrimary,
                )
                if (notesPreview.isNotBlank() && !updateState.isDownloading) {
                    Text(
                        text = notesPreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.TextSecondary,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (updateState.isDownloading) {
                    if (progressFrac != null) {
                        LinearProgressIndicator(
                            progress = { progressFrac },
                            modifier = Modifier.fillMaxWidth(),
                            color = Color.White,
                            trackColor = YtmPalette.GlassChip,
                        )
                        val pct = (progressFrac * 100f).toInt()
                        val readMb = String.format("%.1f", updateState.bytesRead / (1024f * 1024f))
                        val totalMb = String.format("%.1f", updateState.totalBytes / (1024f * 1024f))
                        Text(
                            text = "Downloading update… $pct% ($readMb / $totalMb MB)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Color.White,
                            trackColor = YtmPalette.GlassChip,
                        )
                        Text("Downloading update…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (updateState.needsInstallPermission) {
                    Text(
                        text = "Allow \"Install unknown apps\" for ytm-rs, then tap Install.",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.CoralAccent,
                    )
                }
                updateState.error?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmPalette.CoralAccent,
                    )
                }
            }
        },
        confirmButton = {
            when {
                updateState.downloadedApkPath != null -> {
                    Button(
                        onClick = onInstall,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = YtmPalette.CanvasBase,
                        ),
                    ) {
                        Text("Install")
                    }
                }
                updateState.isDownloading -> {
                    Button(onClick = {}, enabled = false) {
                        Text("Downloading…")
                    }
                }
                else -> {
                    Button(
                        onClick = onDownload,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = YtmPalette.CanvasBase,
                        ),
                    ) {
                        Text("Update now")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (updateState.isDownloading) "Hide" else "Later", color = YtmPalette.TextSecondary)
            }
        },
    )
}
