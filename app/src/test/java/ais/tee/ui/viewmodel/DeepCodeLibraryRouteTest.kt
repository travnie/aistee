package ais.tee.ui.viewmodel

import ais.tee.data.model.AiProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepCodeLibraryRouteTest {
    @Test
    fun onlyForegroundDirectDeepSeekWithoutMcpIsEligible() {
        assertTrue(
            deepCodeLibraryToolsEligible(
                explicitProviderSend = false,
                targetProvider = AiProvider.DEEPSEEK,
                hasMcpSelection = false,
                isIncognito = false,
            ),
        )
    }

    @Test
    fun everyOtherRouteStaysOptOut() {
        assertFalse(deepCodeLibraryToolsEligible(true, AiProvider.DEEPSEEK, false, false))
        assertFalse(deepCodeLibraryToolsEligible(false, AiProvider.ALL, false, false))
        assertFalse(deepCodeLibraryToolsEligible(false, AiProvider.CHATGPT, false, false))
        assertFalse(deepCodeLibraryToolsEligible(false, AiProvider.DEEPSEEK, true, false))
        assertFalse(deepCodeLibraryToolsEligible(false, AiProvider.DEEPSEEK, false, true))
    }
}
