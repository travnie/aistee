package ais.tee.ui.screens

import ais.tee.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun WebChatToolsDialog(
    providerLabel: String,
    trackerBlockingEnabled: Boolean,
    onTrackerBlockingChanged: (Boolean) -> Unit,
    comfortableWidth: Boolean,
    onToggleComfortableWidth: () -> Unit,
    textZoomLabel: String,
    onShowTextZoom: () -> Unit,
    onShowPromptVault: () -> Unit,
    onShowDraftVault: () -> Unit,
    onBackupSettings: () -> Unit,
    onRestoreSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_tools_title, providerLabel)) },
        text = {
            val rowColors = ListItemDefaults.colors(containerColor = Color.Transparent)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(trackerBlockingEnabled, role = Role.Switch, onValueChange = onTrackerBlockingChanged)
                        .testTag("toggle_web_tracker_blocking"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.web_tools_tracker_blocking), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.web_tools_tracker_reload), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = trackerBlockingEnabled, onCheckedChange = null)
                }
                ListItem(
                    headlineContent = { Text(stringResource(R.string.web_tools_reading_width)) },
                    trailingContent = { Checkbox(checked = comfortableWidth, onCheckedChange = null) },
                    modifier = Modifier
                        .toggleable(comfortableWidth, role = Role.Checkbox, onValueChange = { onToggleComfortableWidth() })
                        .testTag("toggle_web_comfortable_width"),
                    colors = rowColors,
                )
                ListItem(
                    headlineContent = { Text(textZoomLabel) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onShowTextZoom)
                        .testTag("btn_web_text_zoom"),
                    colors = rowColors,
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text(stringResource(R.string.web_tools_prompt_vault)) },
                    leadingContent = { Icon(Icons.Default.LibraryBooks, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onShowPromptVault)
                        .testTag("btn_web_prompt_vault"),
                    colors = rowColors,
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.web_tools_draft_vault)) },
                    leadingContent = { Icon(Icons.Default.EditNote, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onShowDraftVault)
                        .testTag("btn_web_draft_vault"),
                    colors = rowColors,
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text(stringResource(R.string.web_tools_settings_backup)) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onBackupSettings)
                        .testTag("btn_web_settings_backup"),
                    colors = rowColors,
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.web_tools_settings_restore)) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onRestoreSettings)
                        .testTag("btn_web_settings_restore"),
                    colors = rowColors,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.web_tools_done)) } },
    )
}
