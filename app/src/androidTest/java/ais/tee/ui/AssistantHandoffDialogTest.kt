package ais.tee.ui

import ais.tee.data.model.WebAiService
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
    fun handsTheEditedTaskToAnAssistantOnlyOnTap() {
        val web = mutableListOf<Pair<WebAiService, String>>()
        val emails = mutableListOf<ActiveSkillToolAction.Email>()
        composeRule.setContent {
            AssistantHandoffDialog(
                initialText = "",
                initialAddress = "",
                webBlocker = { target, text -> AssistantHandoff.webBlocker(target, text, null, false) },
                onOpenWeb = { target, text -> web.add(target to text) },
                onEmailDot = { emails.add(it) },
                onCopy = {},
                onDismiss = {},
            )
        }

        composeRule.onNodeWithTag("handoff_web_muse").assertIsNotEnabled()
        composeRule.onNodeWithTag("handoff_task").performTextReplacement("Check the weather")
        composeRule.onNodeWithTag("handoff_dot").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("handoff_dot_address").performScrollTo().performTextInput("dot@example.com")
        assertEquals(emptyList<Pair<WebAiService, String>>(), web)

        composeRule.onNodeWithTag("handoff_web_dots").performScrollTo().assertIsEnabled().performClick()
        composeRule.onNodeWithTag("handoff_dot").performScrollTo().assertIsEnabled().performClick()

        assertEquals(listOf(WebAiService.DOTS to "Check the weather"), web)
        assertEquals(listOf("dot@example.com"), emails.single().to)
        assertEquals("Check the weather", emails.single().body)
    }
}
