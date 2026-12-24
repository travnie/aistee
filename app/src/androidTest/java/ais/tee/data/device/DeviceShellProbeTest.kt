package ais.tee.data.device

import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
            val result = withTimeout(10_000) {
                DeviceShellProbeClient(context).run(DeviceShellProbeMode.ECHO)
            }

            assertNull(result.error)
            assertTrue(result.serviceUid != Process.myUid())
            assertTrue(result.servicePid != Process.myPid())
            assertTrue(result.childPid > 0)
            assertTrue(result.exitCode == 0)
            assertEquals(DEVICE_SHELL_PROBE_TEXT, result.stdout.trim())
            assertEquals(canary.path, result.canaryPath)
            assertTrue(result.canaryReadable == false)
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
            assertTrue(started.childPid > 0)

            handle.stop()
            val result = withTimeout(5_000) { handle.result.await() }

            assertNull(result.error)
            assertTrue(result.stopped)
            assertFalse(result.timedOut)
            assertEquals(started.childPid, result.childPid)
        } finally {
            handle.close()
        }
    }
}
