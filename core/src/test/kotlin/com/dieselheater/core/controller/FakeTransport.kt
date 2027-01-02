package com.dieselheater.core.controller

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.Mono
import com.dieselheater.core.model.unhex
import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.build
import com.dieselheater.core.protocols.crc16Modbus
import com.dieselheater.core.usage.UsageStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertTrue
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/* Test support for the controller ports (tests/test_controller.py's FakeTransport and fixtures). */

const val ADDR = "AA:BB:CC:DD:EE:FF"
val ENC66_SAMPLE: ByteArray =          // the same family with encryption: settings, timer and clock
    "da077272776c726471787673f56faa6415617077f56e386470617073766e8d6470a97373136f726470617373776f7264".unhex()
val AA55_SAMPLE: ByteArray = "aa5500010303e8030108007e00c800190000".unhex()     // running, level 8, 25 °C
val AA55_OFF: ByteArray = "aa5500000000e8030108007e00c800190000".unhex()        // standby, level 8
val AA55_L10: ByteArray = "aa5500010303e803010a007e00c800190000".unhex()        // running, level 10 (e.g. in turbo)
val ABBA_RUNNING_L7: ByteArray = "abba11cc01000700010c002e02bc000104d2000000".unhex()
val STATUS_REQ: ByteArray = build(1, 0)

/** Python's CFG: fast polls and retries (AppConfig keeps polls >= 0.25 s; virtual time anyway). */
val CFG: Map<String, Any?> = mapOf("poll_interval_s" to 0.05, "reconnect_min_s" to 0.05, "pin" to 1234)

fun jsonOf(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is String -> JsonPrimitive(v)
    else -> error("unsupported config value $v")
}

fun configOf(values: Map<String, Any?>): AppConfig =
    AppConfig(LinkedHashMap(values.mapValues { jsonOf(it.value) }))

/** Speaks plain AA55 on FFE1; can be told to fail, stall or go silent. */
open class FakeTransport(
    protected val scope: CoroutineScope,
    var failConnect: Throwable? = null,
    var failScan: Throwable? = null,
    var connectDelayMs: Long = 0,
) : Transport {
    var onFrame: ((ByteArray) -> Unit)? = null
    var onDisconnect: (() -> Unit)? = null
    val writes = mutableListOf<ByteArray>()
    var connects = 0
    var connected = false
    var silent = false
    var block: CompletableDeferred<Unit>? = null
    var sample: ByteArray = AA55_SAMPLE
    var writeDelayMs = 0L
    var failWrites = false
    var failStatus = false
    override val mac: String? = ADDR
    override var advert: String = ""
    override var lastDisconnectReason: String? = null
    var failNextStatusWrites = 0      // the next N status requests are refused, the link stays up

    // Android additions: background (auto-connect) attempts, split notifications.
    val backgroundFlags = mutableListOf<Boolean>()
    var hangBackground = false        // a background connect waits until cancelled
    var cancelledConnects = 0
    var pendingConnects = 0           // connect calls not yet returned, failed or cancelled
    var maxPendingConnects = 0
    val disconnectSinks = mutableListOf<() -> Unit>()   // every attempt's callback, even unsuccessful ones
    var disconnects = 0
    var chunkSize: Int? = null        // deliver every reply in notifications of this size
    var dropInStartNotify = 0         // the link drops (callback fired, writes fail) during the next startNotify
    var dropBeforeConnectReturns = 0  // the next connect reports a loss before it returns
    var dropped = false
    val disconnectDelays = ArrayDeque<Long>()   // the next disconnect() calls take this long (Android: gatt close)
    var disconnectsInProgress = 0
    var overlaps = 0                  // connects started while a disconnect was still running
    var writesAcrossClose = 0         // writes still going out when the link was closed under them

    override suspend fun scan(timeoutS: Double): List<DeviceInfo> {
        failScan?.let { throw it }
        return listOf(DeviceInfo(ADDR, "BYD-1", -60, true))
    }

    override suspend fun connect(
        address: String, onFrame: (ByteArray) -> Unit, onDisconnect: () -> Unit, background: Boolean,
    ): Map<String, Set<String>> {
        connects += 1
        if (disconnectsInProgress > 0) overlaps += 1
        backgroundFlags += background
        disconnectSinks += onDisconnect
        pendingConnects += 1
        maxPendingConnects = maxOf(maxPendingConnects, pendingConnects)
        try {
            if (connectDelayMs > 0) delay(connectDelayMs)
            if (background && hangBackground) awaitCancellation()
        } catch (e: CancellationException) {
            cancelledConnects += 1
            throw e
        } finally {
            pendingConnects -= 1
        }
        failConnect?.let { throw it }
        this.onFrame = onFrame
        this.onDisconnect = onDisconnect
        connected = true
        dropped = false
        if (dropBeforeConnectReturns > 0) {
            dropBeforeConnectReturns -= 1
            dropped = true
            connected = false
            onDisconnect()                // handled by the controller before this connect returns
            delay(50)
        }
        return chars()
    }

    protected open fun chars(): Map<String, Set<String>> = mapOf(uuid16(0xFFE1) to setOf("write", "notify"))

    override suspend fun startNotify(uuid: String) {
        if (dropInStartNotify > 0) {
            dropInStartNotify -= 1
            dropped = true
            connected = false
            onDisconnect?.invoke()
            delay(50)                     // still "subscribing" when the loss is handled
        }
    }

    override suspend fun write(uuid: String, data: ByteArray) {
        val closes = disconnects
        block?.await()
        if (writeDelayMs > 0) delay(writeDelayMs)
        if (disconnects != closes) writesAcrossClose += 1
        if (dropped) throw IOException("not connected")
        if (failNextStatusWrites > 0 && data.contentEquals(STATUS_REQ)) {
            failNextStatusWrites--
            throw IOException("Characteristic write could not be started")
        }
        if (failWrites || (failStatus && data.contentEquals(STATUS_REQ))) throw IOException("write failed")
        writes += data.copyOf()
        if (data.contentEquals(STATUS_REQ) && !silent) reply(sample)
    }

    /** Python's `loop.call_later(0.01, self.on_frame, frame)`. */
    fun reply(frame: ByteArray) {
        scope.launch {
            delay(10)
            deliver(frame)
        }
    }

    fun deliver(frame: ByteArray) {
        val cb = onFrame ?: return
        val n = chunkSize
        if (n == null) cb(frame) else frame.toList().chunked(n).forEach { cb(it.toByteArray()) }
    }

    override suspend fun disconnect() {
        disconnects += 1
        disconnectsInProgress += 1
        try {
            val d = disconnectDelays.removeFirstOrNull() ?: 0L
            if (d > 0) delay(d)
        } finally {
            disconnectsInProgress -= 1
        }
        connected = false
    }

    fun count(frame: ByteArray, from: Int = 0): Int = writes.drop(from).count { it.contentEquals(frame) }
    fun wrote(frame: ByteArray, from: Int = 0): Boolean = count(frame, from) > 0
}

/** Answers normally until [junk] is set, then answers every poll with a frame that is no status. */
class JunkTransport(scope: CoroutineScope) : FakeTransport(scope) {
    var junk = false
    override suspend fun write(uuid: String, data: ByteArray) {
        if (!junk) return super.write(uuid, data)
        writes += data.copyOf()
        reply(byteArrayOf(1, 2, 3))
    }
}

/** Answers everything with the CBFF 'locked' beacon, never a status. */
class LockedCbffTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        reply("aa77".unhex() + ByteArray(8))
    }
}

/** Sunster Neo GATT layout: answers the startup handshake and polls. [settings]: its 15 setting bytes, which it lets be changed. [own]: its password. */
class NeoTransport(scope: CoroutineScope, private var settings: ByteArray = byteArrayOf(0, 0, 8, 36) + ByteArray(11),
    private val own: Int = 0, private val state: Int = 160) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xFFF1) to setOf("write"), uuid16(0xFFF2) to setOf("notify"))

    private fun framed(head: Int, body: ByteArray): ByteArray {
        val f = byteArrayOf(head.toByte(), (body.size + 2).toByte()) + body
        val crc = crc16Modbus(f)
        return f + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    private fun u(b: Byte) = b.toInt() and 0xFF

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        if (u(data[0]) == 0x26) settings = data.copyOfRange(2, 17)
        val reply = when {
            u(data[0]) == 0x29 && u(data[2]) == 0x5C -> framed(0x5C, settings + ByteArray(4) { (own ushr (24 - 8 * it)).toByte() } + ByteArray(1))
            u(data[0]) == 0x29 && u(data[2]) == 0xFF -> framed(0xA5, byteArrayOf(1, 0, 2, 22, 0x05, 0xDC.toByte()))
            u(data[0]) == 0xA5 -> ByteArray(39).also { st ->
                st[0] = 0x5A; st[1] = 0x25; st[3] = state.toByte(); st[6] = 126; st[15] = 22
                st[32] = 0x05; st[33] = 0xDC.toByte(); st[34] = 2; st[35] = 18
            }
            else -> null
        }
        if (reply != null) reply(reply)
    }
}

/** FFE1 writes fail; the heater actually speaks ABBA on FFF1/FFF2. */
class SplitGattTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(
        uuid16(0xFFE1) to setOf("write", "notify"), uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        if (uuid == uuid16(0xFFE1)) throw IOException("write not permitted")
        writes += data.copyOf()
        if (data.contentEquals("baab04cc00000035".unhex())) reply(ABBA_RUNNING_L7)
    }
}

/** The app's programme file in memory; every write goes through JSON like the real file. */
class MemoryProgramStore(saved: SavedProgramme? = null) : ProgramStore {
    var saved: SavedProgramme? = saved
        private set
    val writes = mutableListOf<SavedProgramme?>()
    var frozen = false                // the process has died: nothing it does reaches the file any more

    override fun save(saved: SavedProgramme?) {
        if (frozen) return
        writes += saved
        this.saved = saved?.let { SavedProgramme.fromJson(it.toJson())!! }
    }

    override fun load(): SavedProgramme? = saved
}

/** The Python `make_ctrl` fixture: controllers on the test scheduler, shut down after the test. */
@OptIn(ExperimentalCoroutinesApi::class)
class Rig(val ts: TestScope) {
    val made = mutableListOf<HeaterController>()
    val mono = Mono { 1_000_000.0 + ts.testScheduler.currentTime / 1000.0 }
    val wall: () -> Double = { 1_800_000_000.0 + ts.testScheduler.currentTime / 1000.0 }
    val awake = mutableListOf<Boolean>()
    private val hooks = object : PlatformHooks {
        override fun keepAwake(on: Boolean) {
            awake += on
        }
    }

    fun fake(failConnect: Throwable? = null, failScan: Throwable? = null, connectDelayMs: Long = 0) =
        FakeTransport(ts.backgroundScope, failConnect, failScan, connectDelayMs)

    fun controller(
        factory: (String) -> Transport,
        cfg: Map<String, Any?> = emptyMap(),
        base: Map<String, Any?> = CFG,
        saveConfig: ((AppConfig) -> Unit)? = null,
        usageStoreFor: ((String) -> UsageStore)? = null,
        programStore: ProgramStore? = null,
        mono: Mono = this.mono,                       // another process: another monotonic origin
    ): HeaterController {
        val c = HeaterController(
            config = configOf(base + cfg),
            transportFactory = factory,
            saveConfig = saveConfig,
            usageStoreFor = usageStoreFor,
            programStore = programStore,
            hooks = hooks,
            mono = mono,
            wall = wall,
            dispatcher = StandardTestDispatcher(ts.testScheduler),
        )
        made += c
        return c
    }

    fun <T : FakeTransport> make(t: T, cfg: Map<String, Any?> = emptyMap()): Pair<HeaterController, T> =
        controller({ t }, cfg) to t

    fun make(cfg: Map<String, Any?> = emptyMap()): Pair<HeaterController, FakeTransport> = make(fake(), cfg)
}

/** runTest with a [Rig]; every controller is shut down afterwards and must have logged no internal error. */
fun ctest(body: suspend TestScope.(Rig) -> Unit): TestResult = runTest {
    val rig = Rig(this)
    try {
        body(rig)
    } finally {
        for (c in rig.made) c.shutdown()
    }
    for (c in rig.made) {
        val internal = c.log.value.filter { it.note.startsWith("Internal error") }
        assertTrue(internal.isEmpty(), "internal errors: $internal")
    }
}

/** Python's wait_for: polls [pred] every 20 ms of virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun TestScope.waitFor(timeoutS: Double = 5.0, pred: () -> Boolean): Boolean {
    val end = testScheduler.currentTime + (timeoutS * 1000).toLong()
    while (testScheduler.currentTime < end) {
        if (pred()) return true
        delay(20)
    }
    return pred()
}

/** Connected to the fake heater with a first status in (fake heater: running, fixed level 8). */
suspend fun TestScope.connected(r: Rig, cfg: Map<String, Any?> = emptyMap()): Pair<HeaterController, FakeTransport> {
    val (c, t) = r.make(cfg)
    c.connect(ADDR)
    assertTrue(waitFor { c.snapshot.value.fresh })
    return c to t
}
