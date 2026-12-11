package ais.tee.ui.screens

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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Web tools · $providerLabel") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(trackerBlockingEnabled, role = Role.Switch, onValueChange = onTrackerBlockingChanged)
                        .testTag("toggle_web_tracker_blocking"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Block known trackers", style = MaterialTheme.typography.bodyLarge)
                        Text("Reload to apply to resources already loaded.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = trackerBlockingEnabled, onCheckedChange = null)
                }
                DropdownMenuItem(
                    text = { Text("Comfortable reading width") },
                    trailingIcon = { Checkbox(checked = comfortableWidth, onCheckedChange = null) },
                    onClick = onToggleComfortableWidth,
                    modifier = Modifier.testTag("toggle_web_comfortable_width"),
                )
                DropdownMenuItem(
                    text = { Text(textZoomLabel) },
                    onClick = onShowTextZoom,
                    modifier = Modifier.testTag("btn_web_text_zoom"),
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Prompt Vault (local)") },
                    leadingIcon = { Icon(Icons.Default.LibraryBooks, contentDescription = null) },
                    onClick = onShowPromptVault,
                    modifier = Modifier.testTag("btn_web_prompt_vault"),
                )
                DropdownMenuItem(
                    text = { Text("Draft Vault (local)") },
                    leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) },
                    onClick = onShowDraftVault,
                    modifier = Modifier.testTag("btn_web_draft_vault"),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
