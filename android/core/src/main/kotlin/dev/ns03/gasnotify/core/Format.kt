package dev.ns03.gasnotify.core

import java.math.BigInteger

object Format {
    private val weiPerGwei = BigInteger.valueOf(1_000_000_000)
    private val unit = BigInteger.valueOf(1_000_000)
    private val halfUnit = BigInteger.valueOf(500_000)

    fun formatWeiGwei(value: BigInteger, roundUp: Boolean = false): String {
        require(value.signum() >= 0) { "Fee must be non-negative" }
        if (!roundUp && value.signum() > 0 && value < unit) return "<0.001"
        val offset = if (roundUp) unit - BigInteger.ONE else halfUnit
        val rounded = (value + offset) / unit * unit
        val (whole, remainder) = rounded.divideAndRemainder(weiPerGwei)
        val fraction = remainder.toString().padStart(9, '0').trimEnd('0')
        return if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
    }

    fun formatAge(timestampMs: Long, nowMs: Long): String {
        val seconds = ((nowMs - timestampMs) / 1000).coerceAtLeast(0)
        return when {
            seconds < 100 -> seconds.toString().padStart(2, '0') + "s"
            seconds < 3600 -> "${seconds / 60}m"
            else -> "${seconds / 3600}h"
        }
    }
}
