package ais.tee.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ais.tee.data.engine.AsyncJobBackends
import ais.tee.data.model.AiProvider
import ais.tee.data.model.AsyncProviderJob
import ais.tee.data.model.AsyncProviderJobState
import ais.tee.data.model.AsyncProviderJobKind
import ais.tee.data.model.OpenAiCompletionWindow
import ais.tee.data.model.supportsOpenAiDiscountedBackground
import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.ui.viewmodel.StudioViewModel

@Composable
internal fun AsyncJobsPanel(
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var prompt by rememberSaveable { mutableStateOf("") }
    var provider by rememberSaveable { mutableStateOf(AiProvider.CHATGPT) }
    var kind by rememberSaveable { mutableStateOf(AsyncProviderJobKind.BACKGROUND_RESPONSE) }
    var completionWindow by rememberSaveable { mutableStateOf(OpenAiCompletionWindow.SOONEST) }
    var selectedModel by rememberSaveable { mutableStateOf(AiProvider.CHATGPT.defaultModel) }
    var selectedProjectId by rememberSaveable { mutableStateOf(DEFAULT_PROJECT_ID) }

    LaunchedEffect(Unit) {
        viewModel.refreshAsyncProviderJobsFromDisk()
    }
    LaunchedEffect(uiState.projectLibrary.projects) {
        if (uiState.projectLibrary.projects.none { it.id == selectedProjectId }) {
            selectedProjectId = uiState.projectLibrary.projects.firstOrNull()?.id ?: DEFAULT_PROJECT_ID
        }
    }

    val jobs = uiState.asyncProviderJobs.jobs.sortedByDescending { it.createdAtEpochMs }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Background jobs",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        val backend = AsyncJobBackends.forProvider(provider, kind) ?: AsyncJobBackends.all.first()
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(AsyncJobBackends.all, key = { "${it.provider.id}:${it.kind.name}" }) { option ->
                FilterChip(
                    selected = backend == option,
                    onClick = {
                        provider = option.provider
                        kind = option.kind
                        completionWindow = OpenAiCompletionWindow.SOONEST
                        selectedModel = option.provider.defaultModel
                    },
                    label = { Text(option.label) },
                    modifier = Modifier.testTag(if (option.provider == AiProvider.CHATGPT && option.kind == AsyncProviderJobKind.BATCH) "job_provider_openai_batch" else "job_provider_${option.provider.id}"),
                )
            }
        }
        Text(
            text = backend.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val hasKey = backend.apiKey(uiState.apiKeyConfig).isNotBlank()
        if (!hasKey) {
            Text(
                text = backend.missingKeyMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Text("Model", style = MaterialTheme.typography.labelLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(backend.modelOptions) { model ->
                FilterChip(
                    selected = model == selectedModel,
                    onClick = { selectedModel = model },
                    label = { Text(model) },
                )
            }
        }

        val isOpenAiBackground = backend.provider == AiProvider.CHATGPT &&
            backend.kind == AsyncProviderJobKind.BACKGROUND_RESPONSE
        val canDiscount = supportsOpenAiDiscountedBackground(selectedModel)
        val windowValid = completionWindow == OpenAiCompletionWindow.SOONEST ||
            (isOpenAiBackground && canDiscount)
        if (isOpenAiBackground) {
            Text("Completion window", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(OpenAiCompletionWindow.entries) { window ->
                    FilterChip(
                        selected = completionWindow == window,
                        enabled = window == OpenAiCompletionWindow.SOONEST || canDiscount,
                        onClick = { completionWindow = window },
                        label = { Text(window.label) },
                        modifier = Modifier.testTag("job_window_${window.apiValue}"),
                    )
                }
            }
            Text(
                text = if (canDiscount) "Discounts apply to Standard model token rates; completion is a target, not a guarantee."
                    else "Discounted windows are not available for this model. Choose Soonest or another model.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text("Save result to", style = MaterialTheme.typography.labelLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(uiState.projectLibrary.projects, key = { it.id }) { project ->
                FilterChip(
                    selected = project.id == selectedProjectId,
                    onClick = { selectedProjectId = project.id },
                    label = {
                        Text(
                            text = project.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text(backend.promptLabel) },
            minLines = 5,
            maxLines = 12,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("background_job_prompt"),
        )
        Button(
            onClick = {
                viewModel.startAsyncProviderJob(
                    provider = backend.provider,
                    prompt = prompt,
                    model = selectedModel,
                    projectId = selectedProjectId,
                    kind = backend.kind,
                    completionWindow = completionWindow,
                )
            },
            enabled = prompt.isNotBlank() &&
                hasKey && windowValid &&
                uiState.projectLibrary.projects.any { it.id == selectedProjectId },
            modifier = Modifier.testTag("btn_start_async_job"),
        ) {
            Text(backend.startLabel)
        }

        HorizontalDivider()

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Tracked jobs",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            OutlinedButton(onClick = viewModel::refreshAsyncProviderJobsFromDisk) {
                Text("Reload")
            }
        }

        if (!uiState.isAsyncProviderJobStoreReady) {
            Text("Loading local job state…")
        } else if (jobs.isEmpty()) {
            Text(
                text = "No background jobs yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            jobs.forEach { job ->
                AsyncJobCard(
                    job = job,
                    projectName = uiState.projectLibrary.projects
                        .firstOrNull { it.id == job.projectId }
                        ?.name
                        ?: "Unknown project",
                    onRefresh = { viewModel.refreshAsyncProviderJob(job.id) },
                    onCancel = { viewModel.cancelAsyncProviderJob(job.id) },
                    onRemove = { viewModel.deleteAsyncProviderJob(job.id) },
                )
            }
        }
    }
}

@Composable
private fun AsyncJobCard(
    job: AsyncProviderJob,
    projectName: String,
    onRefresh: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("async_job_${job.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${AsyncJobBackends.forJob(job)?.label ?: job.provider.shortName} · ${job.model}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${job.state.displayLabel()} · $projectName",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (job.openAiCompletionWindow != OpenAiCompletionWindow.SOONEST) {
                Text(
                    text = job.openAiCompletionWindow.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (job.resultAssetId != null) {
                Text(
                    text = "Result saved to Project Library.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            job.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(max = 520.dp),
            ) {
                OutlinedButton(onClick = onRefresh) {
                    Text("Refresh")
                }
                if (!job.state.isTerminal) {
                    OutlinedButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                } else {
                    OutlinedButton(onClick = onRemove) {
                        Text("Remove")
                    }
                }
            }
        }
    }
}

private fun AsyncProviderJobState.displayLabel(): String = when (this) {
    AsyncProviderJobState.QUEUED -> "Queued"
    AsyncProviderJobState.RUNNING -> "Running"
    AsyncProviderJobState.SUCCEEDED -> "Completed"
    AsyncProviderJobState.FAILED -> "Failed"
    AsyncProviderJobState.CANCELLED -> "Cancelled"
    AsyncProviderJobState.EXPIRED -> "Expired"
    AsyncProviderJobState.INCOMPLETE -> "Incomplete"
}
