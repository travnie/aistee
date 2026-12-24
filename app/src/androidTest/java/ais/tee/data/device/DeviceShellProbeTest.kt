package ais.tee.data.device

import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceShellProbeTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun echoUsesDifferentUidAndCannotReadAppPrivateCanary() = runBlocking {
        val canary = File(context.filesDir, DEVICE_SHELL_PROBE_CANARY).apply {
            writeText("private-canary")
        }
        try {
            assertTrue(canary.exists())
            val result = withTimeout(10_000) {
                DeviceShellProbeClient(context).run(DeviceShellProbeMode.ECHO)
            }

            assertNull(result.error)
            assertTrue(result.serviceUid != Process.myUid())
            assertTrue(result.servicePid != Process.myPid())
            assertTrue(result.exitCode == 0)
            assertEquals(DEVICE_SHELL_PROBE_TEXT, result.stdout.trim())
            assertEquals(canary.path, result.canaryPath)
            assertTrue(
                result.canaryStatus == DeviceShellProbeCanaryStatus.PERMISSION_DENIED ||
                    result.canaryStatus == DeviceShellProbeCanaryStatus.NOT_VISIBLE,
            )
            assertTrue(canary.exists())
            assertFalse(result.outputTruncated)
            assertFalse(result.timedOut)
            assertFalse(result.stopped)
        } finally {
            canary.delete()
        }
    }

    @Test
    fun stopDestroysFixedSleepProcess() = runBlocking {
        val handle = withTimeout(5_000) {
            DeviceShellProbeClient(context).start(DeviceShellProbeMode.SLEEP)
        }
        try {
            val started = withTimeout(5_000) { handle.started.await() }
            assertTrue(started.serviceUid != Process.myUid())

            handle.stop()
            val result = withTimeout(5_000) { handle.result.await() }

            assertNull(result.error)
            assertTrue(result.stopped)
            assertFalse(result.timedOut)
            assertEquals(started.servicePid, result.servicePid)
        } finally {
            handle.close()
        }
    }

    @Test
    fun rejectedClientCannotStopOwnerAndReceivesStartedFailure() = runBlocking {
        val owner = withTimeout(5_000) {
            DeviceShellProbeClient(context).start(DeviceShellProbeMode.SLEEP)
        }
        val other = try {
            withTimeout(5_000) {
                DeviceShellProbeClient(context).start(DeviceShellProbeMode.SLEEP)
            }
        } catch (error: Throwable) {
            owner.close()
            throw error
        }
        try {
            val started = withTimeout(5_000) { owner.started.await() }
            assertTrue(started.serviceUid != Process.myUid())

            other.stop()
            val rejected = withTimeout(5_000) { other.result.await() }
            assertTrue(rejected.error != null)
            val startedFailure = runCatching {
                withTimeout(5_000) { other.started.await() }
            }.exceptionOrNull()
            assertTrue(startedFailure is IOException)
            assertNull(withTimeoutOrNull(250) { owner.result.await() })
        } finally {
            other.close()
            owner.stop()
            withTimeoutOrNull(5_000) { owner.result.await() }
            owner.close()
        }
    }

    @Test
    fun closeStopsOwnedProbeWhileAnotherClientRemainsBound() = runBlocking {
        val owner = withTimeout(5_000) {
            DeviceShellProbeClient(context).start(DeviceShellProbeMode.SLEEP)
        }
        val other = try {
            withTimeout(5_000) {
                DeviceShellProbeClient(context).start(DeviceShellProbeMode.SLEEP)
            }
        } catch (error: Throwable) {
            owner.close()
            throw error
        }
        try {
            val started = withTimeout(5_000) { owner.started.await() }
            assertTrue(started.serviceUid != Process.myUid())

            owner.close()
            val result = withTimeout(5_000) { owner.result.await() }

            assertNull(result.error)
            assertTrue(result.stopped)
        } finally {
            other.close()
            owner.close()
        }
    }
}
