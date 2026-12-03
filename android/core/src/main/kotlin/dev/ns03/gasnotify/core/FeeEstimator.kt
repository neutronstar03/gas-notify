package dev.ns03.gasnotify.core

import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val HEX_QUANTITY = Regex("0x[0-9a-f]+", RegexOption.IGNORE_CASE)

internal fun JsonElement?.stringValue(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement?.hexQuantity(): BigInteger? =
    stringValue()?.takeIf(HEX_QUANTITY::matches)?.substring(2)?.toBigInteger(16)

object FeeEstimator {
    private val two = BigInteger.valueOf(2)
    private val eight = BigInteger.valueOf(8)
    private val eleven = BigInteger.valueOf(11)

    fun estimateFeeHistory(payload: JsonElement?): FeeEstimate {
        val raw = payload as? JsonObject ?: error("Invalid fee history")
        val history = raw["baseFeePerGas"] as? JsonArray
        check(history != null && history.size >= 2) { "Missing base fee history" }
        val fees = history.map { quantity(it) }
        val blocks = fees.size - 1
        val recent = fees.subList(maxOf(0, blocks - 5), blocks)
        val current = recent.last()
        val next = fees.last()
        check(next <= current + (current / eight).max(BigInteger.ONE)) { "Impossible next base fee" }

        // EMA with alpha 0.5. Round up at each step exactly as the widget does.
        val market = recent.reduce { average, fee -> ceilDiv(average + fee, two) }
        return FeeEstimate(
            feeWei = referenceFee(market, current, next),
            nextBaseFeeWei = next,
            blockNumber = quantity(raw["oldestBlock"]) + BigInteger.valueOf(blocks.toLong() - 1),
            historyBlocks = recent.size,
            provisional = false,
        )
    }

    fun estimateFromBlock(block: JsonElement?): FeeEstimate {
        val raw = block as? JsonObject ?: error("Invalid block")
        val current = quantity(raw["baseFeePerGas"])
        val used = quantity(raw["gasUsed"])
        val limit = quantity(raw["gasLimit"])
        val target = limit / two
        check(target.signum() > 0 && used <= limit) { "Invalid block gas utilization" }
        val change = current * (used - target).abs() / target / eight
        val next = if (used > target) current + change.max(BigInteger.ONE) else current - change
        return FeeEstimate(
            feeWei = referenceFee(current, current, next),
            nextBaseFeeWei = next,
            blockNumber = quantity(raw["number"]),
            historyBlocks = 0,
            provisional = true,
        )
    }

    private fun quantity(value: JsonElement?): BigInteger = value.hexQuantity() ?: error("Invalid hex quantity")

    private fun ceilDiv(value: BigInteger, divisor: BigInteger): BigInteger =
        (value + divisor - BigInteger.ONE) / divisor

    private fun referenceFee(market: BigInteger, current: BigInteger, next: BigInteger): BigInteger {
        val affordable = ceilDiv(market.min(current) * eleven, BigInteger.TEN)
        return affordable.max(next + BigInteger.ONE)
    }
}
