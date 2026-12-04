package dev.ns03.gasnotify.core

import java.math.BigInteger

/**
 * Text for the status bar icon, which SystemUI shrinks into a square slot.
 *
 * Values below 1 gwei put their leading zeros in a small [prefix] drawn above the big [digits],
 * so the significant digits get the full width. Larger values are drawn inline, with a narrow
 * decimal mark after [decimalAfter] digits. Every band rounds up at its last shown digit, like
 * the copied forecast, so the icon never reads lower than the forecast.
 *
 * | fee (gwei)  | prefix | digits | reads  |
 * | ----------- | ------ | ------ | ------ |
 * | < 0.01      | 0.00   | 2      | 0.0042 |
 * | 0.01 – 0.1  | 0.0    | 2      | 0.083  |
 * | 0.1 – 1     | 0.     | 3      | 0.541  |
 * | 1 – 10      | –      | 3, x·yy | 1.25  |
 * | 10 – 100    | –      | 3, xx·y | 12.5  |
 * | ≥ 100       | –      | integer | 144   |
 */
data class StatusIconLabel(val prefix: String?, val digits: String, val decimalAfter: Int?) {
    /** Plain reading, e.g. "0.083" or "1.25". */
    val text: String
        get() = (prefix ?: "") + if (decimalAfter == null) digits else digits.substring(0, decimalAfter) + "." + digits.substring(decimalAfter)

    companion object {
        fun of(feeWei: BigInteger): StatusIconLabel {
            require(feeWei.signum() >= 0) { "Fee must be non-negative" }
            fun up(exponent: Int): BigInteger {
                val unit = BigInteger.TEN.pow(exponent)
                return (feeWei + unit - BigInteger.ONE) / unit
            }
            val tenThousandths = up(5)
            if (tenThousandths < HUNDRED) return StatusIconLabel("0.00", pad(tenThousandths, 2), null)
            val thousandths = up(6)
            if (thousandths < HUNDRED) return StatusIconLabel("0.0", pad(thousandths, 2), null)
            if (thousandths < THOUSAND) return StatusIconLabel("0.", pad(thousandths, 3), null)
            val hundredths = up(7)
            if (hundredths < THOUSAND) return StatusIconLabel(null, hundredths.toString(), 1)
            val tenths = up(8)
            if (tenths < THOUSAND) return StatusIconLabel(null, tenths.toString(), 2)
            return StatusIconLabel(null, up(9).toString(), null)
        }

        private val HUNDRED = BigInteger.valueOf(100)
        private val THOUSAND = BigInteger.valueOf(1000)
        private fun pad(value: BigInteger, width: Int) = value.toString().padStart(width, '0')
    }
}
