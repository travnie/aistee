package ais.tee.data.engine

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

internal enum class NanoAvailability(val label: String) {
    UNCHECKED("Not checked"),
    UNAVAILABLE("Not available on this device"),
    DOWNLOADABLE("Model download required"),
    DOWNLOADING("Model downloading"),
    AVAILABLE("Ready · on device"),
}

internal const val DEVICE_PROMPT_MAX_CHARS = 2_000
internal const val NANO_MAX_OUTPUT_TOKENS = 256

internal fun devicePromptAllowed(text: String): Boolean =
    text.isNotBlank() && text.length <= DEVICE_PROMPT_MAX_CHARS

internal fun nanoInputFits(inputTokens: Int, limit: Int): Boolean =
    inputTokens > 0 && limit > NANO_MAX_OUTPUT_TOKENS && inputTokens <= limit - NANO_MAX_OUTPUT_TOKENS

internal fun nanoAvailability(status: Int): NanoAvailability = when (status) {
    FeatureStatus.AVAILABLE -> NanoAvailability.AVAILABLE
    FeatureStatus.DOWNLOADABLE -> NanoAvailability.DOWNLOADABLE
    FeatureStatus.DOWNLOADING -> NanoAvailability.DOWNLOADING
    else -> NanoAvailability.UNAVAILABLE
}

internal class NanoInputTooLarge : Exception()
internal class NanoDownloadFailed(cause: Throwable? = null) : Exception(cause)

/** Foreground, one-shot local drafting. No provider account, network client or cloud fallback. */
internal object OnDeviceNano {
    // Each operation owns its client; cancellation always releases it.
    private suspend fun <T> withClient(block: suspend (GenerativeModel) -> T): T =
        withContext(Dispatchers.IO) {
            val client = Generation.getClient()
            try {
                block(client)
            } finally {
                client.close()
            }
        }

    suspend fun check(): NanoAvailability = withClient { nanoAvailability(it.checkStatus()) }

    suspend fun download(onProgress: suspend (Long) -> Unit): NanoAvailability = withClient { client ->
        if (client.checkStatus() == FeatureStatus.DOWNLOADABLE) {
            try {
                client.download().collect { event ->
                    when (event) {
                        is DownloadStatus.DownloadProgress -> onProgress(event.totalBytesDownloaded)
                        is DownloadStatus.DownloadStarted -> onProgress(0)
                        is DownloadStatus.DownloadFailed -> throw NanoDownloadFailed()
                        DownloadStatus.DownloadCompleted -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: NanoDownloadFailed) {
                throw failure
            } catch (failure: Exception) {
                throw NanoDownloadFailed(failure)
            }
        }
        nanoAvailability(client.checkStatus())
    }

    suspend fun draft(prompt: String): String {
        require(devicePromptAllowed(prompt))
        return withClient { client ->
            check(client.checkStatus() == FeatureStatus.AVAILABLE)
            val request = generateContentRequest(TextPart(prompt)) {
                maxOutputTokens = NANO_MAX_OUTPUT_TOKENS
                candidateCount = 1
            }
            if (!nanoInputFits(client.countTokens(request).totalTokens, client.getTokenLimit())) {
                throw NanoInputTooLarge()
            }
            val result = StringBuilder()
            client.generateContentStream(request).collect { chunk ->
                chunk.candidates.firstOrNull()?.text?.let { result.append(it) }
            }
            result.toString().takeIf(String::isNotBlank) ?: error("No draft returned")
        }
    }
}
