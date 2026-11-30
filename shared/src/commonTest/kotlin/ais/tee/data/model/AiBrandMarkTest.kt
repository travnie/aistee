package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class AiBrandMarkTest {
    @Test fun allConfiguredProvidersHaveAnExplicitMark() {
        for (provider in AiProvider.entries) assertNotEquals(AiBrandMark.UNKNOWN, provider.brandMark())
        for (service in WebAiService.entries) assertNotEquals(AiBrandMark.UNKNOWN, service.brandMark())
        assertEquals(AiBrandMark.OPENAI, AiProvider.CHATGPT.brandMark())
        assertEquals(AiBrandMark.MISTRAL, WebAiService.VIBE.brandMark())
        assertEquals(AiBrandMark.CUSTOM, AiProvider.CUSTOM.brandMark())
        assertEquals(AiBrandMark.COMPARE, AiProvider.ALL.brandMark())
    }

    @Test fun modelFamilyIsIndependentOfGateway() {
        val cases = mapOf(
            "openai/gpt-6.2" to AiBrandMark.OPENAI,
            "GPT-5.6" to AiBrandMark.OPENAI,
            "anthropic/claude-opus-5" to AiBrandMark.CLAUDE,
            "google/gemini-3.7-flash" to AiBrandMark.GEMINI,
            "deepseek/deepseek-v4-flash:free" to AiBrandMark.DEEPSEEK,
            "kimi-k2.6" to AiBrandMark.KIMI,
            "mistral/ministral-3" to AiBrandMark.MISTRAL,
            "alibaba/qwen3-coder-30b-a3b" to AiBrandMark.QWEN,
            "qwen2-vl" to AiBrandMark.QWEN,
            "glm4.7" to AiBrandMark.ZAI,
            "coding-glm-5.3-free" to AiBrandMark.ZAI,
            "x-ai/grok-4" to AiBrandMark.GROK,
            "meta-llama/llama-4" to AiBrandMark.META,
            "llama3.1:8b" to AiBrandMark.META,
            "llama4" to AiBrandMark.META,
            "minimax/minimax-m3" to AiBrandMark.MINIMAX,
            "hy3-free" to AiBrandMark.HUNYUAN,
            "google/gemma-4" to AiBrandMark.GEMMA,
            "meta/muse-spark" to AiBrandMark.MUSE,
            "openai/gpt-5.6-codex" to AiBrandMark.CODEX,
            "claude-code" to AiBrandMark.CLAUDECODE,
            "perplexity/sonar-pro" to AiBrandMark.PERPLEXITY,
            "cohere/command-r-plus" to AiBrandMark.COHERE,
        )
        cases.forEach { (id, mark) -> assertEquals(mark, modelBrandMark(id), id) }
    }

    @Test fun unknownModelsNeverInheritTheGatewayOrLooseSubstringMatch() {
        listOf("", "openrouter/free", "custom/my-model", "not-claude", "gptish", "o123", "qwenish", "qwen3evil", "glm4evil",
            "openai/unknown", "x".repeat(513)).forEach {
            assertEquals(AiBrandMark.UNKNOWN, modelBrandMark(it), it)
        }
    }
}
