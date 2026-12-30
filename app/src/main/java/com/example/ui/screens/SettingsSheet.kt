package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.prefs.UserPreferences
import com.example.data.update.ManualUpdateCheckState
import com.example.domain.model.DownloadQuality
import com.example.ui.components.AuralisFilterChip
import com.example.ui.components.AuralisPrimaryButton
import com.example.ui.components.AuralisSecondaryButton
import com.example.ui.theme.AuralisSuccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    preferences: UserPreferences,
    manualUpdateState: ManualUpdateCheckState,
    onCheckUpdatesClick: () -> Unit,
    onConnectYouTubeClick: () -> Unit,
    onDisconnectYouTubeClick: () -> Unit,
    onQualityChange: (DownloadQuality) -> Unit,
    onDarkThemeChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // YouTube Music Account Section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_ytm_section),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (preferences.hasYouTubeSession) {
                        stringResource(R.string.settings_ytm_connected)
                    } else {
                        stringResource(R.string.settings_ytm_disconnected)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (preferences.hasYouTubeSession) {
                        AuralisSuccess
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (preferences.hasYouTubeSession) {
                    AuralisSecondaryButton(
                        text = stringResource(R.string.settings_ytm_disconnect),
                        icon = Icons.Rounded.Logout,
                        onClick = onDisconnectYouTubeClick,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "ytm_disconnect_btn",
                    )
                } else {
                    AuralisPrimaryButton(
                        text = stringResource(R.string.settings_ytm_connect),
                        icon = Icons.Rounded.AccountCircle,
                        onClick = onConnectYouTubeClick,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "ytm_connect_btn",
                    )
                }
            }

            // Default Quality Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_default_quality),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DownloadQuality.entries.forEach { quality ->
                        AuralisFilterChip(
                            label = quality.shortLabel,
                            selected = preferences.defaultQuality == quality,
                            onClick = { onQualityChange(quality) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Dark/Light Theme Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_theme_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = preferences.darkThemeEnabled,
                    onCheckedChange = onDarkThemeChange,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }

            // Updates Section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_updates_section),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_version_format, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (manualUpdateState) {
                    ManualUpdateCheckState.Checking -> Text(
                        text = stringResource(R.string.settings_checking_updates),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    is ManualUpdateCheckState.UpToDate -> Text(
                        text = stringResource(R.string.settings_up_to_date),
                        style = MaterialTheme.typography.bodySmall,
                        color = AuralisSuccess,
                    )
                    is ManualUpdateCheckState.Error -> Text(
                        text = manualUpdateState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    ManualUpdateCheckState.Idle -> Unit
                }
                AuralisSecondaryButton(
                    text = stringResource(R.string.settings_check_updates),
                    icon = Icons.Rounded.SystemUpdate,
                    enabled = manualUpdateState !is ManualUpdateCheckState.Checking,
                    onClick = onCheckUpdatesClick,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "settings_check_updates_btn",
                )
            }

            Text(
                text = stringResource(R.string.settings_storage_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}
