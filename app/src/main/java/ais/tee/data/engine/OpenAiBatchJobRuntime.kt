package ais.tee.data.engine

import android.content.Context
import ais.tee.data.model.AsyncProviderJob
import ais.tee.data.model.isOpenAiBatch
import ais.tee.data.model.needsPolling
import ais.tee.data.preferences.AsyncProviderJobStore
import ais.tee.data.security.ApiKeyStore
import kotlinx.coroutines.CancellationException

internal const val OPENAI_BATCH_WORK_NAME_PREFIX = "openai-batch-job:"
internal const val OPENAI_BATCH_MAX_POLL_ATTEMPTS = 18
private const val OPENAI_BATCH_CANCEL_UNKNOWN_PREFIX = "Cancel not confirmed."
private const val OPENAI_BATCH_CANCEL_UNKNOWN =
    "$OPENAI_BATCH_CANCEL_UNKNOWN_PREFIX Polling checks status only; tap Cancel again if still running. Refresh manually if paused."

internal suspend fun refreshOpenAiBatchJob(
    context: Context,
    jobId: String,
    service: AiChatService,
): AsyncJobRefreshResult? {
    val appContext = context.applicationContext
    val store = AsyncProviderJobStore(appContext.noBackupFilesDir)
    val job = store.load().jobs.firstOrNull { it.id == jobId } ?: return null
    if (!job.isOpenAiBatch || !job.needsPolling) return AsyncJobRefreshResult(job, shouldRetry = false)

    val apiKey = ApiKeyStore(appContext).load().openAiKey.trim()
    if (apiKey.isEmpty()) {
        return AsyncJobRefreshResult(
            markBatchJobApiKeyUnavailable(store, job, "OpenAI API key is unavailable. Add it again to refresh this job."),
            shouldRetry = false,
        )
    }
    val snapshot = service.retrieveOpenAiBatch(job.remoteId, apiKey)
    val result = service.retrieveOpenAiBatchResult(snapshot, apiKey)
    return persistOpenAiBatchState(
        appContext, job, result,
        pendingMessage = openAiBatchRefreshPendingMessage(job.errorMessage, snapshot),
    )
}

internal suspend fun cancelOpenAiBatchJob(
    context: Context,
    jobId: String,
    service: AiChatService,
): AsyncProviderJob? {
    val appContext = context.applicationContext
    val store = AsyncProviderJobStore(appContext.noBackupFilesDir)
    val job = store.load().jobs.firstOrNull { it.id == jobId } ?: return null
    if (!job.isOpenAiBatch || job.state.isTerminal) return job

    val apiKey = ApiKeyStore(appContext).load().openAiKey.trim()
    if (apiKey.isEmpty()) {
        return markBatchJobApiKeyUnavailable(store, job, "OpenAI API key is unavailable. Add it again before cancelling.")
    }
    val cancellation = reconcileOpenAiBatchCancellation(
        cancel = { service.cancelOpenAiBatch(job.remoteId, apiKey) },
        retrieve = { service.retrieveOpenAiBatch(job.remoteId, apiKey) },
    )
    val snapshot = cancellation.snapshot
    if (snapshot == null) {
        val persisted = store.update(job.id) {
            if (!it.needsPolling) it else it.copy(
                updatedAtEpochMs = System.currentTimeMillis(),
                errorMessage = cancellation.pendingMessage,
            )
        } ?: job
        if (persisted.needsPolling) {
            BatchJobWork.enqueue(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)
        }
        return persisted
    }
    val result = try {
        service.retrieveOpenAiBatchResult(snapshot, apiKey)
    } catch (cancelledDuringResult: CancellationException) {
        throw cancelledDuringResult
    } catch (error: Exception) {
        if (job.needsPolling) {
            BatchJobWork.enqueue(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)
        }
        throw error
    }
    val persisted = persistOpenAiBatchState(
        appContext, job, result,
        pendingMessage = cancellation.pendingMessage.takeUnless { result.state.isTerminal },
    )
    if (persisted.shouldRetry) {
        BatchJobWork.enqueue(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)
    } else {
        BatchJobWork.cancel(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX)
    }
    return persisted.job
}

internal data class OpenAiBatchCancellation(
    val snapshot: OpenAiBatchSnapshot?,
    val pendingMessage: String?,
)

internal suspend fun reconcileOpenAiBatchCancellation(
    cancel: suspend () -> OpenAiBatchSnapshot,
    retrieve: suspend () -> OpenAiBatchSnapshot,
): OpenAiBatchCancellation {
    val acceptedSnapshot = try {
        cancel()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    val snapshot = acceptedSnapshot ?: try {
        // A transport failure does not prove that the server rejected the cancellation.
        retrieve()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    val pendingMessage = when {
        snapshot?.state?.isTerminal == true -> null
        acceptedSnapshot != null || snapshot?.cancelling == true -> "Cancelling…"
        else -> OPENAI_BATCH_CANCEL_UNKNOWN
    }
    return OpenAiBatchCancellation(snapshot, pendingMessage)
}

internal fun openAiBatchRefreshPendingMessage(
    previousMessage: String?,
    snapshot: OpenAiBatchSnapshot,
): String? = OPENAI_BATCH_CANCEL_UNKNOWN.takeIf {
    previousMessage?.startsWith(OPENAI_BATCH_CANCEL_UNKNOWN_PREFIX) == true &&
        !snapshot.state.isTerminal && !snapshot.cancelling
}

internal fun openAiBatchPausedMessage(previousMessage: String?): String? =
    "$OPENAI_BATCH_CANCEL_UNKNOWN_PREFIX Automatic polling paused. Refresh manually; tap Cancel again if still running."
        .takeIf { previousMessage?.startsWith(OPENAI_BATCH_CANCEL_UNKNOWN_PREFIX) == true }

private fun persistOpenAiBatchState(
    context: Context,
    job: AsyncProviderJob,
    snapshot: BatchResultSnapshot,
    pendingMessage: String? = null,
): AsyncJobRefreshResult = persistBatchResult(
    context = context,
    job = job,
    snapshot = snapshot.copy(pendingMessage = pendingMessage),
    resultLabel = "OpenAI batch",
    savedDescription = "Saved by Aistee from a completed OpenAI Batch request.",
    emptyOutputMessage = "OpenAI completed the batch without text output.",
)
