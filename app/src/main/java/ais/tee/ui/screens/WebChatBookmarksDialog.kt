package ais.tee.ui.screens

import ais.tee.R
import ais.tee.data.model.BROWSER_BOOKMARK_MAX_CHARS
import ais.tee.data.model.WebAiService
import ais.tee.data.model.WebChatBookmark
import ais.tee.data.preferences.BrowserBookmarkPreview
import ais.tee.data.preferences.WebChatBookmarkImportResult
import ais.tee.data.preferences.WebChatBookmarkSaveResult
import ais.tee.data.preferences.WebChatBookmarkStore
import ais.tee.data.preferences.readWebChatBookmarkBackup
import ais.tee.data.preferences.safeWebChatBookmarkUrl
import ais.tee.data.preferences.webBookmarkIdentityKey
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class WebBookmarkEditorTarget(
    val url: String,
    val bookmark: WebChatBookmark? = null,
)

private const val UNFILED_BOOKMARK_FOLDER = "Unfiled"

internal data class WebBookmarkFolderHeading(val path: String, val name: String, val depth: Int)

internal fun webBookmarkFolderHeadings(folder: String): List<WebBookmarkFolderHeading> {
    val segments = if (folder.isEmpty()) listOf(UNFILED_BOOKMARK_FOLDER) else folder.split('/')
    return segments.indices.map { depth ->
        WebBookmarkFolderHeading(
            path = if (folder.isEmpty()) "" else segments.take(depth + 1).joinToString("/"),
            name = segments[depth],
            depth = depth,
        )
    }
}

internal data class WebChatBookmarkBackupActions(
    val busy: Boolean,
    val export: () -> Unit,
    val importBackup: () -> Unit,
    val exportHtml: () -> Unit,
)

@Composable
internal fun rememberWebChatBookmarkBackupActions(
    onMessage: (String) -> Unit,
): WebChatBookmarkBackupActions {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val showMessage by rememberUpdatedState(onMessage)
    var busy by remember { mutableStateOf(false) }

    fun transfer(uri: Uri, failureMessage: String, operation: (Uri) -> String) {
        busy = true
        scope.launch {
            val slow = launch {
                delay(15_000L)
                showMessage("Bookmark backup transfer is still in progress.")
            }
            val message = try {
                withContext(Dispatchers.IO) { operation(uri) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failureMessage
            } finally {
                slow.cancel()
                busy = false
            }
            showMessage(message)
        }
    }

    fun exportDocument(uri: Uri?, serialize: WebChatBookmarkStore.() -> String?) {
        if (uri == null) return
        transfer(uri, "Could not export bookmarks") { destination ->
            val bytes = requireNotNull(serialize(WebChatBookmarkStore(context))).encodeToByteArray()
            try {
                val output = requireNotNull(context.contentResolver.openOutputStream(destination, "wt"))
                output.use { it.write(bytes) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // CreateDocument may return an existing URI after overwrite confirmation.
                return@transfer "Could not export bookmarks. The selected file may be incomplete."
            }
            "Exported bookmarks from all providers."
        }
    }

    // Register contracts even with the dialog closed. The registry restores
    // the picker result after activity recreation.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> exportDocument(uri, WebChatBookmarkStore::exportPortableArchive) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            transfer(uri, "Could not read bookmark backup") { source ->
                val input = requireNotNull(context.contentResolver.openInputStream(source))
                val raw = requireNotNull(readWebChatBookmarkBackup(input))
                when (val result = WebChatBookmarkStore(context).importPortableArchive(raw)) {
                    is WebChatBookmarkImportResult.Imported -> {
                        val noun = if (result.added == 1) "bookmark" else "bookmarks"
                        "Imported ${result.added} $noun; skipped ${result.skipped} duplicate entries."
                    }
                    is WebChatBookmarkImportResult.Rejected -> result.reason
                }
            }
        }
    }
    val exportHtmlLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri -> exportDocument(uri, WebChatBookmarkStore::exportBrowserBookmarks) }

    fun launchPicker(launch: () -> Unit) {
        if (busy) return
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            showMessage("No document picker is available.")
        }
    }

    return WebChatBookmarkBackupActions(
        busy = busy,
        export = { launchPicker { exportLauncher.launch("aistee-web-bookmarks.json") } },
        importBackup = { launchPicker { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) } },
        exportHtml = { launchPicker { exportHtmlLauncher.launch("aistee-web-bookmarks.html") } },
    )
}

/**
 * All data is user-authored or a user-approved provider URL. Never inspect page contents.
 * Opens only provider-bound, validated references in the already active WebView.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebChatBookmarksDialog(
    service: WebAiService,
    currentUrl: String?,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
    backup: WebChatBookmarkBackupActions,
    storeOverride: WebChatBookmarkStore? = null,
) {
    val context = LocalContext.current
    val store = remember(context.applicationContext, storeOverride) {
        storeOverride ?: WebChatBookmarkStore(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    var bookmarks by remember(service) { mutableStateOf<List<WebChatBookmark>>(emptyList()) }
    var readable by remember(service) { mutableStateOf(true) }
    var loading by remember(service) { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val safeCurrentUrl = safeWebChatBookmarkUrl(service, currentUrl)
    val currentKey = safeCurrentUrl?.let { webBookmarkIdentityKey(service.id, it) }
    val existing = currentKey?.let { key ->
        bookmarks.firstOrNull { webBookmarkIdentityKey(it.providerId, it.url) == key }
    }
    var editorTarget by remember(service) { mutableStateOf<WebBookmarkEditorTarget?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<WebChatBookmark?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    val actionsEnabled = !busy && !backup.busy
    val bookmarkListState = rememberLazyListState()
    var searchExpanded by remember(service) { mutableStateOf(false) }
    var focusSearch by remember(service) { mutableStateOf(false) }
    var searchQuery by remember(service) { mutableStateOf("") }
    val query = searchQuery.trim()
    val grouped = remember(bookmarks, query) {
        bookmarks.filter { bookmark ->
            bookmark.title.contains(query, ignoreCase = true) ||
                bookmark.folder.ifEmpty { UNFILED_BOOKMARK_FOLDER }.contains(query, ignoreCase = true)
        }.sortedWith(compareBy<WebChatBookmark>({ it.folder.lowercase() }, { it.title.lowercase() }))
            .groupBy { it.folder }
    }

    fun updateSearch(value: String) {
        if (value.trim() != query) bookmarkListState.requestScrollToItem(1) // Search follows the intro.
        searchQuery = value
    }

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) { store.load() }
        bookmarks = snapshot.bookmarks.filter { it.providerId == service.id }
        if (bookmarks.isEmpty()) {
            searchExpanded = false
            focusSearch = false
            searchQuery = ""
        }
        readable = snapshot.readable
        loading = false
    }

    LaunchedEffect(service, backup.busy) {
        if (!backup.busy) refresh()
    }

    // Keep the selected file and reviewed links out of saved state. Losing the dialog
    // cancels the preview, and a picker result alone can never write to the store.
    var browserPreview by remember(service) { mutableStateOf<BrowserBookmarkPreview?>(null) }
    var browserStatus by remember(service) { mutableStateOf<String?>(null) }
    LaunchedEffect(browserStatus) {
        if (browserStatus != null) bookmarkListState.scrollToItem(0)
    }
    val browserPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && actionsEnabled) {
            busy = true
            scope.launch {
                try {
                    var storageUnavailable = false
                    val status = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: return@withContext "Could not read the selected file."
                        val raw = readWebChatBookmarkBackup(input, BROWSER_BOOKMARK_MAX_CHARS)
                            ?: return@withContext "Could not read the selected file."
                        if (!store.load().readable) {
                            storageUnavailable = true
                            return@withContext "Bookmark storage is unavailable. Reset it before importing."
                        }
                        val preview = store.previewBrowserBookmarks(raw)
                            ?: return@withContext "Could not read the bookmarks. Use a UTF-8 Netscape HTML export up to $BROWSER_BOOKMARK_MAX_CHARS characters."
                        when {
                            preview.candidates.isEmpty() -> "No new supported conversation links. Skipped ${preview.skipped}."
                            preview.available == 0 -> "Bookmark storage is full. Remove a bookmark to import more."
                            else -> { browserPreview = preview; null }
                        }
                    }
                    if (storageUnavailable) refresh()
                    browserStatus = status
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    browserStatus = "Could not read the selected file."
                } finally {
                    busy = false
                }
            }
        }
    }

    val target = editorTarget
    var title by remember(target) { mutableStateOf(target?.bookmark?.title.orEmpty()) }
    var folder by remember(target) { mutableStateOf(target?.bookmark?.folder.orEmpty()) }
    var editorError by remember(target) { mutableStateOf<String?>(null) }
    var replacementUrl by remember(target) { mutableStateOf<String?>(null) }
    val canRelink = target?.bookmark != null && safeCurrentUrl != null &&
        currentKey != webBookmarkIdentityKey(service.id, target.bookmark.url)
    val targetAvailable = target != null && (target.bookmark != null || safeCurrentUrl == target.url) &&
        (replacementUrl == null || (canRelink && replacementUrl == safeCurrentUrl))

    // Keep one dialog window while switching between the list and editor.
    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                if (target != null) editorTarget = null else onDismiss()
            }
        },
        icon = { Icon(Icons.Default.Bookmark, contentDescription = null) },
        title = {
            Text(when {
                target == null -> "${service.shortName} bookmarks"
                target.bookmark == null -> "Bookmark this page"
                else -> "Edit bookmark"
            })
        },
        text = {
            if (target == null) {
                LazyColumn(
                    state = bookmarkListState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("web_bookmarks_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "intro") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Only Aistee saves these links. Provider chat history is unchanged.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            browserStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            if (error != null) {
                                Text(error.orEmpty(), color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("web_bookmarks_error"))
                            }
                            if (!readable) {
                                Text("Encrypted bookmarks cannot be read on this device. They will not be overwritten.",
                                    color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { confirmReset = true }, enabled = actionsEnabled) { Text("Reset unreadable bookmarks") }
                            } else {
                                if (safeCurrentUrl == null) {
                                    Text("This address cannot be bookmarked safely. Pages with query strings, fragments or unrecognized hosts are excluded.",
                                        style = MaterialTheme.typography.bodySmall)
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            editorTarget = WebBookmarkEditorTarget(safeCurrentUrl, existing)
                                            error = null
                                        },
                                        enabled = !loading && actionsEnabled,
                                        modifier = Modifier.fillMaxWidth().testTag("web_bookmarks_add")
                                    ) {
                                        Text(if (existing != null) "Edit this bookmark" else "Bookmark this page")
                                    }
                                }
                                if (loading) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else if (bookmarks.isEmpty()) {
                                    Text("No bookmarks yet. Give a conversation a name, and it gets a home here.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (readable && !loading && bookmarks.isNotEmpty()) {
                        item(key = "search") {
                            if (searchExpanded) {
                                val searchFocusRequester = remember { FocusRequester() }
                                LaunchedEffect(focusSearch) {
                                    if (focusSearch) {
                                        searchFocusRequester.requestFocus()
                                        focusSearch = false
                                    }
                                }
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = ::updateSearch,
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.web_bookmarks_search)) },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { updateSearch("") }) {
                                                Icon(Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.web_bookmarks_clear_search))
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester)
                                        .testTag("web_bookmarks_search"),
                                )
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        searchExpanded = true
                                        focusSearch = true
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("web_bookmarks_search_open"),
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.web_bookmarks_search))
                                }
                            }
                        }
                        if (grouped.isEmpty()) {
                            item(key = "no-match") {
                                Text(stringResource(R.string.web_bookmarks_no_matches),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        val renderedFolders = mutableSetOf<String>()
                        grouped.forEach { (group, entries) ->
                            val headings = webBookmarkFolderHeadings(group)
                            headings.forEach { heading ->
                                if (renderedFolders.add(heading.path)) {
                                    item(key = "folder:${heading.path}") {
                                        Row(
                                            modifier = Modifier.padding(start = (heading.depth * 16).dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Default.Folder, contentDescription = null,
                                                modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(heading.name,
                                                style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                            items(entries, key = { "bookmark:${it.id}" }) { bookmark ->
                                Row(
                                    modifier = Modifier.padding(start = (headings.size * 16).dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = {
                                            if (safeWebChatBookmarkUrl(service, bookmark.url) == bookmark.url) {
                                                onOpen(bookmark.url)
                                                onDismiss()
                                            } else error = "Bookmark address no longer belongs to this provider"
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f).testTag("web_bookmark_open"),
                                    ) {
                                        Text(bookmark.title, maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth())
                                    }
                                    IconButton(
                                        onClick = {
                                            editorTarget = WebBookmarkEditorTarget(bookmark.url, bookmark)
                                            error = null
                                        },
                                        enabled = actionsEnabled,
                                        modifier = Modifier.testTag("web_bookmark_edit"),
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit ${bookmark.title}")
                                    }
                                    IconButton(
                                        onClick = { pendingDelete = bookmark }, enabled = actionsEnabled,
                                        modifier = Modifier.testTag("web_bookmark_remove"),
                                    ) { Icon(Icons.Default.DeleteOutline,
                                        contentDescription = "Remove ${bookmark.title}") }
                                }
                            }
                        }
                    }
                    item(key = "backup") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Exports include saved names, folders, and conversation links from all providers. Files are unencrypted.",
                                style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        error = null
                                        backup.export()
                                    },
                                    enabled = readable && !loading && actionsEnabled,
                                    modifier = Modifier.testTag("web_bookmarks_export")
                                ) { Text("Export all JSON") }
                                TextButton(
                                    onClick = {
                                        error = null
                                        backup.exportHtml()
                                    },
                                    enabled = readable && !loading && actionsEnabled,
                                    modifier = Modifier.testTag("web_bookmarks_export_html")
                                ) { Text("Export HTML") }
                                TextButton(
                                    onClick = {
                                        error = null
                                        backup.importBackup()
                                    },
                                    enabled = readable && !loading && actionsEnabled,
                                    modifier = Modifier.testTag("web_bookmarks_import")
                                ) { Text("Import JSON") }
                                TextButton(
                                    onClick = {
                                        browserStatus = null
                                        try {
                                            browserPicker.launch(arrayOf("text/html", "text/plain", "application/octet-stream"))
                                        } catch (_: ActivityNotFoundException) {
                                            browserStatus = "No document picker is available."
                                        }
                                    },
                                    enabled = readable && !loading && actionsEnabled,
                                    modifier = Modifier.testTag("web_bookmarks_import_html")
                                ) { Text("Import HTML") }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 80) title = it },
                        label = { Text("Bookmark name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("web_bookmarks_title"),
                    )
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { if (it.length <= 96) folder = it },
                        label = { Text("Folder (optional)") },
                        supportingText = { Text("Use / for up to three nested levels") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("web_bookmarks_folder"),
                    )
                    if (target.bookmark != null && (canRelink || replacementUrl != null)) {
                        val relinkEnabled = actionsEnabled && (canRelink || replacementUrl != null)
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                value = replacementUrl != null,
                                enabled = relinkEnabled,
                                role = Role.Checkbox,
                                onValueChange = { checked -> replacementUrl = if (checked) safeCurrentUrl else null },
                            ).testTag("web_bookmarks_relink"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = replacementUrl != null, onCheckedChange = null, enabled = relinkEnabled)
                            Text("Replace saved address with the current page",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Verify the current conversation first. Only the local link changes.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    val message = if (!targetAvailable) "The current page changed. Reopen the editor to bookmark it."
                        else editorError
                    if (message != null) {
                        Text(message, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (target == null) {
                TextButton(onClick = onDismiss, enabled = !busy) { Text("Done") }
            } else {
                val focus = LocalFocusManager.current
                val keyboard = LocalSoftwareKeyboardController.current
                TextButton(
                    onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        busy = true
                        editorError = null
                        val name = title
                        val destination = folder
                        val replacement = replacementUrl?.let { url -> target.bookmark?.url?.let { it to url } }
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    val bookmark = target.bookmark
                                    if (bookmark == null) store.save(service, target.url, name, destination)
                                    else store.updateMetadata(service, bookmark.id, name, destination, replacement)
                                }
                                when (result) {
                                    is WebChatBookmarkSaveResult.Saved -> {
                                        editorTarget = null
                                        refresh()
                                    }
                                    is WebChatBookmarkSaveResult.Rejected -> editorError = result.reason
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = actionsEnabled && targetAvailable && title.isNotBlank(),
                    modifier = Modifier.testTag("web_bookmarks_save"),
                ) { Text("Save") }
            }
        },
        dismissButton = {
            if (target != null) {
                val focus = LocalFocusManager.current
                val keyboard = LocalSoftwareKeyboardController.current
                TextButton(
                    onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        editorTarget = null
                    },
                    enabled = !busy,
                ) { Text("Cancel") }
            }
        },
        modifier = Modifier.testTag(if (target == null) "web_bookmarks_dialog" else "web_bookmarks_editor"),
    )

    browserPreview?.let { preview ->
        BrowserBookmarkReview(
            preview = preview,
            onDismiss = { browserPreview = null },
            onConfirm = { ids ->
                browserPreview = null
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { store.importBrowserBookmarks(preview, ids) }
                        browserStatus = when (result) {
                            is WebChatBookmarkImportResult.Rejected -> result.reason
                            is WebChatBookmarkImportResult.Imported ->
                                "Added ${result.added} bookmarks. Skipped ${result.skipped} duplicates."
                        }
                        refresh()
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) pendingDelete = null },
            title = { Text("Remove bookmark?") },
            text = { Text("Remove ${target.title} from Aistee? The provider chat stays intact.") },
            confirmButton = {
                TextButton(
                    enabled = actionsEnabled,
                    onClick = {
                        busy = true
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) { store.remove(target.id) }
                            error = if (removed) null else "Could not remove encrypted bookmark"
                            pendingDelete = null
                            refresh()
                            busy = false
                        }
                    },
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmReset = false },
            title = { Text("Reset encrypted bookmarks?") },
            text = { Text("Only Aistee bookmark references will be erased. This cannot be undone.") },
            confirmButton = {
                TextButton(
                    enabled = actionsEnabled,
                    onClick = {
                        busy = true
                        scope.launch {
                            val cleared = withContext(Dispatchers.IO) { store.reset() }
                            error = if (cleared) null else "Could not reset encrypted bookmarks"
                            confirmReset = false
                            refresh()
                            busy = false
                        }
                    },
                ) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun BrowserBookmarkReview(
    preview: BrowserBookmarkPreview,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var selected by remember(preview) { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import conversation links") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("browser_bookmark_review"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text("Choose up to ${preview.available}. Only local bookmarks change. " +
                        "Skipped ${preview.skipped} unsupported or duplicate links.",
                        style = MaterialTheme.typography.bodySmall)
                    if (preview.candidates.size <= preview.available) {
                        val all = selected.size == preview.candidates.size
                        TextButton(onClick = {
                            selected = if (all) emptySet() else preview.candidates.mapTo(mutableSetOf()) { it.id }
                        }) { Text(if (all) "Clear selection" else "Select all") }
                    }
                }
                items(preview.candidates, key = { it.id }) { link ->
                    val checked = link.id in selected
                    val enabled = checked || selected.size < preview.available
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox) {
                                selected = if (it) selected + link.id else selected - link.id
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                        Column(Modifier.weight(1f)) {
                            Text(link.title, style = MaterialTheme.typography.titleSmall)
                            if (link.folder.isNotEmpty()) Text(link.folder, style = MaterialTheme.typography.labelMedium)
                            Text(link.url, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selected) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.testTag("browser_bookmark_confirm"),
            ) { Text("Import (${selected.size})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
