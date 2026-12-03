package dev.ns03.gasnotify.core

import java.math.BigInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

data class Provider(val name: String, val url: String)

data class RpcConfig(
    val staleAfterMs: Long,
    val wsProviders: List<Provider>,
    val httpProviders: List<Provider>,
    val timeoutMs: Long,
    val wsNoHeadTimeoutMs: Long,
    val httpPollIntervalMs: Long,
    val reconnectBaseDelayMs: Long,
    val reconnectMaxDelayMs: Long,
) {
    companion object {
        fun parse(json: String): RpcConfig {
            val root = Json.parseToJsonElement(json).jsonObject
            fun duration(key: String) = root.getValue(key).jsonPrimitive.long
            fun providers(key: String) = root.getValue(key).jsonArray.map {
                val entry = it.jsonObject
                Provider(entry.requiredString("name"), entry.requiredString("url"))
            }
            return RpcConfig(
                staleAfterMs = duration("staleAfterMs"),
                wsProviders = providers("wsProviders"),
                httpProviders = providers("httpProviders"),
                timeoutMs = duration("timeoutMs"),
                wsNoHeadTimeoutMs = duration("wsNoHeadTimeoutMs"),
                httpPollIntervalMs = duration("httpPollIntervalMs"),
                reconnectBaseDelayMs = duration("reconnectBaseDelayMs"),
                reconnectMaxDelayMs = duration("reconnectMaxDelayMs"),
            )
        }

        private fun JsonObject.requiredString(key: String) =
            requireNotNull(getValue(key).stringValue()) { "Invalid provider ${key}" }
    }
}

enum class ConnectionMode { WS, HTTP, DOWN }

data class Observation(
    val baseFeeWei: BigInteger,
    val blockNumber: BigInteger,
    val timestampMs: Long,
    val receivedAtMs: Long,
    val providerName: String,
    val mode: ConnectionMode,
)

data class FeeEstimate(
    val feeWei: BigInteger,
    val nextBaseFeeWei: BigInteger,
    val blockNumber: BigInteger,
    val historyBlocks: Int,
    val provisional: Boolean,
)

data class GasState(
    val recent: List<Observation> = emptyList(),
    val estimate: FeeEstimate? = null,
    val status: String = "Connecting…",
    val mode: ConnectionMode = ConnectionMode.DOWN,
) {
    val latest: Observation?
        get() = recent.firstOrNull()

    fun isStale(nowMs: Long): Boolean =
        latest?.let { nowMs - it.timestampMs > 45_000 } ?: false

    fun canCopy(nowMs: Long): Boolean = matchingEstimate() != null && !isStale(nowMs)

    fun forecastText(): String? =
        matchingEstimate()?.let { Format.formatWeiGwei(it.feeWei, roundUp = true) }

    internal fun withObservation(observation: Observation): GasState = copy(
        recent = (listOf(observation) + recent.filter { it.blockNumber != observation.blockNumber }).take(50),
        estimate = estimate?.takeIf { it.blockNumber == observation.blockNumber },
    )

    internal fun withEstimate(candidate: FeeEstimate): GasState {
        if (candidate.blockNumber != latest?.blockNumber) return this
        if (candidate.provisional && matchingEstimate()?.provisional == false) return this
        return copy(estimate = candidate)
    }

    private fun matchingEstimate(): FeeEstimate? =
        estimate?.takeIf { it.blockNumber == latest?.blockNumber }
}
