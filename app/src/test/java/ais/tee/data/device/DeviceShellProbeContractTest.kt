package ais.tee.data.device

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceShellProbeContractTest {
    @Test
    fun fixedCommandsUseClosedArgumentArrays() {
        assertEquals(
            listOf("/system/bin/echo", DEVICE_SHELL_PROBE_TEXT),
            deviceShellProbeCommand(DeviceShellProbeMode.ECHO),
        )
        assertEquals(
            listOf("/system/bin/sleep", "30"),
            deviceShellProbeCommand(DeviceShellProbeMode.SLEEP),
        )
    }

    @Test
    fun invalidModeOrdinalsAreRejected() {
        assertNull(deviceShellProbeMode(-1))
        assertNull(deviceShellProbeMode(DeviceShellProbeMode.entries.size))
    }

    @Test
    fun oversizedOutputIsCappedAndMarked() {
        val output = readDeviceShellProbeOutput(
            ByteArrayInputStream(ByteArray(8_192) { 'a'.code.toByte() }),
            maxBytes = 1_024,
        )

        assertEquals(1_024, output.text.length)
        assertTrue(output.truncated)
    }

    @Test
    fun shortOutputIsNotTruncated() {
        val output = readDeviceShellProbeOutput(
            ByteArrayInputStream(DEVICE_SHELL_PROBE_TEXT.toByteArray()),
            maxBytes = 1_024,
        )

        assertEquals(DEVICE_SHELL_PROBE_TEXT, output.text)
        assertFalse(output.truncated)
    }

    @Test
    fun permissionFailuresAreExplicitlyDenied() {
        assertTrue(deviceShellProbeCanaryFailure(SecurityException()) == false)
        assertTrue(deviceShellProbeCanaryFailure(FileNotFoundException("EACCES")) == false)
        assertTrue(deviceShellProbeCanaryFailure(FileNotFoundException("EPERM")) == false)
        assertTrue(
            deviceShellProbeCanaryFailure(FileNotFoundException("Permission denied")) == false,
        )
    }

    @Test
    fun otherCanaryFailuresAreInconclusive() {
        assertNull(deviceShellProbeCanaryFailure(FileNotFoundException("ENOENT")))
        assertNull(deviceShellProbeCanaryFailure(IOException("I/O failure")))
    }

    @Test
    fun readableCanaryReturnsTrue() {
        val file = File.createTempFile("aistee-probe", ".txt")
        try {
            file.writeText("canary")
            assertTrue(deviceShellProbeCanaryReadable(file) == true)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingCanaryIsInconclusive() {
        val file = File.createTempFile("aistee-probe", ".txt")
        val missing = File(file.parentFile, file.name)
        assertTrue(file.delete())

        assertNull(deviceShellProbeCanaryReadable(missing))
    }
}
