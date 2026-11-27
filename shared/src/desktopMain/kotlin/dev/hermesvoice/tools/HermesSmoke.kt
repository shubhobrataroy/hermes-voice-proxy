package dev.hermesvoice.tools

import dev.hermesvoice.hermes.ChatKeepAlive
import dev.hermesvoice.hermes.ChatReasoningDelta
import dev.hermesvoice.hermes.ChatStatus
import dev.hermesvoice.hermes.ChatStreamDone
import dev.hermesvoice.hermes.ChatStreamOpened
import dev.hermesvoice.hermes.ChatTextDelta
import dev.hermesvoice.hermes.ChatToolProgress
import dev.hermesvoice.hermes.ChatTurnMessage
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.hermesApiFactory
import dev.hermesvoice.hermes.normalizeServerUrl
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking

/**
 * Live smoke test: pass the server URL as the only argument.
 * Reads the API key from the HERMES_API_KEY environment variable (never printed).
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("usage: HermesSmoke <baseUrl>")
        exitProcess(64)
    }
    val base = normalizeServerUrl(args.first())
    if (base == null) {
        System.err.println("Unusable URL: ${args.first()}")
        exitProcess(64)
    }
    val key = System.getenv("HERMES_API_KEY")
    val api = hermesApiFactory { configure -> HttpClient(OkHttp, configure) }(
        HermesEndpoint(baseUrl = base, apiKey = key),
    )
    val start = TimeSource.Monotonic.markNow()

    fun t(): String {
        val ms = start.elapsedNow().inWholeMilliseconds
        val frac = (ms % 1000).toString().padStart(3, '0').take(2)
        return "[${ms / 1000}.${frac}s]"
    }

    fun q(s: String): String {
        val one = s.replace("\n", "\\n")
        return "\"${if (one.length > 120) one.take(120) + "..." else one}\""
    }

    var code = 0
    try {
        runBlocking {
            println("server: $base  key: ${if (key.isNullOrEmpty()) "(none)" else "(set)"}")
            api.health()
            println("${t()} health: ok")
            api.checkAuth()
            println("${t()} checkAuth: ok")
            val caps = api.capabilities()
            println(
                "${t()} capabilities: audio_api=${caps.audioApi} " +
                    "realtime_voice=${caps.realtimeVoice} chatStreaming=${caps.chatStreaming}",
            )
            api.streamChat(
                messages = listOf(ChatTurnMessage(role = "user", content = "Reply with exactly: pong")),
                idleTimeout = 5.minutes,
            ).collect { e ->
                when (e) {
                    is ChatStreamOpened -> println("${t()} ChatStreamOpened sessionId=${e.sessionId}")
                    is ChatTextDelta -> println("${t()} ChatTextDelta ${e.text.length} chars: ${q(e.text)}")
                    is ChatToolProgress -> println("${t()} ChatToolProgress ${e.toolName} ${e.status} ${e.preview ?: ""}")
                    is ChatReasoningDelta -> println("${t()} ChatReasoningDelta ${e.text.length} chars")
                    is ChatStatus -> println("${t()} ChatStatus ${e.kind} ${q(e.text)}")
                    ChatKeepAlive -> println("${t()} ChatKeepAlive")
                    is ChatStreamDone -> println("${t()} ChatStreamDone finishReason=${e.finishReason}")
                }
            }
        }
    } catch (e: HermesException) {
        println("${t()} FAILED: $e")
        code = 1
    } finally {
        api.close()
    }
    exitProcess(code)
}
