package com.softepen.updater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.softepen.updater.DownloadStatus
import com.softepen.updater.ErrorKind
import com.softepen.updater.R
import com.softepen.updater.UpdateState

/**
 * Shows the update prompt when [UpdateState.updateAvailable] is true.
 * [currentVersionCode] is shown next to the remote version code in the body text.
 */
@Composable
fun UpdateDialog(
    state: UpdateState,
    currentVersionCode: Int,
    onStartDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val manifest = state.manifest
    if (!state.updateAvailable || manifest == null) return

    AlertDialog(
        onDismissRequest = { if (state.downloadStatus == DownloadStatus.IDLE) onDismiss() },
        title = {
            Text(
                text = stringResource(R.string.updater_title, manifest.version),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.updater_body, manifest.versionCode, currentVersionCode),
                    style = MaterialTheme.typography.bodyMedium
                )
                when (state.downloadStatus) {
                    DownloadStatus.DOWNLOADING -> {
                        LinearProgressIndicator(
                            progress = { state.downloadProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = stringResource(
                                R.string.updater_downloading,
                                (state.downloadProgress * 100).toInt()
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    DownloadStatus.VERIFYING -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(R.string.updater_verifying),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    DownloadStatus.VERIFIED -> {
                        Text(
                            text = stringResource(R.string.updater_verified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DownloadStatus.FAILED -> {
                        Text(
                            text = stringResource(state.errorKind.messageRes()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    DownloadStatus.IDLE -> Unit
                }
            }
        },
        confirmButton = {
            when (state.downloadStatus) {
                DownloadStatus.IDLE, DownloadStatus.FAILED -> {
                    Button(onClick = onStartDownload) {
                        Text(stringResource(R.string.updater_download_action))
                    }
                }
                DownloadStatus.VERIFIED -> {
                    Button(onClick = onInstall) {
                        Text(stringResource(R.string.updater_install_action))
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (state.downloadStatus == DownloadStatus.IDLE || state.downloadStatus == DownloadStatus.FAILED) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.updater_later_action))
                }
            }
        }
    )
}

private fun ErrorKind?.messageRes(): Int = when (this) {
    ErrorKind.CHECK_FAILED -> R.string.updater_error_check
    ErrorKind.HASH_MISMATCH -> R.string.updater_error_hash
    ErrorKind.DOWNLOAD_FAILED, null -> R.string.updater_error_download
}
