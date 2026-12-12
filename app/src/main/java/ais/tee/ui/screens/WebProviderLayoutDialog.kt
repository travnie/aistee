package ais.tee.ui.screens

import ais.tee.R
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebProviderLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource

private val providerLayoutDraftSaver = listSaver<WebProviderLayout, ArrayList<WebAiService>>(
    save = { listOf(ArrayList(it.favorites), ArrayList(it.hidden), ArrayList(it.order)) },
    restore = {
        WebProviderLayout(favorites = it[0].toSet(), hidden = it[1].toSet(), order = it[2].toList())
    },
)

@Composable
internal fun WebProviderLayoutDialog(
    layout: WebProviderLayout,
    onSave: (WebProviderLayout) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by rememberSaveable(layout, stateSaver = providerLayoutDraftSaver) { mutableStateOf(layout) }
    val services = remember(draft.order) { draft.orderedServices() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_provider_manage_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.web_provider_manage_hint))
                TextButton(
                    enabled = draft.order.isNotEmpty() || draft.hidden.isNotEmpty(),
                    onClick = { draft = draft.copy(order = emptyList(), hidden = emptySet()) },
                    modifier = Modifier.testTag("btn_reset_web_providers"),
                ) { Text(stringResource(R.string.web_provider_reset_layout)) }
                services.forEachIndexed { index, service ->
                    key(service) {
                        ProviderLayoutRow(
                            service = service,
                            visible = service !in draft.hidden,
                            favorite = service in draft.favorites,
                            index = index,
                            lastIndex = services.lastIndex,
                            onVisibleChange = { visible ->
                                draft = draft.copy(hidden = if (visible) draft.hidden - service else draft.hidden + service)
                            },
                            onFavoriteChange = { favorite ->
                                draft = draft.copy(favorites = if (favorite) draft.favorites + service else draft.favorites - service)
                            },
                            onMove = { destination ->
                                val order = services.toMutableList()
                                order.removeAt(index)
                                order.add(destination, service)
                                draft = draft.copy(order = order)
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(draft) },
                enabled = draft != layout,
                modifier = Modifier.testTag("btn_save_web_providers"),
            ) { Text(stringResource(R.string.web_provider_manage_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun ProviderLayoutRow(
    service: WebAiService,
    visible: Boolean,
    favorite: Boolean,
    index: Int,
    lastIndex: Int,
    onVisibleChange: (Boolean) -> Unit,
    onFavoriteChange: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
) {
    var moveMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(service.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconToggleButton(
            checked = favorite,
            onCheckedChange = onFavoriteChange,
            modifier = Modifier.testTag("edit_web_favorite_${service.id}"),
        ) {
            Icon(
                if (favorite) Icons.Default.Star else Icons.Outlined.StarBorder,
                contentDescription = stringResource(R.string.web_provider_favorite_toggle, service.shortName),
            )
        }
        IconToggleButton(
            checked = visible,
            onCheckedChange = onVisibleChange,
            modifier = Modifier.testTag("edit_web_visibility_${service.id}"),
        ) {
            Icon(
                if (visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                contentDescription = stringResource(R.string.web_provider_visibility_toggle, service.shortName),
            )
        }
        Box {
            IconButton(onClick = { moveMenu = true }, modifier = Modifier.testTag("edit_web_order_${service.id}")) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.web_provider_order, service.shortName))
            }
            DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.web_provider_move_top)) },
                    enabled = index > 0,
                    onClick = {
                        moveMenu = false
                        onMove(0)
                    },
                    modifier = Modifier.testTag("btn_move_web_provider_top"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.web_provider_move_up)) },
                    enabled = index > 0,
                    onClick = {
                        moveMenu = false
                        onMove(index - 1)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.web_provider_move_down)) },
                    enabled = index < lastIndex,
                    onClick = {
                        moveMenu = false
                        onMove(index + 1)
                    },
                )
            }
        }
    }
}
