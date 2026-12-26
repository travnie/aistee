package ais.tee.ui.viewmodel

import ais.tee.data.model.AiProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepCodeLibraryRouteTest {
    @Test
    fun onlyForegroundDirectDeepSeekWithoutMcpIsEligible() {
        assertTrue(eligible())
    }

    @Test
    fun everyOtherRouteStaysOptOut() {
        assertFalse(eligible(explicitProviderSend = true))
        assertFalse(eligible(targetProvider = AiProvider.ALL))
        assertFalse(eligible(targetProvider = AiProvider.CHATGPT))
        assertFalse(eligible(hasMcpSelection = true))
        assertFalse(eligible(isIncognito = true))
        assertFalse(eligible(currentTab = NavigationTab.STUDIO))
        assertFalse(eligible(isAppVisible = false))
    }

    private fun eligible(
        explicitProviderSend: Boolean = false,
        targetProvider: AiProvider = AiProvider.DEEPSEEK,
        hasMcpSelection: Boolean = false,
        isIncognito: Boolean = false,
        currentTab: NavigationTab = NavigationTab.COMPARE_HUB,
        isAppVisible: Boolean = true,
    ): Boolean = deepCodeLibraryToolsEligible(
        explicitProviderSend = explicitProviderSend,
        targetProvider = targetProvider,
        hasMcpSelection = hasMcpSelection,
        isIncognito = isIncognito,
        currentTab = currentTab,
        isAppVisible = isAppVisible,
    )
}
