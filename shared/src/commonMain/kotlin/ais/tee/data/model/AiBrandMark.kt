package ais.tee.data.model

/** Display-only brand families. Never use for routing, authorization or capability inference. */
enum class AiBrandMark {
    OPENAI, CLAUDE, GEMINI, DEEPSEEK, KIMI, MISTRAL, QWEN, GROK, ZAI,
    COPILOT, META, VENICE, OPENROUTER, AIHUBMIX, VERCEL, OLLAMA, MINIMAX, HUNYUAN,
    GEMMA, MUSE, CODEX, CLAUDECODE, PERPLEXITY, COHERE,
    CHARACTER_AI, CUSTOM, COMPARE, UNKNOWN,
}

fun AiProvider.brandMark(): AiBrandMark = when (this) {
    AiProvider.CHATGPT -> AiBrandMark.OPENAI
    AiProvider.CLAUDE -> AiBrandMark.CLAUDE
    AiProvider.GEMINI -> AiBrandMark.GEMINI
    AiProvider.DEEPSEEK -> AiBrandMark.DEEPSEEK
    AiProvider.KIMI -> AiBrandMark.KIMI
    AiProvider.MISTRAL -> AiBrandMark.MISTRAL
    AiProvider.OPENROUTER -> AiBrandMark.OPENROUTER
    AiProvider.AIHUBMIX -> AiBrandMark.AIHUBMIX
    AiProvider.VERCEL -> AiBrandMark.VERCEL
    AiProvider.XAI -> AiBrandMark.GROK
    AiProvider.CUSTOM -> AiBrandMark.CUSTOM
    AiProvider.ALL -> AiBrandMark.COMPARE
}

fun WebAiService.brandMark(): AiBrandMark = when (this) {
    WebAiService.CHATGPT, WebAiService.DOTS -> AiBrandMark.OPENAI
    WebAiService.CLAUDE -> AiBrandMark.CLAUDE
    WebAiService.GEMINI, WebAiService.AI_STUDIO, WebAiService.NOTEBOOKLM, WebAiService.ANTIGRAVITY -> AiBrandMark.GEMINI
    WebAiService.DEEPSEEK -> AiBrandMark.DEEPSEEK
    WebAiService.KIMI -> AiBrandMark.KIMI
    WebAiService.VIBE -> AiBrandMark.MISTRAL
    WebAiService.QWEN -> AiBrandMark.QWEN
    WebAiService.GROK -> AiBrandMark.GROK
    WebAiService.ZAI -> AiBrandMark.ZAI
    WebAiService.COPILOT -> AiBrandMark.COPILOT
    WebAiService.META_AI -> AiBrandMark.META
    WebAiService.MUSE -> AiBrandMark.MUSE
    WebAiService.VENICE -> AiBrandMark.VENICE
    WebAiService.CHARACTER_AI -> AiBrandMark.CHARACTER_AI
}

/** Model ID hint, independent of the actual gateway. Unknown families stay generic. */
fun modelBrandMark(modelId: String): AiBrandMark {
    if (modelId.length > 512) return AiBrandMark.UNKNOWN
    val model = modelId.trim().substringAfterLast('/').substringBefore(':').lowercase()
    fun family(prefix: String): Boolean = model == prefix ||
        (model.startsWith(prefix) && when (model.getOrNull(prefix.length)) {
            '-', '.', '_', ' ' -> true
            else -> false
        })
    fun numberedFamily(prefix: String): Boolean {
        if (family(prefix)) return true
        if (!model.startsWith(prefix)) return false
        val digits = model.drop(prefix.length).takeWhile { it in '0'..'9' }
        return digits.isNotEmpty() && family(prefix + digits)
    }
    return when {
        family("codex") || (family("gpt") && "codex" in model.split('-')) -> AiBrandMark.CODEX
        family("claudecode") || family("claude-code") -> AiBrandMark.CLAUDECODE
        family("gpt") || family("chatgpt") || family("o1") || family("o3") || family("o4") -> AiBrandMark.OPENAI
        family("claude") -> AiBrandMark.CLAUDE
        numberedFamily("gemma") -> AiBrandMark.GEMMA
        family("gemini") -> AiBrandMark.GEMINI
        family("deepseek") -> AiBrandMark.DEEPSEEK
        family("kimi") || family("moonshot") -> AiBrandMark.KIMI
        family("mistral") || family("mixtral") || family("codestral") ||
            family("devstral") || family("ministral") || family("magistral") || family("pixtral") -> AiBrandMark.MISTRAL
        numberedFamily("qwen") -> AiBrandMark.QWEN
        family("grok") -> AiBrandMark.GROK
        numberedFamily("glm") || numberedFamily("coding-glm") -> AiBrandMark.ZAI
        numberedFamily("llama") -> AiBrandMark.META
        family("muse") -> AiBrandMark.MUSE
        family("perplexity") || family("sonar") -> AiBrandMark.PERPLEXITY
        family("cohere") || family("command-r") || family("command-a") -> AiBrandMark.COHERE
        family("minimax") -> AiBrandMark.MINIMAX
        family("hunyuan") || family("hy3") -> AiBrandMark.HUNYUAN
        family("ollama") -> AiBrandMark.OLLAMA
        else -> AiBrandMark.UNKNOWN
    }
}
