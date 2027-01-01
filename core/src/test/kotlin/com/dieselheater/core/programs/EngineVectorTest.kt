package com.dieselheater.core.programs

import com.dieselheater.core.assertJsonEquals
import com.dieselheater.core.config.MapConfigView
import com.dieselheater.core.loadVectors
import com.dieselheater.core.model.HeaterState
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * Replays engine.json (every test_programs.py trace plus 200 seeded random walks recorded from the
 * Python engine). Each step: set the settings the engine sees, run the op with its bound args, then
 * compare out ([kind, value] pairs), error, status (when the op had both s and now), busy and
 * emergency_active. save_state/load_state go through EngineState JSON text, so every resume in the
 * walks also proves the persisted form round-trips.
 */
class EngineVectorTest {
    private val json = Json { explicitNulls = true }

    private fun settingsOf(o: JsonObject): MapConfigView = MapConfigView(o.mapValues { (_, v) ->
        val p = v.jsonPrimitive
        when {
            p is JsonNull -> null
            p.isString -> p.content
            else -> p.booleanOrNull ?: p.longOrNull ?: p.double
        }
    })

    private fun actionJson(a: Action): JsonArray = when (a) {
        is Action.Power -> JsonArray(listOf(JsonPrimitive("power"), JsonPrimitive(a.on)))
        is Action.Level -> JsonArray(listOf(JsonPrimitive("level"), JsonPrimitive(a.n)))
        is Action.Temp -> JsonArray(listOf(JsonPrimitive("temp"), JsonPrimitive(a.c)))
        is Action.Mode -> JsonArray(listOf(JsonPrimitive("mode"), JsonPrimitive(a.mode)))
    }

    private fun actionsJson(l: List<Action>) = JsonArray(l.map(::actionJson))

    private fun replay(trace: JsonObject) {
        val name = trace.getValue("name").jsonPrimitive.content
        var settings = MapConfigView(emptyMap())
        val e = ProgramEngine { settings }
        val slots = HashMap<Int, String>()
        trace.getValue("steps").jsonArray.forEachIndexed { i, el ->
            val step = el.jsonObject
            val op = step.getValue("op").jsonPrimitive.content
            val where = "$name step[$i] $op"
            settings = settingsOf(step.getValue("settings").jsonObject)
            val args = step["args"]?.takeIf { it !is JsonNull }?.jsonObject ?: JsonObject(emptyMap())
            val s: HeaterState? = args["s"]?.let { json.decodeFromJsonElement(HeaterState.serializer(), it) }
            val now: Double? = args["now"]?.jsonPrimitive?.double
            fun s() = s ?: fail("$where: no s")
            fun now() = now ?: fail("$where: no now")
            var out: JsonElement = JsonNull
            var error: String? = null
            try {
                when (op) {
                    "tick" -> out = actionsJson(e.tick(s(), now(),
                        allowBurn = args["allow_burn"]?.jsonPrimitive?.booleanOrNull ?: true,
                        confirmRestore = args["confirm_restore"]?.jsonPrimitive?.booleanOrNull ?: true,
                        toggleWaiting = args["toggle_waiting"]?.jsonPrimitive?.booleanOrNull))
                    "start_turbo" -> out = actionsJson(e.startTurbo(s(), now(), args.getValue("minutes").jsonPrimitive.doubleOrNull))
                    "start_burn_off" -> out = actionsJson(e.startBurnOff(s(), now(),
                        args.getValue("minutes").jsonPrimitive.doubleOrNull, args.getValue("reason").jsonPrimitive.content))
                    "request_stop" -> out = actionsJson(e.requestStop(s(), now(), args.getValue("skip_burn_off").jsonPrimitive.boolean))
                    "cancel" -> out = actionsJson(e.cancel(s(), now()))
                    "user_override" -> e.userOverride()
                    "emergency_stop" -> out = actionsJson(e.emergencyStop(now()))
                    "on_exit" -> out = actionsJson(e.onExit(s(), now()))
                    "save_state" -> {
                        val saved = e.saveState()
                        val text = json.encodeToString(EngineState.serializer(), saved)
                        assertEquals(saved, json.decodeFromString(EngineState.serializer(), text), "$where: JSON round trip")
                        slots[step.getValue("slot").jsonPrimitive.int] = text
                    }
                    "load_state" -> {
                        val text = slots[step.getValue("slot").jsonPrimitive.int] ?: fail("$where: empty slot")
                        e.loadState(json.decodeFromString(EngineState.serializer(), text))
                    }
                    else -> fail("$where: unknown op")
                }
            } catch (x: IllegalArgumentException) {
                error = x.message ?: ""
            }
            assertJsonEquals(step["error"] ?: JsonNull, error?.let(::JsonPrimitive) ?: JsonNull, "$where.error")
            assertJsonEquals(step["out"] ?: JsonNull, out, "$where.out")
            val status = if (s != null && now != null) json.encodeToJsonElement(ProgramStatus.serializer(), e.status(s, now)) else JsonNull
            assertJsonEquals(step["status"] ?: JsonNull, status, "$where.status")
            assertEquals(step.getValue("busy").jsonPrimitive.boolean, e.busy(), "$where.busy")
            assertEquals(step.getValue("emergency_active").jsonPrimitive.boolean, e.emergencyActive(), "$where.emergency_active")
        }
    }

    @TestFactory
    fun `engine vectors`(): List<DynamicTest> {
        val traces = loadVectors("engine").getValue("traces").jsonArray
        assertEquals(247, traces.size, "engine.json trace count")
        return traces.map { t ->
            val trace = t.jsonObject
            DynamicTest.dynamicTest(trace.getValue("name").jsonPrimitive.content) { replay(trace) }
        }
    }
}
