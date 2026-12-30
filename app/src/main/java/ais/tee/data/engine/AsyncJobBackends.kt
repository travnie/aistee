package ais.tee.data.engine

import android.content.Context
import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.AsyncProviderJob
import ais.tee.data.model.AsyncProviderJobKind
import ais.tee.data.model.AsyncProviderJobState
import ais.tee.data.model.OpenAiCompletionWindow
import ais.tee.data.model.openAiDiscountedBackgroundModels

/** What a provider returned when a job was started. */
internal data class StartedAsyncJob(
    val remoteId: String,
    val model: String,
    val state: AsyncProviderJobState,
    val errorMessage: String? = null,
    /** Runs once the local record exists, e.g. to save a result that was already available. */
    val afterStored: (Context, AsyncProviderJob) -> Unit = { _, _ -> },
)

/**
 * One provider's asynchronous job API behind a common surface, so the Jobs UI and view model never
 * branch on provider. Add a backend to [AsyncJobBackends.all] to support a new provider.
 */
internal interface AsyncJobBackend {
    val provider: AiProvider
    val kind: AsyncProviderJobKind
    /** Short label for the provider choice in Jobs. */
    val label: String
    /** What the job does and what the provider keeps, shown before starting. */
    val description: String
    val promptLabel: String
    val startLabel: String
    val missingKeyMessage: String
    val modelOptions: List<String> get() = provider.availableModels
    /** Discounted completion windows are offered only by backends that support them. */
    val supportsCompletionWindows: Boolean get() = false

    fun apiKey(config: ApiKeyConfig): String

    suspend fun start(
        service: AiChatService, prompt: String, model: String, apiKey: String,
        completionWindow: OpenAiCompletionWindow = OpenAiCompletionWindow.SOONEST,
    ): StartedAsyncJob
    /** Best-effort remote cancellation when the local record could not be saved. True only when cancellation is confirmed. */
    suspend fun cancelRemote(service: AiChatService, remoteId: String, apiKey: String): Boolean

    suspend fun refresh(context: Context, jobId: String, service: AiChatService): AsyncJobRefreshResult?
    suspend fun cancel(context: Context, jobId: String, service: AiChatService): AsyncProviderJob?

    fun schedulePolling(context: Context, jobId: String)
    fun cancelPolling(context: Context, jobId: String)

    fun handles(job: AsyncProviderJob): Boolean = job.provider == provider && job.kind == kind
}

internal object AsyncJobBackends {
    val all: List<AsyncJobBackend> =
        listOf(OpenAiBackgroundJobBackend, OpenAiBatchJobBackend, ClaudeBatchJobBackend, GeminiBatchJobBackend)

    fun forJob(job: AsyncProviderJob): AsyncJobBackend? = all.firstOrNull { it.handles(job) }

    fun forProvider(provider: AiProvider, kind: AsyncProviderJobKind? = null): AsyncJobBackend? =
        all.firstOrNull { it.provider == provider && (kind == null || it.kind == kind) }
}

internal object OpenAiBackgroundJobBackend : AsyncJobBackend {
    override val provider = AiProvider.CHATGPT
    override val modelOptions = (openAiDiscountedBackgroundModels + provider.availableModels).toList()
    override val kind = AsyncProviderJobKind.BACKGROUND_RESPONSE
    override val supportsCompletionWindows = true
    override val label = "OpenAI background"
    override val description =
        "Long OpenAI Responses can run asynchronously while Aistee polls durable status in the background. " +
            "Aistee keeps store=false; OpenAI still temporarily stores background response data so polling can work."
    override val promptLabel = "Standalone background prompt"
    override val startLabel = "Start background job"
    override val missingKeyMessage = "Add an OpenAI API key from native chat settings before starting a job."

    override fun apiKey(config: ApiKeyConfig): String = config.openAiKey

    override suspend fun start(
        service: AiChatService, prompt: String, model: String, apiKey: String,
        completionWindow: OpenAiCompletionWindow,
    ): StartedAsyncJob {
        val snapshot = service.createOpenAiBackgroundResponse(prompt = prompt, model = model, apiKey = apiKey, completionWindow = completionWindow)
        return StartedAsyncJob(
            remoteId = snapshot.remoteId,
            model = snapshot.model.ifBlank { model },
            state = snapshot.state,
            errorMessage = snapshot.errorMessage,
            afterStored = { context, job -> persistOpenAiBackgroundSnapshot(context, job, snapshot) },
        )
    }

    override suspend fun cancelRemote(service: AiChatService, remoteId: String, apiKey: String): Boolean {
        val snapshot = service.cancelOpenAiBackgroundResponse(responseId = remoteId, apiKey = apiKey)
        return snapshot.state == AsyncProviderJobState.CANCELLED
    }

    override suspend fun refresh(context: Context, jobId: String, service: AiChatService) =
        refreshOpenAiBackgroundJob(context, jobId, service)

    override suspend fun cancel(context: Context, jobId: String, service: AiChatService) =
        cancelOpenAiBackgroundJob(context, jobId, service)

    override fun schedulePolling(context: Context, jobId: String) = OpenAiBackgroundJobWork.enqueue(context, jobId)
    override fun cancelPolling(context: Context, jobId: String) = OpenAiBackgroundJobWork.cancel(context, jobId)
}

internal object OpenAiBatchJobBackend : AsyncJobBackend {
    override val provider = AiProvider.CHATGPT
    override val modelOptions = (openAiDiscountedBackgroundModels + provider.availableModels).toList()
    override val kind = AsyncProviderJobKind.BATCH
    override val label = "OpenAI batch"
    override val description =
        "One standalone Responses request at Batch token rates (50% below Standard), with a 24-hour window. " +
            "OpenAI keeps uploaded input and output/error files for up to 30 days by default. " +
            "Completed work is billed even if the batch is cancelled or expires."
    override val promptLabel = "Standalone batch prompt"
    override val startLabel = "Start batch job"
    override val missingKeyMessage = "Add an OpenAI API key from native chat settings before starting a job."

    override fun apiKey(config: ApiKeyConfig): String = config.openAiKey

    override suspend fun start(
        service: AiChatService, prompt: String, model: String, apiKey: String,
        completionWindow: OpenAiCompletionWindow,
    ): StartedAsyncJob {
        val snapshot = service.createOpenAiBatch(prompt, model, apiKey)
        return StartedAsyncJob(
            remoteId = snapshot.remoteId,
            model = model,
            state = snapshot.state,
            errorMessage = snapshot.errorMessage,
        )
    }

    override suspend fun cancelRemote(service: AiChatService, remoteId: String, apiKey: String): Boolean {
        val snapshot = service.cancelOpenAiBatch(remoteId, apiKey)
        return snapshot.state == AsyncProviderJobState.CANCELLED
    }

    override suspend fun refresh(context: Context, jobId: String, service: AiChatService) =
        refreshOpenAiBatchJob(context, jobId, service)

    override suspend fun cancel(context: Context, jobId: String, service: AiChatService) =
        cancelOpenAiBatchJob(context, jobId, service)

    override fun schedulePolling(context: Context, jobId: String) =
        BatchJobWork.enqueue(context, jobId, OPENAI_BATCH_WORK_NAME_PREFIX, OPENAI_BATCH_MAX_POLL_ATTEMPTS)

    override fun cancelPolling(context: Context, jobId: String) =
        BatchJobWork.cancel(context, jobId, OPENAI_BATCH_WORK_NAME_PREFIX)
}

internal object ClaudeBatchJobBackend : AsyncJobBackend {
    override val provider = AiProvider.CLAUDE
    override val kind = AsyncProviderJobKind.BATCH
    override val label = "Claude batch"
    override val description =
        "Claude Message Batches cost half the normal price and usually finish within an hour (at most 24 hours). " +
            "Aistee polls in the background. Anthropic keeps the batch request and result for 29 days so they can be downloaded."
    override val promptLabel = "Standalone batch prompt"
    override val startLabel = "Start batch job"
    override val missingKeyMessage = "Add a Claude API key from native chat settings before starting a job."

    override fun apiKey(config: ApiKeyConfig): String = config.claudeKey

    override suspend fun start(
        service: AiChatService, prompt: String, model: String, apiKey: String,
        completionWindow: OpenAiCompletionWindow,
    ): StartedAsyncJob {
        val snapshot = service.createClaudeBatch(prompt, model, apiKey)
        return StartedAsyncJob(remoteId = snapshot.remoteId, model = model, state = AsyncProviderJobState.RUNNING)
    }

    override suspend fun cancelRemote(service: AiChatService, remoteId: String, apiKey: String): Boolean {
        val snapshot = service.cancelClaudeBatch(remoteId, apiKey)
        if (!snapshot.ended) return false
        return service.fetchClaudeBatchResult(remoteId, apiKey).state == AsyncProviderJobState.CANCELLED
    }

    override suspend fun refresh(context: Context, jobId: String, service: AiChatService) =
        refreshClaudeBatchJob(context, jobId, service)

    override suspend fun cancel(context: Context, jobId: String, service: AiChatService) =
        cancelClaudeBatchJob(context, jobId, service)

    override fun schedulePolling(context: Context, jobId: String) =
        BatchJobWork.enqueue(
            context = context,
            jobId = jobId,
            workNamePrefix = CLAUDE_BATCH_WORK_NAME_PREFIX,
            maxAutomaticPollAttempts = CLAUDE_BATCH_MAX_POLL_ATTEMPTS,
        )

    override fun cancelPolling(context: Context, jobId: String) =
        BatchJobWork.cancel(context, jobId, CLAUDE_BATCH_WORK_NAME_PREFIX)
}

internal object GeminiBatchJobBackend : AsyncJobBackend {
    override val provider = AiProvider.GEMINI
    override val kind = AsyncProviderJobKind.BATCH
    override val label = "Gemini batch"
    override val description =
        "Gemini Batch runs non-urgent GenerateContent work at 50% of the standard interactive cost, with a 24-hour target. " +
            "Aistee polls in the background. Jobs can expire after 48 hours, and Google keeps batch results for 6 weeks."
    override val promptLabel = "Standalone batch prompt"
    override val startLabel = "Start batch job"
    override val missingKeyMessage = "Add a Gemini API key from native chat settings before starting a job."

    override fun apiKey(config: ApiKeyConfig): String = config.geminiKey

    override suspend fun start(
        service: AiChatService, prompt: String, model: String, apiKey: String,
        completionWindow: OpenAiCompletionWindow,
    ): StartedAsyncJob {
        val snapshot = service.createGeminiBatch(prompt, model, apiKey)
        return StartedAsyncJob(
            remoteId = snapshot.remoteId,
            model = model,
            state = snapshot.state,
            errorMessage = snapshot.errorMessage,
            afterStored = { context, job -> persistGeminiBatchState(context, job, snapshot) },
        )
    }

    override suspend fun cancelRemote(service: AiChatService, remoteId: String, apiKey: String): Boolean {
        service.cancelGeminiBatch(remoteId, apiKey)
        val snapshot = service.retrieveGeminiBatch(remoteId, apiKey)
        return snapshot.state == AsyncProviderJobState.CANCELLED
    }

    override suspend fun refresh(context: Context, jobId: String, service: AiChatService) =
        refreshGeminiBatchJob(context, jobId, service)

    override suspend fun cancel(context: Context, jobId: String, service: AiChatService) =
        cancelGeminiBatchJob(context, jobId, service)

    override fun schedulePolling(context: Context, jobId: String) =
        BatchJobWork.enqueue(
            context = context,
            jobId = jobId,
            workNamePrefix = GEMINI_BATCH_WORK_NAME_PREFIX,
            maxAutomaticPollAttempts = GEMINI_BATCH_MAX_POLL_ATTEMPTS,
        )

    override fun cancelPolling(context: Context, jobId: String) =
        BatchJobWork.cancel(context, jobId, GEMINI_BATCH_WORK_NAME_PREFIX)
}
