package com.dieselheater.core.config

import com.dieselheater.core.assertJsonEquals
import com.dieselheater.core.loadVectors
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * Replays config.json. Ruling R10: cases whose input is a string containing '_' or a non-ASCII digit
 * (Python int()/float() quirks) are skipped, as are keys `theme` and `style` (Android themes differ,
 * `style` is gone).
 */
class ConfigVectorTest {
    private val coerceCases = loadVectors("config").getValue("coerce").jsonArray.map { it.jsonObject }
    private val loadCases = loadVectors("config").getValue("load").jsonArray.map { it.jsonObject }

    private fun pyQuirk(v: JsonElement): Boolean {
        val p = v as? JsonPrimitive ?: return false
        if (!p.isString) return false
        val t = p.content
        return '_' in t || t.any { it.code > 127 && Character.isDigit(it) }
    }

    private val NUMERIC_KEYS = setOf("pin", "neo_password", "poll_interval_s", "burn_off_minutes", "turbo_minutes", "low_fuel_pct")

    private fun skipped(c: JsonObject): Boolean {
        val key = c.getValue("key").jsonPrimitive.content
        return key == "theme" || key == "style" || (key in NUMERIC_KEYS && pyQuirk(c.getValue("value")))
    }

    private val NONFINITE = setOf("Infinity", "-Infinity", "NaN")

    /**
     * Non-finite floats are recorded as the strings "Infinity"/"-Infinity"/"NaN", indistinguishable
     * from genuine strings of that text. The generator emitted the float sweep value first and the
     * string second for each (key, current), so the first occurrence is replayed as a non-finite
     * number and any later one as a string.
     */
    private val floatCases: Set<JsonObject> = run {
        val seen = HashSet<Triple<String, JsonElement, String>>()
        val out = HashSet<JsonObject>() // identity-distinct entries are fine: compared by reference below
        coerceCases.filter { (it.getValue("value") as? JsonPrimitive)?.let { p -> p.isString && p.content in NONFINITE } == true }
            .forEach { c ->
                val k = Triple(c.getValue("key").jsonPrimitive.content, c.getValue("current"), c.getValue("value").jsonPrimitive.content)
                if (seen.add(k)) out.add(c)
            }
        out
    }

    private fun decode(c: JsonObject): JsonElement {
        val v = c.getValue("value")
        return if (c in floatCases) JsonUnquotedLiteral((v as JsonPrimitive).content) else v
    }

    @TestFactory
    fun coerceVectors(): List<DynamicTest> = coerceCases.filterNot(::skipped).mapIndexed { i, c ->
        val key = c.getValue("key").jsonPrimitive.content
        DynamicTest.dynamicTest("coerce#$i $key ${c.getValue("value")}") {
            val out = AppConfig.coerce(key, decode(c), c.getValue("current"))
            assertJsonEquals(c.getValue("out"), out, "coerce $key ${c.getValue("value")} current=${c.getValue("current")}")
        }
    }

    @TestFactory
    fun loadVectors(): List<DynamicTest> = loadCases.mapIndexed { i, c ->
        DynamicTest.dynamicTest("load#$i") {
            val cfg = AppConfig.load(c.getValue("text").jsonPrimitive.content).toMap()
            for ((k, v) in c.getValue("out").jsonObject) {
                if (k == "style" || k == "theme") continue
                assertJsonEquals(v, cfg.getValue(k), "load#$i.$k")
            }
        }
    }

    @Test
    fun `skipped_case_count`() {
        val skipped = coerceCases.count(::skipped)
        println("config coerce vectors: ${coerceCases.size} total, $skipped skipped (R10), ${coerceCases.size - skipped} replayed")
        assertTrue(skipped > 0)
    }
}
