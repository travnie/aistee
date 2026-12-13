package ais.tee.data.skills

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ActiveSkillPhoneHandoffTest {
    @Test
    fun dialerOpensWithTheReviewedNumber() {
        Robolectric.buildActivity(Activity::class.java).setup().use { activity ->
            val number = "+15550100123"
            val result = ActiveSkillToolPerformer.perform(activity.get(), ActiveSkillToolAction.OpenDialer(number))
            val intent = requireNotNull(shadowOf(activity.get()).nextStartedActivity)

            assertEquals(Intent.ACTION_DIAL, intent.action)
            assertEquals("tel", intent.data?.scheme)
            assertEquals(number, intent.data?.schemeSpecificPart)
            assertEquals("Opened the dialer.", result)
        }
    }

    @Test
    fun smsHandoffOpensAComposerWithTheExactDraft() {
        Robolectric.buildActivity(Activity::class.java).setup().use { activity ->
            val number = "+15550100123"
            val body = "A & B\nSecond line."
            val result = ActiveSkillToolPerformer.perform(activity.get(), ActiveSkillToolAction.SmsDraft(number, body))
            val intent = requireNotNull(shadowOf(activity.get()).nextStartedActivity)

            assertEquals(Intent.ACTION_SENDTO, intent.action)
            assertEquals("smsto", intent.data?.scheme)
            assertEquals(number, intent.data?.schemeSpecificPart)
            assertEquals(body, intent.getStringExtra("sms_body"))
            assertFalse(result.contains(number) || result.contains(body))
        }
    }

    @Test
    fun androidDenialAndMissingDialerHaveDifferentOutcomes() {
        val context = RuntimeEnvironment.getApplication()
        val blocked = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                throw SecurityException()
            }
        }
        val missing = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException()
            }
        }
        val dial = ActiveSkillToolAction.OpenDialer("+15550100123")
        assertEquals("Android blocked this handoff.", ActiveSkillToolPerformer.perform(blocked, dial))
        assertEquals("No dialer is available.", ActiveSkillToolPerformer.perform(missing, dial))
    }
}
