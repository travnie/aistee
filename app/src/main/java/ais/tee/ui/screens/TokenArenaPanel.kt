package ais.tee.ui.screens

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
        library = state.projectLibrary,
        hasProviderKey = { state.apiKeyConfig.hasKeyFor(it) },
        loadAsset = viewModel::loadProjectLibraryAssetWithMetadata,
        measureProvider = viewModel::measureTokenArenaInput,
        modifier = modifier,
    )
}

@Composable
internal fun TokenArenaPanelContent(
    library: ProjectLibraryArchive,
    hasProviderKey: (AiProvider) -> Boolean,
    loadAsset: suspend (String) -> LoadedProjectLibraryAsset?,
    measureProvider: suspend (AiProvider, String, TokenArenaVariant) -> TokenArenaTokenMeasurement,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("") }
    var attachment by remember { mutableStateOf<LoadedProjectLibraryAsset?>(null) }
    var provider by remember { mutableStateOf(arenaProviders.first()) }
    var model by remember(provider) { mutableStateOf(provider.defaultModel) }
    var chooseAsset by remember { mutableStateOf(false) }
    var reviewProviderCount by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val input = remember(prompt, attachment) {
        listOfNotNull(prompt.takeIf(String::isNotEmpty), attachment?.text).joinToString("\n\n")
    }
    val variant = remember(input) { TokenArenaVariant("studio", "Studio input", input) }
    var measurements by remember(variant) { mutableStateOf<List<TokenArenaTokenMeasurement>>(emptyList()) }
    val countEnabled = running == null && input.isNotBlank() && input.length <= MAX_ARENA_INPUT_CHARS
    val hasKey = hasProviderKey(provider)

    fun runAction(failure: String, action: suspend () -> Unit) {
        if (running != null) return
        message = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = failure
            }
        }
        running = job
        job.invokeOnCompletion { if (running === job) running = null }
        job.start()
    }

    fun record(measurement: TokenArenaTokenMeasurement) {
        measurements = measurements.filterNot {
            it.providerId == measurement.providerId && it.modelName == measurement.modelName
        } + measurement
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = prompt,
            onValueChange = { value ->
                if (value.length <= MAX_ARENA_INPUT_CHARS) {
                    prompt = value
                    message = null
                } else {
                    message = "Prompt exceeds the 16,000-character limit."
                }
            },
            label = { Text("Prompt") },
            enabled = running == null,
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = { chooseAsset = true }, enabled = running == null && library.assets.isNotEmpty()) {
            Text(if (attachment == null) "Add Library text" else "Change Library text")
        }
        attachment?.let { asset ->
            Text("Attached copy · ${asset.metadata.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { attachment = null }, enabled = running == null) { Text("Remove context") }
        }
        if (input.length > MAX_ARENA_INPUT_CHARS) {
            Text("Prompt and attached text exceed the 16,000-character limit.", color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(
            enabled = countEnabled,
            onClick = {
                runAction("Could not count locally.") {
                    record(withContext(Dispatchers.Default) {
                        LocalTokenCounter.measureForArena(variant, "o200k_base")
                    })
                }
            },
        ) { Text("Count locally") }

        Text("Provider API key", style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(arenaProviders, key = { it.id }) { option ->
                FilterChip(
                    selected = provider == option,
                    onClick = { provider = option },
                    label = { Text(option.shortName) },
                    enabled = running == null,
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(provider.availableModels, key = { it }) { option ->
                FilterChip(
                    selected = model == option,
                    onClick = { model = option },
                    label = { Text(option) },
                    enabled = running == null,
                )
            }
        }
        if (!hasKey) {
            Text("Add a ${provider.shortName} API key in Compare Hub.", style = MaterialTheme.typography.bodySmall)
        }
        Button(enabled = countEnabled && hasKey, onClick = { reviewProviderCount = true }) {
            Text("Review provider count")
        }
        if (running != null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { running?.cancel() }) { Text("Cancel") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        measurements.forEach { measurement ->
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
    }

    if (chooseAsset) {
        val projects = remember(library.projects) { library.projects.associate { it.id to it.name } }
        AlertDialog(
            onDismissRequest = { chooseAsset = false },
            title = { Text("Library text") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(library.assets, key = ProjectLibraryAsset::id) { asset ->
                        TextButton(
                            onClick = {
                                chooseAsset = false
                                runAction("Could not open this Library text. It may have changed or exceeded 16,000 characters.") {
                                    val loaded = checkNotNull(loadAsset(asset.id))
                                    check(loaded.metadata.revision == asset.revision)
                                    check(loaded.text.isNotBlank() && loaded.text.length <= MAX_ARENA_INPUT_CHARS)
                                    attachment = loaded
                                }
                            },
                            enabled = asset.sizeBytes in 1..(MAX_ARENA_INPUT_CHARS * 4),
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
            confirmButton = { TextButton(onClick = { chooseAsset = false }) { Text("Close") } },
        )
    }

    if (reviewProviderCount) {
        AlertDialog(
            onDismissRequest = { reviewProviderCount = false },
            title = { Text("Count with ${provider.shortName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Send this text to $model using the configured ${provider.shortName} API key to count input tokens.")
                    Text(input, modifier = Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState()))
                }
            },
            dismissButton = { TextButton(onClick = { reviewProviderCount = false }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    enabled = countEnabled && hasKey,
                    onClick = {
                        reviewProviderCount = false
                        val selectedProvider = provider
                        val selectedModel = model
                        runAction("Provider count failed. Check the API key, model availability or quota.") {
                            record(measureProvider(selectedProvider, selectedModel, variant))
                        }
                    },
                ) { Text("Send for count") }
            },
        )
    }
}
