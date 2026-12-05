package ais.tee.ui.screens

import ais.tee.data.document.ExternalPromptVaultAdapters
import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.ProjectLibraryAssetKind
import ais.tee.data.model.WebAiService
import ais.tee.data.preferences.WebChatDraftStore
import ais.tee.data.security.TextInspectionResult
import ais.tee.data.security.TextInspector
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Canonical Project Library remains the single prompt store. Metadata-only until selection. */
internal fun webPromptVaultItems(archive: ProjectLibraryArchive): List<ProjectLibraryAsset> =
    archive.assets.filter { it.kind == ProjectLibraryAssetKind.PROMPT && it.sizeBytes > 0 }
        .sortedWith(compareBy({ it.title.lowercase() }, { it.id }))

/** Combine project scope with metadata-only search; preserve the existing sorted order. */
internal fun filterWebPromptVaultItems(
    files: List<ProjectLibraryAsset>,
    projectNames: Map<String, String>,
    search: String,
    projectId: String?,
): List<ProjectLibraryAsset> {
    val query = search.trim()
    if (query.isEmpty() && projectId == null) return files
    return files.filter { asset ->
        (projectId == null || asset.projectId == projectId) &&
            (query.isEmpty() || asset.title.contains(query, ignoreCase = true) ||
                projectNames[asset.projectId]?.contains(query, ignoreCase = true) == true)
    }
}

/** Lazy slices from one forward scan. Null if any grapheme exceeds the Text item limit. */
internal suspend fun webPromptPreviewChunks(text: String): List<String>? {
    val context = currentCoroutineContext()
    context.ensureActive()
    val breaker = BreakIterator.getCharacterInstance(Locale.ROOT)
    breaker.setText(text)
    val cuts = mutableListOf(0)
    var chunkStart = 0
    var previous = breaker.first()
    while (true) {
        val end = breaker.next()
        if (end == BreakIterator.DONE) break
        if (end - previous > 2_048) return null
        if (end - chunkStart > 2_048) {
            context.ensureActive()
            cuts.add(previous)
            chunkStart = previous
        }
        previous = end
    }
    if (previous > chunkStart) cuts.add(previous)
    val offsets = cuts.toIntArray()
    return object : AbstractList<String>() {
        override val size: Int get() = offsets.size - 1

        override fun get(index: Int): String {
            if (index !in 0 until size) throw IndexOutOfBoundsException()
            return text.substring(offsets[index], offsets[index + 1])
        }
    }
}

internal suspend fun loadWebPromptText(id: String, loader: suspend (String) -> String?): String? =
    try { loader(id) } catch (_: IOException) { null }

internal fun webPromptCanStage(text: String): Boolean =
    text.length <= WebChatDraftStore.MAX_DRAFT_CHARS && text.isNotBlank() &&
        text.toByteArray(Charsets.UTF_8).size <= WebChatDraftStore.MAX_DRAFT_UTF8_BYTES

/** Labels and positions only; decoded payloads stay in the Bench Text Inspector. Null: nothing found. */
internal fun webPromptSafetySummary(inspection: TextInspectionResult): String? {
    if (!inspection.hasFindings) return null
    val severities = listOf(
        inspection.highCount to "high", inspection.mediumCount to "medium", inspection.lowCount to "low",
    ).filter { it.first > 0 }.joinToString(", ") { "${it.first} ${it.second}" }
    val first = inspection.findings.firstOrNull()
        ?.let { " First: ${it.label} at line ${it.line}, column ${it.column}." }.orEmpty()
    // detectedCount is exact; severities only cover the retained findings.
    val scope = if (inspection.truncated) "first ${inspection.findings.size}: $severities" else severities
    return "Safety check: ${inspection.detectedCount} suspicious pattern(s) ($scope).$first " +
        "Review the text before sending; Aistee did not change it."
}

private data class PreparedWebPrompt(
    val text: String,
    val chunks: List<String>?,
    val canStage: Boolean,
    val safetyReady: Boolean = false,
    val warning: String? = null,
)

@Composable
internal fun WebPromptVaultDialog(
    service: WebAiService,
    archive: ProjectLibraryArchive,
    libraryReady: Boolean,
    pendingDraft: Boolean,
    draftBusy: Boolean,
    loadText: suspend (String) -> String?,
    onStage: (String) -> Boolean,
    onCopy: (String) -> Boolean,
    onImport: (projectId: String) -> Unit,
    onExport: (ProjectLibraryAsset) -> Unit,
    onExportAll: (String?) -> Unit,
    transferBusy: Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ProjectLibraryAsset?>(null) }
    val projectNames = remember(archive.projects) { archive.projects.associate { it.id to it.name } }
    var selectedProjectId by remember { mutableStateOf<String?>(null) }
    val activeProjectId = selectedProjectId?.takeIf { it in projectNames && projectNames.size > 1 }
    LaunchedEffect(projectNames) {
        if (selectedProjectId != activeProjectId) selectedProjectId = activeProjectId
    }
    val listState = remember(selected?.id, search, activeProjectId) { LazyListState() }
    var preview by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val files = remember(archive) { webPromptVaultItems(archive) }
    // Local pre-flight before a saved or imported prompt can reach a provider draft. Warns, never blocks.
    // Key = inspected text, so Stage/Copy stay off until the warning for this exact preview is known.
    val prepared by produceState<PreparedWebPrompt?>(null, preview) {
        value = null
        val text = preview ?: return@produceState
        val display = withContext(Dispatchers.Default) {
            PreparedWebPrompt(
                text = text,
                chunks = webPromptPreviewChunks(text),
                canStage = webPromptCanStage(text),
            )
        }
        value = display
        val warning = withContext(Dispatchers.Default) { webPromptSafetySummary(TextInspector.inspect(text)) }
        value = display.copy(safetyReady = true, warning = warning)
    }
    val filtered = remember(files, search, projectNames, activeProjectId) {
        filterWebPromptVaultItems(files, projectNames, search, activeProjectId)
    }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        icon = { Icon(Icons.Default.LibraryBooks, contentDescription = null) },
        title = { Text("Prompt Vault · ${service.shortName}") },
        text = {
            // One bounded lazy scroller: no nested verticalScroll/LazyColumn measure loop.
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                    .testTag("web_prompt_vault_content"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "intro") {
                    Text(
                        if (service.browserOnly) "Choose and preview a local prompt. Copy it to paste into ${service.shortName}."
                        else "Choose a local Project Library prompt. Preview it here, then stage a draft for manual insertion. Nothing is sent automatically.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (error != null) {
                    item(key = "error") {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("web_prompt_vault_error"))
                    }
                }
                if (selected == null) {
                    item(key = "search") {
                        if (searchExpanded) {
                            OutlinedTextField(
                                value = search, onValueChange = { if (it.length <= 100) search = it },
                                singleLine = true, label = { Text("Search saved prompts") },
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_search"),
                            )
                        } else {
                            OutlinedButton(
                                onClick = { searchExpanded = true },
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_search_open"),
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Search saved prompts")
                            }
                        }
                    }
                    if (libraryReady && projectNames.size > 1 && files.isNotEmpty()) {
                        item(key = "project-filter") {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(
                                    onClick = { expanded = true },
                                    modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_project_filter"),
                                ) {
                                    Text(
                                        "Project: ${activeProjectId?.let(projectNames::get) ?: "All projects"}",
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    DropdownMenuItem(
                                        text = { Text("All projects") },
                                        onClick = { selectedProjectId = null; expanded = false },
                                    )
                                    archive.projects.forEach { project ->
                                        DropdownMenuItem(
                                            text = { Text(project.name) },
                                            onClick = { selectedProjectId = project.id; expanded = false },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (!libraryReady) {
                        item(key = "loading") {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    } else if (filtered.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                if (files.isEmpty()) "No saved prompts yet. Import a prompt or backup, or save a prompt to Project Library."
                                else "No matching prompts.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else {
                        items(filtered, key = { it.id }) { asset ->
                            OutlinedButton(
                                onClick = {
                                    selected = asset
                                    preview = null
                                    error = null
                                    loading = true
                                    scope.launch {
                                        try {
                                            val text = loadWebPromptText(asset.id, loadText)
                                            val hasText = withContext(Dispatchers.Default) { !text.isNullOrBlank() }
                                            if (!hasText) {
                                                error = "Could not read this local prompt"
                                                selected = null
                                            } else {
                                                preview = text
                                            }
                                        } finally {
                                            loading = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_select"),
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(asset.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val projectName = projectNames[asset.projectId] ?: "Project"
                                    Text("$projectName · ${asset.sizeBytes} bytes",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    if (libraryReady && files.isNotEmpty()) {
                        item(key = "export-all") {
                            TextButton(
                                onClick = { onExportAll(null) },
                                enabled = !transferBusy,
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_export_all"),
                            ) { Text("Back up saved prompts as unencrypted JSON") }
                        }
                        item(key = "export-external") {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                TextButton(
                                    onClick = { expanded = true },
                                    enabled = !transferBusy,
                                    modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_export_external"),
                                ) { Text("Export unencrypted JSON (title and text only)") }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    ExternalPromptVaultAdapters.adapters.forEach { adapter ->
                                        DropdownMenuItem(
                                            text = { Text(adapter.label) },
                                            onClick = { expanded = false; onExportAll(adapter.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item(key = "title") {
                        Text(selected?.title.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    }
                    if (loading) {
                        item(key = "loading") {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    } else {
                        val fullText = preview.orEmpty()
                        val prompt = prepared?.takeIf { it.text == fullText }
                        val safetyReady = prompt?.safetyReady == true
                        webPromptPreviewItems(prompt, browserOnly = service.browserOnly)
                        if (!service.browserOnly && pendingDraft) {
                            item(key = "warning") {
                                Text(
                                    if (draftBusy) "Finish the active Web draft first."
                                    else "Staging will replace the existing draft for this provider.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (!service.browserOnly) item(key = "stage") {
                            Button(
                                onClick = {
                                    if (onStage(fullText)) onDismiss()
                                    else error = "Could not stage this prompt"
                                },
                                enabled = safetyReady && prompt.canStage && !draftBusy,
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_stage"),
                            ) {
                                Text(if (pendingDraft) "Replace Web draft" else "Stage for ${service.shortName}")
                            }
                        }
                        item(key = "copy") {
                            OutlinedButton(
                                onClick = {
                                    if (onCopy(fullText)) onDismiss()
                                    else error = "Could not copy this prompt"
                                },
                                enabled = safetyReady,
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_copy"),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Copy full prompt")
                            }
                        }
                        item(key = "export") {
                            OutlinedButton(
                                onClick = { selected?.let(onExport) },
                                enabled = !transferBusy,
                                modifier = Modifier.fillMaxWidth().testTag("web_prompt_vault_export"),
                            ) { Text("Export prompt as unencrypted JSON") }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (selected != null && !loading) {
                TextButton(onClick = {
                    selected = null
                    preview = null
                    error = null
                }) { Text("Back") }
            } else if (selected == null) {
                var chooseProject by remember { mutableStateOf(false) }
                Box {
                    TextButton(
                        onClick = {
                            if (archive.projects.size > 1) chooseProject = true
                            else onImport(archive.projects.singleOrNull()?.id ?: DEFAULT_PROJECT_ID)
                        },
                        enabled = libraryReady && !transferBusy,
                        modifier = Modifier.testTag("web_prompt_vault_import"),
                    ) { Text("Import prompt JSON") }
                    DropdownMenu(
                        expanded = chooseProject && libraryReady && !transferBusy,
                        onDismissRequest = { chooseProject = false },
                    ) {
                        Text(
                            "Import into project",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                        archive.projects.forEach { project ->
                            DropdownMenuItem(
                                text = { Text(project.name) },
                                onClick = {
                                    chooseProject = false
                                    onImport(project.id)
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !loading) { Text("Close") }
        },
        modifier = Modifier.testTag("web_prompt_vault_dialog"),
    )
}

private fun LazyListScope.webPromptPreviewItems(prompt: PreparedWebPrompt?, browserOnly: Boolean) {
    item(key = "readiness") {
        val label = when {
            prompt == null -> "Preparing preview…"
            browserOnly -> "Ready to copy"
            prompt.canStage -> "Ready to stage"
            else -> "Too large for a Web draft; copy it instead."
        }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
    if (prompt?.safetyReady == false) {
        item(key = "safety-pending") {
            Text("Checking prompt…", style = MaterialTheme.typography.bodySmall)
        }
    }
    prompt?.warning?.let { warning ->
        item(key = "safety") {
            Text(
                warning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("web_prompt_vault_safety"),
            )
        }
    }
    val previewChunks = prompt?.chunks
    if (prompt != null && previewChunks == null) {
        item(key = "unsafe-preview") {
            Text(
                if (browserOnly) "Preview unavailable: a Unicode character sequence is too long to render safely. Copy uses the complete original prompt."
                else "Preview unavailable: a Unicode character sequence is too long to render safely. Copy or stage still uses the complete original prompt.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("web_prompt_vault_preview_warning"),
            )
        }
    } else if (previewChunks != null) {
        items(previewChunks.size, key = { it }) { index ->
            Text(previewChunks[index], style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("web_prompt_vault_preview"))
        }
    }
}
