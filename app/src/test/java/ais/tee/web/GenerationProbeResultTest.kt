package ais.tee.web

import ais.tee.data.model.WebChatGenerationObservation
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationProbeResultTest {
    @Test
    fun idleAndGeneratingCarryNoCompletionToken() {
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.IDLE, null),
            parseGenerationProbeResult("0")
        )
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.GENERATING, null),
            parseGenerationProbeResult("1")
        )
    }

    @Test
    fun bareCompletionResultsCarryNoCompletionToken() {
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.COMPLETED, null),
            parseGenerationProbeResult("2")
        )
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.COMPLETED_WHILE_SELECTED, null),
            parseGenerationProbeResult("3")
        )
    }

    @Test
    fun tokenEncodedCompletionCarriesTheSequence() {
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.COMPLETED, 5),
            parseGenerationProbeResult("52")
        )
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.COMPLETED_WHILE_SELECTED, 12),
            parseGenerationProbeResult("123")
        )
    }

    @Test
    fun unknownTokenRemainderIsUnknownWithoutToken() {
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null),
            parseGenerationProbeResult("17")
        )
    }

    @Test
    fun nonNumericResultsAreUnknownWithoutToken() {
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null),
            parseGenerationProbeResult(null)
        )
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null),
            parseGenerationProbeResult("null")
        )
        assertEquals(
            GenerationProbeResult(WebChatGenerationObservation.UNKNOWN, null),
            parseGenerationProbeResult("\"x\"")
        )
    }
}
