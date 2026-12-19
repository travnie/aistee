package ais.tee.ui.screens

import ais.tee.data.model.LocalProject
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.canInsertIntoDraft
import ais.tee.data.preferences.LoadedProjectLibraryAsset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PostAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREVIEW_LIMIT = 4096

internal enum class NativeWorkspaceMode { Conversations, Focus, Library }

internal data class NativeWorkspaceLayout(
    val wide: Boolean,
    val mode: NativeWorkspaceMode,
    val partitions: Int,
) {
    val showsLibrary get() = mode == NativeWorkspaceMode.Library
    val showsConversations get() = wide && (mode == NativeWorkspaceMode.Conversations || partitions == 3)
}

/** Use the space left by the navigation rail. Never squeeze a third pane across a hinge. */
internal fun nativeWorkspaceLayout(
    width: Dp,
    availablePartitions: Int,
    folded: Boolean,
    requested: NativeWorkspaceMode,
    libraryAvailable: Boolean,
): NativeWorkspaceLayout {
    val wide = availablePartitions >= 2 && width >= 720.dp
    val mode = when {
        !wide -> NativeWorkspaceMode.Conversations
        requested == NativeWorkspaceMode.Library && !libraryAvailable -> NativeWorkspaceMode.Conversations
        else -> requested
    }
    val partitions = when {
        !wide || mode == NativeWorkspaceMode.Focus -> 1
        mode == NativeWorkspaceMode.Library && width >= 1200.dp && availablePartitions >= 3 && !folded -> 3
        else -> 2
    }
    return NativeWorkspaceLayout(wide, mode, partitions)
}

/** In-memory only. Moving between the list and extra slots preserves the user's place. */
internal class NativeLibraryPaneState {
    var query by mutableStateOf("")
    var selected by mutableStateOf<ProjectLibraryAsset?>(null)
    val list = LazyListState()
}

@Composable
internal fun NativeProjectLibraryPane(
    state: NativeLibraryPaneState,
    project: LocalProject,
    assets: List<ProjectLibraryAsset>,
    canInsert: Boolean,
    onLoad: suspend (String) -> LoadedProjectLibraryAsset?,
    onInsert: suspend (ProjectLibraryAsset) -> Boolean,
    onManage: () -> Unit,
    onClose: () -> Unit,
) {
    val scoped = remember(project.id, assets) {
        assets.filter { it.projectId == project.id }.sortedByDescending { it.updatedAtEpochMs }
    }
    val selected = state.selected?.takeIf { it in scoped }
    LaunchedEffect(selected) { if (selected == null) state.selected = null }
    Surface(
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxSize().testTag("native_library_pane").semantics { paneTitle = "Project Library" },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected != null) {
                    IconButton(onClick = { state.selected = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to project files")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Project Library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("native_library_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close Project Library pane")
                }
            }
            if (selected == null) LibraryFileList(state, scoped, onManage)
            else key(selected) {
                LibraryFilePreview(selected, canInsert, onLoad, onInsert, onDone = { state.selected = null })
            }
        }
    }
}

@Composable
private fun LibraryFileList(state: NativeLibraryPaneState, assets: List<ProjectLibraryAsset>, onManage: () -> Unit) {
    val query = state.query.trim()
    val matches = remember(assets, query) {
        assets.filter { it.title.contains(query, ignoreCase = true) || it.kind.name.contains(query, ignoreCase = true) }
    }
    LazyColumn(
        state = state.list,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag("native_library_files"),
    ) {
        item(key = "search") {
            OutlinedTextField(
                value = state.query,
                onValueChange = { state.query = it.take(256) },
                label = { Text("Find project files") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { state.query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear file search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("native_library_search"),
            )
        }
        item(key = "manage") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(if (matches.size == 1) "1 file" else "${matches.size} files", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onManage) { Text("Manage projects") }
            }
        }
        if (matches.isEmpty()) item(key = "empty") {
            Text(if (assets.isEmpty()) "No files in this project yet." else "No matching files.",
                style = MaterialTheme.typography.bodyMedium)
        }
        items(matches, key = { "asset:${it.id}" }) { asset ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Preview file") { state.selected = asset }
                    .testTag("native_library_file_${asset.id}"),
            ) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(asset.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text("${asset.kind.name.lowercase()} · ${asset.sizeBytes} B · rev ${asset.revision}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryFilePreview(
    asset: ProjectLibraryAsset,
    canInsert: Boolean,
    onLoad: suspend (String) -> LoadedProjectLibraryAsset?,
    onInsert: suspend (ProjectLibraryAsset) -> Boolean,
    onDone: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var preview by remember { mutableStateOf<String?>(null) }
    var truncated by remember { mutableStateOf(false) }
    var hasText by remember { mutableStateOf(false) }
    var inserting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(asset) {
        // Raw local text only. Never render executable content or save a preview in a Bundle.
        val loaded = onLoad(asset.id)
        if (loaded?.metadata == asset) {
            // Only keep the visible prefix in Compose. Re-read and validate on insertion.
            val text = loaded.text
            val end = minOf(text.length, PREVIEW_LIMIT)
            val limit = if (end > 0 && text[end - 1].isHighSurrogate()) end - 1 else end
            hasText = withContext(Dispatchers.Default) { text.isNotBlank() }
            truncated = limit < text.length
            preview = text.take(limit)
        }
        loading = false
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("native_library_preview"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(asset.title, style = MaterialTheme.typography.titleSmall)
            Text("${asset.mediaType} · ${asset.sizeBytes} B · rev ${asset.revision}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val text = preview
        when {
            loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            text == null -> item { Text("File changed or unavailable. Choose it again.") }
            else -> {
                if (asset.canInsertIntoDraft()) item {
                    FilledTonalButton(
                        onClick = {
                            if (!inserting) {
                                inserting = true
                                scope.launch {
                                    try { if (onInsert(asset)) onDone() } finally { inserting = false }
                                }
                            }
                        },
                        enabled = canInsert && !inserting && hasText,
                        modifier = Modifier.fillMaxWidth().testTag("native_library_insert"),
                    ) {
                        Icon(Icons.Outlined.PostAdd, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Insert into prompt")
                    }
                    Text("Adds the full file to your draft. Review it before sending.",
                        style = MaterialTheme.typography.bodySmall)
                }
                item { HorizontalDivider() }
                item {
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                    if (truncated) Text("Preview truncated at ${text.length} characters.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
