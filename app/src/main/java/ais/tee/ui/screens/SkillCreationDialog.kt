package ais.tee.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import android.provider.OpenableColumns
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import ais.tee.data.skills.AgentSkillDraftFactory
import ais.tee.data.skills.AgentSkillManifestParser
import ais.tee.data.skills.StudioPackageBuilder
import ais.tee.data.skills.StudioPackageFiles
import ais.tee.data.skills.StudioPackageZip
import ais.tee.data.skills.StudioImportedPackage
import ais.tee.data.skills.StudioPackageImportException
import ais.tee.data.skills.StudioMcpServer
import ais.tee.data.skills.SkillAssistField
import ais.tee.data.skills.SkillAssistRoute
import ais.tee.data.skills.StudioPackageMetadata
import ais.tee.data.skills.LocalSkillLibraryStore
import ais.tee.data.skills.LocalSkillSummary
import ais.tee.data.skills.STUDIO_ICON_PATH
import ais.tee.data.skills.STUDIO_PACKAGE_MAX_PATH_CHARS
import ais.tee.data.skills.STUDIO_ATTACHMENT_MAX_BYTES
import ais.tee.data.skills.STUDIO_ATTACHMENTS_MAX_BYTES
import ais.tee.data.skills.STUDIO_ATTACHMENT_MAX_COUNT
import ais.tee.data.skills.studioAttachmentPathAllowed
import ais.tee.data.skills.studioIconStructureValid
import ais.tee.data.skills.skillAssistPrompt
import ais.tee.data.skills.checkedSkillAssistText
import ais.tee.data.engine.McpServerStore
import ais.tee.data.engine.OnDeviceNano
import ais.tee.data.engine.NanoAvailability
import ais.tee.data.engine.devicePromptAllowed
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

private data class PickedStudioSkill(val source: String, val attachments: Map<String, ByteArray>)

/** Bounded document read; file contents remain inert until the user exports a reviewed package. */
private fun readStudioDocument(input: InputStream, limit: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(result.size() + count <= limit) { "Selected file exceeds the size limit." }
        result.write(buffer, 0, count)
    }
    return result.toByteArray()
}

/** One Studio entry for standalone skills and portable plugin drafts with embedded skills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SkillCreationDialog(
    onDismiss: () -> Unit,
    onPreview: (String) -> Unit,
    onPluginPreview: (StudioPackageFiles) -> Unit,
    assistantRoute: SkillAssistRoute?,
    onAssist: suspend (SkillAssistRoute, SkillAssistField, String, String, String) -> String,
    localSkillStore: LocalSkillLibraryStore? = null,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var instructions by rememberSaveable { mutableStateOf("") }
    var asPlugin by rememberSaveable { mutableStateOf(false) }
    var pluginSection by rememberSaveable { mutableStateOf(0) }
    var pluginName by rememberSaveable { mutableStateOf("") }
    var includeDraftSkill by rememberSaveable { mutableStateOf(true) }
    var mcpAlias by remember { mutableStateOf("") }
    // Saved endpoint paths can contain secrets; never put connector input into Android saved state.
    var mcpEndpoint by remember { mutableStateOf("") }
    var pluginDescription by rememberSaveable { mutableStateOf("") }
    var pluginVersion by rememberSaveable { mutableStateOf("0.1.0") }
    var pluginDisplayName by rememberSaveable { mutableStateOf("") }
    var pluginAuthor by rememberSaveable { mutableStateOf("") }
    var pluginLicense by rememberSaveable { mutableStateOf("") }
    var pluginHomepage by rememberSaveable { mutableStateOf("") }
    var connectors by remember { mutableStateOf(emptyList<StudioMcpServer>()) }
    var pickedSkills by remember { mutableStateOf(emptyMap<String, PickedStudioSkill>()) }
    var attachedFiles by remember { mutableStateOf(emptyMap<String, ByteArray>()) }
    var availableSkills by remember { mutableStateOf(emptyList<LocalSkillSummary>()) }
    var savedConnectors by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var attachmentPath by rememberSaveable { mutableStateOf("assets/") }
    var supportSkill by remember { mutableStateOf<String?>(null) }
    // Only the pending destination survives recreation; selected document bytes remain session-local.
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var fileBusy by remember { mutableStateOf(false) }
    var compositionError by remember { mutableStateOf<String?>(null) }
    var errorReports by remember { mutableIntStateOf(0) }
    fun reportError(message: String?) {
        compositionError = message
        if (message != null) errorReports++
    }
    var pendingImport by remember { mutableStateOf<StudioImportedPackage?>(null) }
    var editingSkill by remember { mutableStateOf<String?>(null) }
    var editingSource by remember { mutableStateOf("") }
    var editingConnector by remember { mutableStateOf<StudioMcpServer?>(null) }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val supportFiles = remember(pickedSkills, attachedFiles) {
        val bundled = pickedSkills.values.flatMap { it.attachments.entries }.associate { it.key to it.value }
        bundled + attachedFiles
    }
    fun addPickedSkill(source: String, files: Map<String, ByteArray>) {
        val parsed = AgentSkillManifestParser.parse(source)
        val manifest = requireNotNull(parsed.manifest) { "Selected SKILL.md has invalid frontmatter." }
        require(parsed.isValid && manifest.instructions.isNotBlank()) { "Selected SKILL.md is invalid." }
        val draftCount = if (includeDraftSkill) 1 else 0
        val draftChars = if (includeDraftSkill) AgentSkillDraftFactory.create(name, description, instructions).length else 0
        require(manifest.name !in pickedSkills && pickedSkills.size + draftCount < StudioPackageBuilder.MAX_SKILLS) { "Duplicate skill or skill limit reached." }
        require(source.length <= StudioPackageBuilder.MAX_SKILL_CHARS && pickedSkills.values.sumOf { it.source.length.toLong() } + source.length + draftChars <= StudioPackageBuilder.MAX_TOTAL_CHARS) {
            "Selected skill sources exceed the package limit."
        }
        val attachments = files.filterKeys { it != "SKILL.md" }.mapKeys { "skills/${manifest.name}/${it.key}" }
        require(attachments.keys.all(::studioAttachmentPathAllowed) &&
            attachments.values.all { it.size in 1..STUDIO_ATTACHMENT_MAX_BYTES }) {
            "Selected skill contains unsupported support files."
        }
        require((attachments.keys intersect supportFiles.keys).isEmpty() &&
            supportFiles.size + attachments.size <= STUDIO_ATTACHMENT_MAX_COUNT &&
            supportFiles.values.sumOf { it.size.toLong() } + attachments.values.sumOf { it.size.toLong() } <= STUDIO_ATTACHMENTS_MAX_BYTES) {
            "Selected support files conflict or exceed the package limit."
        }
        pickedSkills = pickedSkills + (manifest.name to PickedStudioSkill(source, attachments))
    }
    LaunchedEffect(asPlugin, localSkillStore) {
        if (asPlugin && localSkillStore != null) {
            try {
                availableSkills = localSkillStore.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                reportError("Could not read the local skill library.")
            }
        }
    }

    fun discardSkillEdit() {
        editingSkill = null
        editingSource = ""
    }
    fun removePickedSkill(skill: String) {
        if (editingSkill == skill) discardSkillEdit()
        pickedSkills = pickedSkills - skill
        attachedFiles = attachedFiles.filterKeys { !it.startsWith("skills/$skill/") }
    }
    fun discardConnectorEdit() {
        editingConnector = null
        mcpAlias = ""
        mcpEndpoint = ""
    }
    fun applyImportedPlugin(imported: StudioImportedPackage) {
        pluginName = imported.name
        pluginDescription = imported.description
        pluginVersion = imported.metadata.version
        pluginDisplayName = imported.metadata.displayName
        pluginAuthor = imported.metadata.author
        pluginLicense = imported.metadata.license
        pluginHomepage = imported.metadata.homepage
        pickedSkills = imported.skills.mapValues { (skill, source) ->
            PickedStudioSkill(source, imported.attachments.filterKeys { it.startsWith("skills/$skill/") })
        }
        attachedFiles = imported.attachments.filterKeys { !it.startsWith("skills/") }
        connectors = imported.servers
        includeDraftSkill = false
        name = ""
        description = ""
        instructions = ""
        discardConnectorEdit()
        supportSkill = null
        attachmentPath = "assets/"
        pendingPath = null
        discardSkillEdit()
        compositionError = null
        pendingImport = null
        asPlugin = true
        pluginSection = 0
    }
    val pluginPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !fileBusy) {
            fileBusy = true
            scope.launch {
                try {
                    pendingImport = withContext(Dispatchers.IO) {
                        val imported = context.contentResolver.openInputStream(uri)?.let(StudioPackageZip::read)
                            ?: error("Could not read the selected archive.")
                        imported.attachments[STUDIO_ICON_PATH]?.let { bytes ->
                            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                ?: throw StudioPackageImportException("Plugin icon could not be decoded.")
                            bitmap.recycle()
                        }
                        imported
                    }
                    asPlugin = true
                    pluginSection = 0
                    compositionError = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: StudioPackageImportException) {
                    reportError(error.message)
                } catch (_: Exception) {
                    reportError("Could not read the selected plugin ZIP.")
                } finally {
                    fileBusy = false
                }
            }
        }
    }
    val skillPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !fileBusy) {
            fileBusy = true
            scope.launch {
                try {
                    val source = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { readStudioDocument(it, StudioPackageBuilder.MAX_SKILL_CHARS * 4) }
                            ?.decodeToString(throwOnInvalidSequence = true)
                            ?: error("Could not read selected skill.")
                    }
                    addPickedSkill(source, emptyMap())
                    compositionError = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    reportError("Could not include this skill. Check the source, name and size.")
                } finally {
                    fileBusy = false
                }
            }
        }
    }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val path = pendingPath
        pendingPath = null
        if (uri != null && path != null && !fileBusy) {
            fileBusy = true
            scope.launch {
                try {
                    val (destination, bytes) = withContext(Dispatchers.IO) {
                        val destination = if (path.endsWith('/')) {
                            val fileName = context.contentResolver.query(
                                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(0) else null
                            } ?: error("Selected document has no filename.")
                            require('/' !in fileName && '\\' !in fileName)
                            path + fileName
                        } else path
                        val data = context.contentResolver.openInputStream(uri)
                            ?.use { readStudioDocument(it, STUDIO_ATTACHMENT_MAX_BYTES) }
                            ?: error("Could not read the selected file.")
                        if (destination == STUDIO_ICON_PATH) {
                            require(studioIconStructureValid(data)) { "Invalid PNG icon." }
                            val bitmap = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
                                ?: error("Could not decode the PNG icon.")
                            bitmap.recycle()
                        }
                        destination to data
                    }
                    require(bytes.isNotEmpty() && studioAttachmentPathAllowed(destination)) { "Invalid support file." }
                    require(destination !in supportFiles || destination == STUDIO_ICON_PATH && destination in attachedFiles) {
                        "File already included; remove it before replacing."
                    }
                    require(supportFiles.size + (if (destination in supportFiles) 0 else 1) <= STUDIO_ATTACHMENT_MAX_COUNT)
                    require(supportFiles.values.sumOf { it.size.toLong() } -
                        (supportFiles[destination]?.size ?: 0) + bytes.size <= STUDIO_ATTACHMENTS_MAX_BYTES)
                    attachedFiles = attachedFiles + (destination to bytes)
                    compositionError = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    reportError("Could not include this file. Check its path, size and duplicates.")
                } finally {
                    fileBusy = false
                }
            }
        }
    }
    val source = remember(name, description, instructions) {
        AgentSkillDraftFactory.create(name, description, instructions)
    }
    val validation = remember(source) { AgentSkillManifestParser.parse(source) }
    val missingInstructions = instructions.isBlank()
    val pluginDraft = remember(
        asPlugin, pluginName, name, description, source,
        includeDraftSkill, mcpAlias, mcpEndpoint, connectors, editingConnector, pickedSkills, supportFiles,
        pluginDescription, pluginVersion, pluginDisplayName, pluginAuthor, pluginLicense, pluginHomepage
    ) {
        if (!asPlugin) null else runCatching {
            require((mcpAlias.isBlank() && editingConnector == null) || mcpEndpoint.isNotBlank()) {
                "Enter an MCP URL for the configured server alias."
            }
            StudioPackageBuilder.createPlugin(
                name = if (includeDraftSkill) pluginName.ifBlank { (validation.manifest?.name ?: name.trim()) + "-plugin" }
                    else pluginName,
                description = pluginDescription.ifBlank { description },
                skillSources = (if (includeDraftSkill) listOf(source) else emptyList()) +
                    pickedSkills.values.map { it.source },
                mcpServers = connectors.filter { it != editingConnector } + (if (mcpEndpoint.isBlank()) emptyList()
                    else listOf(StudioMcpServer(
                        name = mcpAlias.ifBlank { "mcp" },
                        url = mcpEndpoint.trim()
                    ))),
                metadata = StudioPackageMetadata(
                    pluginVersion, pluginDisplayName, pluginAuthor, pluginLicense, pluginHomepage
                ),
                attachments = supportFiles,
            )
        }
    }
    val ready = if (asPlugin) pluginDraft?.isSuccess == true
        else validation.isValid && !missingInstructions
    var assisting by remember { mutableStateOf(false) }
    var assistanceError by remember { mutableStateOf<String?>(null) }
    var proposedField by remember { mutableStateOf<SkillAssistField?>(null) }
    var proposal by remember { mutableStateOf("") }

    var assistJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) assistJob?.cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            assistJob?.cancel()
        }
    }
    fun requestHelp(field: SkillAssistField, local: Boolean = false) {
        val route = assistantRoute
        if ((!local && route == null) || assisting ||
            !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val draftName = name
        val draftDescription = description
        val draftInstructions = instructions
        assistanceError = null
        proposedField = null
        scope.launchDeviceOperation(
            onStarted = { assistJob = it; assisting = true },
            onFinished = { pending, _ ->
                if (assistJob === pending) { assistJob = null; assisting = false }
            },
        ) {
            try {
                if (local) {
                    val prompt = skillAssistPrompt(field, draftName, draftDescription, draftInstructions)
                    require(devicePromptAllowed(prompt))
                    if (OnDeviceNano.check() != NanoAvailability.AVAILABLE) {
                        assistanceError = "Gemini Nano is not ready. Check or download it in Device AI."
                        return@launchDeviceOperation
                    }
                    proposal = checkedSkillAssistText(field, OnDeviceNano.draft(prompt))
                } else {
                    proposal = onAssist(requireNotNull(route), field, draftName, draftDescription, draftInstructions)
                }
                proposedField = field
            } catch (_: TimeoutCancellationException) {
                assistanceError = "Suggestion timed out. Try again."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                assistanceError = "Draft too long for the selected assistance route. Shorten it and try again."
            } catch (_: Exception) {
                assistanceError = if (local) "Gemini Nano could not draft a suggestion."
                    else "AI suggestion failed. Check the selected provider or try again."
            }
        }
    }

    // A rejected import has to be visible from wherever it was started. Pinning it outside the scrolling
    // body left no room for the body on short screens, so it leads the body and the dialog scrolls to it.
    val bodyScroll = rememberScrollState()
    // Keyed on the report count: the same message twice in a row must scroll again.
    LaunchedEffect(errorReports) {
        if (errorReports > 0) bodyScroll.animateScrollTo(0)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("skill_creation_dialog"),
        title = { Text(if (asPlugin) "Plugin Studio" else "Create skill or plugin") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(bodyScroll),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (asPlugin) compositionError?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("studio_composition_error")
                    )
                }
                Text(
                    "Create a skill or compose a plugin from skills, support files and connectors. " +
                        "Nothing is installed or published automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !asPlugin,
                        onClick = { asPlugin = false },
                        enabled = pendingImport == null && editingSkill == null && editingConnector == null && !fileBusy,
                        label = { Text("Standalone skill") },
                        modifier = Modifier.testTag("studio_standalone_mode")
                    )
                    FilterChip(
                        selected = asPlugin,
                        onClick = { asPlugin = true },
                        label = { Text("Plugin") },
                        modifier = Modifier.testTag("studio_plugin_mode")
                    )
                }
                if (asPlugin) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = pluginSection == 0, onClick = { pluginSection = 0 }, enabled = pendingImport == null && editingSkill == null && editingConnector == null && !fileBusy, label = { Text("Details") })
                        FilterChip(selected = pluginSection == 1, onClick = { pluginSection = 1 }, enabled = pendingImport == null && editingSkill == null && editingConnector == null && !fileBusy, label = { Text("Skills (${pickedSkills.size + (if (includeDraftSkill) 1 else 0)})") })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = pluginSection == 2, onClick = { pluginSection = 2 }, enabled = pendingImport == null && editingSkill == null && editingConnector == null && !fileBusy, label = { Text("MCP (${connectors.size + (if (editingConnector == null && mcpEndpoint.isNotBlank()) 1 else 0)})") })
                        FilterChip(selected = pluginSection == 3, onClick = { pluginSection = 3 }, enabled = pendingImport == null && editingSkill == null && editingConnector == null && !fileBusy, label = { Text("Files (${supportFiles.size})") })
                    }
                    Text("Selected files and connectors stay in this editing session until export.",
                        style = MaterialTheme.typography.bodySmall)
                    if (pluginSection == 0) {
                    OutlinedButton(
                        onClick = { pluginPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = !fileBusy && !assisting && pendingImport == null && editingSkill == null && editingConnector == null,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_import")
                    ) { Text("Import plugin ZIP") }
                    pendingImport?.let { imported ->
                        Text("Open ${imported.name} · ${imported.host.name.replace('_', ' ')} · ${imported.skills.size} skills · ${imported.servers.size} MCP mappings · ${imported.attachments.size} files")
                        Text("Replace this editing session with the imported package? Nothing is installed or connected.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            proposedField = null
                            proposal = ""
                            assistanceError = null
                            applyImportedPlugin(imported)
                        }, enabled = !fileBusy, modifier = Modifier.testTag("studio_plugin_import_apply")) { Text("Open package") }
                        TextButton(onClick = { pendingImport = null }) { Text("Cancel import") }
                    }
                    OutlinedTextField(
                        value = pluginName,
                        onValueChange = { pluginName = it },
                        label = { Text(if (includeDraftSkill) "Plugin name (optional)"
                            else "Plugin name") },
                        placeholder = { Text("my-helper-plugin") },
                        supportingText = { Text(if (includeDraftSkill)
                            "Defaults to the skill name plus -plugin."
                            else "Required when not drafting a new skill.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_name")
                    )
                    OutlinedTextField(
                        value = pluginDisplayName,
                        onValueChange = { pluginDisplayName = it.take(80) },
                        label = { Text("Display name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pluginDescription,
                        onValueChange = { pluginDescription = it.take(4000) },
                        label = { Text("Plugin description" + (if (includeDraftSkill) " (defaults to skill)" else "")) },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_description")
                    )
                    OutlinedTextField(
                        value = pluginVersion,
                        onValueChange = { pluginVersion = it.take(64) },
                        label = { Text("Version") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_version")
                    )
                    OutlinedTextField(
                        value = pluginAuthor,
                        onValueChange = { pluginAuthor = it.take(120) },
                        label = { Text("Author / publisher (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pluginLicense,
                        onValueChange = { pluginLicense = it.take(80) },
                        label = { Text("License (optional)") },
                        placeholder = { Text("MIT") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pluginHomepage,
                        onValueChange = { pluginHomepage = it.take(2048) },
                        label = { Text("Homepage (HTTPS, optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            pendingPath = STUDIO_ICON_PATH
                            attachmentPicker.launch(arrayOf("image/png"))
                        },
                        enabled = !fileBusy && pendingImport == null,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_icon")
                    ) { Text(if (STUDIO_ICON_PATH in attachedFiles) "Replace icon (PNG)" else "Choose icon (square PNG)") }
                    }
                    if (pluginSection == 1) {
                    FilterChip(
                        selected = includeDraftSkill,
                        onClick = { includeDraftSkill = !includeDraftSkill },
                        enabled = includeDraftSkill || pickedSkills.size < StudioPackageBuilder.MAX_SKILLS,
                        label = { Text("Include drafted skill") },
                        modifier = Modifier.testTag("studio_plugin_include_skill")
                    )
                    availableSkills.forEach { skill ->
                        FilterChip(
                            selected = skill.name in pickedSkills,
                            onClick = {
                                if (skill.name in pickedSkills) {
                                    removePickedSkill(skill.name)
                                } else {
                                    val store = localSkillStore
                                    if (store != null && !fileBusy) {
                                        fileBusy = true
                                        scope.launch {
                                            try {
                                                val bundle = store.readBundleFiles(skill.name)
                                                    ?: error("Skill no longer available.")
                                                val source = bundle.getValue("SKILL.md").decodeToString(throwOnInvalidSequence = true)
                                                addPickedSkill(source, bundle)
                                                compositionError = null
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                reportError("Could not include this local skill and its support files.")
                                            } finally { fileBusy = false }
                                        }
                                    }
                                }
                            },
                            enabled = !fileBusy && (skill.name in pickedSkills ||
                                pickedSkills.size + (if (includeDraftSkill) 1 else 0) < StudioPackageBuilder.MAX_SKILLS),
                            label = { Text(skill.name) }
                        )
                    }
                    pickedSkills.keys.filter { picked -> availableSkills.none { it.name == picked } }.forEach { picked ->
                        TextButton(onClick = { removePickedSkill(picked) }, enabled = !fileBusy) {
                            Text("Remove $picked")
                        }
                    }

                    pickedSkills.forEach { (skill, selected) ->
                        TextButton(
                            onClick = { editingSkill = skill; editingSource = selected.source; compositionError = null },
                            enabled = !fileBusy && editingSkill == null
                        ) { Text("Edit $skill") }
                    }
                    editingSkill?.let { skill ->
                        OutlinedTextField(
                            value = editingSource,
                            onValueChange = { editingSource = it.take(StudioPackageBuilder.MAX_SKILL_CHARS) },
                            label = { Text("SKILL.md · $skill") },
                            supportingText = { Text("Edit frontmatter and instructions; keep the skill name to preserve support file paths.") },
                            minLines = 6,
                            maxLines = 12,
                            modifier = Modifier.fillMaxWidth().testTag("studio_edit_skill_source")
                        )
                        OutlinedButton(onClick = {
                            val parsed = AgentSkillManifestParser.parse(editingSource)
                            val draftChars = if (includeDraftSkill) source.length else 0
                            val total = pickedSkills.filterKeys { it != skill }.values.sumOf { it.source.length.toLong() } +
                                editingSource.length + draftChars
                            val manifest = parsed.manifest
                            if (!parsed.isValid || manifest == null || manifest.name != skill || manifest.instructions.isBlank() || total > StudioPackageBuilder.MAX_TOTAL_CHARS) {
                                reportError("Keep the original skill name, valid frontmatter and instructions within the package size limit.")
                            } else {
                                pickedSkills[skill]?.let { existing ->
                                    pickedSkills = pickedSkills + (skill to existing.copy(source = editingSource))
                                }
                                discardSkillEdit()
                                compositionError = null
                            }
                        }, enabled = !fileBusy, modifier = Modifier.testTag("studio_edit_skill_apply")) { Text("Apply skill edits") }
                        TextButton(onClick = { discardSkillEdit(); compositionError = null }) { Text("Discard skill edits") }
                    }
                    OutlinedButton(
                        onClick = { skillPicker.launch(arrayOf("text/*", "application/octet-stream")) },
                        enabled = !fileBusy && pickedSkills.size + (if (includeDraftSkill) 1 else 0) < StudioPackageBuilder.MAX_SKILLS,
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_add_skill")
                    ) { Text("Include SKILL.md file") }

                    }
                    if (pluginSection == 2) {
                    OutlinedButton(
                        enabled = !fileBusy && editingConnector == null,
                        onClick = {
                            fileBusy = true
                            scope.launch {
                                try {
                                    savedConnectors = withContext(Dispatchers.IO) {
                                        McpServerStore(context.applicationContext)
                                            .load().servers.map { it.label to it.endpoint }
                                    }
                                    reportError(if (savedConnectors.isEmpty()) "No saved connectors found." else null)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    reportError("Could not read saved connector endpoints.")
                                } finally { fileBusy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_saved_connectors")
                    ) { Text("Choose saved MCP connector") }
                    savedConnectors.forEach { (label, endpoint) ->
                        TextButton(enabled = editingConnector == null && !fileBusy, onClick = {
                            val alias = label.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-')
                            mcpAlias = (if (alias.firstOrNull()?.isLetter() == true) alias else "mcp-$alias").take(64)
                            mcpEndpoint = endpoint
                        }) { Text(label) }
                    }
                    connectors.forEach { server ->
                        Text(server.name, style = MaterialTheme.typography.bodyMedium)
                        Text(server.url, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            mcpAlias = server.name
                            mcpEndpoint = server.url
                            editingConnector = server
                            compositionError = null
                        }, enabled = !fileBusy && editingConnector == null && mcpAlias.isBlank() && mcpEndpoint.isBlank()) { Text("Edit connector") }
                        TextButton(onClick = { connectors = connectors - server }, enabled = !fileBusy && editingConnector == null) { Text("Remove connector") }
                    }
                    OutlinedTextField(
                        value = mcpAlias,
                        onValueChange = { mcpAlias = it.take(64) },
                        label = { Text("MCP server alias (optional)") },
                        placeholder = { Text("docsApi") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("studio_mcp_alias")
                    )
                    OutlinedTextField(
                        value = mcpEndpoint,
                        onValueChange = { mcpEndpoint = it.take(2048) },
                        label = { Text("MCP endpoint (HTTPS, optional)") },
                        placeholder = { Text("https://docs.example.org/mcp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("studio_mcp_endpoint")
                    )
                    OutlinedButton(
                        onClick = {
                            val replacement = StudioMcpServer(mcpAlias.ifBlank { "mcp" }, mcpEndpoint.trim())
                            val original = editingConnector
                            connectors = if (original == null) connectors + replacement
                                else connectors.map { if (it == original) replacement else it }
                            discardConnectorEdit()
                            compositionError = null
                        },
                        enabled = !fileBusy && mcpEndpoint.isNotBlank() && (editingConnector != null || connectors.size < 8),
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_add_connector")
                    ) { Text(if (editingConnector == null) "Add connector" else "Apply connector edits") }
                    if (editingConnector != null) {
                        TextButton(onClick = { discardConnectorEdit(); compositionError = null }) { Text("Discard connector edits") }
                    }
                    Text(
                        "Only endpoints are exported, never stored OAuth grants. Check URLs for embedded secrets.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    }
                    if (pluginSection == 3) {
                    val draftSkillName = validation.manifest?.name?.takeIf { includeDraftSkill && validation.isValid }
                    val targetSkills = (pickedSkills.keys + listOfNotNull(draftSkillName)).sorted()
                    FilterChip(
                        selected = supportSkill == null,
                        onClick = { supportSkill = null; attachmentPath = "assets/" },
                        label = { Text("Plugin assets / docs") }
                    )
                    targetSkills.forEach { skill ->
                        FilterChip(
                            selected = supportSkill == skill,
                            onClick = { supportSkill = skill; attachmentPath = "skills/$skill/references/" },
                            label = { Text(skill) }
                        )
                    }
                    supportSkill?.takeIf { it in targetSkills }?.let { skill ->
                        listOf("references", "scripts", "assets").forEach { folder ->
                            FilterChip(
                                selected = attachmentPath.startsWith("skills/$skill/$folder/"),
                                onClick = { attachmentPath = "skills/$skill/$folder/" },
                                label = { Text(folder) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = attachmentPath,
                        onValueChange = { attachmentPath = it.take(STUDIO_PACKAGE_MAX_PATH_CHARS) },
                        label = { Text("Destination folder or file path") },
                        supportingText = { Text("A folder ending in / keeps the filename; package docs can use README.md, LICENSE, NOTICE or CHANGELOG.md.") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            pendingPath = attachmentPath.trim()
                            attachmentPicker.launch(arrayOf("*/*"))
                        },
                        enabled = !fileBusy && attachmentPath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("studio_plugin_add_file")
                    ) { Text("Choose support file") }
                    supportFiles.toSortedMap().forEach { (path, bytes) ->
                        Text("$path · ${bytes.size} B", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            if (path in attachedFiles) attachedFiles = attachedFiles - path
                            else {
                                val skill = path.split('/').getOrNull(1)
                                val selected = skill?.let { pickedSkills[it] }
                                if (skill != null && selected != null) {
                                    pickedSkills = pickedSkills + (skill to selected.copy(attachments = selected.attachments - path))
                                }
                            }
                        }, enabled = !fileBusy) { Text("Remove file") }
                    }
                    Text("Files are copied as inert data. Include only files you trust and never include secrets.",
                        style = MaterialTheme.typography.bodySmall)
                    }
                    if (fileBusy) CircularProgressIndicator()
                }
                if (!asPlugin || (pluginSection == 1 && includeDraftSkill)) {
                    OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Skill name") },
                    placeholder = { Text("markdown-helper") },
                    supportingText = { Text("Lowercase letters, digits and hyphens, up to 64 characters.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("skill_creation_name")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description and when to use") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("skill_creation_description")
                )
                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    label = { Text("Markdown instructions") },
                    placeholder = { Text("# Instructions\n\nExplain what to do and what to avoid.") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().testTag("skill_creation_instructions")
                )
                Text(
                    text = if (assistantRoute == null) {
                        "Optional AI: select a single configured provider in Native Chat. " +
                            "Creating and validating skills works without AI."
                    } else {
                        "Optional: ${assistantRoute.provider.displayName} · ${assistantRoute.model} " +
                            "(${assistantRoute.funding}). Only this draft is sent after tapping a button."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { requestHelp(SkillAssistField.DESCRIPTION) },
                    enabled = assistantRoute != null && !assisting && name.isNotBlank(),
                    modifier = Modifier.testTag("skill_assist_description")
                ) { Text("Suggest description") }
                OutlinedButton(
                    onClick = { requestHelp(SkillAssistField.INSTRUCTIONS) },
                    enabled = assistantRoute != null && !assisting &&
                        name.isNotBlank() && description.isNotBlank(),
                    modifier = Modifier.testTag("skill_assist_instructions")
                ) { Text("Draft instructions") }
                Text("Gemini Nano: on-device, no cloud fallback. Check/download the model in Device AI.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { requestHelp(SkillAssistField.DESCRIPTION, local = true) },
                    enabled = !assisting && name.isNotBlank(),
                    modifier = Modifier.testTag("skill_nano_description")
                ) { Text("Suggest description · Nano") }
                OutlinedButton(
                    onClick = { requestHelp(SkillAssistField.INSTRUCTIONS, local = true) },
                    enabled = !assisting && name.isNotBlank() && description.isNotBlank(),
                    modifier = Modifier.testTag("skill_nano_instructions")
                ) { Text("Draft instructions · Nano") }
                if (assisting) {
                    CircularProgressIndicator()
                    TextButton(onClick = { assistJob?.cancel() }) { Text("Stop suggestion") }
                }
                assistanceError?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                proposedField?.let { field ->
                    Text("Review suggestion before applying it.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = proposal,
                        onValueChange = { proposal = it },
                        label = { Text(if (field == SkillAssistField.DESCRIPTION)
                            "Suggested description" else "Suggested instructions") },
                        minLines = 3,
                        maxLines = 7,
                        modifier = Modifier.fillMaxWidth().testTag("skill_assist_proposal")
                    )
                    OutlinedButton(
                        onClick = {
                            if (field == SkillAssistField.DESCRIPTION) description = proposal
                            else instructions = proposal
                            proposedField = null
                            proposal = ""
                        },
                        enabled = proposal.isNotBlank() && !assisting,
                        modifier = Modifier.testTag("skill_assist_apply")
                    ) { Text("Apply suggestion") }
                    TextButton(onClick = {
                        proposedField = null
                        proposal = ""
                    }) { Text("Discard suggestion") }
                }
                }
                if (!ready) {
                    val problem = if (asPlugin) pluginDraft?.exceptionOrNull()?.message
                    else validation.issues.firstOrNull()?.message
                        ?: if (missingInstructions) "Instructions are required." else null
                    problem?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (asPlugin) pluginDraft?.getOrNull()?.let(onPluginPreview)
                    else onPreview(source)
                },
                enabled = ready && !fileBusy && !assisting && pendingImport == null && editingSkill == null && editingConnector == null,
                modifier = Modifier.testTag("skill_creation_preview")
            ) { Text(if (asPlugin) "Preview plugin files" else "Preview SKILL.md") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
