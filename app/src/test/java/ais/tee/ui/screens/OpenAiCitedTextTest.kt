package ais.tee.ui.screens

import ais.tee.data.model.OpenAiCitation
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val EXAMPLE_URL = "https://example.com/"

class OpenAiCitedTextTest {
    @Test
    fun insertsLinksWithoutChangingAnswer() {
        val text = "First. Second."
        val result = checkNotNull(openAiCitedText(text, listOf(
            OpenAiCitation(0, 7, "Second", "https://example.org/", 1, 14),
            OpenAiCitation(0, 6, "First", EXAMPLE_URL, 0, 6),
        ), Color.Blue))
        assertEquals("First. [1] Second. [2]", result.text)
        assertEquals(listOf(EXAMPLE_URL, "https://example.org/"),
            result.getLinkAnnotations(0, result.length).map { (it.item as LinkAnnotation.Url).url })
    }

    @Test
    fun importedSourceHeaderIsClickableWithoutParsingBody() {
        val body = "a".repeat(200_001)
        val result = checkNotNull(importedOpenAiCitedText(
            body, listOf(EXAMPLE_URL), Color.Blue,
        ))
        assertEquals("Imported sources:\n[1] example.com\n\n$body", result.text)
        assertEquals(EXAMPLE_URL, (result.getLinkAnnotations(0, result.length).single().item as LinkAnnotation.Url).url)
        assertNull(importedOpenAiCitedText(body, listOf("https://user@evil.com/"), Color.Blue))
        assertNull(importedOpenAiCitedText("Sources: [Source 1](<https://example.com/>)\n\nbody", emptyList(), Color.Blue))
    }

    @Test
    fun rejectsUnsafeStoredLinksAndInvalidOffsets() {
        assertNull(openAiCitedText("A😀B", listOf(
            OpenAiCitation(0, 1, "Bad", "javascript:alert(1)", 0, 1),
            OpenAiCitation(0, 2, "Split", EXAMPLE_URL, 0, 2),
            OpenAiCitation(0, 8, "Outside", EXAMPLE_URL, 0, 8),
        ), Color.Blue))
    }
}
