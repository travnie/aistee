package ais.tee.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import ais.tee.data.engine.DEVICE_PROMPT_MAX_CHARS
import ais.tee.data.engine.NanoAvailability
import ais.tee.data.engine.NanoDownloadFailed
import ais.tee.data.engine.NanoInputTooLarge
import ais.tee.data.engine.OnDeviceNano
import ais.tee.data.engine.devicePromptAllowed
import ais.tee.share.copyPlainTextToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation

// Track the job before start; dispatch cleanup through the owning UI scope, even on pre-start cancellation.
internal fun CoroutineScope.launchDeviceOperation(
    onStarted: (Job) -> Unit,
    onFinished: (Job, Throwable?) -> Unit,
    action: suspend () -> Unit,
): Job {
    val pending = launch(start = CoroutineStart.LAZY) { action() }
    onStarted(pending)
    pending.invokeOnCompletion { cause ->
        launch { onFinished(pending, cause) }
    }
    pending.start()
    return pending
}

@Composable
internal fun DeviceAiPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(NanoAvailability.UNCHECKED) }
    var notice by remember { mutableStateOf<String?>(null) }
    var nanoNotice by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<Long?>(null) }
    var installedGalleries by remember { mutableStateOf<Map<GalleryInstall, Boolean>?>(null) }
    var selectedGallery by remember { mutableStateOf<GalleryInstall?>(null) }
    var handoffJob by remember { mutableStateOf<Job?>(null) }
    val handoffLaunching = handoffJob != null
    var confirmGallery by remember { mutableStateOf<GalleryInstall?>(null) }
    var confirmDownload by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun runNano(action: suspend () -> Unit) {
        if (job != null || handoffJob != null || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        nanoNotice = null
        downloadProgress = null
        scope.launchDeviceOperation(
            onStarted = { job = it },
            onFinished = { pending, cause ->
                if (job === pending) {
                    if (cause is CancellationException) {
                        status = NanoAvailability.UNCHECKED
                        nanoNotice = "Operation stopped. Check model status before retrying."
                    }
                    downloadProgress = null
                    job = null
                }
            },
        ) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: NanoInputTooLarge) {
                nanoNotice = "Input is too large for this device model. Shorten it and retry."
            } catch (_: NanoDownloadFailed) {
                status = NanoAvailability.UNCHECKED
                nanoNotice = "Model download failed. Check your connection and model status before retrying."
            } catch (_: Exception) {
                status = NanoAvailability.UNCHECKED
                nanoNotice = "Gemini Nano could not complete the request. Check model status and retry."
            }
        }
    }

    fun runHandoff(action: suspend () -> Unit) {
        if (job != null || handoffJob != null || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        scope.launchDeviceOperation(
            onStarted = { handoffJob = it },
            onFinished = { pending, _ -> if (handoffJob === pending) handoffJob = null },
            action = action,
        )
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                job?.cancel()
                handoffJob?.cancel()
                confirmGallery = null
                confirmDownload = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            job?.cancel()
            handoffJob?.cancel()
        }
    }

    LaunchedEffect(owner, context) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val installs = DeviceAiHandoff.installedGalleries(context.applicationContext)
            installedGalleries = installs
            selectedGallery = chooseGalleryInstall(selectedGallery, installs)
            awaitCancellation()
        }
    }

    val busy = job != null || handoffLaunching
    val valid = devicePromptAllowed(prompt)
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
            .testTag("device_ai_panel"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Device AI", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = prompt,
            onValueChange = { if (it.length <= DEVICE_PROMPT_MAX_CHARS) { prompt = it; result = null } },
            enabled = !busy,
            label = { Text("Prompt or text") },
            supportingText = { Text("${prompt.length}/$DEVICE_PROMPT_MAX_CHARS · session only") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().testTag("device_ai_prompt"),
        )

        Text("Gemini Nano", style = MaterialTheme.typography.titleMedium)
        Text("Local draft generation via Android AICore. No API key or cloud fallback.")
        Text(status.label, style = MaterialTheme.typography.bodyMedium)
        downloadProgress?.let { Text("Downloaded ${it / (1024 * 1024)} MiB") }
        nanoNotice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        OutlinedButton(
            onClick = { runNano { status = OnDeviceNano.check() } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Check model availability") }
        if (status == NanoAvailability.DOWNLOADABLE) {
            Button(
                onClick = { confirmDownload = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Download model") }
        }
        Button(
            onClick = {
                val input = prompt
                result = null
                runNano { result = OnDeviceNano.draft(input) }
            },
            enabled = valid && !busy && status == NanoAvailability.AVAILABLE,
            modifier = Modifier.fillMaxWidth().testTag("device_ai_generate"),
        ) { Text("Generate local draft") }
        if (job != null) {
            OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
        }
        result?.let { output ->
            Text("Local draft", style = MaterialTheme.typography.titleSmall)
            SelectionContainer { Text(output) }
            OutlinedButton(
                onClick = {
                    nanoNotice = if (copyPlainTextToClipboard(context, "Local draft", output, sensitive = true)) {
                        "Local draft copied."
                    } else "Could not copy draft."
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy draft") }
        }

        HorizontalDivider()
        Text("AI Edge Gallery", style = MaterialTheme.typography.titleMedium)
        Text("Use the installed app's local models and agent skills. Review the prompt there before sending.")
        val installs = installedGalleries
        if (installs == null) {
            Text("Checking installed Gallery apps…")
        } else if (installs.isEmpty()) {
            Text("No supported Gallery package found. Install the APK or Google Play version.")
        } else {
            if (installs.size > 1 && selectedGallery == null) Text("Choose which Gallery installation to use.")
            installs.keys.forEach { install ->
                FilterChip(
                    selected = selectedGallery == install,
                    onClick = { selectedGallery = install },
                    enabled = !busy,
                    label = { Text(install.label) },
                )
            }
        }
        val gallery = selectedGallery
        val galleryPromptReady = gallery != null && installs?.get(gallery) == true
        if (gallery != null && !galleryPromptReady) Text("Update Gallery to 1.0.25 or newer to hand off a reviewed prompt.")
        Button(
            onClick = { confirmGallery = gallery },
            enabled = valid && !busy && galleryPromptReady,
            modifier = Modifier.fillMaxWidth().testTag("device_ai_gallery_prompt"),
        ) { Text("Open prompt in Gallery") }
        OutlinedButton(
            onClick = {
                notice = if (gallery != null && DeviceAiHandoff.openGalleryModels(context, gallery)) null
                    else "Gallery unavailable. Install or update it from its releases."
            },
            enabled = !busy && gallery != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Gallery models") }
        TextButton(onClick = {
            if (!openExternalUri(context, Uri.parse(DeviceAiHandoff.GALLERY_RELEASES))) {
                notice = "No browser available."
            }
        }, enabled = !busy) { Text("Gallery APK releases") }

        HorizontalDivider()
        Text("Gemini app", style = MaterialTheme.typography.titleMedium)
        Text("Open the official Android app. Copy your prompt separately for manual paste; no account or session transfer.")
        OutlinedButton(
            onClick = {
                notice = if (copyPlainTextToClipboard(context, "Prompt", prompt, sensitive = true)) {
                    "Prompt copied."
                } else "Could not copy prompt."
            },
            enabled = valid && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Copy prompt") }
        Button(
            onClick = {
                runHandoff {
                    notice = if (DeviceAiHandoff.openGemini(context) {
                            owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        }) null else "Gemini app unavailable. Use the website if preferred."
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Gemini app") }
        TextButton(onClick = {
            if (!openExternalUri(context, Uri.parse(DeviceAiHandoff.GEMINI_WEB))) notice = "No browser available."
        }, enabled = !busy) { Text("Open Gemini website") }

        notice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    confirmGallery?.let { gallery ->
        AlertDialog(
            onDismissRequest = { confirmGallery = null },
            title = { Text("Open this prompt in AI Edge Gallery?") },
            text = {
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    Text("Only the following text is handed to Gallery (${gallery.label}). No browser fallback.")
                    Text(prompt, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmGallery = null
                    val input = prompt
                    runHandoff {
                        notice = if (DeviceAiHandoff.openGalleryPrompt(context, gallery, input) {
                                owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                            }) null else "Gallery could not open this prompt. Install or update the app."
                    }
                }) { Text("Open Gallery") }
            },
            dismissButton = { TextButton(onClick = { confirmGallery = null }) { Text("Cancel") } },
        )
    }

    if (confirmDownload) {
        AlertDialog(
            onDismissRequest = { confirmDownload = false },
            title = { Text("Download Gemini Nano?") },
            text = { Text("Android AICore manages the model download. It may use substantial network data and device storage.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDownload = false
                    runNano {
                        status = OnDeviceNano.download { bytes ->
                            withContext(Dispatchers.Main.immediate) {
                                status = NanoAvailability.DOWNLOADING
                                downloadProgress = bytes
                            }
                        }
                        downloadProgress = null
                        nanoNotice = null
                    }
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = false }) { Text("Cancel") } },
        )
    }
}
