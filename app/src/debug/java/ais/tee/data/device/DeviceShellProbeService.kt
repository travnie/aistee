package ais.tee.data.device

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DeviceShellProbeService : Service() {
    private data class ActiveProbe(
        val replyTo: Messenger,
        val process: Process,
    )

    private val scope = MainScope()
    private val lock = Any()
    private var active: ActiveProbe? = null
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            MSG_DEVICE_SHELL_PROBE_START -> startProbe(message)
            MSG_DEVICE_SHELL_PROBE_STOP -> stopOwnedProbe(message.replyTo)
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        stopActive(sendResult = true)
        scope.cancel()
        super.onDestroy()
    }

    private fun startProbe(message: Message) {
        val replyTo = message.replyTo ?: return
        val mode = deviceShellProbeMode(message.arg1)
        if (mode == null) {
            sendResult(replyTo, errorResult("Invalid probe mode"))
            return
        }
        if (synchronized(lock) { active != null }) {
            sendResult(replyTo, errorResult("A probe is already active"))
            return
        }
        val process = try {
            ProcessBuilder(deviceShellProbeCommand(mode)).start()
        } catch (_: Exception) {
            sendResult(replyTo, errorResult("Probe process could not start"))
            return
        }
        val probe = ActiveProbe(replyTo, process)
        val registered = synchronized(lock) {
            if (active == null) {
                active = probe
                true
            } else {
                false
            }
        }
        if (!registered) {
            process.destroyForcibly()
            sendResult(replyTo, errorResult("A probe is already active"))
            return
        }
        val started = DeviceShellProbeStarted(
            serviceUid = android.os.Process.myUid(),
            servicePid = android.os.Process.myPid(),
        )
        val sent = send(
            replyTo,
            Message.obtain(null, MSG_DEVICE_SHELL_PROBE_STARTED).apply { data = started.toBundle() },
        )
        if (!sent) {
            stopActive(sendResult = false)
            return
        }
        scope.launch(Dispatchers.IO) {
            val result = try {
                runProbe(process)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errorResult("Probe execution failed")
            }
            complete(probe, result)
        }
    }

    private fun runProbe(process: Process): DeviceShellProbeResult {
        val finished = process.waitFor(DEVICE_SHELL_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val timedOut = !finished
        if (timedOut) {
            process.destroyForcibly()
            process.waitFor(1, TimeUnit.SECONDS)
        }
        val stdout = if (process.isAlive) {
            DeviceShellProbeOutput("", false)
        } else {
            readDeviceShellProbeOutput(process.inputStream)
        }
        val stderr = if (process.isAlive) {
            DeviceShellProbeOutput("", false)
        } else {
            readDeviceShellProbeOutput(process.errorStream)
        }
        val canary = File(filesDir, DEVICE_SHELL_PROBE_CANARY)
        return DeviceShellProbeResult(
            serviceUid = android.os.Process.myUid(),
            servicePid = android.os.Process.myPid(),
            exitCode = if (process.isAlive) null else runCatching { process.exitValue() }.getOrNull(),
            stdout = stdout.text,
            stderr = stderr.text,
            outputTruncated = stdout.truncated || stderr.truncated,
            canaryPath = canary.path,
            canaryStatus = deviceShellProbeCanaryStatus(canary),
            timedOut = timedOut,
            stopped = false,
            error = if (timedOut) "Probe timed out" else null,
        )
    }

    private fun complete(probe: ActiveProbe, result: DeviceShellProbeResult) {
        val shouldSend = synchronized(lock) {
            if (active === probe) {
                active = null
                true
            } else {
                false
            }
        }
        if (shouldSend) sendResult(probe.replyTo, result)
    }

    private fun stopOwnedProbe(requester: Messenger?) {
        if (requester == null) return
        val probe = synchronized(lock) { active } ?: return
        if (probe.replyTo.binder != requester.binder) {
            sendResult(requester, errorResult("Only the probe owner can stop this probe"))
            return
        }
        stopActive(sendResult = true, expected = probe)
    }

    private fun stopActive(sendResult: Boolean, expected: ActiveProbe? = null) {
        val probe = synchronized(lock) {
            val current = active
            if (current != null && (expected == null || current === expected)) {
                active = null
                current
            } else {
                null
            }
        } ?: return
        probe.process.destroyForcibly()
        val stopped = if (sendResult) probe.process.waitFor(1, TimeUnit.SECONDS) else false
        if (sendResult) {
            sendResult(
                probe.replyTo,
                DeviceShellProbeResult(
                    serviceUid = android.os.Process.myUid(),
                    servicePid = android.os.Process.myPid(),
                    exitCode = if (probe.process.isAlive) {
                        null
                    } else {
                        runCatching { probe.process.exitValue() }.getOrNull()
                    },
                    stdout = "",
                    stderr = "",
                    outputTruncated = false,
                    canaryPath = File(filesDir, DEVICE_SHELL_PROBE_CANARY).path,
                    canaryStatus = DeviceShellProbeCanaryStatus.NOT_CHECKED,
                    timedOut = false,
                    stopped = stopped,
                    error = if (stopped) null else "Probe did not stop",
                ),
            )
        }
    }

    private fun errorResult(message: String): DeviceShellProbeResult =
        DeviceShellProbeResult(
            serviceUid = android.os.Process.myUid(),
            servicePid = android.os.Process.myPid(),
            exitCode = null,
            stdout = "",
            stderr = "",
            outputTruncated = false,
            canaryPath = File(filesDir, DEVICE_SHELL_PROBE_CANARY).path,
            canaryStatus = DeviceShellProbeCanaryStatus.NOT_CHECKED,
            timedOut = false,
            stopped = false,
            error = message,
        )

    private fun sendResult(replyTo: Messenger, result: DeviceShellProbeResult) {
        send(
            replyTo,
            Message.obtain(null, MSG_DEVICE_SHELL_PROBE_RESULT).apply { data = result.toBundle() },
        )
    }

    private fun send(replyTo: Messenger, message: Message): Boolean = try {
        replyTo.send(message)
        true
    } catch (_: RemoteException) {
        false
    }
}
