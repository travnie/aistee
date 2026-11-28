package ais.tee.data.security

import java.io.Closeable

/** SIWC adapter for the common loopback OAuth listener. */
internal class ChatGptPlanLoopback private constructor(private val listener: OAuthLoopback) : Closeable {
    val port: Int get() = listener.port

    sealed interface Outcome {
        class Received(val callbackUrl: String) : Outcome {
            override fun toString(): String = "Received(<redacted>)"
        }
        data object Denied : Outcome
        data object Failed : Outcome
        data object TimedOut : Outcome
    }

    fun await(pending: ChatGptPlanOAuth.Pending, timeoutMillis: Long): Outcome {
        val result = listener.await(ChatGptPlanOAuth.CALLBACK_PATH, timeoutMillis) { callbackUrl ->
            when (pending.peekCallback(callbackUrl)) {
                null -> null
                is ChatGptPlanOAuth.Callback.Code -> OAuthLoopback.Disposition.CODE
                ChatGptPlanOAuth.Callback.AccessDenied -> {
                    pending.acceptCallback(callbackUrl)
                    OAuthLoopback.Disposition.DENIED
                }
                ChatGptPlanOAuth.Callback.Invalid -> {
                    pending.acceptCallback(callbackUrl)
                    OAuthLoopback.Disposition.FAILED
                }
            }
        }
        return when (result) {
            is OAuthLoopback.Outcome.Received -> Outcome.Received(result.callbackUrl)
            OAuthLoopback.Outcome.Denied -> Outcome.Denied
            OAuthLoopback.Outcome.Failed -> Outcome.Failed
            OAuthLoopback.Outcome.TimedOut -> Outcome.TimedOut
        }
    }

    override fun close() = listener.close()

    companion object {
        fun open(): ChatGptPlanLoopback = ChatGptPlanLoopback(OAuthLoopback.open())
    }
}
