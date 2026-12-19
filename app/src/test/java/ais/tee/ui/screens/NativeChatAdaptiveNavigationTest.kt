package ais.tee.ui.screens

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
class NativeChatAdaptiveNavigationTest {
    @Test
    fun respectsRailWidthHingesAndExplicitPaneSelection() {
        fun layout(width: Int, partitions: Int = 3, folded: Boolean = false,
                   mode: NativeWorkspaceMode = NativeWorkspaceMode.Library, available: Boolean = true) =
            nativeWorkspaceLayout(width.dp, partitions, folded, mode, available)
        val standard = NativeWorkspaceMode.Conversations
        assertEquals(NativeWorkspaceLayout(false, standard, 1), layout(400, 1))
        assertEquals(NativeWorkspaceLayout(false, standard, 1), layout(610))
        assertEquals(NativeWorkspaceLayout(false, standard, 1), layout(900, 1))
        assertEquals(NativeWorkspaceLayout(true, NativeWorkspaceMode.Library, 2), layout(900, 2))
        assertEquals(2, layout(1199).partitions)
        assertEquals(3, layout(1200).partitions)
        assertEquals(2, layout(1400, folded = true).partitions)
        assertEquals(2, layout(1400, partitions = 2).partitions)
        assertEquals(NativeWorkspaceLayout(true, standard, 2), layout(1400, available = false))
        assertEquals(NativeWorkspaceLayout(true, standard, 2), layout(1400, mode = standard))
        assertEquals(1, layout(1400, mode = NativeWorkspaceMode.Focus).partitions)
    }

    @Test
    fun activeConversationStartsWithListThenDetail() {
        val history = nativeChatInitialDestinationHistory("conversation-1")

        assertEquals(2, history.size)
        assertEquals(ListDetailPaneScaffoldRole.List, history[0].pane)
        assertNull(history[0].contentKey)
        assertEquals(ListDetailPaneScaffoldRole.Detail, history[1].pane)
        assertEquals("conversation-1", history[1].contentKey)
    }

    @Test
    fun blankConversationStartsOnListOnly() {
        val history = nativeChatInitialDestinationHistory("   ")

        assertEquals(1, history.size)
        assertEquals(ListDetailPaneScaffoldRole.List, history.single().pane)
        assertNull(history.single().contentKey)
    }
}
