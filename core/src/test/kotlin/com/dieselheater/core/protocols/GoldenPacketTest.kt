package com.dieselheater.core.protocols

import com.dieselheater.core.model.Mono
import com.dieselheater.core.model.Protocol
import com.dieselheater.core.model.hex
import com.dieselheater.core.model.unhex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class GoldenPacketTest {
    private val root: JsonObject by lazy {
        val text = javaClass.getResourceAsStream("/vectors/golden_packets.json")!!
            .use { String(it.readBytes(), Charsets.UTF_8) }
        Json.parseToJsonElement(text).jsonObject
    }

    private fun makeProto(family: String, pin: Int = 1234, mac: String? = null): Protocol = when (family) {
        "AA" -> AaProtocol(pin = pin)
        "CBFF" -> CbffProtocol(pin = pin, mac = mac)
        "NEO" -> NeoProtocol()
        "ABBA" -> AbbaProtocol()
        "HCALORY" -> HcaloryProtocol().apply { controlsEnabled = true }
        else -> error("Unknown family $family")
    }

    @TestFactory
    fun `golden parse vectors`(): List<DynamicTest> =
        root.getValue("parse").jsonArray.map { el ->
            val obj = el.jsonObject
            val id = obj.getValue("id").jsonPrimitive.content
            DynamicTest.dynamicTest(id) {
                val p = makeProto(
                    family = obj.getValue("family").jsonPrimitive.content,
                    mac = (obj["mac"] as? JsonPrimitive)?.content,
                )
                val ok = p.parse(obj.getValue("hex").jsonPrimitive.content.unhex())
                assertEquals(obj.getValue("expectOk").jsonPrimitive.boolean, ok, "$id: expectOk")
                val expected = obj["state"]?.jsonObject ?: return@dynamicTest
                val s = p.state
                (expected["powerOn"] as? JsonPrimitive)?.let { assertEquals(it.boolean, s.powerOn, "$id: powerOn") }
                (expected["phase"] as? JsonPrimitive)?.let { assertEquals(it.content, s.phase, "$id: phase") }
                (expected["mode"] as? JsonPrimitive)?.let { assertEquals(it.content, s.mode, "$id: mode") }
                (expected["setLevel"] as? JsonPrimitive)?.let { assertEquals(it.int, s.setLevel, "$id: setLevel") }
                (expected["setTemp"] as? JsonPrimitive)?.let { assertEquals(it.double, s.setTemp!!, 1e-6, "$id: setTemp") }
                (expected["cabinTemp"] as? JsonPrimitive)?.let { assertEquals(it.double, s.cabinTemp!!, 1e-6, "$id: cabinTemp") }
                (expected["caseTemp"] as? JsonPrimitive)?.let { assertEquals(it.double, s.caseTemp!!, 1e-6, "$id: caseTemp") }
                (expected["voltage"] as? JsonPrimitive)?.let { assertEquals(it.double, s.voltage!!, 1e-6, "$id: voltage") }
                (expected["altitude"] as? JsonPrimitive)?.let { assertEquals(it.int, s.altitude, "$id: altitude") }
                (expected["errorCode"] as? JsonPrimitive)?.let { assertEquals(it.int, s.errorCode, "$id: errorCode") }
                (expected["errorText"] as? JsonPrimitive)?.let { assertEquals(it.content, s.errorText, "$id: errorText") }
                (expected["coPpm"] as? JsonPrimitive)?.let { assertEquals(it.double, s.coPpm!!, 1e-6, "$id: coPpm") }
                (expected["remainingMin"] as? JsonPrimitive)?.let { assertEquals(it.int, s.remainingMin, "$id: remainingMin") }
                (expected["settings"] as? JsonObject)?.forEach { (k, v) ->
                    assertEquals(v.jsonPrimitive.int, s.settings[k], "$id: settings[$k]")
                }
                (expected["absentSettings"] as? JsonArray)?.forEach { k ->
                    assertFalse(k.jsonPrimitive.content in s.settings, "$id: absentSettings[${k.jsonPrimitive.content}]")
                }
                (expected["info"] as? JsonObject)?.forEach { (k, v) ->
                    assertEquals(v.jsonPrimitive.content, s.info[k], "$id: info[$k]")
                }
            }
        }

    @TestFactory
    fun `golden encode vectors`(): List<DynamicTest> =
        root.getValue("encode").jsonArray.map { el ->
            val obj = el.jsonObject
            val id = obj.getValue("id").jsonPrimitive.content
            DynamicTest.dynamicTest(id) {
                val p = makeProto(
                    family = obj.getValue("family").jsonPrimitive.content,
                    pin = (obj["pin"] as? JsonPrimitive)?.int ?: 1234,
                    mac = (obj["mac"] as? JsonPrimitive)?.content,
                )
                (obj["stateMode"] as? JsonPrimitive)?.let { p.state.mode = it.content }
                (obj["stateLevel"] as? JsonPrimitive)?.let { p.state.setLevel = it.int }
                val frames = when (val cmd = obj.getValue("command").jsonPrimitive.content) {
                    "cmdTemp" -> p.cmdTemp(obj.getValue("arg").jsonPrimitive.double)
                    "cmdLevel" -> p.cmdLevel(obj.getValue("arg").jsonPrimitive.double.toInt())
                    "cmdSetting" -> p.cmdSetting(
                        obj.getValue("key").jsonPrimitive.content,
                        obj.getValue("arg").jsonPrimitive.double.toInt(),
                    )
                    else -> error("Unknown command $cmd")
                }
                val expected = obj.getValue("expectedHex").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(expected, frames.map { it.hex() }, id)
            }
        }

    @TestFactory
    fun `golden reassemble vectors`(): List<DynamicTest> =
        root.getValue("reassemble").jsonArray.map { el ->
            val obj = el.jsonObject
            val id = obj.getValue("id").jsonPrimitive.content
            DynamicTest.dynamicTest(id) {
                var now = 100.0
                val p = makeProto(
                    family = obj.getValue("family").jsonPrimitive.content,
                    mac = (obj["mac"] as? JsonPrimitive)?.content,
                )
                val r = Reassembler(
                    lengthOf = { p.frameLength(it) },
                    mono = Mono { now },
                    minHead = p.minHeadLength,
                    isPartialHead = { p.isPartialHead(it) },
                    isCompleteOnStale = {
                        it.size == 46 && (it[0].toInt() and 0xFF) == 0xCB && (it[1].toInt() and 0xFF) == 0xFF
                    },
                )
                val out = mutableListOf<String>()
                for (c in obj.getValue("chunks").jsonArray) {
                    val ch = c.jsonObject
                    now += ch.getValue("dt").jsonPrimitive.double
                    out += r.push(ch.getValue("hex").jsonPrimitive.content.unhex()).map { it.hex() }
                }
                val expected = obj.getValue("expectedHex").jsonArray.map { it.jsonPrimitive.content }
                assertEquals(expected, out, id)
            }
        }
}
