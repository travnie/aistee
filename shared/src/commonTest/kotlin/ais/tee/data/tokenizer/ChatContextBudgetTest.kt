package ais.tee.data.tokenizer

import ais.tee.data.model.AiProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChatContextBudgetTest {
    /** One token per character keeps the arithmetic readable. */
    private val counter = object : TokenCounter {
        override val encodingLabel = "test"
        override fun count(text: String): Int = text.length
    }

    @Test
    fun onlyPublishedWindowsAreKnown() {
        assertEquals(200_000, knownChatContextWindowTokens(AiProvider.CLAUDE, "claude-haiku-4-5-20251001"))
        assertEquals(1_000_000, knownChatContextWindowTokens(AiProvider.CLAUDE, "claude-sonnet-5"))
        for (model in AiProvider.GEMINI.availableModels) {
            assertEquals(1_048_576, knownChatContextWindowTokens(AiProvider.GEMINI, model))
        }
        for (model in AiProvider.CHATGPT.availableModels) {
            assertEquals(1_050_000, knownChatContextWindowTokens(AiProvider.CHATGPT, model))
        }
        for (model in AiProvider.CHATGPT.availableModels.filter { it.startsWith("gpt-5.6") }) {
            assertEquals(922_000, knownChatMaxInputTokens(AiProvider.CHATGPT, model))
        }
        // Official Sol snapshot and catalog alias share the same documented limit.
        assertEquals(922_000, knownChatMaxInputTokens(AiProvider.CHATGPT, "gpt-5.6-sol"))
        assertNull(knownChatMaxInputTokens(AiProvider.CHATGPT, "gpt-5.5"))
        assertNull(knownChatContextWindowTokens(AiProvider.CHATGPT, "unknown-model"))
        assertNull(knownChatContextWindowTokens(AiProvider.ALL, "all"))
    }

    @Test
    fun fittingContextHasNoWarning() {
        val budget = planChatContextBudget(counter, 100, "hi", "system", listOf("a", "b"), reservedOutputTokens = 10)
        assertTrue(budget.fitsCompletely)
        assertNull(chatContextWarning(budget))
    }

    @Test
    fun oversizedHistoryReportsReadableShare() {
        // 100 - 10 prompt - 20 reserve = 70 free; 10 system + 90 history = 100 context tokens.
        val budget = planChatContextBudget(
            counter,
            contextTokens = 100,
            prompt = "p".repeat(10),
            systemInstruction = "s".repeat(10),
            history = listOf("h".repeat(40), "h".repeat(50)),
            reservedOutputTokens = 20,
        )
        val warning = chatContextWarning(budget)!!

        assertEquals(70, warning.readablePercent)
        assertEquals(
            "The model can read about 70% of this chat's context (counted with test, not the provider's own count).",
            warning.message,
        )
    }

    @Test
    fun selectedToolsConsumeInputBudgetBeforeHistory() {
        val budget = planChatContextBudget(
            counter, 100, "p".repeat(10), "s".repeat(10), listOf("h".repeat(50)),
            reservedOutputTokens = 20, toolSchema = "t".repeat(20),
        )
        assertEquals(87, assertNotNull(chatContextWarning(budget)).readablePercent)
        assertEquals(listOf(10, 20, 40), budget.allowances.map { it.includedTokens })
        assertEquals(listOf("Profile and skills", "Selected tools", "Earlier messages"),
            budget.allowances.map { it.attachment.label })
    }

    @Test
    fun independentInputLimitIncludesToolsAndDoesNotDoubleReserveOutput() {
        val window = 1_050_000
        val input = 922_000
        val prompt = "p".repeat(input - 10)
        val fits = planChatContextBudget(counter, window, prompt, null, emptyList(),
            toolSchema = "t".repeat(10), maxInputTokens = input)
        val over = planChatContextBudget(counter, window, prompt, null, emptyList(),
            toolSchema = "t".repeat(11), maxInputTokens = input)
        assertNull(chatContextWarning(fits))
        assertEquals(10, over.allowances.single().includedTokens)
        assertNotNull(chatContextWarning(over))
        val oversizedPrompt = planChatContextBudget(counter, window, "p".repeat(input + 1),
            null, emptyList(), maxInputTokens = input)
        assertTrue(assertNotNull(chatContextWarning(oversizedPrompt)).promptExceedsWindow)
    }

    @Test
    fun totalWindowStillLimitsInputWhenOutputReserveIsLarger() {
        val budget = planChatContextBudget(counter, 100, "p".repeat(71), null, emptyList(),
            reservedOutputTokens = 30, maxInputTokens = 90)
        assertTrue(assertNotNull(chatContextWarning(budget)).promptExceedsWindow)
    }

    @Test
    fun blankSystemInstructionAndEmptyHistoryAreSkipped() {
        val budget = planChatContextBudget(counter, 10, "prompt", " ", emptyList(), reservedOutputTokens = 0)
        assertTrue(budget.allowances.isEmpty())
        assertNull(chatContextWarning(budget))
    }

    @Test
    fun promptAloneOverTheWindowWarnsEvenWithoutContext() {
        val budget = planChatContextBudget(counter, 100, "p".repeat(90), null, emptyList(), reservedOutputTokens = 20)
        val warning = chatContextWarning(budget)!!

        assertTrue(warning.promptExceedsWindow)
        assertEquals(
            "This message alone is larger than the model can read (counted with test, not the provider's own count).",
            warning.message,
        )
    }
}
