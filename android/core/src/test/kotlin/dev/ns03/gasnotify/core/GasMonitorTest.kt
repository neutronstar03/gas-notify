package dev.ns03.gasnotify.core

import java.io.File
import java.math.BigInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GasMonitorTest {
    private val config = RpcConfig.parse(File("../../config/rpc.json").readText())
    private val now = 1_794_835_200_000L
    private val http = OkHttpClient()

    @Test
    fun parallelBootstrapPublishesProvisionalAndRefinesIt() = runBlocking {
        val releaseOldBlock = CountDownLatch(1)
        val releaseHistory = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val method = Json.parseToJsonElement(request.body.clone().readUtf8())
                        .jsonObject.getValue("method").jsonPrimitive.content
                    return when {
                        method == "eth_feeHistory" -> {
                            if (!releaseHistory.await(10, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            rpcResponse("""{"oldestBlock":"0xa","baseFeePerGas":["0x3b9aca00","0x3b9aca00"]}""")
                        }
                        request.path == "/slow" -> {
                            if (!releaseOldBlock.await(10, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            rpcResponse(block("0x9"))
                        }
                        else -> rpcResponse(block("0xa"))
                    }
                }
            }
            server.start()
            val runtimeConfig = config.copy(
                wsProviders = emptyList(),
                httpProviders = listOf(
                    Provider("fast", server.url("/fast").toString()),
                    Provider("slow", server.url("/slow").toString()),
                ),
                httpPollIntervalMs = 20,
            )
            val monitor = GasMonitor(runtimeConfig, http) { now }
            monitor.start(this)
            try {
                val provisional = withTimeout(5_000) { monitor.state.first { it.estimate?.provisional == true } }
                assertEquals(BigInteger.TEN, provisional.latest?.blockNumber)
                assertEquals(ConnectionMode.HTTP, provisional.mode)
                assertEquals("HTTP via fast", provisional.status)
                assertEquals("1.1", provisional.forecastText())
                assertTrue(provisional.canCopy(now))

                val requests = List(3) { takeRequest(server) }
                assertEquals(setOf("/fast", "/slow"), requests.map { it.path }.toSet())
                val bodies = requests.map { Json.parseToJsonElement(it.body.readUtf8()).jsonObject }
                assertEquals(2, bodies.count { it["method"].stringValue() == "eth_getBlockByNumber" })
                val history = bodies.single { it["method"].stringValue() == "eth_feeHistory" }
                assertEquals(Json.parseToJsonElement("""["0x5","0xa",[]]"""), history["params"])

                releaseHistory.countDown()
                releaseOldBlock.countDown()
                val refined = withTimeout(5_000) { monitor.state.first { it.estimate?.provisional == false } }
                assertEquals(1, refined.estimate?.historyBlocks)
                assertEquals(provisional.forecastText(), refined.forecastText())
                takeRequest(server) // Polling starts after all bootstrap responses have been processed.
                assertEquals(listOf(BigInteger.TEN), monitor.state.value.recent.map { it.blockNumber })
            } finally {
                monitor.stop()
                releaseHistory.countDown()
                releaseOldBlock.countDown()
            }
        }
    }

    @Test
    fun websocketIgnoresOtherSubscriptionsAndFetchesAnIncompleteHead() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val payload = Json.parseToJsonElement(text).jsonObject
                    val id = payload.getValue("id")
                    when (payload["method"].stringValue()) {
                        "eth_subscribe" -> {
                            webSocket.send("""{"id":$id,"result":"ours"}""")
                            webSocket.send(notification("other", block("0xf")))
                            webSocket.send(notification("ours", """{"number":"0xb"}"""))
                        }
                        "eth_getBlockByNumber" -> {
                            val requested = payload["params"] == Json.parseToJsonElement("""["0xb",false]""")
                            val result = if (requested) block("0xb") else "null"
                            webSocket.send("""{"id":$id,"result":$result}""")
                        }
                    }
                }
            }))
            server.start()
            val monitor = GasMonitor(config.copy(
                wsProviders = listOf(Provider("socket", server.url("/ws").toString())),
                httpProviders = emptyList(),
            ), http) { now }
            monitor.start(this)
            try {
                val state = withTimeout(5_000) { monitor.state.first { it.mode == ConnectionMode.WS } }
                assertEquals("Live via socket", state.status)
                assertEquals(listOf(BigInteger.valueOf(11)), state.recent.map { it.blockNumber })
                assertEquals(true, state.estimate?.provisional)
            } finally {
                monitor.stop()
            }
        }
    }

    @Test
    fun invalidHeadDoesNotPreventTheSocketTimeout() = runBlocking {
        MockWebServer().use { server ->
            val closed = CompletableDeferred<Int>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val id = Json.parseToJsonElement(text).jsonObject.getValue("id")
                    webSocket.send("""{"id":$id,"result":"ours"}""")
                    val future = (now / 1000 + 16).toString(16)
                    val invalid = block("0xa").replace((now / 1000).toString(16), future)
                    webSocket.send(notification("ours", invalid))
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                    closed.complete(code)
                }
            }))
            server.start()
            val monitor = GasMonitor(config.copy(
                wsProviders = listOf(Provider("socket", server.url("/ws").toString())),
                httpProviders = emptyList(),
                wsNoHeadTimeoutMs = 1000,
            ), http) { now }
            monitor.start(this)
            try {
                withTimeout(5_000) {
                    monitor.state.first { it.status == "WS block skipped: Block ahead of local clock; check system time" }
                    val state = monitor.state.first { it.status == "WS silent via socket; reconnecting" }
                    assertEquals(ConnectionMode.DOWN, state.mode)
                    assertTrue(state.recent.isEmpty())
                    assertEquals(4000, closed.await())
                }
            } finally {
                monitor.stop()
            }
        }
    }

    @Test
    fun reducerKeepsFiftyBlocksAndProtectsTheCurrentFinalEstimate() {
        val state = (1L..51).fold(GasState()) { state, block ->
            state.withObservation(Observation(BigInteger.ONE, BigInteger.valueOf(block), now, now, "test", ConnectionMode.WS))
        }
        val latest = BigInteger.valueOf(51)
        val finalEstimate = FeeEstimate(BigInteger.ONE, BigInteger.ZERO, latest, 1, provisional = false)
        val refined = state.withEstimate(finalEstimate)
        assertEquals((51L downTo 2).map(BigInteger::valueOf), refined.recent.map { it.blockNumber })
        assertEquals(finalEstimate, refined.withEstimate(finalEstimate.copy(provisional = true)).estimate)
        assertEquals(finalEstimate, refined.withEstimate(finalEstimate.copy(blockNumber = latest - BigInteger.ONE)).estimate)
        assertEquals("0.001", refined.forecastText())
        assertTrue(refined.canCopy(now + 45_000))
        assertFalse(refined.canCopy(now + 45_001))
        assertNull(refined.withObservation(refined.latest!!.copy(blockNumber = latest + BigInteger.ONE)).estimate)
    }

    private fun block(number: String): String =
        """{"number":"$number","baseFeePerGas":"0x3b9aca00","timestamp":"0x${(now / 1000).toString(16)}","gasUsed":"0x32","gasLimit":"0x64"}"""

    private fun rpcResponse(result: String): MockResponse =
        MockResponse().setBody("""{"jsonrpc":"2.0","result":$result}""")

    private fun notification(subscription: String, result: String): String =
        """{"method":"eth_subscription","params":{"subscription":"$subscription","result":$result}}"""

    private suspend fun takeRequest(server: MockWebServer): RecordedRequest = withContext(Dispatchers.IO) {
        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull("Expected an RPC request", request)
        request!!
    }
}
