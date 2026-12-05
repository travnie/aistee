package ais.tee.ui.screens

import ais.tee.data.engine.ProviderApiException
import ais.tee.data.model.AiProvider
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.hasKeyFor
import ais.tee.data.preferences.LoadedProjectLibraryAsset
import ais.tee.data.tokenizer.LocalTokenCounter
import ais.tee.data.tokenizer.TokenArenaTokenMeasurement
import ais.tee.data.tokenizer.TokenArenaVariant
import ais.tee.data.tokenizer.TokenMeasurementMode
import ais.tee.data.tokenizer.measureForArena
import ais.tee.ui.viewmodel.StudioViewModel
import ais.tee.ui.viewmodel.TokenArenaSession
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val arenaProviders = listOf(AiProvider.GEMINI, AiProvider.CLAUDE)
private const val MAX_ARENA_INPUT_CHARS = 16_000

@Composable
internal fun TokenArenaPanel(viewModel: StudioViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TokenArenaPanelContent(
        session = viewModel.tokenArenaSession,
        library = state.projectLibrary,
        hasProviderKey = { state.apiKeyConfig.hasKeyFor(it) },
        loadAsset = viewModel::loadProjectLibraryAssetWithMetadata,
        measureProvider = viewModel::measureTokenArenaInput,
        modifier = modifier,
    )
}

@Composable
internal fun TokenArenaPanelContent(
    session: TokenArenaSession,
    library: ProjectLibraryArchive,
    hasProviderKey: (AiProvider) -> Boolean,
    loadAsset: suspend (String) -> LoadedProjectLibraryAsset?,
    measureProvider: suspend (AiProvider, String, TokenArenaVariant) -> TokenArenaTokenMeasurement,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var chooseAsset by remember { mutableStateOf(false) }
    var reviewProviderCount by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val selectableLibrary = remember(library) {
        library.copy(assets = library.assets.filter { it.sizeBytes in 1..(MAX_ARENA_INPUT_CHARS * 4) })
    }
    val input = remember(session.prompt, session.attachment) { session.input }
    val variant = remember(input) { TokenArenaVariant("studio", "Studio input", input) }
    val countEnabled = running == null && input.isNotBlank() && input.length <= MAX_ARENA_INPUT_CHARS
    val hasKey = hasProviderKey(session.provider)

    fun runAction(onFailure: (Exception) -> String, action: suspend () -> Unit) {
        if (running != null) return
        message = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runCatching { action() }.onFailure { failureCause ->
                if (failureCause is CancellationException || failureCause !is Exception) throw failureCause
                message = onFailure(failureCause)
            }
        }
        running = job
        job.invokeOnCompletion { if (running === job) running = null }
        job.start()
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TokenArenaInputEditor(
            prompt = session.prompt,
            attachmentTitle = session.attachment?.metadata?.title,
            inputTooLong = input.length > MAX_ARENA_INPUT_CHARS,
            enabled = running == null,
            hasLibraryText = selectableLibrary.assets.isNotEmpty(),
            onPromptChanged = session::updatePrompt,
            onPromptMessage = { message = it },
            onChooseAsset = { chooseAsset = true },
            onRemoveAsset = { session.attach(null) },
        )
        OutlinedButton(
            enabled = countEnabled,
            onClick = {
                runAction({ "Could not count locally." }) {
                    val measurement = withContext(Dispatchers.Default) {
                        LocalTokenCounter.measureForArena(variant, "o200k_base")
                    }
                    session.record(input, measurement)
                }
            },
        ) { Text("Count locally") }

        TokenArenaProviderPicker(
            provider = session.provider,
            model = session.model,
            enabled = running == null,
            hasKey = hasKey,
            onProviderSelected = session::selectProvider,
            onModelSelected = { session.model = it },
        )
        Button(enabled = countEnabled && hasKey, onClick = { reviewProviderCount = true }) {
            Text("Review provider count")
        }
        if (running != null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { running?.cancel() }) { Text("Cancel") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        session.measurements.forEach { TokenArenaMeasurementRow(it) }
    }

    if (chooseAsset) {
        TokenArenaLibraryPicker(
            library = selectableLibrary,
            onDismissRequest = { chooseAsset = false },
            onSelect = { asset ->
                chooseAsset = false
                runAction({ "Could not open this Library text. It may have changed or exceeded 16,000 characters." }) {
                    session.attach(loadArenaAttachment(asset, loadAsset))
                }
            },
        )
    }

    if (reviewProviderCount) {
        TokenArenaCountReview(
            provider = session.provider,
            model = session.model,
            input = input,
            enabled = countEnabled && hasKey,
            onDismissRequest = { reviewProviderCount = false },
            onConfirm = {
                reviewProviderCount = false
                val selectedProvider = session.provider
                val selectedModel = session.model
                runAction(::providerCountFailure) {
                    session.record(input, measureProvider(selectedProvider, selectedModel, variant))
                }
            },
        )
    }
}

@Composable
private fun TokenArenaInputEditor(
    prompt: String,
    attachmentTitle: String?,
    inputTooLong: Boolean,
    enabled: Boolean,
    hasLibraryText: Boolean,
    onPromptChanged: (String) -> Unit,
    onPromptMessage: (String?) -> Unit,
    onChooseAsset: () -> Unit,
    onRemoveAsset: () -> Unit,
) {
    OutlinedTextField(
        value = prompt,
        onValueChange = { value ->
            if (value.length <= MAX_ARENA_INPUT_CHARS) {
                onPromptChanged(value)
                onPromptMessage(null)
            } else {
                onPromptMessage("Prompt exceeds the 16,000-character limit.")
            }
        },
        label = { Text("Prompt") },
        enabled = enabled,
        minLines = 4,
        maxLines = 8,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = onChooseAsset, enabled = enabled && hasLibraryText) {
        Text(if (attachmentTitle == null) "Add Library text" else "Change Library text")
    }
    attachmentTitle?.let { title ->
        Text("Attached copy · $title", maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onRemoveAsset, enabled = enabled) { Text("Remove context") }
    }
    if (inputTooLong) {
        Text("Prompt and attached text exceed the 16,000-character limit.", color = MaterialTheme.colorScheme.error)
    }
}

private suspend fun loadArenaAttachment(
    asset: ProjectLibraryAsset,
    loadAsset: suspend (String) -> LoadedProjectLibraryAsset?,
): LoadedProjectLibraryAsset {
    val loaded = checkNotNull(loadAsset(asset.id))
    check(loaded.metadata.revision == asset.revision)
    check(loaded.text.isNotBlank() && loaded.text.length <= MAX_ARENA_INPUT_CHARS)
    return loaded
}

private fun providerCountFailure(error: Exception): String = when (error) {
    is ProviderApiException -> when (error.status ?: 0) {
        401, 403 -> "The provider rejected the API key or access to the selected model."
        404 -> "The selected model or its token counter is unavailable."
        429 -> "The provider rate limit or quota was reached."
        in 500..599 -> "The provider token counter is temporarily unavailable."
        else -> "The provider rejected the token count request."
    }
    is UnknownHostException, is SocketTimeoutException, is SocketException ->
        "Could not reach the provider token counter. Check your connection."
    else -> "Could not read the provider token count."
}

@Composable
private fun TokenArenaProviderPicker(
    provider: AiProvider,
    model: String,
    enabled: Boolean,
    hasKey: Boolean,
    onProviderSelected: (AiProvider) -> Unit,
    onModelSelected: (String) -> Unit,
) {
    Text("Provider API key", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(arenaProviders, key = { it.id }) { option ->
            FilterChip(
                selected = provider == option,
                onClick = { onProviderSelected(option) },
                label = { Text(option.shortName) },
                enabled = enabled,
            )
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(provider.availableModels, key = { it }) { option ->
            FilterChip(
                selected = model == option,
                onClick = { onModelSelected(option) },
                label = { Text(option) },
                enabled = enabled,
            )
        }
    }
    if (!hasKey) {
        Text("Add a ${provider.shortName} API key in Compare Hub.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TokenArenaMeasurementRow(measurement: TokenArenaTokenMeasurement) {
    val label = when (measurement.mode) {
        TokenMeasurementMode.PROVIDER_EXACT -> "Exact provider count"
        TokenMeasurementMode.PROVIDER_ESTIMATE -> "Provider estimate"
        TokenMeasurementMode.LOCAL_EXACT_ENCODING -> "Exact for o200k_base"
        TokenMeasurementMode.REFERENCE_FALLBACK -> "Reference estimate"
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${measurement.tokens} tokens · $label", style = MaterialTheme.typography.titleSmall)
        measurement.modelName?.let { Text("${measurement.backendLabel} · $it") }
        val remaining = measurement.remainingInputTokens
        if (remaining != null) {
            val budget = if (remaining >= 0) "$remaining left" else "${-remaining} over limit"
            Text("${measurement.inputTokenLimit} input limit · $budget")
        }
    }
}

@Composable
private fun TokenArenaLibraryPicker(
    library: ProjectLibraryArchive,
    onDismissRequest: () -> Unit,
    onSelect: (ProjectLibraryAsset) -> Unit,
) {
    val projects = remember(library.projects) { library.projects.associate { it.id to it.name } }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("Library text") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(library.assets, key = ProjectLibraryAsset::id) { asset ->
                    TextButton(
                        onClick = { onSelect(asset) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(asset.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            projects[asset.projectId]?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismissRequest) { Text("Close") } },
    )
}

@Composable
private fun TokenArenaCountReview(
    provider: AiProvider,
    model: String,
    input: String,
    enabled: Boolean,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("Count with ${provider.shortName}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Send this text to $model using the configured ${provider.shortName} API key to count input tokens.")
                Text(input, modifier = Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState()))
            }
        },
        dismissButton = { TextButton(onClick = onDismissRequest) { Text("Cancel") } },
        confirmButton = { Button(enabled = enabled, onClick = onConfirm) { Text("Send for count") } },
    )
}
