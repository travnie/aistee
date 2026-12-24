package ais.tee.data.device

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

internal const val DEVICE_SHELL_PROBE_CANARY = "device-shell-probe-canary.txt"
internal const val DEVICE_SHELL_PROBE_TEXT = "aistee-isolated-probe"
internal const val DEVICE_SHELL_PROBE_MAX_OUTPUT_BYTES = 4_096
internal const val DEVICE_SHELL_PROBE_TIMEOUT_MS = 5_000L

internal const val MSG_DEVICE_SHELL_PROBE_START = 1
internal const val MSG_DEVICE_SHELL_PROBE_STARTED = 2
internal const val MSG_DEVICE_SHELL_PROBE_RESULT = 3
internal const val MSG_DEVICE_SHELL_PROBE_STOP = 4

internal enum class DeviceShellProbeMode {
    ECHO,
    SLEEP,
}

internal data class DeviceShellProbeStarted(
    val serviceUid: Int,
    val servicePid: Int,
)

internal data class DeviceShellProbeResult(
    val serviceUid: Int,
    val servicePid: Int,
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val outputTruncated: Boolean,
    val canaryPath: String,
    val canaryReadable: Boolean?,
    val timedOut: Boolean,
    val stopped: Boolean,
    val error: String?,
)

internal data class DeviceShellProbeOutput(
    val text: String,
    val truncated: Boolean,
)

internal fun deviceShellProbeCommand(mode: DeviceShellProbeMode): List<String> = when (mode) {
    DeviceShellProbeMode.ECHO -> listOf("/system/bin/echo", DEVICE_SHELL_PROBE_TEXT)
    DeviceShellProbeMode.SLEEP -> listOf("/system/bin/sleep", "30")
}

internal fun deviceShellProbeMode(ordinal: Int): DeviceShellProbeMode? =
    DeviceShellProbeMode.entries.getOrNull(ordinal)

internal fun readDeviceShellProbeOutput(
    input: InputStream,
    maxBytes: Int = DEVICE_SHELL_PROBE_MAX_OUTPUT_BYTES,
): DeviceShellProbeOutput {
    require(maxBytes > 0)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(1_024)
    var total = 0
    while (total <= maxBytes) {
        val requested = minOf(buffer.size, maxBytes + 1 - total)
        val count = input.read(buffer, 0, requested)
        if (count < 0) break
        if (count == 0) continue
        output.write(buffer, 0, count)
        total += count
    }
    val bytes = output.toByteArray()
    val retained = minOf(maxBytes, bytes.size)
    return DeviceShellProbeOutput(
        text = String(bytes, 0, retained, Charsets.UTF_8),
        truncated = bytes.size > maxBytes,
    )
}

internal fun deviceShellProbeCanaryReadable(file: File): Boolean? = try {
    file.inputStream().use { input -> input.read() }
    true
} catch (error: Exception) {
    deviceShellProbeCanaryFailure(error)
}

internal fun deviceShellProbeCanaryFailure(error: Exception): Boolean? = when (error) {
    is SecurityException -> false
    is FileNotFoundException -> {
        val message = error.message.orEmpty()
        if (message.contains("EACCES", ignoreCase = true) ||
            message.contains("EPERM", ignoreCase = true) ||
            message.contains("permission denied", ignoreCase = true)
        ) {
            false
        } else {
            null
        }
    }
    else -> null
}
