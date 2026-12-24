package ais.tee.data.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred

internal class DeviceShellProbeClient(context: Context) {
    private val appContext = context.applicationContext

    suspend fun run(mode: DeviceShellProbeMode): DeviceShellProbeResult {
        val handle = start(mode)
        try {
            return handle.result.await()
        } finally {
            handle.close()
        }
    }

    suspend fun start(mode: DeviceShellProbeMode): DeviceShellProbeHandle {
        val connected = CompletableDeferred<Messenger>()
        val started = CompletableDeferred<DeviceShellProbeStarted>()
        val result = CompletableDeferred<DeviceShellProbeResult>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(Messenger(service))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                val failure = IOException("Probe service disconnected")
                started.completeExceptionally(failure)
                result.completeExceptionally(failure)
            }

            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        }
        val bound = appContext.bindService(
            Intent(appContext, DeviceShellProbeService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        if (!bound) throw IOException("Probe service could not be bound")
        var delivered = false
        try {
            val service = connected.await()
            val replyTo = Messenger(Handler(Looper.getMainLooper()) { message ->
                when (message.what) {
                    MSG_DEVICE_SHELL_PROBE_STARTED -> completeStarted(started, Bundle(message.data))
                    MSG_DEVICE_SHELL_PROBE_RESULT -> completeResult(result, Bundle(message.data))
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
            service.send(
                Message.obtain(null, MSG_DEVICE_SHELL_PROBE_START, mode.ordinal, 0).apply {
                    this.replyTo = replyTo
                },
            )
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
        deferred: CompletableDeferred<DeviceShellProbeResult>,
        bundle: Bundle,
    ) {
        val parsed = runCatching { deviceShellProbeResultFrom(bundle) }.getOrNull()
        if (parsed != null) {
            deferred.complete(parsed)
        } else {
            deferred.completeExceptionally(IOException("Invalid probe result message"))
        }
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
        if (closed || result.isCompleted) return
        try {
            service.send(
                Message.obtain(null, MSG_DEVICE_SHELL_PROBE_STOP).apply {
                    this.replyTo = this@DeviceShellProbeHandle.replyTo
                },
            )
        } catch (failure: RemoteException) {
            result.completeExceptionally(failure)
        }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        context.unbindService(connection)
        if (!started.isCompleted) started.cancel()
        if (!result.isCompleted) result.cancel()
    }
}
