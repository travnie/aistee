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
    return persistOpenAiBatchState(appContext, job, service.retrieveOpenAiBatchResult(snapshot, apiKey))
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
    var cancelAccepted = true
    val snapshot = try {
        service.cancelOpenAiBatch(job.remoteId, apiKey)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Cancellation can race with completion; reconcile before deciding whether work stopped.
        cancelAccepted = false
        try {
            service.retrieveOpenAiBatch(job.remoteId, apiKey)
        } catch (cancelledDuringReconcile: CancellationException) {
            throw cancelledDuringReconcile
        } catch (_: Exception) {
            val persisted = markBatchJobApiKeyUnavailable(
                store,
                job,
                "Cancel request failed; job is still running.",
            )
            BatchJobWork.enqueue(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)
            return persisted
        }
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
        pendingMessage = when {
            result.state.isTerminal -> null
            cancelAccepted -> "Cancelling…"
            else -> "Cancel request failed; job is still running."
        },
    )
    if (persisted.shouldRetry) {
        BatchJobWork.enqueue(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)
    } else {
        BatchJobWork.cancel(appContext, jobId, OPENAI_BATCH_WORK_NAME_PREFIX)
    }
    return persisted.job
}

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
