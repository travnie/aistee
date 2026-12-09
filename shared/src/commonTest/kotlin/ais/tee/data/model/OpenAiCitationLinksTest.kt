package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpenAiCitationLinksTest {
    @Test
    fun rejectsMalformedAuthoritiesAndEscapes() {
        listOf("https://", "https://user@example.com/", "https://example.com:99999/",
            "https://-bad.example/", "https://example.com/%ZZ", "https://example.com:abc/",
            "javascript:alert(1)").forEach { assertNull(safeOpenAiCitationUrl(it)) }
        val url = "https://example.com:443/a%20b?x=1&y=2"
        assertEquals(url, safeOpenAiCitationUrl(url))
    }

    @Test
    fun invalidImportedRecordsDoNotConsumeValidLinkBudget() {
        val invalid = List(MAX_OPENAI_CITATIONS) { OpenAiCitation(0, 1, "bad", "javascript:alert(1)", absoluteEndIndex = 1) }
        val valid = OpenAiCitation(0, 1, "good", "https://example.com/", absoluteEndIndex = 1)
        assertEquals(listOf(1 to valid.url), openAiCitationLinks("A", invalid + valid + valid))
    }
}
