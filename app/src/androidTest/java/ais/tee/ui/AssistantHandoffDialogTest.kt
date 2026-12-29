package ais.tee.ui

import ais.tee.data.skills.ActiveSkillToolAction
import ais.tee.ui.screens.AssistantHandoff
import ais.tee.ui.screens.AssistantHandoffDialog
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantHandoffDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun handsTheEditedTaskToMuseOrTheDotOnlyOnTap() {
        val muse = mutableListOf<String>()
        val emails = mutableListOf<ActiveSkillToolAction.Email>()
        composeRule.setContent {
            AssistantHandoffDialog(
                initialText = "",
                initialAddress = "",
                museBlocker = { AssistantHandoff.museBlocker(it, null, false) },
                onOpenMuse = { muse.add(it) },
                onEmailDot = { emails.add(it) },
                onCopy = {},
                onDismiss = {},
            )
        }

        composeRule.onNodeWithTag("handoff_muse").assertIsNotEnabled()
        composeRule.onNodeWithTag("handoff_task").performTextReplacement("Check the weather")
        composeRule.onNodeWithTag("handoff_dot").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("handoff_dot_address").performScrollTo().performTextInput("dot@example.com")
        assertEquals(emptyList<String>(), muse)

        composeRule.onNodeWithTag("handoff_muse").performScrollTo().assertIsEnabled().performClick()
        composeRule.onNodeWithTag("handoff_dot").performScrollTo().assertIsEnabled().performClick()

        assertEquals(listOf("Check the weather"), muse)
        assertEquals(listOf("dot@example.com"), emails.single().to)
        assertEquals("Check the weather", emails.single().body)
    }
}
