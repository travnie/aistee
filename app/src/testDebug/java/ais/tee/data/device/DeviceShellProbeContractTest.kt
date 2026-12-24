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
        assertEquals(
            DeviceShellProbeCanaryStatus.PERMISSION_DENIED,
            deviceShellProbeCanaryFailure(SecurityException()),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.PERMISSION_DENIED,
            deviceShellProbeCanaryFailure(FileNotFoundException("EACCES")),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.PERMISSION_DENIED,
            deviceShellProbeCanaryFailure(FileNotFoundException("EPERM")),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.PERMISSION_DENIED,
            deviceShellProbeCanaryFailure(FileNotFoundException("Permission denied")),
        )
    }

    @Test
    fun missingCanaryIsNotVisible() {
        assertEquals(
            DeviceShellProbeCanaryStatus.NOT_VISIBLE,
            deviceShellProbeCanaryFailure(FileNotFoundException("ENOENT")),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.NOT_VISIBLE,
            deviceShellProbeCanaryFailure(FileNotFoundException("No such file or directory")),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.NOT_VISIBLE,
            deviceShellProbeCanaryFailure(
                FileNotFoundException("The system cannot find the file specified"),
            ),
        )
        assertEquals(
            DeviceShellProbeCanaryStatus.NOT_VISIBLE,
            deviceShellProbeCanaryFailure(
                FileNotFoundException("The system cannot find the path specified"),
            ),
        )
    }

    @Test
    fun otherCanaryFailuresAreInconclusive() {
        assertEquals(
            DeviceShellProbeCanaryStatus.INCONCLUSIVE,
            deviceShellProbeCanaryFailure(IOException("I/O failure")),
        )
    }

    @Test
    fun readableCanaryReturnsReadable() {
        val file = File.createTempFile("aistee-probe", ".txt")
        try {
            file.writeText("canary")
            assertEquals(DeviceShellProbeCanaryStatus.READABLE, deviceShellProbeCanaryStatus(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingCanaryReturnsNotVisible() {
        val file = File.createTempFile("aistee-probe", ".txt")
        val missing = File(file.parentFile, file.name)
        assertTrue(file.delete())

        assertEquals(DeviceShellProbeCanaryStatus.NOT_VISIBLE, deviceShellProbeCanaryStatus(missing))
    }

    @Test
    fun directoryCanaryIsInconclusive() {
        val directory = File.createTempFile("aistee-probe", ".txt").apply {
            delete()
            mkdir()
        }
        try {
            assertEquals(
                DeviceShellProbeCanaryStatus.INCONCLUSIVE,
                deviceShellProbeCanaryStatus(directory),
            )
        } finally {
            directory.delete()
        }
    }
}
