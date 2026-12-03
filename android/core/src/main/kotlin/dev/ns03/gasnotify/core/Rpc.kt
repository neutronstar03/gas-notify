package dev.ns03.gasnotify.core

import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

object Rpc {
    private val jsonMediaType = "application/json".toMediaType()
    private val millisPerSecond = BigInteger.valueOf(1000)
    private val maxSafeInteger = BigInteger.valueOf(9_007_199_254_740_991L)

    suspend fun requestHttp(
        http: OkHttpClient,
        url: String,
        method: String,
        params: JsonArray,
        timeoutMs: Long,
        id: Long = System.currentTimeMillis(),
    ): JsonElement? {
        val request = Request.Builder()
            .url(url)
            .post(requestBody(id, method, params).toRequestBody(jsonMediaType))
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code} ${it.message}".trimEnd())
                            val payload = Json.parseToJsonElement(it.body.string()) as? JsonObject
                                ?: error("Invalid JSON-RPC response")
                            readResult(payload)
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    fun toObservation(
        block: JsonElement?,
        provider: Provider,
        mode: ConnectionMode,
        nowMs: Long = System.currentTimeMillis(),
    ): Observation {
        check(block is JsonObject || block is JsonArray) { "No block data" }
        val raw = block as? JsonObject
        val baseFee = raw?.get("baseFeePerGas")
        val number = raw?.get("number")
        check(baseFee.isTruthy() && number.isTruthy()) { "Missing base fee" }

        val baseFeeWei = baseFee.hexQuantity()
        val blockNumber = number.hexQuantity()
        val timestamp = raw?.get("timestamp").hexQuantity()
        check(baseFeeWei != null && blockNumber != null && timestamp != null) { "Invalid block quantities" }
        val timestampMs = timestamp * millisPerSecond
        check(timestampMs <= maxSafeInteger) { "Invalid block timestamp" }
        val time = timestampMs.toLong()
        check(time <= nowMs + 15_000) { "Block ahead of local clock; check system time" }

        return Observation(baseFeeWei, blockNumber, time, nowMs, provider.name, mode)
    }

    internal fun requestBody(id: Long, method: String, params: JsonArray): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        put("params", params)
    }.toString()

    internal fun readResult(payload: JsonObject): JsonElement? {
        val error = payload["error"]
        if (error.isTruthy()) {
            val message = (error as? JsonObject)?.get("message").stringValue()
            throw IOException(message ?: "JSON-RPC error")
        }
        return payload["result"]
    }
}

// JavaScript truthiness matters for the widget's missing-field checks.
internal fun JsonElement?.isTruthy(): Boolean = when {
    this == null || this == JsonNull -> false
    this is JsonPrimitive && isString -> content.isNotEmpty()
    this is JsonPrimitive && booleanOrNull == false -> false
    this is JsonPrimitive && doubleOrNull == 0.0 -> false
    else -> true
}
