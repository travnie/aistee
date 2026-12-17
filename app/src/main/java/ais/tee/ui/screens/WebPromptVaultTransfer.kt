package ais.tee.ui.screens

import ais.tee.data.document.ExternalPromptVaultAdapters
import ais.tee.data.document.PortablePrompt
import ais.tee.data.document.PortablePromptBackup
import ais.tee.data.document.TextDocument
import ais.tee.data.document.TextDocumentFileAccess
import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.ProjectLibraryAssetKind
import ais.tee.data.preferences.PromptImportResult
import ais.tee.ui.viewmodel.PortablePromptBackupDraft
import ais.tee.ui.viewmodel.StudioViewModel
import android.content.ActivityNotFoundException
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NO_DOCUMENT_PICKER = "No document picker is available."

internal data class WebPromptVaultTransfer(
    val busy: Boolean,
    val importPrompt: (projectId: String) -> Unit,
    val exportPrompt: (ProjectLibraryAsset) -> Unit,
    val exportAllPrompts: (String?) -> Unit,
)

internal fun promptBackupImportMessage(
    result: PromptImportResult,
    source: String? = null,
    dropped: Int = 0,
    projectId: String = DEFAULT_PROJECT_ID,
): String {
    val rejected = if (dropped > 0) ", $dropped rejected" else ""
    val skipped = if (result.skipped > 0) ", ${result.skipped} already saved$rejected" else rejected
    val from = if (source != null) " from $source" else ""
    return when {
        result.destinationMissing -> "Import destination is unavailable. Choose a project and try again."
        !result.complete -> "Import stopped: ${result.imported} imported$skipped. Storage write failed."
        result.imported == 0 && result.skipped == 0 && dropped > 0 -> "Nothing imported: all $dropped entries were rejected."
        result.imported == 0 && result.skipped == 0 -> "Nothing imported."
        result.imported == 0 -> "Nothing new: all ${result.skipped} prompts are already saved$rejected."
        else -> "Imported ${result.imported} prompts$from into ${promptImportDestination(projectId)}$skipped."
    }
}

private fun promptImportDestination(projectId: String): String =
    if (projectId == DEFAULT_PROJECT_ID) "Project Library Inbox" else "the selected project"

/** External vault import: folders map to Project Library projects; tags are counted as dropped. */
internal fun externalVaultImportMessage(
    summary: StudioViewModel.ExternalVaultImportSummary,
    source: String,
    projectId: String,
): String {
    val result = summary.result
    val base = promptBackupImportMessage(result, source, summary.dropped, projectId)
    val notes = buildList {
        if (summary.foldersMapped > 0) {
            val created = if (summary.projectsCreated > 0) ", ${summary.projectsCreated} created" else ""
            add("${summary.foldersMapped} folders mapped to projects$created")
        }
        if (summary.tagsDropped > 0) add("${summary.tagsDropped} tags dropped (no local tag store)")
    }
    return if (notes.isEmpty()) base else "$base ${notes.joinToString("; ")}."
}

internal fun promptBackupExportMessage(exported: Int, omitted: Int): String =
    if (omitted == 0) "Exported $exported prompts as JSON."
    else "Exported $exported prompts as JSON. $omitted unreadable or non-portable left out."

/** Only the pending format survives recreation; never place prompt bodies in saved state. */
internal class PromptBulkExportState(
    formatState: MutableState<String?>,
    draftState: MutableState<PortablePromptBackupDraft?>,
) {
    var format by formatState
    var draft by draftState

    fun take(): PortablePromptBackupDraft? {
        val retained = if (format == null) null else draft
        format = null
        draft = null
        return retained
    }
}

@Composable
internal fun rememberPromptBulkExportState(): PromptBulkExportState {
    val format = rememberSaveable { mutableStateOf<String?>(null) }
    val draft = remember { mutableStateOf<PortablePromptBackupDraft?>(null) }
    return remember(format, draft) { PromptBulkExportState(format, draft) }
}

@Composable
internal fun rememberWebPromptVaultTransfer(viewModel: StudioViewModel): WebPromptVaultTransfer {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var importProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportAssetId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    val bulkExport = rememberPromptBulkExportState()

    fun transferPending(): Boolean =
        busy || importProjectId != null || exportAssetId != null || bulkExport.format != null

    fun transfer(fallback: String, operation: suspend () -> String?) {
        busy = true
        scope.launch {
            val message = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fallback
            } finally {
                busy = false
            }
            if (message != null) viewModel.showSnackbar(message)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val projectId = importProjectId
        importProjectId = null
        if (uri != null && projectId == null) {
            viewModel.showSnackbar("Import destination expired. Choose a project and try again.")
        } else if (uri != null && projectId != null) {
            transfer("Could not import prompt JSON.") {
                val raw = TextDocumentFileAccess.import(context, uri).document.text
                val (prompt, backup, external) = withContext(Dispatchers.Default) {
                    val single = PortablePrompt.decode(raw)
                    if (single != null) return@withContext Triple(single, null, null)
                    val bulk = PortablePromptBackup.decode(raw)
                    if (bulk != null) return@withContext Triple(null, bulk, null)
                    Triple(null, null, ExternalPromptVaultAdapters.decode(raw))
                }
                when {
                    backup != null -> promptBackupImportMessage(
                        viewModel.importPortablePrompts(backup, projectId), projectId = projectId,
                    )
                    external != null -> {
                        val summary = viewModel.importExternalPromptVault(external, projectId)
                        externalVaultImportMessage(summary, external.adapterLabel, projectId)
                    }
                    prompt == null -> "Invalid or unsupported prompt JSON."
                    viewModel.importPortablePrompt(prompt, projectId) ->
                        "Prompt imported into ${promptImportDestination(projectId)}."
                    else -> "Could not save the prompt into ${promptImportDestination(projectId)}."
                }
            }
        }
    }

    suspend fun prepareExport(assetId: String, revision: Long?): TextDocument? {
        val asset = viewModel.loadProjectLibraryAssetWithMetadata(assetId) ?: return null
        if (asset.metadata.kind != ProjectLibraryAssetKind.PROMPT || asset.metadata.revision != revision) {
            return null
        }
        return withContext(Dispatchers.Default) {
            PortablePrompt.fromLibrary(asset.metadata.title, asset.text)
                .toDocument(TextDocumentFileAccess.MAX_DOCUMENT_BYTES)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val id = exportAssetId
        val revision = exportRevision
        exportAssetId = null
        exportRevision = null
        if (uri != null && id != null) {
            transfer("Could not export prompt JSON.") {
                val document = prepareExport(id, revision)
                if (document == null) {
                    "Prompt changed before export. Reopen it and try again."
                } else {
                    TextDocumentFileAccess.export(context, uri, document)
                    "Exported prompt JSON."
                }
            }
        }
    }

    val exportAllLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val retained = bulkExport.take()
        if (uri != null) {
            transfer("Could not export prompt backup.") {
                // Never rebuild a lost snapshot from a potentially changed Library.
                if (retained == null) {
                    // Never leave the freshly created destination empty.
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    "Export snapshot expired. Start the export again."
                } else {
                    TextDocumentFileAccess.export(context, uri, retained.document)
                    promptBackupExportMessage(retained.exported, retained.omitted)
                }
            }
        }
    }

    return WebPromptVaultTransfer(
        busy = transferPending(),
        importPrompt = { projectId ->
            if (!transferPending()) {
                importProjectId = projectId
                var pickerLaunched = false
                try {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    pickerLaunched = true
                } catch (_: ActivityNotFoundException) {
                    viewModel.showSnackbar(NO_DOCUMENT_PICKER)
                } finally {
                    if (!pickerLaunched) importProjectId = null
                }
            }
        },
        exportPrompt = { asset ->
            if (!transferPending()) {
                transfer("Could not prepare prompt JSON.") {
                    if (prepareExport(asset.id, asset.revision) == null) {
                        "Prompt changed, is unreadable, or exceeds the JSON size limit."
                    } else {
                        exportAssetId = asset.id
                        exportRevision = asset.revision
                        var pickerLaunched = false
                        try {
                            exportLauncher.launch("aistee-prompt.json")
                            pickerLaunched = true
                            null
                        } catch (_: ActivityNotFoundException) {
                            NO_DOCUMENT_PICKER
                        } finally {
                            if (!pickerLaunched) {
                                exportAssetId = null
                                exportRevision = null
                            }
                        }
                    }
                }
            }
        },
        exportAllPrompts = { externalAdapterId ->
            if (!transferPending()) {
                transfer("Could not prepare prompt backup.") {
                    // Pre-check so a failed backup never leaves an empty file behind.
                    val draft = viewModel.preparePortablePromptBackup(TextDocumentFileAccess.MAX_DOCUMENT_BYTES, externalAdapterId)
                    if (draft == null) {
                        "No portable prompts, more than ${PortablePromptBackup.MAX_PROMPTS}, or over the JSON size limit."
                    } else {
                        bulkExport.draft = draft
                        bulkExport.format = externalAdapterId ?: PortablePromptBackup.KIND
                        var pickerLaunched = false
                        try {
                            exportAllLauncher.launch(if (externalAdapterId == null) "aistee-prompt-vault.json" else "aistee-$externalAdapterId.json")
                            pickerLaunched = true
                            null
                        } catch (_: ActivityNotFoundException) {
                            NO_DOCUMENT_PICKER
                        } finally {
                            if (!pickerLaunched) {
                                bulkExport.format = null
                                bulkExport.draft = null
                            }
                        }
                    }
                }
            }
        },
    )
}
