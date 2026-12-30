package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.update.GitHubReleaseInfo
import com.example.data.update.UpdateDialogState
import com.example.data.update.cleanChangelogMarkdown

/**
 * Nocturnal Auralis dialog presenting a newer GitHub Release with changelog,
 * inline APK download progress, 7-day snooze, and session dismissal.
 */
@Composable
fun UpdateAvailableDialog(
    state: UpdateDialogState,
    currentVersion: String,
    onUpdateNow: (GitHubReleaseInfo) -> Unit,
    onInstallDownloaded: (GitHubReleaseInfo, String) -> Unit,
    onRemindLater: () -> Unit,
    onSkipUpdate: (String) -> Unit,
) {
    val release = when (state) {
        UpdateDialogState.Hidden -> return
        is UpdateDialogState.Available -> state.release
        is UpdateDialogState.Downloading -> state.release
        is UpdateDialogState.PermissionRequired -> state.release
        is UpdateDialogState.Error -> state.release
    }

    val isDownloading = state is UpdateDialogState.Downloading
    val cleanedNotes = remember(release.changelog) {
        cleanChangelogMarkdown(release.changelog)
    }
    val hasApk = !release.apkDownloadUrl.isNullOrBlank()

    Dialog(
        onDismissRequest = {
            if (!isDownloading) onRemindLater()
        },
        properties = DialogProperties(dismissOnClickOutside = !isDownloading),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("update_available_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(24.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.update_dialog_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.update_dialog_subtitle, currentVersion, release.versionName),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }

                if (release.apkSizeBytes > 0L) {
                    val mb = release.apkSizeBytes / (1024f * 1024f)
                    Text(
                        text = stringResource(R.string.update_size_format, mb),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 200.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                    ) {
                        Text(
                            text = cleanedNotes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                when (state) {
                    is UpdateDialogState.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.update_downloading, state.progressPercent),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                            LinearProgressIndicator(
                                progress = { state.progressPercent.coerceIn(0, 100) / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        }
                    }

                    is UpdateDialogState.PermissionRequired -> {
                        Text(
                            text = stringResource(R.string.update_permission_needed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }

                    is UpdateDialogState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    else -> Unit
                }

                Spacer(Modifier.height(2.dp))

                when (state) {
                    is UpdateDialogState.PermissionRequired -> {
                        AuralisPrimaryButton(
                            text = stringResource(R.string.update_install_action),
                            icon = Icons.Rounded.InstallMobile,
                            onClick = { onInstallDownloaded(release, state.apkPath) },
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "update_install_btn",
                        )
                    }

                    else -> {
                        AuralisPrimaryButton(
                            text = if (hasApk) {
                                stringResource(R.string.update_now)
                            } else {
                                stringResource(R.string.update_open_browser)
                            },
                            icon = if (hasApk) Icons.Rounded.Download else Icons.Rounded.OpenInBrowser,
                            enabled = !isDownloading,
                            onClick = { onUpdateNow(release) },
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "update_now_btn",
                        )
                    }
                }

                AuralisSecondaryButton(
                    text = stringResource(R.string.update_remind_later),
                    enabled = !isDownloading,
                    onClick = onRemindLater,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "update_remind_later_btn",
                )

                TextButton(
                    onClick = { onSkipUpdate(release.versionName) },
                    enabled = !isDownloading,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(min = 48.dp)
                        .testTag("update_skip_btn"),
                ) {
                    Text(
                        text = stringResource(R.string.update_skip),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}
