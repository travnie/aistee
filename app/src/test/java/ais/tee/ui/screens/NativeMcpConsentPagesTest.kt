package ais.tee.ui.screens

import org.junit.Assert.*
import org.junit.Test

class NativeMcpConsentPagesTest {
    @Test
    fun fullContentRemainsReviewableWithoutSplittingSurrogatePairs() {
        val content = "a".repeat(3_999) + "\uD83D\uDE80" + "b".repeat(8_000)
        val pages = mcpConsentPages(content)
        assertTrue(pages.size > 1)
        assertEquals(content, pages.joinToString(""))
        assertTrue(pages.all { it.length <= 4_000 })
        assertFalse(pages.first().last().isHighSurrogate())
        assertFalse(pages[1].first().isLowSurrogate())
    }

    @Test
    fun emptyResultHasOneReviewPage() {
        assertEquals(listOf(""), mcpConsentPages(""))
    }
}
