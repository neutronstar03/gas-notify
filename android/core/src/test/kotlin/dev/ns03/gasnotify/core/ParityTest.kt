package dev.ns03.gasnotify.core

import java.io.File
import java.math.BigInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ParityTest {
    @Test
    fun feeHistory() = checkEstimates("feeHistory", FeeEstimator::estimateFeeHistory)

    @Test
    fun provisionalBlock() = checkEstimates("block", FeeEstimator::estimateFromBlock)

    @Test
    fun formatWeiGwei() {
        for (item in cases("formatWeiGwei")) {
            val wei = item.bigInteger("wei")
            val roundUp = item.getValue("roundUp").jsonPrimitive.boolean
            assertEquals("$wei wei, roundUp=$roundUp", item.string("expected"), Format.formatWeiGwei(wei, roundUp))
        }
    }

    @Test
    fun formatAge() {
        for (item in cases("formatAge")) {
            val timestamp = item.long("timestampMs")
            val now = item.long("nowMs")
            assertEquals("age of ${now - timestamp} ms", item.string("expected"), Format.formatAge(timestamp, now))
        }
    }

    @Test
    fun observation() {
        val observation = fixtures.getValue("observation").jsonObject
        val now = observation.long("nowMs")
        val provider = observation.getValue("provider").jsonObject.let {
            Provider(it.string("name"), it.string("url"))
        }
        for (case in observation.getValue("cases").jsonArray) {
            val item = case.jsonObject
            val name = item.string("name")
            val payload = item.getValue("payload")
            for (mode in listOf(ConnectionMode.HTTP, ConnectionMode.WS)) {
                if ("error" in item) {
                    val error = assertThrows(name, Exception::class.java) {
                        Rpc.toObservation(payload, provider, mode, now)
                    }
                    assertEquals(name, item.string("error"), error.message)
                } else {
                    val expected = item.getValue("expected").jsonObject
                    val value = Observation(
                        baseFeeWei = expected.bigInteger("baseFeeWei"),
                        blockNumber = expected.bigInteger("blockNumber"),
                        timestampMs = expected.long("timestampMs"),
                        receivedAtMs = expected.long("receivedAtMs"),
                        providerName = expected.string("providerName"),
                        mode = if (mode == ConnectionMode.WS) mode
                        else ConnectionMode.valueOf(expected.string("mode").uppercase()),
                    )
                    assertEquals(name, value, Rpc.toObservation(payload, provider, mode, now))
                }
            }
        }
    }

    private fun checkEstimates(key: String, estimate: (JsonElement) -> FeeEstimate) {
        for (item in cases(key)) {
            val name = item.string("name")
            val payload = item.getValue("payload")
            if ("error" in item) {
                val error = assertThrows(name, Exception::class.java) { estimate(payload) }
                assertEquals(name, item.string("error"), error.message)
            } else {
                val expected = item.getValue("expected").jsonObject
                assertEquals(name, FeeEstimate(
                    feeWei = expected.bigInteger("feeWei"),
                    nextBaseFeeWei = expected.bigInteger("nextBaseFeeWei"),
                    blockNumber = expected.bigInteger("blockNumber"),
                    historyBlocks = expected.getValue("historyBlocks").jsonPrimitive.int,
                    provisional = expected.getValue("provisional").jsonPrimitive.boolean,
                ), estimate(payload))
            }
        }
    }

    private fun cases(key: String) = fixtures.getValue(key).jsonArray.map { it.jsonObject }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.bigInteger(key: String) = BigInteger(string(key))

    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long

    private companion object {
        val fixtures = Json.parseToJsonElement(File("../../fixtures/parity.json").readText()).jsonObject
    }
}
