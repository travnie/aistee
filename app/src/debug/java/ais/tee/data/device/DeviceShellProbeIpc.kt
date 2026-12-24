package ais.tee.data.device

import android.os.Bundle

private const val KEY_SERVICE_UID = "serviceUid"
private const val KEY_SERVICE_PID = "servicePid"
private const val KEY_CHILD_PID = "childPid"
private const val KEY_EXIT_CODE = "exitCode"
private const val KEY_STDOUT = "stdout"
private const val KEY_STDERR = "stderr"
private const val KEY_OUTPUT_TRUNCATED = "outputTruncated"
private const val KEY_CANARY_PATH = "canaryPath"
private const val KEY_CANARY_READABLE = "canaryReadable"
private const val KEY_TIMED_OUT = "timedOut"
private const val KEY_STOPPED = "stopped"
private const val KEY_ERROR = "error"

internal fun DeviceShellProbeStarted.toBundle(): Bundle = Bundle().apply {
    putInt(KEY_SERVICE_UID, serviceUid)
    putInt(KEY_SERVICE_PID, servicePid)
    putInt(KEY_CHILD_PID, childPid)
}

internal fun deviceShellProbeStartedFrom(bundle: Bundle): DeviceShellProbeStarted? {
    if (!bundle.containsKey(KEY_SERVICE_UID) ||
        !bundle.containsKey(KEY_SERVICE_PID) ||
        !bundle.containsKey(KEY_CHILD_PID)
    ) {
        return null
    }
    return DeviceShellProbeStarted(
        serviceUid = bundle.getInt(KEY_SERVICE_UID),
        servicePid = bundle.getInt(KEY_SERVICE_PID),
        childPid = bundle.getInt(KEY_CHILD_PID),
    )
}

internal fun DeviceShellProbeResult.toBundle(): Bundle = Bundle().apply {
    putInt(KEY_SERVICE_UID, serviceUid)
    putInt(KEY_SERVICE_PID, servicePid)
    putInt(KEY_CHILD_PID, childPid)
    if (exitCode != null) putInt(KEY_EXIT_CODE, exitCode)
    putString(KEY_STDOUT, stdout)
    putString(KEY_STDERR, stderr)
    putBoolean(KEY_OUTPUT_TRUNCATED, outputTruncated)
    putString(KEY_CANARY_PATH, canaryPath)
    if (canaryReadable != null) putBoolean(KEY_CANARY_READABLE, canaryReadable)
    putBoolean(KEY_TIMED_OUT, timedOut)
    putBoolean(KEY_STOPPED, stopped)
    if (error != null) putString(KEY_ERROR, error)
}

internal fun deviceShellProbeResultFrom(bundle: Bundle): DeviceShellProbeResult? {
    if (!bundle.containsKey(KEY_SERVICE_UID) ||
        !bundle.containsKey(KEY_SERVICE_PID) ||
        !bundle.containsKey(KEY_CHILD_PID) ||
        !bundle.containsKey(KEY_STDOUT) ||
        !bundle.containsKey(KEY_STDERR) ||
        !bundle.containsKey(KEY_OUTPUT_TRUNCATED) ||
        !bundle.containsKey(KEY_CANARY_PATH) ||
        !bundle.containsKey(KEY_TIMED_OUT) ||
        !bundle.containsKey(KEY_STOPPED)
    ) {
        return null
    }
    val stdout = bundle.getString(KEY_STDOUT) ?: return null
    val stderr = bundle.getString(KEY_STDERR) ?: return null
    val canaryPath = bundle.getString(KEY_CANARY_PATH) ?: return null
    return DeviceShellProbeResult(
        serviceUid = bundle.getInt(KEY_SERVICE_UID),
        servicePid = bundle.getInt(KEY_SERVICE_PID),
        childPid = bundle.getInt(KEY_CHILD_PID),
        exitCode = if (bundle.containsKey(KEY_EXIT_CODE)) bundle.getInt(KEY_EXIT_CODE) else null,
        stdout = stdout,
        stderr = stderr,
        outputTruncated = bundle.getBoolean(KEY_OUTPUT_TRUNCATED),
        canaryPath = canaryPath,
        canaryReadable = if (bundle.containsKey(KEY_CANARY_READABLE)) {
            bundle.getBoolean(KEY_CANARY_READABLE)
        } else {
            null
        },
        timedOut = bundle.getBoolean(KEY_TIMED_OUT),
        stopped = bundle.getBoolean(KEY_STOPPED),
        error = bundle.getString(KEY_ERROR),
    )
}
