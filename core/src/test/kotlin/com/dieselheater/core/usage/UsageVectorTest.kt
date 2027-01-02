package com.dieselheater.core.usage

import com.dieselheater.core.assertJsonEquals
import com.dieselheater.core.loadVectors
import com.dieselheater.core.model.HeaterState
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/** Replays usage.json: every test_usage.py trace recorded from the Python UsageTracker. */
class UsageVectorTest {
    private val json = Json { explicitNulls = true; encodeDefaults = true; ignoreUnknownKeys = true }

    private val sharedStores = HashMap<String, MemoryUsageStore>()

    private fun dbl(e: JsonElement?): Double? = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.double

    private fun replay(trace: JsonObject) {
        val name = trace.getValue("name").jsonPrimitive.content
        val ctor = trace.getValue("ctor").jsonObject
        val hasPath = ctor.getValue("has_path").jsonPrimitive.boolean
        val fileText = ctor["file_text"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            ?: ctor["file"]?.takeIf { it !is JsonNull }?.toString()
        // test_persists_per_device drives trackers A and B against ONE file; the generator split it
        // into per-tracker traces whose file_after is the final shared file. Replay the traces that
        // start with no file against one shared store, in order.
        val shared = hasPath && fileText == null && name.startsWith("test_usage.py::test_persists_per_device#")
        val store: MemoryUsageStore? = when {
            !hasPath -> null
            shared -> sharedStores.getOrPut("persists") { MemoryUsageStore(null) }
            else -> MemoryUsageStore(fileText)
        }
        val t = UsageTracker(store, ctor.getValue("device_key").jsonPrimitive.content,
            ctor.getValue("low_pct").jsonPrimitive.double)
        trace.getValue("steps").jsonArray.forEachIndexed { i, el ->
            val step = el.jsonObject
            val op = step.getValue("op").jsonPrimitive.content
            val where = "$name step[$i] $op"
            val args = step.getValue("args").jsonObject
            when (op) {
                "update" -> t.update(
                    json.decodeFromJsonElement<HeaterState>(args.getValue("state")),
                    args.getValue("now").jsonPrimitive.double,
                    burnOffActive = args["burn_off_active"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.boolean ?: false,
                    top = args["top"]?.jsonPrimitive?.int ?: 10,
                    low = args["low"]?.jsonPrimitive?.int ?: 1,
                    wall = dbl(args["wall"]) ?: args.getValue("now").jsonPrimitive.double,
                )
                "refill" -> t.refill(dbl(args["litres_added"]))
                "add_fuel" -> t.addFuel(args.getValue("litres").jsonPrimitive.double)
                "set_tank" -> t.setTank(args.getValue("litres").jsonPrimitive.double)
                "set_fuel_left" -> t.setFuelLeft(args.getValue("litres").jsonPrimitive.double)
                "set_rates" -> t.setRates(args.getValue("lph_min").jsonPrimitive.double,
                    args.getValue("lph_max").jsonPrimitive.double)
                "set_fuel_type" -> t.setFuelType(args.getValue("fuel_type").jsonPrimitive.content)
                "set_clock" -> t.setClock((args["clock_set"] as? JsonArray)?.let { it[0].jsonPrimitive.int to it[1].jsonPrimitive.double })
                "reset_soot" -> t.resetSoot()
                "reset_total" -> t.resetTotal()
                "save" -> t.save()
                "snapshot" -> {}
                else -> fail<Unit>("$where: unknown op")
            }
            assertJsonEquals(step.getValue("snapshot"), json.encodeToJsonElement(t.snapshot()), "$where.snapshot")
        }
        val after = trace["file_after"]?.takeIf { it !is JsonNull }
        if (after != null) {
            val actual = store?.read() ?: fail("$name: file_after expected but store has no valid file")
            // a shared-file trace sees only the trackers replayed so far: compare those entries
            val expected = if (shared) JsonObject(after.jsonObject.filterKeys { it in actual.keys }) else after
            assertJsonEquals(expected, actual, "$name.file_after")
        }
    }

    @TestFactory
    fun usageTraces(): List<DynamicTest> = loadVectors("usage").getValue("traces").jsonArray.map { c ->
        val trace = c.jsonObject
        DynamicTest.dynamicTest(trace.getValue("name").jsonPrimitive.content) { replay(trace) }
    }
}
