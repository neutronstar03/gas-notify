package dev.ns03.gasnotify.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal class WsRpcClient(
    http: OkHttpClient,
    url: String,
    private val timeoutMs: Long,
) : WebSocketListener() {
    private val opened = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<IOException>()
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val heads = Channel<JsonObject>(Channel.UNLIMITED)
    private val socket = http.newWebSocket(Request.Builder().url(url).build(), this)

    suspend fun awaitOpen() {
        withTimeoutOrNull(timeoutMs) {
            select<Unit> {
                closed.onAwait { throw it }
                opened.onAwait { it }
            }
        } ?: throw IOException("WebSocket open timeout")
    }

    suspend fun subscribeNewHeads(): JsonElement =
        request("eth_subscribe", JsonArray(listOf(JsonPrimitive("newHeads"))))
            ?: throw IOException("Missing WebSocket subscription ID")

    fun newHeads(subscriptionId: JsonElement): Flow<JsonObject> = heads.receiveAsFlow().mapNotNull { params ->
        if (params["subscription"] == subscriptionId) params["result"] as? JsonObject else null
    }

    suspend fun blockForHead(head: JsonObject): JsonElement? {
        val number = head["number"] ?: return null
        if (HEAD_FIELDS.all { head[it].isTruthy() }) return head
        return request("eth_getBlockByNumber", JsonArray(listOf(number, JsonPrimitive(false))))
    }

    // Only an accepted head resets the watchdog, even if the socket is busy with other messages.
    suspend fun awaitHeadOrClose(acceptedHeads: Channel<Unit>, noHeadTimeoutMs: Long): Boolean? =
        withTimeoutOrNull(noHeadTimeoutMs) {
            select {
                closed.onAwait { false }
                acceptedHeads.onReceive { true }
            }
        }

    fun close(silent: Boolean = false) {
        if (silent && opened.isCompleted) {
            if (!socket.close(4000, "No new heads")) socket.cancel()
        } else {
            socket.cancel()
        }
        finish(IOException("WebSocket closed"))
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opened.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val payload = try {
            Json.parseToJsonElement(text) as? JsonObject ?: return
        } catch (_: SerializationException) {
            return
        }

        val id = payload["id"]
        if (id != null) {
            val requestId = (id as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            if (requestId != null) pending[requestId]?.complete(payload)
        } else if (payload["method"].stringValue() == "eth_subscription") {
            val params = payload["params"] as? JsonObject ?: return
            val result = params["result"] as? JsonObject ?: return
            if (result["number"].isTruthy()) heads.trySend(params)
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        // A peer may send an empty close frame that OkHttp reports as the reserved code 1005.
        webSocket.close(if (code == 1005) 1000 else code, reason)
        finish(peerClosed(code, reason))
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        finish(peerClosed(code, reason))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        finish(IOException("WebSocket connection failed", t))
    }

    private suspend fun request(method: String, params: JsonArray): JsonElement? {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JsonObject>()
        pending[id] = reply
        try {
            if (!socket.send(Rpc.requestBody(id, method, params))) {
                throw IOException("WebSocket is not open for $method")
            }
            val payload = withTimeoutOrNull(timeoutMs) {
                select<JsonObject> {
                    reply.onAwait { it }
                    closed.onAwait { throw it }
                }
            } ?: throw IOException("WebSocket RPC timeout for $method")
            return Rpc.readResult(payload)
        } finally {
            pending.remove(id)
        }
    }

    private fun peerClosed(code: Int, reason: String): IOException =
        if (opened.isCompleted) IOException("WebSocket closed $code $reason".trimEnd())
        else IOException("WebSocket closed before opening")

    private fun finish(error: IOException) {
        closed.complete(error)
        heads.close()
    }

    private companion object {
        val HEAD_FIELDS = listOf("baseFeePerGas", "timestamp", "gasUsed", "gasLimit")
    }
}
