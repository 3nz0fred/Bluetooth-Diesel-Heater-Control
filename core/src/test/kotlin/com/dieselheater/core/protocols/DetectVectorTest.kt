package com.dieselheater.core.protocols

import com.dieselheater.core.loadVectors
import com.dieselheater.core.assertJsonEquals
import com.dieselheater.core.ReplayEpoch
import com.dieselheater.core.model.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class DetectVectorTest {
    private val v = loadVectors("detect")

    @TestFactory
    fun `detect gatt vectors`(): List<DynamicTest> = v.getValue("gatt").jsonArray.mapIndexed { i, e ->
        DynamicTest.dynamicTest("gatt#$i") {
            val o = e.jsonObject
            val chars = o.getValue("chars").jsonObject.mapValues { (_, a) -> a.jsonArray.map { it.jsonPrimitive.content }.toSet() }
            val out = Detect.familiesForGatt(chars).map {
                JsonArray(listOf(JsonPrimitive(it.family), JsonPrimitive(it.writeUuid), JsonPrimitive(it.notifyUuid)))
            }
            assertJsonEquals(o.getValue("out"), JsonArray(out), "gatt#$i")
        }
    }

    @TestFactory
    fun `detect classify vectors`(): List<DynamicTest> = v.getValue("classify").jsonArray.mapIndexed { i, e ->
        DynamicTest.dynamicTest("classify#$i") {
            val o = e.jsonObject
            val mac = o["mac"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            val out = Detect.classify(o.getValue("frame").jsonPrimitive.content.unhex(), mac)
            assertJsonEquals(o.getValue("out"), out?.let(::JsonPrimitive) ?: JsonNull, "classify#$i")
        }
    }

    @TestFactory
    fun `detect probe vectors`(): List<DynamicTest> = v.getValue("probe").jsonArray.mapIndexed { i, e ->
        DynamicTest.dynamicTest("probe#$i") {
            val o = e.jsonObject
            val cfg = o.getValue("cfg").jsonObject
            val mac = o["mac"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            val epoch = ReplayEpoch(o.getValue("epoch").jsonArray.map { it.jsonPrimitive.long })
            val family = o.getValue("family").jsonPrimitive.content
            val err = o["error"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            val call = {
                Detect.probeFrames(
                    family,
                    cfg["pin"]?.jsonPrimitive?.int ?: 1234,
                    cfg["neo_password"]?.jsonPrimitive?.long ?: 100000000L,
                    cfg["fan_only_opt_in"]?.jsonPrimitive?.boolean ?: false,
                    mac, now = epoch,
                )
            }
            if (err != null) {
                val ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) { call() }
                org.junit.jupiter.api.Assertions.assertEquals(err, ex.message)
            } else {
                val out = call().map { JsonPrimitive(it.hex()) }
                assertJsonEquals(o.getValue("out"), JsonArray(out), "probe#$i")
                org.junit.jupiter.api.Assertions.assertEquals(0, epoch.remaining(), "unconsumed epoch")
            }
        }
    }
}
