package com.dieselheater.core

import com.dieselheater.core.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.*
import kotlin.math.abs

private val vectorJson = Json { encodeDefaults = true; explicitNulls = true }

fun loadVectors(name: String): JsonObject {
    val stream = object {}.javaClass.getResourceAsStream("/vectors/$name.json")
        ?: error("vector file not found: $name")
    val text = stream.use { String(it.readBytes(), Charsets.UTF_8) }
    return Json.parseToJsonElement(text).jsonObject
}

private fun isNumber(p: JsonPrimitive) =
    !p.isString && p !is JsonNull && p.content != "true" && p.content != "false"

/** Structural JSON comparison; numbers equal within 1e-9; reports the JSON path of the first difference. */
fun assertJsonEquals(expected: JsonElement, actual: JsonElement, path: String) {
    when {
        expected is JsonNull || actual is JsonNull ->
            if (!(expected is JsonNull && actual is JsonNull)) fail<Unit>("$path: expected $expected but was $actual")
        expected is JsonObject -> {
            if (actual !is JsonObject) fail<Unit>("$path: expected object but was $actual")
            val a = actual as JsonObject
            assertEquals(expected.keys.sorted(), a.keys.sorted(), "$path: key sets differ")
            for ((k, v) in expected) assertJsonEquals(v, a.getValue(k), "$path.$k")
        }
        expected is JsonArray -> {
            if (actual !is JsonArray) fail<Unit>("$path: expected array but was $actual")
            val a = actual as JsonArray
            assertEquals(expected.size, a.size, "$path: array length differs")
            for (i in expected.indices) assertJsonEquals(expected[i], a[i], "$path[$i]")
        }
        else -> {
            val e = expected as JsonPrimitive
            val a = actual as? JsonPrimitive ?: fail("$path: expected $e but was $actual")
            if (isNumber(e) && isNumber(a)) {
                val x = e.content.toDouble(); val y = a.content.toDouble()
                if (!(x == y || abs(x - y) <= 1e-9)) fail<Unit>("$path: expected $x but was $y")
            } else if (e.isString != a.isString || e.content != a.content) {
                fail<Unit>("$path: expected $e but was $a")
            }
        }
    }
}

private abstract class Replay<T>(values: List<T>) {
    private var queue: ArrayDeque<T> = ArrayDeque(values)
    fun load(values: List<T>) { queue = ArrayDeque(values) }
    fun remaining() = queue.size
    protected fun next(what: String): T =
        queue.removeFirstOrNull() ?: fail("replay: $what asked for more readings than were recorded")
}

/** Feeds recorded monotonic readings in order; fails if asked for more. */
class ReplayMono(values: List<Double> = emptyList()) : Mono {
    private val r = object : Replay<Double>(values) { fun n() = next("mono") }
    fun load(values: List<Double>) = r.load(values)
    fun remaining() = r.remaining()
    override fun now(): Double = r.n()
}

class ReplayWallClock(values: List<LocalDateTime> = emptyList()) : WallClock {
    private val r = object : Replay<LocalDateTime>(values) { fun n() = next("clock") }
    fun load(values: List<LocalDateTime>) = r.load(values)
    fun remaining() = r.remaining()
    override fun now(): LocalDateTime = r.n()
}

/** Epoch-seconds readings (usable as `() -> Long`). */
class ReplayEpoch(values: List<Long> = emptyList()) : () -> Long {
    private val r = object : Replay<Long>(values) { fun n() = next("epoch") }
    fun load(values: List<Long>) = r.load(values)
    fun remaining() = r.remaining()
    override fun invoke(): Long = r.n()
}

class ReplayClocks {
    val mono = ReplayMono()
    val wall = ReplayWallClock()
    val seconds = ReplayMono()
    val epoch = ReplayEpoch()
    val nonce = ReplayEpoch()
    fun loadStep(step: JsonObject) {
        mono.load(step["mono"]?.jsonArray?.map { it.jsonPrimitive.double } ?: emptyList())
        seconds.load(step["wall"]?.jsonArray?.map { it.jsonPrimitive.double } ?: emptyList())
        wall.load(step["clock"]?.jsonArray?.map { reading ->
            val v = reading.jsonArray.map { it.jsonPrimitive.int }           // [h, m], or [year, month, day, h, m, s]
            if (v.size == 2) LocalDateTime.of(2026, 10, 14, v[0], v[1]) else LocalDateTime.of(v[0], v[1], v[2], v[3], v[4], v[5])
        } ?: emptyList())
        epoch.load(step["epoch"]?.jsonArray?.map { it.jsonPrimitive.long } ?: emptyList())
        nonce.load(step["nonce"]?.jsonArray?.map { it.jsonPrimitive.long } ?: emptyList())
    }
    fun assertConsumed(where: String) {
        assertEquals(0, mono.remaining(), "$where: unconsumed mono readings")
        assertEquals(0, seconds.remaining(), "$where: unconsumed wall readings")
        assertEquals(0, wall.remaining(), "$where: unconsumed clock readings")
        assertEquals(0, epoch.remaining(), "$where: unconsumed epoch readings")
        assertEquals(0, nonce.remaining(), "$where: unconsumed nonce readings")
    }
}

fun stateJson(p: Protocol): JsonElement = vectorJson.encodeToJsonElement(p.state)
fun capsJson(p: Protocol): JsonElement = vectorJson.encodeToJsonElement(p.capabilities())

private fun hexList(l: List<ByteArray>) = JsonArray(l.map { JsonPrimitive(it.hex()) })

/**
 * Replays one codec vector case against a protocol built by [factory].
 * The factory receives the ctor object and the shared replay clocks.
 */
fun replayCodecCase(case: JsonObject, factory: (JsonObject, ReplayClocks) -> Protocol) {
    val clocks = ReplayClocks()
    val p = factory(case.getValue("ctor").jsonObject, clocks)
    val name = case.getValue("name").jsonPrimitive.content
    case.getValue("steps").jsonArray.forEachIndexed { i, el ->
        val step = el.jsonObject
        val op = step.getValue("op").jsonPrimitive.content
        val where = "$name step[$i] $op"
        clocks.loadStep(step)
        val args = step["args"]?.jsonArray ?: JsonArray(emptyList())
        if (op == "set") {
            val v = step.getValue("value")
            when (val attr = step.getValue("attr").jsonPrimitive.content) {
                "allow_ventilation" -> setAllowVentilation(p, v.jsonPrimitive.boolean)
                "version" -> (p as com.dieselheater.core.protocols.HcaloryProtocol).version = v.jsonPrimitive.content
                "clock_set" -> p.clockSet = (v as? JsonArray)?.let { it[0].jsonPrimitive.int to it[1].jsonPrimitive.double }
                "state" -> p.state.assignFrom(vectorJson.decodeFromJsonElement<com.dieselheater.core.model.HeaterState>(v))
                else -> fail("$where: unknown set attr $attr")
            }
            clocks.assertConsumed(where)
            return@forEachIndexed
        }
        val expectedError = step["error"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        var out: JsonElement? = null
        try {
            when (op) {
                "parse" -> {
                    // a failed parse step is {op, args, mono, error}: the frame is then in args[0]
                    val frameHex = (step["frame"] ?: args[0]).jsonPrimitive.content
                    val ok = p.parse(frameHex.unhex())
                    if (expectedError == null) {
                        assertJsonEquals(step.getValue("ok"), JsonPrimitive(ok), "$where.ok")
                        assertJsonEquals(step.getValue("family"), JsonPrimitive(p.family), "$where.family")
                        assertJsonEquals(step.getValue("state"), stateJson(p), "$where.state")
                        step["caps"]?.let { assertJsonEquals(it, capsJson(p), "$where.caps") }
                        step["pending"]?.let { assertJsonEquals(it, hexList(p.peekPending()), "$where.pending") }
                        step["problem"]?.let { assertJsonEquals(it, p.problem?.let(::JsonPrimitive) ?: JsonNull, "$where.problem") }
                        step["stop_only"]?.let { assertJsonEquals(it, p.stopOnly?.let(::JsonPrimitive) ?: JsonNull, "$where.stop_only") }
                        step["pin_answer"]?.let { assertJsonEquals(it, p.pinAnswer?.let(::JsonPrimitive) ?: JsonNull, "$where.pin_answer") }
                        step["shown"]?.let { assertJsonEquals(it, vectorJson.encodeToJsonElement(shown(p, "us")), "$where.shown") }
                        step["open"]?.let { assertJsonEquals(it, JsonArray(p.openModes().map(::JsonPrimitive)), "$where.open") }
                    }
                }
                "status_request" -> out = JsonPrimitive(p.statusRequest().hex())
                "handshake" -> out = hexList(p.handshake())
                "take_pending" -> out = hexList(p.takePending())
                "cmd_power" -> out = hexList(p.cmdPower(args[0].jsonPrimitive.boolean))
                "cmd_mode" -> out = hexList(p.cmdMode(args[0].jsonPrimitive.content))
                "cmd_level" -> out = hexList(p.cmdLevel(args[0].jsonPrimitive.double.toInt()))
                "cmd_temp" -> out = hexList(p.cmdTemp(args[0].jsonPrimitive.double))
                "cmd_setting" -> out = hexList(p.cmdSetting(args[0].jsonPrimitive.content, args[1].jsonPrimitive.double.toInt()))
                "cmd_timers" -> out = hexList(p.cmdTimers(vectorJson.decodeFromJsonElement(args[0])))
                "try_pin" -> out = hexList(p.tryPin(args[0].jsonPrimitive.int))
                "cmd_factory_reset" -> out = hexList(p.cmdFactoryReset())
                "cmd_scene" -> out = hexList(p.cmdScene(args[0].jsonPrimitive.content, args[1].jsonPrimitive.int,
                    args[2].jsonPrimitive.intOrNull, args[3].jsonPrimitive.intOrNull))
                "note_step_limit" -> p.noteStepLimit(args[0].jsonPrimitive.content, args[1].jsonPrimitive.double.toInt())
                "capabilities" -> assertJsonEquals(step.getValue("caps"), capsJson(p), "$where.caps")
                else -> fail("$where: unknown op")
            }
            if (expectedError != null) fail<Unit>("$where: expected error '$expectedError' but call succeeded")
        } catch (e: IllegalArgumentException) {
            if (expectedError == null) throw e
            assertEquals(expectedError, e.message, "$where: error message")
            clocks.assertConsumed(where)
            return@forEachIndexed
        }
        step["out"]?.takeIf { it !is JsonNull }?.let { assertJsonEquals(it, out ?: fail("$where: no output"), "$where.out") }
        clocks.assertConsumed(where)
    }
}

/** Hook so the generic replay can flip allow_ventilation without knowing the family. */
private fun setAllowVentilation(p: Protocol, v: Boolean) {
    val prop = p.javaClass.methods.firstOrNull { it.name == "setAllowVentilation" }
        ?: error("protocol has no allowVentilation setter")
    prop.invoke(p, v)
}

fun codecCaseTests(file: String, factory: (JsonObject, ReplayClocks) -> Protocol): List<DynamicTest> =
    loadVectors(file).getValue("cases").jsonArray.map { c ->
        val case = c.jsonObject
        DynamicTest.dynamicTest(case.getValue("name").jsonPrimitive.content) { replayCodecCase(case, factory) }
    }
