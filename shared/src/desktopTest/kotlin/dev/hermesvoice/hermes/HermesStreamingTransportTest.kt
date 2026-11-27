package dev.hermesvoice.hermes

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class HermesStreamingTransportTest {
    @Test
    fun replySurvivesPauseLongerThanOkHttpReadTimeout() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.use {
                it.requestBody.readAllBytes()
                it.responseHeaders.set("Content-Type", "text/event-stream")
                it.sendResponseHeaders(200, 0)
                val body = it.responseBody
                body.write(": keepalive\n\n".encodeToByteArray())
                body.flush()
                Thread.sleep(1_500)
                body.write(
                    ("data: {\"choices\":[{\"delta\":{\"content\":\"pong\"}}]}\n\n" +
                        "data: [DONE]\n\n").encodeToByteArray(),
                )
            }
        }
        server.start()

        val factory = hermesApiFactory { configure ->
            HttpClient(OkHttp) {
                configure()
                engine { config { readTimeout(500, TimeUnit.MILLISECONDS) } }
            }
        }
        val api = factory(HermesEndpoint("http://127.0.0.1:${server.address.port}", null))
        try {
            val events = api.streamChat(
                listOf(ChatTurnMessage("user", "ping")),
                idleTimeout = 5.seconds,
            ).toList()
            assertEquals("pong", events.filterIsInstance<ChatTextDelta>().single().text)
            assertIs<ChatStreamDone>(events.last())
        } finally {
            api.close()
            server.stop(0)
        }
        Unit
    }
}
