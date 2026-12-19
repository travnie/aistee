package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatMarkdownExportTest {
    private val sourceUrl = "https://example.com/"
    private val answerText = "Answer"

    @Test
    fun earlierUncitedFenceClosesBeforeLaterSources() {
        val prompt = "```text\nQuestion"
        val answer = answerText
        val url = sourceUrl
        val messages = listOf(
            ModelChatMessage(id = "u", sender = CHAT_ROLE_USER, text = prompt),
            ModelChatMessage(id = "a", sender = CHAT_ROLE_ASSISTANT, text = answer,
                isImported = true, importedSourceUrls = listOf(url)),
        )
        val exported = assertNotNull(renderChatMarkdown(messages))
        assertTrue(exported.contains("Question\n```\n<!-- llmbench-message-end -->"))
        val chat = assertNotNull(parseChatMarkdown(exported).chat)
        assertEquals(prompt, chat.turns[0].text)
        assertEquals(answer, chat.turns[1].text)
        assertEquals(listOf(url), chat.turns[1].sourceUrls)
        assertNull(parseChatMarkdown(exported.replace("Question\n```", "Question\n~~~")).chat)
        val plainPrompt = "plainxx\nQuestion"
        assertEquals(prompt.encodeToByteArray().size, plainPrompt.encodeToByteArray().size)
        assertNull(parseChatMarkdown(exported.replace(prompt, plainPrompt)).chat)
    }

    @Test
    fun fenceRepairNormalizesOnlyParserInputAndPreservesBodyBytes() {
        for (newline in listOf("\r", "\r\n")) {
            val prompt = "Intro" + newline + "```text" + newline + "Question"
            val messages = listOf(
                ModelChatMessage(id = "u", sender = CHAT_ROLE_USER, text = prompt),
                ModelChatMessage(id = "a", sender = CHAT_ROLE_ASSISTANT, text = answerText,
                    isImported = true, importedSourceUrls = listOf(sourceUrl)),
            )
            val exported = assertNotNull(renderChatMarkdown(messages))
            assertTrue(exported.contains(prompt + "\n```\n<!-- llmbench-message-end -->"))
            val imported = assertNotNull(parseChatMarkdown(exported).chat)
            assertEquals(prompt, imported.turns[0].text)
            assertEquals(listOf(sourceUrl), imported.turns[1].sourceUrls)
        }
    }

    @Test
    fun citedDanglingFenceKeepsLinksAndFollowingTurn() {
        val answer = "Claim.\n\n```kotlin\nval x = 1"
        val url = "https://example.com/?x=1&amp;y=2"
        val messages = listOf(
            ModelChatMessage(id = "u", sender = CHAT_ROLE_USER, text = "Question"),
            ModelChatMessage(id = "a", sender = CHAT_ROLE_ASSISTANT, provider = AiProvider.CHATGPT,
                text = answer, openAiCitations = listOf(
                    OpenAiCitation(0, 5, "Safe", url, absoluteEndIndex = 6),
                )),
            ModelChatMessage(id = "u2", sender = CHAT_ROLE_USER, text = "Next"),
        )
        val exported = assertNotNull(renderChatMarkdown(messages))
        assertTrue(exported.contains("[Source 1](<https://example.com/?x=1&amp;amp;y=2>)"))
        assertTrue(exported.contains("val x = 1\n```\n<!-- llmbench-message-end -->"))
        val imported = assertNotNull(parseChatMarkdown(exported).chat)
        assertEquals(3, imported.turns.size)
        assertEquals(CHAT_MARKDOWN_CITED_VERSION, imported.version)
        assertEquals(answer, imported.turns[1].text)
        assertEquals("Next", imported.turns[2].text)
        assertEquals(listOf(url), imported.turns[1].sourceUrls)
        val bytes = exported.encodeToByteArray().size
        assertEquals(exported, renderChatMarkdown(messages, bytes))
        assertNull(renderChatMarkdown(messages, bytes - 1))
    }

    @Test
    fun exportRetainsValidatedCitationLinksAndFrameLength() {
        val messages = listOf(
            ModelChatMessage(id = "u", sender = CHAT_ROLE_USER, text = "Question"),
            ModelChatMessage(id = "a", sender = CHAT_ROLE_ASSISTANT, provider = AiProvider.CHATGPT,
                text = answerText, openAiCitations = listOf(
                    OpenAiCitation(0, 5, "Safe", sourceUrl, absoluteEndIndex = 6),
                    OpenAiCitation(0, 5, "Unsafe", "javascript:alert(1)", absoluteEndIndex = 6),
                )),
        )
        val exported = assertNotNull(renderChatMarkdown(messages))
        assertTrue(exported.contains("[Source 1](<https://example.com/>)"))
        assertFalse(exported.contains("javascript:"))
        assertNotNull(parseChatMarkdown(exported).chat)
    }

    @Test
    fun exportsConversationFromFirstUserTurnWithProviderProvenance() {
        val markdown = renderChatMarkdown(
            listOf(
                ModelChatMessage(
                    id = "welcome",
                    sender = CHAT_ROLE_ASSISTANT,
                    provider = AiProvider.ALL,
                    text = "Welcome boilerplate"
                ),
                ModelChatMessage(id = "u1", sender = CHAT_ROLE_USER, text = "**Question**"),
                ModelChatMessage(
                    id = "gpt",
                    sender = CHAT_ROLE_ASSISTANT,
                    provider = AiProvider.CHATGPT,
                    modelName = "gpt-5.6",
                    text = answerText
                ),
                ModelChatMessage(
                    id = "claude",
                    sender = CHAT_ROLE_ASSISTANT,
                    provider = AiProvider.CLAUDE,
                    modelName = "claude-sonnet-5",
                    text = "Other answer",
                    isSimulated = true
                )
            )
        )

        assertEquals(
            "# Aistee chat\n\n" +
                "<!-- llmbench-chat:v1 -->\n\n" +
                "<!-- llmbench-message:v1 role=user bytes=12 -->\n" +
                "## You\n\n**Question**\n<!-- llmbench-message-end -->\n\n" +
                "<!-- llmbench-message:v1 role=assistant bytes=6 -->\n" +
                "## OpenAI · gpt-5.6\n\nAnswer\n<!-- llmbench-message-end -->\n\n" +
                "<!-- llmbench-message:v1 role=assistant bytes=12 -->\n" +
                "## Claude · claude-sonnet-5 · simulated\n\n" +
                "Other answer\n<!-- llmbench-message-end -->\n\n",
            assertNotNull(markdown)
        )
    }

    @Test
    fun excludesNonConversationRolesAndInternalDiagnostics() {
        val markdown = assertNotNull(
            renderChatMarkdown(
                listOf(
                    ModelChatMessage(id = "u1", sender = CHAT_ROLE_USER, text = "Keep me"),
                    ModelChatMessage(id = "system", sender = "system", text = "PRIVATE SYSTEM TEXT"),
                    ModelChatMessage(
                        id = "a1",
                        sender = CHAT_ROLE_ASSISTANT,
                        provider = AiProvider.GEMINI,
                        modelName = "gemini\nheading-injection",
                        text = "Visible response",
                        latencyMs = 987654321,
                        usage = ProviderUsage(
                            inputTokens = 1234567,
                            reasoningTokens = 7654321,
                            costUsd = 98.7654321,
                        ),
                        activeProfileNotes = listOf("PRIVATE PROFILE NOTE"),
                        providerReplayState = "PRIVATE HIDDEN REASONING HANDLE",
                    )
                )
            )
        )

        assertTrue(markdown.contains("Keep me"))
        assertTrue(markdown.contains("Visible response"))
        assertTrue(markdown.contains("## Gemini · gemini heading-injection"))
        assertFalse(markdown.contains("PRIVATE SYSTEM TEXT"))
        assertFalse(markdown.contains("PRIVATE PROFILE NOTE"))
        assertFalse(markdown.contains("PRIVATE HIDDEN REASONING HANDLE"))
        assertFalse(markdown.contains("987654321"))
        assertFalse(markdown.contains("1234567"))
        assertFalse(markdown.contains("7654321"))
        assertFalse(markdown.contains("98.7654321"))
        assertFalse(markdown.contains("## heading-injection"))
    }

    @Test
    fun preservesMarkdownMessageBody() {
        val body = "# Result\n\n- one\n- two\n\n```kotlin\nprintln(1)\n```"
        val markdown = assertNotNull(
            renderChatMarkdown(
                listOf(ModelChatMessage(id = "u1", sender = CHAT_ROLE_USER, text = body))
            )
        )

        assertTrue(markdown.contains(body))
        assertTrue(markdown.contains("bytes=${body.encodeToByteArray().size}"))
    }

    @Test
    fun respectsUtf8ByteLimitIncludingMultibyteText() {
        val body = "Zażółć 😀"
        val messages = listOf(
            ModelChatMessage(id = "u1", sender = CHAT_ROLE_USER, text = body)
        )
        val markdown = assertNotNull(renderChatMarkdown(messages))
        val exactUtf8Bytes = markdown.encodeToByteArray().size

        assertTrue(markdown.contains("bytes=${body.encodeToByteArray().size}"))
        assertEquals(markdown, renderChatMarkdown(messages, maxUtf8Bytes = exactUtf8Bytes))
        assertNull(renderChatMarkdown(messages, maxUtf8Bytes = exactUtf8Bytes - 1))
    }

    @Test
    fun doesNotExportWelcomeOnlyState() {
        assertNull(
            renderChatMarkdown(
                listOf(ModelChatMessage(id = "welcome", sender = CHAT_ROLE_ASSISTANT, text = "Hello"))
            )
        )
    }
}
