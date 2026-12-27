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

    @Test
    fun pendingSendRevisionRejectsRouteAndPrivilegeChanges() {
        val tracker = DeepCodeRevisionTracker()
        val initial = tracker.capture(
            privacyRevision = 1L,
            visibilityRevision = 2L,
            benchRevision = 3L,
        )
        assertTrue(initial.isCurrent(tracker.capture(1L, 2L, 3L)))

        tracker.revokeRoute()
        assertFalse(initial.isCurrent(tracker.capture(1L, 2L, 3L)))

        val privacyInitial = tracker.capture(1L, 2L, 3L)
        assertFalse(privacyInitial.isCurrent(tracker.capture(2L, 2L, 3L)))
        val visibilityInitial = tracker.capture(1L, 2L, 3L)
        assertFalse(visibilityInitial.isCurrent(tracker.capture(1L, 3L, 3L)))
        val benchInitial = tracker.capture(1L, 2L, 3L)
        assertFalse(benchInitial.isCurrent(tracker.capture(1L, 2L, 4L)))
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

    @Test
    fun onlyAnOfferedLibraryCanRevokePreparation() {
        assertFalse(deepCodePreparationRevoked(libraryOffered = false, toolsBuilt = false, revisionsCurrent = false))
        assertTrue(deepCodePreparationRevoked(libraryOffered = true, toolsBuilt = false, revisionsCurrent = true))
        assertTrue(deepCodePreparationRevoked(libraryOffered = true, toolsBuilt = true, revisionsCurrent = false))
        assertFalse(deepCodePreparationRevoked(libraryOffered = true, toolsBuilt = true, revisionsCurrent = true))
    }
}
