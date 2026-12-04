package dev.ns03.gasnotify.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.math.BigInteger

class StatusIconLabelTest {
    private fun wei(gwei: String): BigInteger = BigDecimal(gwei).movePointRight(9).toBigIntegerExact()

    private fun check(gwei: String, prefix: String?, digits: String, decimalAfter: Int?, text: String) {
        val label = StatusIconLabel.of(wei(gwei))
        assertEquals(gwei, StatusIconLabel(prefix, digits, decimalAfter), label)
        assertEquals(gwei, text, label.text)
    }

    @Test fun bands() {
        check("0", "0.00", "00", null, "0.0000")
        check("0.0042", "0.00", "42", null, "0.0042")
        check("0.0821", "0.0", "83", null, "0.083")
        check("0.142", "0.", "142", null, "0.142")
        check("0.5403", "0.", "541", null, "0.541")
        check("1.243", null, "125", 1, "1.25")
        check("12.47", null, "125", 2, "12.5")
        check("143.2", null, "144", null, "144")
        check("1500", null, "1500", null, "1500")
    }

    @Test fun roundingMovesAcrossBands() {
        check("0.00995", "0.0", "10", null, "0.010")
        check("0.0999", "0.", "100", null, "0.100")
        check("0.9995", null, "100", 1, "1.00")
        check("9.999", null, "100", 2, "10.0")
        check("99.99", null, "100", null, "100")
    }

    @Test fun neverBelowForecast() {
        listOf("0.000000001", "0.0100001", "0.100000001", "1.000000001", "10.000000001").forEach { gwei ->
            val shown = BigDecimal(StatusIconLabel.of(wei(gwei)).text)
            assert(shown >= BigDecimal(gwei)) { "$gwei shown as $shown" }
        }
    }
}
