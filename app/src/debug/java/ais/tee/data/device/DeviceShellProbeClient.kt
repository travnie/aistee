package ais.tee.data.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import androidx.annotation.RequiresApi
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

internal class DeviceShellProbeClient(
    context: Context,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private val appContext = context.applicationContext

    init {
        require(timeoutMs > 0)
    }

    suspend fun run(mode: DeviceShellProbeMode): DeviceShellProbeResult {
        val handle = start(mode)
        try {
            return withTimeout(timeoutMs) { handle.result.await() }
        } finally {
            handle.close()
        }
    }

    suspend fun start(mode: DeviceShellProbeMode): DeviceShellProbeHandle {
        val connected = CompletableDeferred<Messenger>()
        val started = CompletableDeferred<DeviceShellProbeStarted>()
        val result = CompletableDeferred<DeviceShellProbeResult>()
        fun failConnection(failure: IOException) {
            connected.completeExceptionally(failure)
            started.completeExceptionally(failure)
            result.completeExceptionally(failure)
        }
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(Messenger(service))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                failConnection(IOException("Probe service disconnected"))
            }

            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)

            @RequiresApi(Build.VERSION_CODES.P)
            override fun onNullBinding(name: ComponentName) {
                failConnection(IOException("Probe service returned a null binding"))
            }
        }
        val bound = appContext.bindService(
            Intent(appContext, DeviceShellProbeService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        if (!bound) throw IOException("Probe service could not be bound")
        var delivered = false
        try {
            val service = withTimeout(timeoutMs) { connected.await() }
            val replyTo = Messenger(Handler(Looper.getMainLooper()) { message ->
                when (message.what) {
                    MSG_DEVICE_SHELL_PROBE_STARTED -> completeStarted(started, Bundle(message.data))
                    MSG_DEVICE_SHELL_PROBE_RESULT -> completeResult(started, result, Bundle(message.data))
                }
                true
            })
            val handle = DeviceShellProbeHandle(
                context = appContext,
                connection = connection,
                service = service,
                replyTo = replyTo,
                started = started,
                result = result,
            )
            try {
                service.send(
                    Message.obtain(null, MSG_DEVICE_SHELL_PROBE_START, mode.ordinal, 0).apply {
                        this.replyTo = replyTo
                    },
                )
            } catch (failure: RemoteException) {
                throw IOException("Probe start could not be sent", failure)
            }
            delivered = true
            return handle
        } finally {
            if (!delivered) appContext.unbindService(connection)
        }
    }

    private fun completeStarted(
        deferred: CompletableDeferred<DeviceShellProbeStarted>,
        bundle: Bundle,
    ) {
        val parsed = runCatching { deviceShellProbeStartedFrom(bundle) }.getOrNull()
        if (parsed != null) {
            deferred.complete(parsed)
        } else {
            deferred.completeExceptionally(IOException("Invalid probe started message"))
        }
    }

    private fun completeResult(
        started: CompletableDeferred<DeviceShellProbeStarted>,
        result: CompletableDeferred<DeviceShellProbeResult>,
        bundle: Bundle,
    ) {
        val parsed = runCatching { deviceShellProbeResultFrom(bundle) }.getOrNull()
        if (parsed == null) {
            val failure = IOException("Invalid probe result message")
            started.completeExceptionally(failure)
            result.completeExceptionally(failure)
            return
        }
        if (!started.isCompleted) {
            started.completeExceptionally(
                IOException(parsed.error ?: "Probe result arrived before startup"),
            )
        }
        result.complete(parsed)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
    }
}

internal class DeviceShellProbeHandle(
    private val context: Context,
    private val connection: ServiceConnection,
    private val service: Messenger,
    private val replyTo: Messenger,
    val started: CompletableDeferred<DeviceShellProbeStarted>,
    val result: CompletableDeferred<DeviceShellProbeResult>,
) {
    private var closed = false

    @Synchronized
    fun stop() {
        if (closed) return
        sendStop()
    }

    @Synchronized
    fun close() {
        if (closed) return
        sendStop()
        closed = true
        context.unbindService(connection)
        if (!started.isCompleted) started.cancel()
    }

    private fun sendStop() {
        try {
            service.send(
                Message.obtain(null, MSG_DEVICE_SHELL_PROBE_STOP).apply {
                    this.replyTo = this@DeviceShellProbeHandle.replyTo
                },
            )
        } catch (failure: RemoteException) {
            result.completeExceptionally(IOException("Probe stop could not be sent", failure))
        }
    }
}
