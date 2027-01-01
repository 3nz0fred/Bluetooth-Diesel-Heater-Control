package com.dieselheater.core.controller

import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.AlertRules
import com.dieselheater.core.alerts.exchangerTemp
import com.dieselheater.core.alerts.plausibleVoltage
import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Mono
import com.dieselheater.core.model.Capabilities
import com.dieselheater.core.model.HEATER_TANKS
import com.dieselheater.core.model.heaterTank
import com.dieselheater.core.model.Protocol
import com.dieselheater.core.model.Shown
import com.dieselheater.core.model.shown
import com.dieselheater.core.model.SystemMono
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.pyRound1
import com.dieselheater.core.programs.Action
import com.dieselheater.core.programs.EngineState
import com.dieselheater.core.programs.FINISH_RETRY_S
import com.dieselheater.core.programs.ProgramEngine
import com.dieselheater.core.protocols.AaProtocol
import com.dieselheater.core.protocols.CbffProtocol
import com.dieselheater.core.protocols.Detect
import com.dieselheater.core.protocols.HeatGenieProtocol
import com.dieselheater.core.protocols.Reassembler
import com.dieselheater.core.usage.UsageStore
import com.dieselheater.core.usage.UsageTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId
import kotlin.math.min
import kotlin.math.roundToLong

/*
 * Owns the BLE link: connect, detect the protocol, poll, send commands, reconnect (port of
 * controller.py). All state lives on [HeaterController]'s single-threaded dispatcher, the Kotlin
 * twin of the one asyncio loop: every public suspend fun hops onto it, and code between two
 * suspension points runs atomically (Python's RLock sections).
 *
 * Safety rules carried over from the three Windows review rounds (progress.md):
 * - Never build a command from unknown or stale state: commands need a status since the last
 *   (re)connect (freshness gate); a start within POWER_REVERSAL_S of a stop is refused (latch).
 * - A command reported as failed (timed out, or its caller gone) is cancelled: it never goes out later.
 * - Programme batches are built from the state the earlier frames leave behind ([framesFor]):
 *   restore first, stop last, nothing powers on after a stop.
 * - The emergency stop bumps an epoch that voids every command queued before it, cancels the ones
 *   in flight, bypasses the latch and freshness gate, and is queued while the link is down.
 * - Connecting is single-flight; leaving a heater finishes its programmes first; a failed or
 *   credential reconnect to the same heater keeps its programme and fuel record.
 */

const val DETECT_WAIT_S = 2.5
const val FRAME_GAP_S = 0.15
const val POWER_REVERSAL_S = 3.0
const val RECONNECT_HINT_AFTER = 3
const val SLEEP_FINISH_S = 1.8
const val CONNECT_TIMEOUT_S = 25.0           // foreground (user) connects
const val BACKGROUND_CONNECT_S = 60.0        // each background reconnect attempt, then re-issued
const val WRITE_TIMEOUT_S = 5.0
const val COMMAND_TIMEOUT_S = 15.0
const val CLOCK_SYNC_EVERY_S = 3600.0
const val MAX_RECONNECT_DELAY_S = 15.0
const val STATUS_WATCHDOG_S = 30.0           // connected, but no status for this long: the link is treated as lost
const val QUIET_EMERGENCY_S = 4.0            // no answer for this long during an emergency stop: renew the link
const val POLL_FAILURE_LIMIT = 5             // this many status requests in a row failing: the link is treated as lost
const val DIRECT_CONNECT_EVERY = 3           // every 3rd background reconnect is a direct connect (it scans for the address)
const val BEGIN_WAIT_S = 20.0                // longest a caller waits for a connect to be (re)started
const val LOG_MAX = 2000
const val HISTORY_MAX = 3600

const val NOT_FRESH = "Waiting for the first reading from the heater. Try again in a moment."
const val STILL_RESPONDING = "The heater is still responding to the last start/stop. Try again in a moment."
const val EMERGENCY_BUSY = "An emergency stop is in progress. Wait until the heater confirms it."
const val NO_PROTOCOL = "Connected, but the device didn't answer in any supported heater protocol. " +
    "Check the PIN in Settings, or look at the raw data on the Diagnostics tab."
const val STEP_CONFIRM_S = 3.0                // how long one level/target step may take to show in the readings
const val FACTORY_PIN = 1234
const val STEP_TIMEOUT_S = 60.0               // a whole change made in confirmed steps
const val NOT_CONNECTED = "Not connected to a heater."
const val NO_PROTOCOL_DETECTED = "No supported heater protocol was detected on this device."
const val CONNECT_FIRST = "Connect to a heater first."
const val COMMAND_TIMED_OUT = "The heater didn't respond in time, so the command was cancelled."
const val CANCELLED_BY_EMERGENCY = "Cancelled by the emergency stop."
const val CREDENTIALS_NOTICE = "Saved. Reconnecting to the heater to use the new details."
const val DEMO_ADDRESS = "DEMO"
const val DEMO_NAME = "Demo heater 8 kW"

// Task 11: programme persistence and the swipe-away exit
const val RESUME_MAX_AGE_S = 12 * 3600.0     // an older saved programme is not resumed
private const val APP_CLOSED = "the app was closed"
const val EXIT_WAIT_S = 30.0                  // longest exit() waits for the finish-and-disconnect
const val EXIT_CONFIRM_S = 3.0                // connected: how long leaving waits for the heater to confirm an ending
const val RESUMED_NOTICE_PREFIX = "The phone stopped the app — resumed "
const val STALE_PROGRAMME_NOTICE = "The saved programme was more than 12 hours old, so it wasn't resumed."
const val FAILED_RETRY_MAX_AGE_S = 30 * 60.0  // a failed ending is retried on start only this long after it failed
const val STALE_FAILED_ENDING_NOTICE =
    "The heater didn't confirm a programme's ending more than 30 minutes ago, so it wasn't tried again."
const val UNKNOWN_PROGRAMME_NOTICE =
    "The saved programme came from a different version of the app, so it wasn't resumed."

/** What [HeaterController.exit] did: left the heater, or is still waiting to send an owed ending first. */
enum class ExitOutcome { DONE, WAITING_FOR_HEATER }

val FAMILY_LABELS: Map<String, String> = mapOf(
    "AA55" to "AirHeaterBLE (AA55)", "AA55-enc" to "AirHeaterBLE (AA55, encrypted)",
    "AA66" to "AirHeaterBLE (AA66)", "AA66-enc" to "AirHeaterBLE (AA66, encrypted)",
    "CBFF" to "Sunster V2.1 (CBFF)", "NEO" to "Sunster Neo (DZ06)", "ABBA" to "HeaterCC (ABBA)",
    "HCALORY" to "Hcalory (MVP1)", "HCALORY2" to "Hcalory (MVP2)", "HCALORY12" to "Hcalory (MVP1.2)", "FDIK" to "FDIK A5.0",
    "HEATGENIE" to "HeatGenie / Boygu", "CRONUS" to "Webasto Cronus (readings only)",
)

/** Settings whose change needs a reconnect (Python api.CREDENTIALS). */
private val CREDENTIALS = listOf("pin", "neo_password", "mac_override")

/** Reject values the setting's own spec doesn't allow (the UI also limits them). */
internal fun checkSettingRange(p: Protocol, key: String, value: Int) {
    val spec = p.capabilities().settings.firstOrNull { it.key == key }
    requireNotNull(spec) { "'$key' is not supported by this heater, or not in its present state." }
    if (spec.kind == "action") return
    val ok = when (spec.kind) {
        "choice" -> value in (spec.options ?: emptyList()).map { it.first }
        "bool" -> value == 0 || value == 1
        else -> (spec.min == null || value >= spec.min) && (spec.max == null || value <= spec.max)
    }
    if (!ok) throw IllegalArgumentException("${spec.label}: $value is out of range.")
}

private class StepsReplaced : CancellationException("Replaced by a newer change")

private fun desc(e: Throwable): String = e.message?.takeIf { it.isNotEmpty() } ?: (e::class.simpleName ?: "Error")

private fun ms(seconds: Double): Long = (seconds * 1000.0).roundToLong()

/** Python `f"{x:.0f}"` (round half to even on the exact value). */
private fun fmt0(x: Double): String = BigDecimal(x).setScale(0, RoundingMode.HALF_EVEN).toPlainString()

/** Python's `f"{c}"` for a number the UI sent: whole numbers without ".0". */
private fun num(x: Double): String = if (x == kotlin.math.round(x) && !x.isInfinite()) x.toLong().toString() else x.toString()

private val HEX = "0123456789abcdef"

/** Python `bytes.hex(" ")`. */
private fun spacedHex(data: ByteArray): String {
    val sb = StringBuilder(data.size * 3)
    for ((i, b) in data.withIndex()) {
        if (i > 0) sb.append(' ')
        val v = b.toInt() and 0xFF
        sb.append(HEX[v shr 4]).append(HEX[v and 15])
    }
    return sb.toString()
}

/** A timeout (asyncio.TimeoutError in Python): an ordinary failure, never a cancellation. */
private class TimedOut(what: String) : IOException("$what timed out")

/** A heater to connect to, as the user (or a resumed programme) asked for it. */
private data class Target(val address: String, val name: String, val demo: Boolean)

/** What the controller last wrote to the programme store. */
private data class Persisted(val device: DeviceRef, val engine: EngineState, val exiting: Boolean)

/** How the notice and the log name what a saved engine state was doing. */
private fun resumedLabel(e: EngineState): String = when {
    e.active?.kind == "turbo" -> "turbo"
    e.active?.kind == "burn_off" -> "burn-off"
    e.active?.kind == "shutdown" -> "the shutdown burn-off"
    e.emergency?.state == "sending" -> "the emergency stop"
    e.finishing?.kind == "stop" -> "the stop"
    e.finishing != null -> "setting the heater back"
    else -> "the programme"
}

/**
 * @param transportFactory a transport for an address: [DEMO_ADDRESS] means the demo heater, and ""
 *   is asked for scanning only (Python's `factory(None)`).
 * @param saveConfig persists [config] (after a connect it holds last_device / last_device_name).
 * @param usageStoreFor the run-time / fuel store for a heater address (never asked for the demo).
 * @param hooks platform duties (keep-awake).
 * @param mono monotonic seconds; [wall] epoch seconds (log/history stamps, status age).
 * @param dispatcher a single-threaded dispatcher: every bit of controller state lives on it.
 */
class HeaterController(
    val config: AppConfig,
    private val transportFactory: (String) -> Transport,
    private val saveConfig: ((AppConfig) -> Unit)? = null,
    private val usageStoreFor: ((String) -> UsageStore)? = null,
    private val programStore: ProgramStore? = null,
    private val hooks: PlatformHooks = object : PlatformHooks {},
    private val mono: Mono = SystemMono,
    private val wall: () -> Double = { System.currentTimeMillis() / 1000.0 },
    private val dispatcher: CoroutineDispatcher,
) {
    // ------------------------------------------------------------------ state (dispatcher only)
    var programs: ProgramEngine = ProgramEngine { config }
        private set
    var usage: UsageTracker? = null                 // null until a heater is chosen
        private set
    private val stepJobs = mutableSetOf<Job>()      // level/target changes being made step by step
    private var programmePending: Triple<Protocol, String, Int>? = null
    private var stepUnsettled = false               // a step was sent whose effect hasn't been seen
    private var pressed = 0L to 0.0                 // reading number and time of the last programme press
    private var emergencyEpoch = 0                  // bumped by every emergency stop
    private var awake = false
    private var seq = 0
    private val logBuf = ArrayDeque<LogEntry>()
    private val events = ArrayDeque<ReportEvent>()     // the log without polls and bytes, for the support report
    private var described = ""
    private val historyBuf = ArrayDeque<HistoryPoint>()
    private var link = "idle"
    private var error: String? = null
    private var devices: List<DeviceInfo> = emptyList()
    private var scanning = false
    private var device: DeviceRef? = null
    private var burnDevice = config.lastDevice
    private var demo = false
    private var proto: Protocol? = null
    private var transport: Transport? = null
    private var reassembler: Reassembler? = null   // one per connection attempt
    private var linkUp = false                      // the current transport's connect returned and no loss since
    private var attempt = 0                         // connect-attempt token: callbacks from other attempts are ignored
    private var lostToken = 0                       // the attempt whose link was reported lost while reconnecting
    private var installs = 0                        // bumped each time a connect installs a transport
    private var statusAt: Double? = null
    private var lastHist = 0.0
    private var detectQ: Channel<ByteArray>? = null
    private var unsupportedFamily: String? = null   // the last detection recognised a family we can't speak
    private var fresh = false                       // a status arrived since the last (re)connect
    private var clockDue = 0.0                      // when auto_sync_clock may next run; 0 on a new connection
    private var lastPower: Pair<Boolean, Double>? = null   // (on, mono) of the last power command
    private var lastHeaterTank: Double? = null
    private var gen = 0                             // connect generation; bumps supersede older attempts
    private var connectJob: Job? = null
    private var userDisconnect = true
    private var pollJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectWaiting = false            // the reconnect loop is waiting (connect or back-off)
    private var quiet = false                       // no questions while the heater's PIN is being changed
    private var lastProgress = 0.0                  // mono: when the link came up, or the last status arrived (watchdog)
    private val wlock = Mutex()                     // one write at a time
    private val cmdLock = Mutex()                   // one command's frames never interleave with another's
    private val connectGate = Mutex()               // connect / disconnect are single-flight
    private val kickGate = Mutex()                  // kickReconnect is single-flight
    private val cmdJobs = LinkedHashSet<Job>()      // so an emergency stop can cancel them
    private var notice: String? = null              // resume / discard notices
    private var leaving = APP_CLOSED               // why the link is being closed, for the log
    private var exitPending = false                 // exit() is waiting to send an owed ending before it leaves
    private var exitJob: Job? = null
    private var wanted: Target? = null              // the connection asked for last (null: none, or leaving)
    private var requests = 0                        // bumped by every connect, reconnect, disconnect and exit request
    private var finishJob: Deferred<Unit>? = null   // the programmes' ending batch in flight: never cut short
    private var persistedKnown = false              // this controller has written the programme store
    private var persisted: Persisted? = null        // what it last wrote
    private var keptSaved = false                   // leaveKeepingSaved() left a file that this session has not rewritten
    private var persistFrozen = false               // shutting down: what is saved now stays for resumeSaved()

    private val _snapshot = MutableStateFlow(buildSnapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    // Pocket alerts, raised from every published snapshot (not only the ones a collector happens to see:
    // a StateFlow conflates, and a failed ending's snapshot can be replaced within a few milliseconds).
    private val alertRules = AlertRules()
    private var alertPrev: Snapshot? = null
    private var voltageIgnored = false
    private val _alerts = MutableSharedFlow<Alert>(replay = 0, extraBufferCapacity = 64)
    val alerts: SharedFlow<Alert> = _alerts.asSharedFlow()
    private val _history = MutableStateFlow<List<HistoryPoint>>(emptyList())
    val history: StateFlow<List<HistoryPoint>> = _history.asStateFlow()
    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()
    private val statusSeqFlow = MutableStateFlow(0L)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e ->
        addLog("error", note = "Internal error: ${desc(e)}")
    })

    init {
        // status age keeps growing while readings are missing: republish once a second
        scope.launch {
            while (true) {
                delay(1000)
                if (link != "idle") publish()
            }
        }
    }

    // ------------------------------------------------------------------ public
    suspend fun scan(timeoutS: Double = 6.0): CmdResult = onLoop {
        if (!scanning) {
            scanning = true
            error = null
            publish()
            scope.launch { doScan(timeoutS) }
        }
        CmdResult(true)
    }

    /** What a message calls a heater: the name you gave it, in curly quotes so that the log can leave it out. */
    private fun called(address: String, name: String): String = config.heaterNames[address]?.let { "“$it”" } ?: name

    // A different address must not replace the single saved programme while a stop is owed.
    private fun switchWarning(address: String): String? {
        val current = device
        val (name, pending) = if (current != null) {
            if (demo || current.address == address) return null
            called(current.address, current.name) to programs.saveState()
        } else {
            val saved = try { programStore?.load() } catch (e: Exception) {
                return "Could not check the previous heater's saved programme. Check the heater before switching."
            } ?: return null
            if (saved.address == address || saved.version != SavedProgramme.VERSION ||
                wall() - saved.savedAtWall > RESUME_MAX_AGE_S) return null
            called(saved.address, saved.name) to saved.engine
        }
        // Only a connected heater can finish its active programme as part of switching.
        if (pending.restoreOwed() || ((current == null || link != "connected" || !fresh) && pending.needsRestore())) {
            return "Cannot switch heaters. $name has not confirmed its previous setting. " +
                "Reconnect to it to finish restoring the setting."
        }
        if (!pending.stopOwed()) return null
        return "Cannot switch heaters. $name may still be running. Check it at the controller and reconnect to it to confirm the stop."
    }

    suspend fun connect(address: String, name: String? = null): CmdResult = onLoop {
        switchWarning(address)?.let { setError(it); return@onLoop CmdResult(false, it) }
        requestConnect(Target(address, name ?: address, demo = false))
        CmdResult(true)
    }

    suspend fun startDemo(): CmdResult = onLoop {
        switchWarning(DEMO_ADDRESS)?.let { setError(it); return@onLoop CmdResult(false, it) }
        requestConnect(Target(DEMO_ADDRESS, DEMO_NAME, demo = true))
        CmdResult(true)
    }

    suspend fun disconnect(): CmdResult = onLoop {
        leaving = "you pressed Disconnect"
        requests += 1                               // connects queued before this are void
        wanted = null
        val job = scope.async {
            val pending = programs.saveState()
            if (device == null && keptSaved && (pending.stopOwed() || pending.needsRestore())) return@async
            if (device != null && !demo && (pending.stopOwed() || pending.restoreOwed() ||
                    (!hasTimedProgramme() && pending.needsRestore()))) {
                finishPrograms()
                awaitConfirmation()
                val remaining = programs.saveState()
                if (remaining.stopOwed() || remaining.needsRestore() || endingFailed()) {
                    val name = device?.let { called(it.address, it.name) }
                    persist()
                    leaveKeepingSaved()
                    setError(if (remaining.needsRestore() || remaining.finishing?.kind == "restore")
                        "The previous setting for $name was not confirmed. Check the heater and reconnect to it."
                    else "The stop for $name was not confirmed. It may still be running. Check the heater and reconnect to it.")
                } else doDisconnect()
            } else if (hasTimedProgramme() && !demo) {
                persistTimedProgramme()
                doDisconnectWithoutEnding()
            } else {
                doDisconnect()
                if (keptSaved) clearSaved()             // the user's own disconnect: a failed ending kept earlier is not retried
            }
        }
        val failure = awaitDetached(job, 10.0, "Disconnecting")
        if (failure == null) CmdResult(true) else CmdResult(false, desc(failure))
    }

    suspend fun clearError() = onLoop {
        error = null
        publish()
    }

    suspend fun clearLog() = onLoop {
        logBuf.clear()
        events.clear()
        _log.value = emptyList()
        publish()
    }

    suspend fun power(on: Boolean): CmdResult = onLoop {
        if (on && programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)   // the real reason first
        val last = lastPower
        if (last != null && last.first != on && mono.now() - last.second < POWER_REVERSAL_S) {
            // e.g. a double-tapped Stop: never flip a combustion heater straight back
            return@onLoop CmdResult(false, STILL_RESPONDING)
        }
        // A refused tap (e.g. out of range) must not cancel a programme's owed restore or stop.
        refusal(stop = !on)?.let { return@onLoop it }
        if (on && proto?.state?.phase == "priming") {
            return@onLoop CmdResult(false, "Stop priming the fuel pump first.")
        }
        if (on && proto?.state?.phase in setOf("cooldown", "shutting_down")) {
            return@onLoop CmdResult(false, "The heater is cooling down. Start it again once it has finished.")
        }
        programs.userOverride()                      // no suspension between the checks and this
        // A stop is detached from its caller (no engine retries a plain Stop); the latch is set
        // when the frames have gone out, even if nobody is waiting any more.
        if (on) programs.noteStart(mono.now())
        val res = command({ it.cmdPower(on) }, if (on) "power on" else "power off",
            detached = !on, stop = !on, startLatch = on, onSent = { lastPower = on to mono.now() })
        publish()
        res
    }

    // user changes win over any running programme (turbo, burn-off, shutdown)
    suspend fun setMode(mode: String): CmdResult = userChange("mode $mode") { it.cmdMode(mode) }

    suspend fun setLevel(n: Int): CmdResult =
        userChange("level $n", "level", n.toDouble()) { it.cmdLevel(n) }

    suspend fun setTemp(c: Double): CmdResult {
        if (!c.isFinite()) return CmdResult(false, "Invalid target temperature.")
        return userChange("target ${num(c)}°C", "temperature", c) { it.cmdTemp(c) }
    }

    suspend fun primePump(start: Boolean): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)
        refusal(stop = !start)?.let { return@onLoop it }
        val p = proto!!
        if (!p.capabilities().supportsPriming) {
            return@onLoop CmdResult(false, "Fuel pump priming is not supported by this heater.")
        }
        if (start) {
            if (programs.busy()) {
                return@onLoop CmdResult(false, "Wait for the active programme to finish before priming.")
            }
            if ((p.state.errorCode ?: 0) !in p.capabilities().primeFaults + 0 || p.state.phase == "fault") {
                return@onLoop CmdResult(false, "Clear the heater fault before priming the fuel pump.")
            }
            if (p.state.powerOn == true || p.state.phase !in setOf("off", "standby") ||
                (p is HeatGenieProtocol && p.state.phaseRaw != 5)
            ) {
                return@onLoop CmdResult(false, "Fuel pump priming is only allowed when the heater is in standby.")
            }
            if (p is HeatGenieProtocol && (p.pumpActive || p.fanActive || p.glowPlugActive)) {
                return@onLoop CmdResult(false, "Wait until the heater fan, glow plug, and pump are off before priming.")
            }
        }
        if (p is HeatGenieProtocol) {
            return@onLoop runHeatGeniePrime(p, start)
        }
        command({ it.cmdPrime(start) }, if (start) "prime pump" else "stop priming", detached = !start, stop = !start)
    }

    suspend fun setSetting(key: String, value: Int): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)
        val res = command({ p ->
            checkSettingRange(p, key, value)
            p.cmdSetting(key, value)
        }, "setting $key=$value", keepSteps = true)
        heaterTank(mapOf(key to value))?.takeIf { res.ok }?.let { (_, litres) ->
            lastHeaterTank = litres
            usage?.let { syncTank(it, litres) }
            publish()
        }
        res
    }

    /** Give the heater a new PIN. Kept here only once the heater has taken it; until then the old one stays in use. */
    suspend fun changePin(new: String): CmdResult =
        if (!Regex("[0-9]{4}").matches(new)) CmdResult(false, "The PIN must be four digits.")
        else credentialCommand("PIN change", { it.pinChange.isNotEmpty() }) { p ->
            val old = p.pin
            val pin = new.toInt()
            if (askPin(p, pin) == true) p.pin = pin
            if (askPin(p, pin) != true) {                                 // once more, to be sure
                val back = p.pin == old || askPin(p, old) == true
                if (back) p.pin = old
                error(
                    if (back) "The heater didn't take the new PIN, so the old one still applies. Is its controller in Bluetooth pairing mode?"
                    else "The heater took the new PIN, then stopped answering. The app keeps the new PIN; if it doesn't connect with it, enter the old one in Settings.",
                )
            }
            pin
        }

    /** Everything back to the factory settings, the PIN included. */
    suspend fun factoryReset(): CmdResult = credentialCommand("factory reset", { it.factoryReset }) { p ->
        for (f in p.cmdFactoryReset()) write(p.writeUuid, f, "factory reset")
        delay(3_000)
        if (askPin(p, FACTORY_PIN) == true) FACTORY_PIN else {
            check(askPin(p, p.pin) == true) { "The heater stopped answering after the reset. Reconnect with the factory PIN, 1234." }
            p.pin
        }
    }

    /** [make] returns the PIN the heater now answers to; it is saved even if nobody is waiting any more. */
    private suspend fun credentialCommand(label: String, has: (Capabilities) -> Boolean, make: suspend (Protocol) -> Int): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)
        refusal()?.let { return@onLoop it }
        val p = proto!!
        if (!has(p.capabilities())) return@onLoop CmdResult(false, "This heater doesn't support that over Bluetooth.")
        if (programs.busy()) return@onLoop CmdResult(false, "Wait for the active programme to finish first.")
        // a running heater must never be left with a PIN the stop button doesn't know
        if (p.state.powerOn == true) return@onLoop CmdResult(false, "Stop the heater first.")
        val job = scope.async { quietly(p, make) }
        val failure: String = try {
            if (withTimeoutOrNull(30_000) { job.await(); true } == true) return@onLoop CmdResult(true)
            job.cancel()
            COMMAND_TIMED_OUT
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            CANCELLED_BY_EMERGENCY
        } catch (e: Exception) {
            desc(e)
        }
        addLog("error", note = "$label failed: $failure")
        CmdResult(false, failure)
    }

    /** Run with the regular questions held back: an answer to one of them must not be taken for this one's. */
    private suspend fun quietly(p: Protocol, make: suspend (Protocol) -> Int) {
        val job = currentCoroutineContext()[Job]!!
        val before = p.pin
        var done = false
        cmdJobs += job
        try {
            cmdLock.withLock {
                quiet = true
                p.tryingPin = true
                delay(1_000)
                p.pin = make(p)
                done = true
            }
        } finally {
            // the PIN it answered to last is the one to keep, even if something went wrong after that
            if (done || p.pin != before) {
                config.set("pin", JsonPrimitive(p.pin))
                try {
                    saveConfig?.invoke(config)
                } catch (e: Exception) {
                    addLog("error", note = "The PIN couldn't be saved: ${desc(e)}")
                }
            }
            quiet = false
            p.endPinTry()
            cmdJobs -= job
        }
    }

    /** True: the heater takes this PIN; false: it refused; null: no answer. */
    private suspend fun askPin(p: Protocol, pin: Int): Boolean? {
        for (f in p.tryPin(pin)) write(p.writeUuid, f, "PIN check")
        repeat(30) {
            delay(100)
            p.pinAnswer?.let { return it }
        }
        return null
    }

    /** Save, run or delete one of the heater's saved targets. */
    suspend fun scene(action: String, scene: Int, temp: Int? = null, diff: Int? = null): CmdResult =
        if (action == "run") userChange("scene run") { it.cmdScene(action, scene, temp, diff) }
        else onLoop {
            if (programs.emergencyActive()) CmdResult(false, EMERGENCY_BUSY)
            else command({ it.cmdScene(action, scene, temp, diff) }, "scene $action", keepSteps = true)
        }

    /** Replace the heater's own timers with these. */
    suspend fun setTimers(items: List<Timer>): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)
        command({ it.cmdTimers(items) }, "timers", keepSteps = true)
    }

    // programmes ---------------------------------------------------------------
    suspend fun turbo(minutes: Double? = null): CmdResult = onLoop {
        if (minutes != null && (!minutes.isFinite() || minutes < 0.0 || minutes > 240.0)) {
            return@onLoop CmdResult(false, "Invalid turbo duration.")
        }
        val m = (minutes ?: config.turboMinutes.toDouble()).takeIf { it != 0.0 }   // 0 = until changed
        programCall({ p, now -> programs.startTurbo(p.state, now, m) }, "turbo", requiresLevel = true)
    }

    suspend fun burnOffNow(minutes: Double? = null): CmdResult = onLoop {
        if (minutes != null && (!minutes.isFinite() || minutes < 1.0 || minutes > 60.0)) {
            return@onLoop CmdResult(false, "Invalid burn-off duration.")
        }
        programCall({ p, now -> programs.startBurnOff(p.state, now, minutes) }, "burn-off", requiresLevel = true)
    }

    /** The Stop button: the shutdown sequence (burn-off first if enabled). */
    suspend fun stopHeater(skipBurnOff: Boolean = false): CmdResult = onLoop {
        programCall({ p, now -> programs.requestStop(p.state, now, skipBurnOff || !p.canAutoBurn()) }, "stop")
    }

    suspend fun cancelProgram(): CmdResult = onLoop {
        programCall({ p, now -> programs.cancel(p.state, now) }, "cancel programme")
    }

    /**
     * Fuel off now: cancels every programme and queued command, bypasses the latch and freshness
     * gate, and keeps re-sending stop until the heater confirms. Queued while the link is down.
     */
    suspend fun emergencyStop(): CmdResult = onLoop {
        val p = proto
        p?.controlsLocked?.let { return@onLoop CmdResult(false, it) }   // read-only: no frame could be built, so none is claimed
        if (device != null && (link in setOf("connecting", "detecting", "reconnecting") ||
                (link == "connected" && userDisconnect))) {
            // can't send now: arm it so the stop goes out with the first reading once connected (the
            // protocol may not be known yet: a resumed programme's heater that hasn't answered so far)
            programs.emergencyStop(mono.now())
            emergencyEpoch += 1
            cancelCommands(null)
            lastPower = false to mono.now()
            info("EMERGENCY STOP queued: it will be sent as soon as the heater connects.")
            return@onLoop CmdResult(true, queued = true)
        }
        if (p == null || link != "connected") return@onLoop CmdResult(false, NOT_CONNECTED)
        // Arm everything here, before anything can be scheduled in between; only the writes run detached.
        emergencyEpoch += 1                          // anything queued before this point is void
        programs.emergencyStop(mono.now())
        cancelCommands(null)                         // nothing queued may follow the stop
        p.commandsCancelled()
        val frames = try {
            p.cmdPower(false)
        } catch (e: IllegalArgumentException) {      // e.g. HeaterCC: a stop toggle is already on its way
            emptyList()
        }
        for (f in frames) p.noteSending(f)           // now: the cancelled commands' clean-up runs before the write
        lastPower = false to mono.now()
        info("EMERGENCY STOP: sending fuel off, every programme cancelled. The fan keeps running to cool the heater.")
        val job = scope.async { for (f in frames) write(p.writeUuid, f, "EMERGENCY STOP") }
        val failure = awaitDetached(job, 10.0, "Emergency stop")
        if (failure != null) {
            val msg = desc(failure)
            addLog("error", note = "Emergency stop: $msg")
            return@onLoop CmdResult(false, msg)
        }
        CmdResult(true)
    }

    // run time & fuel -------------------------------------------------------------
    suspend fun refill(litresAdded: Double? = null): CmdResult = onLoop {
        val res = usageCall { it.refill(litresAdded) }
        if (!res.ok) return@onLoop res
        val done = res.copy(factor = usage?.factor)             // so the UI can say how it calibrated
        if (offers("reset_fuel")) tellHeater(done, "reset_fuel", 0, "fuel level") else done     // the heater keeps a gauge of its own
    }

    suspend fun addFuel(litres: Double?): CmdResult = onLoop {
        if (litres == null || !litres.isFinite() || litres <= 0) CmdResult(false, "Enter how much you added.")
        else usageCall { it.addFuel(litres) }
    }

    private fun offers(key: String): Boolean {
        val p = proto ?: return false
        return link == "connected" && fresh && p.controlsLocked == null && p.stopOnly == null && p.capabilities().settings.any { it.key == key }
    }

    private suspend fun tellHeater(res: CmdResult, key: String, value: Int, what: String): CmdResult {
        val sent = setSetting(key, value)
        return if (sent.ok) res else res.copy(notice = "Saved in the app, but the heater didn't take the $what: ${sent.error}")
    }

    private fun syncTank(u: UsageTracker, litres: Double) {
        val oldTank = u.tankL
        val oldFuel = u.fuelLeftL
        val used = u.usedSinceRefill
        u.setTank(litres)
        val wasFull = oldTank != null && oldFuel != null && kotlin.math.abs(oldFuel - oldTank) < 0.05
        val wasUnmodifiedBurn = oldTank != null && oldFuel != null && used > 0.0 &&
            kotlin.math.abs((oldTank - oldFuel) - used) < 0.05
        if (wasFull && u.tankL != null) {
            u.setFuelLeft(u.tankL!!)
        } else if (wasUnmodifiedBurn && u.tankL != null) {
            u.setFuelLeft(maxOf(0.0, u.tankL!! - used))
        }
    }

    /** The tank size, in the app and, where the heater has that size too, in the heater. */
    suspend fun setTank(litres: Double): CmdResult = onLoop {
        val res = usageCall { syncTank(it, litres) }
        val (key, now) = heaterTank(proto?.state?.settings) ?: return@onLoop res
        val tank = usage?.tankL ?: return@onLoop res
        if (!res.ok || kotlin.math.abs(now - tank) < 0.01 || !offers(key)) return@onLoop res
        val index = HEATER_TANKS.getValue(key).entries.firstOrNull { kotlin.math.abs(it.value - tank) < 0.01 }?.key ?: return@onLoop res
        tellHeater(res, key, index, "tank size")
    }

    suspend fun setFuelLeft(litres: Double): CmdResult = onLoop { usageCall { it.setFuelLeft(litres) } }

    suspend fun setRates(lphMin: Double, lphMax: Double): CmdResult = onLoop {
        usageCall { u ->
            u.setRates(lphMin, lphMax)
            proto?.let {
                val (low, top) = it.capabilities().levelRange
                u.refreshRate(it.state, top, low)
            }
        }
    }

    suspend fun resetRunTotal(): CmdResult = onLoop { usageCall { it.resetTotal() } }

    suspend fun setFuelType(type: String): CmdResult = onLoop {
        if (type !in setOf("diesel", "red_diesel", "winter_diesel", "kerosene", "hvo")) {
            return@onLoop CmdResult(false, "Unknown fuel type.")
        }
        config.set("fuel_type", kotlinx.serialization.json.JsonPrimitive(type))
        try { saveConfig?.invoke(config) } catch (_: Exception) {}
        usage?.let { u ->
            u.setFuelType(type)
            proto?.let {
                val (low, top) = it.capabilities().levelRange
                u.refreshRate(it.state, top, low)
            }
        }
        publish()
        CmdResult(true)
    }

    suspend fun resetSoot(): CmdResult = onLoop { usageCall { it.resetSoot() } }

    /** Push changed app settings into the live protocol / trackers. */
    suspend fun applyOptions() = onLoop { applyOptionsNow() }

    /** The phone is about to stop the app (Windows: suspend): finish programmes now, as leaving does. */
    suspend fun prepareForSleep() = onLoop {
        val job = scope.async { finishPrograms() }
        awaitDetached(job, SLEEP_FINISH_S, "Finishing programmes")   // keeps running after the timeout
        Unit
    }

    /** Reconnect to the current device (e.g. after its PIN changed). False if none. */
    suspend fun reconnect(): Boolean = onLoop { reconnectNow() }

    /**
     * Bluetooth came back (or the service restarted): stop waiting for the current background attempt
     * or back-off and try again at once. Does nothing unless the link is reconnecting.
     */
    suspend fun kickReconnect() = onLoop {
        // Detached from the caller: once the old loop is cancelled a new one must start, even if the
        // caller goes away while the old one is still releasing its attempt (up to 5 s).
        val job = scope.async { kickNow() }
        awaitDetached(job, 10.0, "Reconnect")
        Unit
    }

    private suspend fun kickNow() = kickGate.withLock {   // two kicks at once (Bluetooth on + service restart): one loop
        if (userDisconnect || link != "reconnecting") return@withLock
        val job = reconnectJob
        if (job != null && !job.isCompleted) {
            // isActive on purpose: only a loop that is still running and mid-handshake is left alone;
            // one already being cancelled is joined below like any other
            if (job.isActive && !reconnectWaiting) return@withLock   // mid-handshake: it is already getting there
            job.cancelAndJoin()                       // also waits for a loop that is already being cancelled
        }
        // re-check after the join: the link may have been dropped, or another loop started
        if (userDisconnect || link != "reconnecting") return@withLock
        val now = reconnectJob
        if (now !== job && now != null && !now.isCompleted) return@withLock
        info("Trying to reconnect now")
        startReconnectLoop()
    }

    /**
     * The platform says the link is gone but its disconnect callback was not delivered (Bluetooth switched
     * off): treat it as a loss now. Runs the same path as a reported disconnect (reconnecting, owed endings
     * kept, the loss alerted) and releases the dead link. Does nothing unless connected or detecting.
     */
    suspend fun linkLost() = onLoop {
        if (demo) return@onLoop Unit                // the demo heater is simulated: Bluetooth state is none of its business
        val job = scope.async { dropLink("Bluetooth turned off or the link went away") }
        awaitDetached(job, 10.0, "Link lost")
        Unit
    }

    /** api.py `set_config`: coerce known keys, save, apply, and reconnect when credentials changed. */
    suspend fun setConfig(patch: JsonObject): ConfigResult = onLoop {
        val before = CREDENTIALS.associateWith { config[it] }
        for ((key, value) in patch) {
            if (key in AppConfig.DEFAULTS) config.set(key, value)
        }
        try {
            saveConfig?.invoke(config)
        } catch (e: Exception) {
            // like Python's OSError: an unsaved setting still applies for this session
        }
        if (!config.diagnosticsLog && (logBuf.isNotEmpty() || events.isNotEmpty())) {
            logBuf.clear()
            events.clear()
            _log.value = emptyList()
        }
        applyOptionsNow()
        publish()
        val changed = CREDENTIALS.any { config[it] != before[it] }
        val notice = if (changed && reconnectNow()) CREDENTIALS_NOTICE else null
        ConfigResult(config.toMap(), notice)
    }

    /** The support report (support.py): the same text as Windows, with nothing in it that identifies the heater or its owner. */
    suspend fun supportReport(version: String, revision: String, system: String, zone: ZoneId = ZoneId.systemDefault()): String = onLoop {
        formatSupportReport(buildSnapshot(), historyBuf.toList(), events.toList(), version, revision, system,
            java.time.Instant.ofEpochMilli((wall() * 1000).toLong()), config.diagnosticsLog, zone)
    }

    /** api.py `export_log` text (header lines, then one line per log entry); writing the file is the app's job. */
    fun exportLogText(
        appName: String = APP_NAME,
        version: String = APP_VERSION,
        revision: String = "source",
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = formatExportLog(snapshot.value, log.value, appName, version, revision, zone)

    /**
     * Android stopped the app while a programme was running: pick it up again. Call it first, on a new
     * controller (service restart or app start). A programme saved more than 12 h ago, or by another
     * version, is discarded with a notice. Otherwise its engine state is loaded (moved onto this process's
     * clock, so wall time that passed meanwhile counts) and the controller waits for that heater in the
     * background; the engine acts on it from the first status, so an ending that fell due goes out then.
     * An ending that had visibly failed is tried again. If the app was stopped while an exit was waiting
     * for the heater, the exit carries on: the ending goes out on the first fresh status, then it leaves.
     * True if a programme is being resumed.
     *
     * Clock accuracy: the shift `(monoNow − savedAtMono) − (wallNow − savedAtWall)` is exact while the
     * wall clock runs steadily. A wall-clock change between save and resume (set by hand, or an NTP step)
     * moves the programme's end by that change: put forward, it ends that much earlier; put back, the
     * elapsed wall time is taken as zero, so the programme keeps the time it had left when saved and is
     * never extended beyond it (the time the app was dead is then not counted). Within one process
     * (monotonic clock unchanged) the same rule over-shifts by at most the time since the save.
     */
    suspend fun resumeSaved(): Boolean = onLoop {
        val store = programStore ?: return@onLoop false
        val saved = try {
            store.load()
        } catch (e: Exception) {
            addLog("error", note = "Couldn't read the saved programme: ${desc(e)}")
            null
        } ?: return@onLoop false
        val refused = when {
            saved.version != SavedProgramme.VERSION -> UNKNOWN_PROGRAMME_NOTICE
            wall() - saved.savedAtWall > RESUME_MAX_AGE_S -> STALE_PROGRAMME_NOTICE
            // the user may have changed the heater from its own panel since: don't override or stop it hours later
            saved.engine.finishing?.state == "failed" && wall() - saved.savedAtWall > FAILED_RETRY_MAX_AGE_S ->
                STALE_FAILED_ENDING_NOTICE
            else -> null
        }
        if (refused != null) {
            notice = refused
            info(refused)
            clearSaved()
            return@onLoop false
        }
        // R16: the saving process's monotonic clock had another origin; time the app was dead counts
        val away = maxOf(0.0, wall() - saved.savedAtWall)
        var engine = saved.engine.shifted((mono.now() - saved.savedAtMono) - away)
        val act = engine.active
        if (act != null && act.endsAt == null && act.durationS != null && away >= 15.0) {
            engine = engine.copy(active = act.copy(endsAt = act.startedAt + act.durationS))
        }
        val f = engine.finishing
        if (f != null && f.state == "failed") {
            // the heater never confirmed this ending: try it again, from the first status
            engine = engine.copy(finishing = f.copy(state = "running", attempts = 1, last = mono.now() - FINISH_RETRY_S))
        }
        engine = ProgramEngine { config }.also { it.loadState(engine); it.retryOwed(mono.now()) }.saveState()
        if (!ProgramEngine { config }.also { it.loadState(engine) }.busy()) {
            clearSaved()                             // nothing left to do (e.g. only a confirmed emergency)
            return@onLoop false
        }
        requests += 1
        val req = requests
        wanted = Target(saved.address, saved.name, demo = false)
        if (saved.exitRequested) exitPending = true  // the user had already asked to leave
        val job = scope.async {
            beginBackground(req, engine, RESUMED_NOTICE_PREFIX + resumedLabel(engine), exiting = saved.exitRequested)
        }
        awaitDetached(job, BEGIN_WAIT_S, "Resuming")
        true
    }

    /**
     * The app is swiped away (closing the Windows app). Connected: finish programmes (on_exit: restore
     * first, stop now) and give the heater [EXIT_CONFIRM_S] to confirm; confirmed (or nothing was running):
     * disconnect, clear the saved programme -> [ExitOutcome.DONE]. Otherwise an ending is still owed —
     * not confirmed yet, the heater out of reach, or an emergency stop still in its watch window:
     * `snapshot.exitPending` is set (and saved, so a restart carries on leaving), the controller keeps
     * (re)connecting, the engine keeps re-sending the ending, and it disconnects once the heater matches
     * -> [ExitOutcome.WAITING_FOR_HEATER]. If the ending visibly fails (`program.finishing == "failed"`) it
     * still leaves, but keeps the saved programme so the next start tries again. `exitPending` clears when
     * it has left. Connects queued before this are void.
     */
    suspend fun exit(why: String = APP_CLOSED): ExitOutcome = onLoop {
        leaving = why
        val job = scope.async { doExit() }
        val failure = awaitDetached(job, EXIT_WAIT_S, "Exiting")
        when {
            failure == null -> job.await()
            !job.isCompleted -> {                    // still finishing: it carries on; leaving is announced by exitPending
                exitPending = true
                publish()
                ExitOutcome.WAITING_FOR_HEATER
            }
            else -> {
                addLog("error", note = "Exiting failed: ${desc(failure)}")
                ExitOutcome.DONE
            }
        }
    }

    /** Stop waiting for the heater (the notification's Abandon): disconnect now and forget the programme. */
    suspend fun abandonExit() = onLoop {
        leaving = "you pressed Abandon"
        requests += 1
        wanted = null
        exitPending = false
        val job = scope.async {
            doDisconnect()
            clearSaved()
        }
        awaitDetached(job, 10.0, "Disconnecting")
        Unit
    }

    /**
     * Leave now without waiting for the heater (the app left the screen, "Disconnect at once"): the ending is sent once if
     * the link is up (no wait for the heater to confirm, no retries), then the link is closed. An ending that was not
     * confirmed delivered, or an unfinished programme (out of range), stays saved: [resumeSaved] carries on when the app is
     * opened again. With nothing owed it is a plain disconnect that clears the saved programme.
     */
    suspend fun disconnectKeepingEnding(): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)   // an emergency stop in flight is never abandoned
        leaving = "the app left the screen"
        requests += 1                               // connects queued before this are void
        wanted = null
        val job = scope.async {
            if (hasTimedProgramme() && !demo) {
                persistTimedProgramme()
                doDisconnectWithoutEnding()
            } else {
                if (link == "connected") finishPrograms()
                exitPending = false
                if (owesEnding()) leaveKeepingSaved() else {
                    doDisconnect()
                    clearSaved()
                }
            }
        }
        val failure = awaitDetached(job, 10.0, "Disconnecting")
        if (failure == null) CmdResult(true) else CmdResult(false, desc(failure))
    }

    suspend fun clearNotice() = onLoop {
        notice = null
        publish()
    }

    /**
     * The service is torn down. Programmes are finished first (before anything that can wait) and the
     * heater gets [EXIT_CONFIRM_S] to confirm, then the link is closed. A programme whose ending is still
     * owed (unconfirmed, out of reach, or visibly failed) stays saved for [resumeSaved]; otherwise the
     * saved programme is cleared.
     */
    suspend fun shutdown() {
        try {
            onLoop {
                requests += 1                        // connects queued before this are void
                wanted = null
                val job = scope.async {
                    if (link == "connected") {
                        finishPrograms()
                        awaitConfirmation()
                    }
                    if (owesEnding() || endingFailed()) leaveKeepingSaved() else {
                        val left = device == null && keptSaved   // already left, with a programme saved for next time
                        doDisconnect()
                        if (!left) clearSaved()
                    }
                }
                awaitDetached(job, 20.0, "Disconnecting")
            }
        } finally {
            scope.cancel()
        }
    }

    // ------------------------------------------------------------------ internals
    private suspend fun <T> onLoop(block: suspend CoroutineScope.() -> T): T = withContext(dispatcher, block)

    /** Check the originating screen or notification on the same dispatcher that starts the command. */
    suspend fun forHeater(address: String?, action: suspend (HeaterController) -> CmdResult): CmdResult = onLoop {
        if (address.isNullOrBlank() || address != device?.address) {
            return@onLoop CmdResult(false, "The heater changed. Check the current heater and try again.")
        }
        action(this@HeaterController)
    }

    /**
     * Waits up to [timeoutS] for a job that must not be abandoned with its caller (Python's
     * `fut.result(timeout)` without a cancel): the job keeps running after a timeout. Returns the
     * failure, or null on success.
     */
    private suspend fun awaitDetached(job: Deferred<*>, timeoutS: Double, what: String): Throwable? = try {
        if (withTimeoutOrNull(ms(timeoutS)) { job.await(); true } == null) TimedOut(what) else null
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()    // our caller was cancelled: let that propagate
        e                                           // the job itself was cancelled
    } catch (e: Exception) {
        e
    }

    private fun nextSeq(): Int {
        seq += 1
        return seq
    }

    private fun publish() {
        persist()
        val s = buildSnapshot()
        raiseAlerts(s)                              // before the snapshot: a collector that sees "idle" has the alert queued
        _snapshot.value = s
    }

    private fun raiseAlerts(s: Snapshot) {
        val prev = alertPrev
        alertPrev = s
        try {
            for (a in alertRules.next(prev, s)) _alerts.tryEmit(a)
            val v = s.state?.voltage
            val bad = v != null && plausibleVoltage(v) == null && s.link == "connected"
            val first = bad && !voltageIgnored
            voltageIgnored = bad                    // before logging: the log line publishes again
            if (first) info("Ignoring an implausible supply voltage reading ($v V)")
        } catch (e: Exception) {
            // an alert rule must never break publishing
        }
    }

    private fun buildSnapshot(): Snapshot {
        val p = proto
        val fam = p?.family
        val label = fam?.let { FAMILY_LABELS[it] ?: it }
        val at = statusAt
        return Snapshot(
            seq = seq, link = link, demo = demo, device = device, family = fam,
            familyLabel = if (label != null && demo) "Demo heater (every feature)" else label,
            state = p?.state?.copyDeep(),
            caps = p?.capabilities(),
            statusAge = at?.let { pyRound1(wall() - it) },
            fresh = fresh,
            // Before the heater is identified (a resumed programme waiting for it) there is no state, but what the
            // engine owes is still shown: the UI needs it for the emergency stop and the "Stop trying" warning.
            program = if (p != null) programs.status(p.state, mono.now())
                else if (device != null && link != "idle") programs.status(HeaterState(), mono.now()) else null,
            usage = usage?.snapshot(),
            devices = devices, scanning = scanning, error = error, notice = notice, exitPending = exitPending,
            controlsLocked = p?.controlsLocked, stopOnly = p?.stopOnly, openModes = p?.openModes().orEmpty(),
            programmeEligibility = p?.supportsProgrammes(),
            ownName = device?.let { config.heaterNames[it.address] },
            shown = shown(p, config.units).copy(clock12h = config.clock12h, labelFuel = config.labelFuel, labelSoot = config.labelSoot),
        )
    }

    private fun addLog(dir: String, data: ByteArray = ByteArray(0), note: String = "") {
        if (!config.diagnosticsLog) {
            publish()                               // logging is off: nothing recorded, everything else carries on
            return
        }
        logBuf.addLast(LogEntry(nextSeq(), wall(), dir, spacedHex(data), note))
        while (logBuf.size > LOG_MAX) logBuf.removeFirst()
        _log.value = logBuf.toList()
        if (dir != "rx" && note.isNotEmpty() && !(dir == "tx" && (note in POLLS || note.startsWith("probe ")))) {
            event(when (dir) { "tx" -> "Sent: "; "error" -> "Error: "; else -> "" } + note)
        }
        publish()
    }

    private fun event(text: String) {
        if (!config.diagnosticsLog) return
        val label = proto?.family?.let { FAMILY_LABELS[it] ?: it }
        events.addLast(ReportEvent(wall(), hideName(hideName(text, device?.name, label), config.lastDeviceName, label)))
        while (events.size > KEPT_EVENTS) events.removeFirst()
    }

    private fun info(note: String) = addLog("info", note = note)

    private fun setError(msg: String) {
        error = msg
        addLog("error", note = hideOwnName(msg))
    }

    private fun mac(): String? = config.macOverride.trim().ifEmpty { null } ?: transport?.mac

    private fun applyOptionsNow() {
        (proto as? AaProtocol)?.allowVentilation = config.fanOnlyOptIn
        (proto as? CbffProtocol)?.allowVentilation = config.fanOnlyOptIn
        usage?.let { u ->
            u.lowPct = config.lowFuelPct.toDouble()
            u.setFuelType(config.fuelType)
            u.tracking = config.trackFuelSoot
            proto?.let {
                val (low, top) = it.capabilities().levelRange
                u.refreshRate(it.state, top, low)
            }
        }
        publish()
    }

    private fun usageCall(fn: (UsageTracker) -> Unit): CmdResult {
        val u = usage ?: return CmdResult(false, CONNECT_FIRST)
        fn(u)
        publish()
        return CmdResult(true)
    }

    private fun keepAwake(on: Boolean) {
        if (on == awake) return
        awake = on
        try {
            hooks.keepAwake(on)
        } catch (e: Exception) {
            // best effort, like SetThreadExecutionState
        }
    }

    /**
     * [block] under a timeout. A timeout, or a cancellation that is not ours (e.g. a transport's own
     * internal timeout), becomes an ordinary failure; our own cancellation propagates.
     */
    private suspend fun <T : Any> guarded(timeoutS: Double, what: String, block: suspend () -> T): T {
        val r = try {
            withTimeoutOrNull(ms(timeoutS)) { block() }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw IOException(desc(e))
        }
        return r ?: throw TimedOut(what)
    }

    private suspend fun write(uuid: String, data: ByteArray, note: String) {
        val t = transport ?: throw IOException("Not connected")
        wlock.withLock {
            guarded(config.double("write_timeout_s") ?: WRITE_TIMEOUT_S, "Write") { t.write(uuid, data) }
        }
        addLog("tx", data, note)
    }

    /** Background write: failures are logged, never thrown. */
    private suspend fun quietWrite(uuid: String, data: ByteArray, note: String) {
        try {
            write(uuid, data, note)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            addLog("error", note = "$note failed: ${desc(e)}")
        }
    }

    // scanning ------------------------------------------------------------------
    private suspend fun doScan(timeoutS: Double) {
        try {
            val found = transportFactory("").scan(timeoutS)
            devices = found
            info("Scan found ${found.size} device(s)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setError(Messages.scanFailed(desc(e)))
        } finally {
            scanning = false
            publish()
        }
    }

    // connecting ----------------------------------------------------------------
    /**
     * A connect request (on the loop, at call time): [target] becomes the connection asked for (null: the
     * current one again, e.g. reconnect()). Every request is numbered; a begin still queued when a later
     * request (connect, reconnect, disconnect, exit) arrives does nothing, so only the latest one acts.
     * A user connect also cancels a pending exit: they are back in the app.
     */
    private suspend fun requestConnect(target: Target?) {
        if (target != null) {
            wanted = target
            if (exitPending) {
                exitPending = false
                info("Not leaving after all: connecting again")
            }
        }
        requests += 1
        val req = requests
        val job = scope.async { beginConnect(req) }
        awaitDetached(job, BEGIN_WAIT_S, "Connecting")
    }

    /**
     * Single-flight: a new connect supersedes (and cleans up) any in progress. Runs detached from the
     * caller: once it has started superseding the previous connect it always finishes and launches the
     * new one, even if the caller goes away while it waits (a superseded connect may take seconds to
     * release its link). The target is resolved here, under the gate, from the latest request.
     */
    private suspend fun beginConnect(req: Int) = connectGate.withLock {
        if (req != requests) return@withLock       // a later request came in while this one queued
        val target = wanted ?: return@withLock      // e.g. reconnect() after a disconnect was asked for
        switchWarning(target.address)?.let {
            wanted = device?.let { d -> Target(d.address, d.name, demo) }
            setError(it)
            return@withLock
        }
        cancelConnect()
        gen += 1
        val g = gen
        connectJob = scope.launch { connectFlow(g, target.address, target.name, target.demo) }
    }

    /**
     * [beginConnect] for a heater that may be out of range: wait for it in the background (Android
     * auto-connect) instead of a foreground connect that gives up. [engine]: a resumed programme to load;
     * null keeps the current programmes (exit waiting for the heater). [exiting]: carry on an exit.
     */
    private suspend fun beginBackground(
        req: Int, engine: EngineState?, notice: String?, exiting: Boolean = false,
    ) = connectGate.withLock {
        if (req != requests) return@withLock
        val target = wanted ?: return@withLock
        switchWarning(target.address)?.let {
            wanted = device?.let { d -> Target(d.address, d.name, demo) }
            setError(it)
            return@withLock
        }
        cancelConnect()
        gen += 1
        val g = gen
        connectJob = scope.launch { backgroundFlow(g, target, engine, notice, exiting) }
    }

    private suspend fun cancelConnect() {
        val job = connectJob ?: return
        // !isCompleted: a connect already being cancelled may still be tearing down (releasing a loop,
        // closing its link); it must finish before a new one starts, or its late teardown hits the new one
        if (!job.isCompleted && job !== currentCoroutineContext()[Job]) job.cancelAndJoin()
    }

    /**
     * Python reconnect(): connect again to the heater asked for last (detached from the caller). The
     * target is resolved under the connect gate, so a reconnect during a disconnect stays disconnected
     * and one right after a connect to another heater keeps that choice. False if none.
     */
    private suspend fun reconnectNow(): Boolean {
        if (wanted == null) return false
        requestConnect(null)
        return true
    }

    /** Disconnect [t], at most 5 s, even while being cancelled. */
    private suspend fun close(t: Transport) = withContext(NonCancellable) {
        try {
            withTimeoutOrNull(5000) { t.disconnect() }
        } catch (e: Throwable) {
            // best effort
        }
        Unit
    }

    private fun newReassembler() = Reassembler(
        lengthOf = { head ->
            // before the family is known any family's framing; afterwards the chosen protocol's
            val p = proto
            if (p != null) p.frameLength(head) else Detect.frameLength(head, mac())
        },
        mono = mono,
        minHead = proto?.minHeadLength ?: 12,
        startsFrame = { chunk -> proto?.startsFrame(chunk) ?: false },
        isPartialHead = { head ->
            val p = proto
            if (p != null) p.isPartialHead(head) else Detect.isPartialHead(head, mac())
        },
        isCompleteOnStale = { buf ->
            buf.size == 46 && (buf[0].toInt() and 0xFF) == 0xCB && (buf[1].toInt() and 0xFF) == 0xFF
        },
        staleAfterS = if (proto?.family == "HEATGENIE") 0.8 else 0.3,
    )

    /**
     * Transport callbacks may come from any thread: hop onto the loop. Each connect attempt gets its
     * own token, so callbacks from a superseded transport or an earlier (cancelled, failed, timed-out)
     * attempt are ignored.
     */
    private fun frameSink(t: Transport, token: Int): (ByteArray) -> Unit = { data ->
        val copy = data.copyOf()
        scope.launch { onChunk(t, token, copy) }
    }

    private fun disconnectSink(t: Transport, token: Int): () -> Unit = { scope.launch { onDisconnected(t, token) } }

    private fun current(t: Transport, token: Int) = t === transport && token == attempt

    private suspend fun connectFlow(g: Int, address: String, name: String, demo: Boolean) {
        val same = device?.address == address
        if (!same) {
            finishPrograms()
            if (programs.saveState().restoreOwed()) awaitConfirmation()
        } else usage?.save()
        switchWarning(address)?.let {
            wanted = device?.let { d -> Target(d.address, d.name, this.demo) }
            setError(it)
            return
        }
        teardown()
        currentCoroutineContext().ensureActive()   // superseded while the teardown waited (it can't be cancelled)
        if (g != gen) return
        // A stop can arrive during close(). Reattach to the original device before any more writes.
        val original = device
        val pending = programs.saveState()
        if (!same && original != null && !this.demo && (pending.stopOwed() || pending.restoreOwed())) {
            wanted = Target(original.address, original.name, false)
            fresh = false
            proto = null
            keepWaitingForOwedEnding(original.address, original.name)
            setError("Switch cancelled. Reconnecting to the original heater to confirm the programme ending.")
            return
        }
        link = "connecting"
        error = null
        device = DeviceRef(address, name)
        this.demo = demo
        proto = null
        statusAt = null
        fresh = false
        historyBuf.clear()
        described = ""
        _history.value = emptyList()
        lastPower = null
        lastHeaterTank = null
        if (!same || usage == null) {               // same heater (e.g. new PIN): programmes carry on
            programs = ProgramEngine { config }
            if (!demo) {
                val saved = try { programStore?.load() } catch (_: Exception) { null }
                if (saved != null && saved.address == address && wall() - saved.savedAtWall <= RESUME_MAX_AGE_S) {
                    val away = maxOf(0.0, wall() - saved.savedAtWall)
                    var engine = saved.engine.shifted((mono.now() - saved.savedAtMono) - away)
                    val act = engine.active
                    if (act != null && act.endsAt == null && act.durationS != null && away >= 15.0) {
                        engine = engine.copy(active = act.copy(endsAt = act.startedAt + act.durationS))
                    }
                    programs.loadState(engine)
                    programs.retryOwed(mono.now())
                }
            }
            usage = UsageTracker(if (demo) null else usageStoreFor?.invoke(address), address,
                lowPct = config.lowFuelPct.toDouble()).also { it.setFuelType(config.fuelType); it.tracking = config.trackFuelSoot }
        }
        userDisconnect = false
        val t = transportFactory(address)
        transport = t
        installs += 1
        reassembler = newReassembler()
        attempt += 1
        val token = attempt
        info("Connecting to $name ($address)…")
        val chars: Map<String, Set<String>>
        try {
            chars = guarded(CONNECT_TIMEOUT_S, "Connect") {
                t.connect(address, frameSink(t, token), disconnectSink(t, token), background = false)
            }
        } catch (e: CancellationException) {
            close(t)
            throw e
        } catch (e: Exception) {
            addLog("error", note = "Connect failed: ${desc(e)}")
            close(t)
            if (g != gen) return
            if (!demo && programs.busy() && (same || programs.emergencyActive())) {
                // e.g. new credentials while out of reach: an ending is still owed to this heater, so keep
                // waiting for it in the background (the service must not stop) instead of going idle
                val msg = Messages.connectErrorText(e, called(address, name))
                keepWaitingForOwedEnding(address, name)
                error = msg
                publish()
                return
            }
            if (!same && programs.busy() && !demo) {
                // loaded from the file for this connect: it stays saved for the next one
                persistFrozen = true
                keptSaved = true
            }
            transport = null
            reassembler = null
            userDisconnect = true
            link = "idle"
            error = Messages.connectErrorText(e, called(address, name))
            if (!same) {                            // same heater: keep it (and its programme) for the next connect
                device = null
                this.demo = false
                if (wanted == Target(address, name, demo)) wanted = null   // nothing to reconnect to
            }
            keepAwake(false)
            if (persistFrozen) {
                persistFrozen = false
                persistedKnown = false
                persisted = null
            }
            publish()
            return
        }
        if (g != gen || userDisconnect) {
            close(t)
            return
        }
        linkUp = true

        info("Connected; found ${chars.size} characteristics. Identifying protocol…")
        link = "detecting"
        publish()
        val found = try {
            detect(t, token, chars)
        } catch (e: CancellationException) {
            close(t)
            throw e
        } catch (e: Exception) {
            addLog("error", note = "Protocol detection error: ${desc(e)}")
            null
        }
        if (g != gen || userDisconnect) return
        // lost while identifying it: the reconnect loop has taken over (and identifies it once it is back)
        if (link == "reconnecting" || !current(t, token) || !linkUp) return
        proto = found
        reassembler = newReassembler()
        link = "connected"
        if (found == null) {
            error = unsupportedFamily?.let { Detect.unsupportedMessage(it) } ?: NO_PROTOCOL
            publish()
            return
        }
        info("Detected ${FAMILY_LABELS[found.family] ?: found.family}")
        val save = saveConfig
        if (!demo && save != null) {
            config.set("last_device_advert", JsonPrimitive(advert(t)))
            config.set("last_device", JsonPrimitive(address))
            config.set("last_device_name", JsonPrimitive(name))
            try {
                save(config)
            } catch (e: Exception) {
                // remembering the heater is a convenience
            }
        }
        startPoll()
    }

    /**
     * Attach to [target] without a foreground connect: the link goes straight to "reconnecting" and the
     * reconnect loop waits for the heater (Android auto-connect, re-issued every 60 s, with the usual
     * back-off and hint), identifies it, then polls. For a resumed programme ([engine], loaded now so an
     * emergency stop pressed meanwhile applies to it) and for exit waiting on an owed ending.
     */
    private suspend fun backgroundFlow(g: Int, target: Target, engine: EngineState?, notice: String?, exiting: Boolean) {
        val address = target.address
        val same = device?.address == address
        if (!same) finishPrograms()                 // leaving a heater: don't park it at full power
        else usage?.save()
        teardown()
        currentCoroutineContext().ensureActive()
        if (g != gen) return
        error = null
        device = DeviceRef(address, target.name)
        demo = target.demo
        proto = null
        statusAt = null
        fresh = false
        historyBuf.clear()
        described = ""
        _history.value = emptyList()
        lastPower = null
        lastHeaterTank = null
        if (!same || usage == null) {
            programs = ProgramEngine { config }
            usage = UsageTracker(if (target.demo) null else usageStoreFor?.invoke(address), address,
                lowPct = config.lowFuelPct.toDouble()).also { it.tracking = config.trackFuelSoot }
        }
        if (engine != null) programs.loadState(engine)
        if (notice != null) this.notice = notice
        userDisconnect = false
        val t = transportFactory(address)
        transport = t
        installs += 1
        reassembler = newReassembler()
        link = "reconnecting"
        info(if (notice != null) "$notice. Waiting for ${target.name} ($address)…"
             else "Waiting for ${target.name} ($address) to come back in range…")
        startReconnectLoop()
        if (exiting && exitPending) startExitWatch()   // a resumed exit: leave once the ending is confirmed
    }

    /** A foreground connect to the heater that owes an ending failed: carry on as a background reconnect. */
    private fun keepWaitingForOwedEnding(address: String, name: String) {
        val t = transportFactory(address)
        transport = t
        installs += 1
        reassembler = newReassembler()
        userDisconnect = false
        link = "reconnecting"
        info("Couldn't reach $name ($address) now. Waiting for it in the background: it still has an ending to send.")
        startReconnectLoop()
    }

    /** What it advertises, or what it did when we last met: a reconnect may not see an advertisement. */
    private fun advert(t: Transport): String =
        t.advert.ifEmpty { if (!demo && device?.address == config.lastDevice) config.lastDeviceAdvert else "" }

    private suspend fun detect(t: Transport, token: Int, chars: Map<String, Set<String>>): Protocol? {
        fun live() = current(t, token) && linkUp     // the link this detection was started on
        unsupportedFamily = null
        val candidates = Detect.candidates(chars, t.services, t.serviceChars)
        if (candidates.isEmpty()) {
            // a family we know by its layout but can't speak: say so, and send it nothing at all
            val family = Detect.recognisedOnly(chars, t.services)
            if (family != null) {
                unsupportedFamily = family
                info("Recognised $family: not supported yet, so nothing is sent to it")
            }
            return null
        }
        val mac = mac()
        val notifying = mutableSetOf<String>()
        val advert = advert(t)
        for (c in Detect.probeOrder(candidates, advert)) {
            if (!live()) return null
            info("Trying ${Detect.LABELS[c.family] ?: c.family}…")
            val q = Channel<ByteArray>(Channel.UNLIMITED)
            detectQ = q
            try {
                try {
                    if (c.notifyUuid !in notifying) {
                        guarded(WRITE_TIMEOUT_S, "Start notify") { t.startNotify(c.notifyUuid) }
                        notifying += c.notifyUuid
                    }
                    if (!live()) return null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {                // this layout didn't work: try the next family
                    addLog("error", note = "Probe for ${c.family} failed: ${desc(e)}")
                    continue
                }
                val attempts = if (c.family == "HEATGENIE") 2 else 1
                var match: ByteArray? = null
                var found = c
                for (attempt in 0 until attempts) {
                    try {
                        for (frame in Detect.probeFrames(c.family, config, mac, advert = advert)) {
                            write(c.writeUuid, frame, "probe ${c.family}")
                            delay(ms(FRAME_GAP_S))
                            if (!live()) return null
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        addLog("error", note = "Probe for ${c.family} failed: ${desc(e)}")
                        break
                    }
                    match = withTimeoutOrNull(ms(DETECT_WAIT_S)) {
                        var hit: ByteArray? = null
                        while (hit == null) {
                            val frame = q.receive()
                            val kind = Detect.classify(frame, mac)?.let {
                                if (it == "CBFF-locked") "CBFF"
                                else if (it == "HCALORY" && c.family in setOf("HCALORY2", "HCALORY12")) c.family  // same status in all
                                else it
                            }
                            // a late reply to an earlier probe is just as good
                            val by = if (kind == c.family) c
                                else candidates.firstOrNull { it.family == kind && it.notifyUuid == c.notifyUuid }
                            if (by != null) {
                                found = by
                                hit = frame
                            }
                        }
                        hit
                    }
                    if (!live()) return null
                    if (match != null) break
                }
                if (match == null) continue
                val p = Detect.make(if (demo && found.family == "AA") "DEMO" else found.family, config, mac, found.writeUuid to found.notifyUuid, advert = advert, mono = mono)
                p.clockSet = usage?.clockSet
                p.restoreTimers(usage?.timers)
                // Hand the match and everything queued behind it to the codec (e.g. Neo's settings
                // reply carries the altitude), then route later frames straight to it via onFrame.
                val backlog = mutableListOf(match)
                while (true) backlog += q.tryReceive().getOrNull() ?: break
                detectQ = null
                for (f in backlog) {
                    if (p.parse(f)) {
                        statusAt = wall()
                        fresh = true
                    }
                }
                // Bind automatic burns before the first live status can start a programme.
                if (!demo) device?.address?.let { address ->
                    if (burnDevice.isNotEmpty() && burnDevice != address) {
                        config.set("burn_off_on_start", JsonPrimitive(false))
                        config.set("burn_off_on_stop", JsonPrimitive(false))
                    }
                    burnDevice = address
                }
                proto = p
                publish()
                for (f in p.takePending()) write(p.writeUuid, f, "handshake")
                return p
            } catch (e: ClosedReceiveChannelException) {   // the link dropped
                return null
            } finally {
                if (detectQ === q) detectQ = null
            }
        }
        return null
    }

    private fun onChunk(t: Transport, token: Int, data: ByteArray) {
        if (!current(t, token)) return              // a superseded connection or attempt
        if (!linkUp) {
            // raced the link loss (sent before it, handled after): never let it count as a fresh reading
            addLog("rx", data, "after the link was lost (ignored)")
            return
        }
        val frames = reassembler?.push(data) ?: listOf(data)
        for (f in frames) onFrame(f)
    }

    private fun onFrame(data: ByteArray) {
        var note = ""
        val p = proto
        if (p != null) {
            // FDIK can report a setting before power. Unknown power confirms neither on nor off.
            val ok = p.parse(data) && (!p.togglePower || p.state.powerOn != null)
            // Progress for the watchdog: a status, or a protocol that says what is wrong (a heater refusing the PIN
            // beacons forever: that is a wrong PIN, not a dead link). Junk and echoes earn nothing.
            if (ok || !p.problem.isNullOrEmpty()) lastProgress = mono.now()
            var actions: List<Action> = emptyList()
            var epoch = emergencyEpoch
            var busy = false
            if (ok) {
                note = "status"
                val now = wall()
                statusAt = now
                fresh = true
                statusSeqFlow.value = statusSeqFlow.value + 1L
                val m = mono.now()
                lastProgress = m
                usage?.let { u ->
                    val act = programs.saveState().active
                    val burnOffActive = act != null && act.kind in setOf("burn_off", "shutdown")
                    val (low, top) = p.capabilities().levelRange
                    u.update(p.state, m, burnOffActive = burnOffActive, top = top, low = low, wall = now)
                    u.setClock(p.clockSet)
                    u.setTimers(p.savedTimers)
                    heaterTank(p.state.settings)?.let { (_, litres) ->
                        val before = lastHeaterTank
                        lastHeaterTank = litres
                        if (before != null && before != litres) syncTank(u, litres)     // changed at the heater
                    }
                }
                // A pre-press reading can match a cancellation target while a step is still in flight.
                val waiting = programmePending?.let { (owner, kind, before) ->
                    owner === p && p.stepValue(kind) == before && pressOpen(p)
                } == true
                actions = programs.tick(p.state, m, allowBurn = p.canAutoBurn(), confirmRestore = !waiting, toggleWaiting = p.toggleWaiting)
                epoch = emergencyEpoch
                busy = programs.busy()
                describeState(p.state).let { if (it != described) { described = it; event(it) } }
                if (now - lastHist >= 0.9) {
                    lastHist = now
                    val s = p.state
                    val volts = plausibleVoltage(s.voltage)   // a blank reading is a gap, not 0 V
                    historyBuf.addLast(HistoryPoint(nextSeq(), now, s.cabinTemp,
                        if (s.mode == "temperature") s.setTemp else null,
                        s.exchangerTemp, volts))
                    while (historyBuf.size > HISTORY_MAX) historyBuf.removeFirst()
                    _history.value = historyBuf.toList()
                }
            }
            val pending = p.takePending()
            val problem = p.problem
            for (f in pending) scope.launch { quietWrite(p.writeUuid, f, "handshake") }
            if (ok) keepAwake(busy)
            if (actions.isNotEmpty()) {
                val auto = programs.active?.startedAt
                val limits = if (auto != null) p.capabilities().levelRange else null
                scope.launch { runProgramActions(p, actions, "programme", epoch, auto, limits) }
            }
            else if (ok) autoSyncClock(p, epoch)
            if (!problem.isNullOrEmpty() && problem != error) setError(problem)
        }
        addLog("rx", data, note)
        detectQ?.trySend(data)
    }

    /**
     * Set the heater's clock on connecting and every hour, as the maker's own app does, if the user asked
     * for it. Anything that controls the heater goes first: this waits for a reading with nothing else to do.
     */
    private fun autoSyncClock(p: Protocol, epoch: Int) {
        if (mono.now() < clockDue || link != "connected" || !config.autoSyncClock || p.controlsLocked != null ||
            p.stopOnly != null || programs.emergencyActive() || p.state.phase == "priming") return
        clockDue = mono.now() + CLOCK_SYNC_EVERY_S
        if (p.capabilities().settings.none { it.key == "sync_clock" }) return
        scope.launch {
            try {
                runCommand(p, { it.cmdSetting("sync_clock", 0) }, "automatic clock sync", epoch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("error", note = "Automatic clock sync failed: ${desc(e)}")
            }
        }
    }

    // polling / reconnect ------------------------------------------------------
    private fun startPoll() {
        clockDue = 0.0
        lastProgress = mono.now()
        pollJob?.cancel()
        pollJob = scope.launch { pollLoop() }
    }

    private suspend fun pollLoop() {
        var failures = 0
        while (true) {
            val p = proto
            if (link != "connected" || p == null) return
            if (quiet) {
                delay(200)
                continue
            }
            try {
                write(p.writeUuid, p.statusRequest(), "status request")
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += 1
                addLog("error", note = "Poll failed: ${desc(e)}")
                if (failures >= POLL_FAILURE_LIMIT) {
                    dropLink("The link stopped accepting requests ($failures in a row)")
                    return
                }
            }
            val stopAt = programs.saveState().emergency?.takeIf { it.state == "sending" }?.at
            if (stopAt != null) {
                // tick() re-sends the stop on each reading; with no readings it has to come from here
                val quiet = mono.now() - maxOf(lastProgress, stopAt)
                if (quiet > QUIET_EMERGENCY_S) {
                    dropLink("No reply during the emergency stop")
                    return
                }
                if (quiet > 1.5) resendEmergency(p)
            }
            // Backstop for a loss the platform never reported: a link that answers nothing for this long is gone.
            if (mono.now() - lastProgress > STATUS_WATCHDOG_S) {
                dropLink("No reply from the heater for ${fmt0(STATUS_WATCHDOG_S)} s")
                return
            }
            val interval = if (programs.emergencyActive()) minOf(config.pollIntervalS, 1.0) else config.pollIntervalS
            delay(ms(interval))
        }
    }

    /**
     * Repeat the stop without waiting for a reading. Never on a toggle protocol, where a second blind
     * toggle could start the heater again.
     */
    private suspend fun resendEmergency(p: Protocol) {
        if (p.togglePower) return
        val frames = try {
            p.cmdPower(false)
        } catch (e: IllegalArgumentException) {
            return
        }
        for (f in frames) quietWrite(p.writeUuid, f, "EMERGENCY STOP (again)")
    }

    /**
     * Treat the current link as lost although no disconnect callback came: release it, then take the
     * [onDisconnected] path (reconnecting, the engine keeps what is owed). Only for the link it was called on.
     */
    private suspend fun dropLink(why: String) {
        val t = transport ?: return
        val token = attempt
        fun live() = !userDisconnect && current(t, token) && (link == "connected" || link == "detecting")
        if (!live()) return
        info("$why: treating the connection as lost")
        close(t)                                    // closing first: a closed link reports nothing more
        if (live()) onDisconnected(t, token)
    }

    private fun onDisconnected(t: Transport, token: Int) {
        if (userDisconnect || !current(t, token)) return
        if (link == "reconnecting") {
            // this attempt lost its link (before or after its connect returned): it must fail and be
            // retried, not end up 'connected' on a dead link
            if (lostToken != token) {
                lostToken = token
                linkUp = false
                detectQ?.close()
                info("Connection lost again while reconnecting")
            }
            return
        }
        if (link != "connected" && link != "detecting") return
        link = "reconnecting"
        linkUp = false
        detectQ?.close()                            // whoever is identifying the heater on this link stops
        fresh = false                               // whatever we knew may be stale once it comes back
        info("Connection lost${t.lastDisconnectReason?.let { " ($it)" } ?: ""} — reconnecting…")
        pollJob?.cancel()
        // isActive on purpose (not !isCompleted): a loop that is being cancelled will never reconnect,
        // so a new one is needed; startReconnectLoop makes it wait until the old one has completed.
        if (reconnectJob?.isActive != true) startReconnectLoop()
    }

    /**
     * Starts the reconnect loop and records it before it can run (the loop exits if it isn't the recorded
     * one). It first waits for the previous loop to finish releasing its attempt, so two attempts never
     * overlap on one transport.
     */
    private fun startReconnectLoop() {
        if (error != null) {                         // a hint from an earlier loop ("Bluetooth is off") must not outlive it
            error = null
            publish()
        }
        val previous = reconnectJob
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            reconnectLoop()
        }
        reconnectJob = job
        job.start()
    }

    /**
     * Background reconnects (Android auto-connect): each attempt waits up to [BACKGROUND_CONNECT_S],
     * then is cancelled and re-issued at once; failures back off 2 s, 4 s ... 15 s. Both count
     * towards the hint after [RECONNECT_HINT_AFTER] attempts.
     */
    private suspend fun reconnectLoop() {
        val me = currentCoroutineContext()[Job]
        var delayS = config.double("reconnect_min_s") ?: 2.0
        var failures = 0
        var attempts = 0                            // of this loop (a kick, e.g. Bluetooth back on, starts a new loop)
        while (!userDisconnect) {
            if (reconnectJob !== me) return         // superseded: never two loops on one transport
            val t = transport
            val p = proto
            val dev = device
            if (t == null || dev == null) return
            reassembler = newReassembler()
            linkUp = false
            fresh = false                           // only a status from this attempt counts
            attempt += 1
            val token = attempt
            attempts += 1
            // After a Bluetooth restart the stack may not know an unbonded heater's address type, and an
            // auto-connect then never fires: every few attempts connect directly (it scans for the address).
            val background = attempts % DIRECT_CONNECT_EVERY != 0
            try {
                val chars = try {
                    reconnectWaiting = true
                    withTimeoutOrNull(ms(BACKGROUND_CONNECT_S)) {
                        t.connect(dev.address, frameSink(t, token), disconnectSink(t, token), background = background)
                    }
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    throw IOException(desc(e))      // not ours: a transport-level cancellation
                } finally {
                    reconnectWaiting = false
                }
                if (chars == null) {
                    endAttempt(t)
                    failures += 1
                    info("Reconnect attempt timed out after ${fmt0(BACKGROUND_CONNECT_S)}s; trying again")
                    if (failures == RECONNECT_HINT_AFTER) setError(Messages.CANT_REACH)
                    continue
                }
                if (lostToken == token) throw IOException("Connection lost while connecting")
                linkUp = true
                if (p != null) {
                    if (p.togglePower) p.state.powerOn = null
                    guarded(WRITE_TIMEOUT_S, "Start notify") { t.startNotify(p.notifyUuid) }
                    for (f in p.handshake()) {
                        write(p.writeUuid, f, "handshake")
                        delay(ms(FRAME_GAP_S))
                    }
                } else {
                    // not identified yet (a resumed programme's heater, or lost during the first detection)
                    val found = detect(t, token, chars) ?: throw IOException(NO_PROTOCOL_DETECTED)
                    info("Detected ${FAMILY_LABELS[found.family] ?: found.family}")
                }
                // no suspension from here on: a loss during the handshake makes this attempt fail
                if (!linkUp || token != attempt || lostToken == token) {
                    throw IOException("Connection lost during the handshake")
                }
                link = "connected"
                error = null
                info("Reconnected")
                startPoll()
                return
            } catch (e: CancellationException) {
                endAttempt(t)                       // kicked or torn down: release this attempt first
                throw e
            } catch (e: Exception) {
                endAttempt(t)
                failures += 1
                info("Reconnect failed (${desc(e)}); retrying in ${fmt0(delayS)}s")
                if (failures == RECONNECT_HINT_AFTER) setError(Messages.reconnectHint(e, dev.name))
                try {
                    reconnectWaiting = true
                    delay(ms(delayS))
                } finally {
                    reconnectWaiting = false
                }
                delayS = min(delayS * 2, MAX_RECONNECT_DELAY_S)
            }
        }
    }

    /** A reconnect attempt that didn't make it: ignore its callbacks from now on and release the link. */
    private suspend fun endAttempt(t: Transport) {
        if (transport === t) {
            attempt += 1
            linkUp = false
        }
        close(t)
    }

    // commands -------------------------------------------------------------------
    private suspend fun userChange(label: String, kind: String? = null, value: Double = 0.0, build: (Protocol) -> List<ByteArray>): CmdResult = onLoop {
        if (programs.emergencyActive()) return@onLoop CmdResult(false, EMERGENCY_BUSY)
        // A refused tap (e.g. out of range) must not cancel a programme's owed restore or stop.
        refusal()?.let { return@onLoop it }
        programs.userOverride()                      // no suspension between the checks and this
        val p = proto
        val res = if (kind != null && p != null && kind in p.stepped) {
            command(build, label, timeoutS0 = STEP_TIMEOUT_S, run = { epoch -> runSteps(p, kind, value, label, epoch) })
        } else {
            command(build, label)
        }
        publish()
        res
    }

    /** Why a command can't be sent now (Python `_command`'s refusals), or null. [stop]: it ends something, so a heater that can only be stopped takes it too. */
    private fun refusal(stop: Boolean = false): CmdResult? = when {
        link != "connected" -> CmdResult(false, NOT_CONNECTED)
        proto == null -> CmdResult(false, NO_PROTOCOL_DETECTED)
        proto?.controlsLocked != null -> CmdResult(false, proto?.controlsLocked)   // read-only heater: nothing is ever built
        !fresh -> CmdResult(false, NOT_FRESH)       // never build a command from unknown or stale state
        !stop && proto?.stopOnly != null -> CmdResult(false, proto?.stopOnly)
        else -> null
    }

    /**
     * Sends [builder]'s frames in their own job and waits up to command_timeout_s. A timed-out command
     * is cancelled: it never goes out later. If the caller is cancelled, the command is cancelled too,
     * unless [detached] (a stop): then it still goes out, under the same deadline. [onSent] runs once
     * every frame has been written, whether or not anyone is still waiting. [startLatch]: the command
     * starts the heater, so the power-reversal latch is checked again just before its frames go out.
     */
    private suspend fun command(
        builder: (Protocol) -> List<ByteArray>, label: String, epoch0: Int? = null,
        detached: Boolean = false, startLatch: Boolean = false, onSent: (() -> Unit)? = null,
        programmeRange: Pair<Int, Int>? = null, programmeActions: List<Action> = emptyList(),
        timeoutS0: Double = 0.0, keepSteps: Boolean = false, stop: Boolean = false, run: (suspend (Int) -> Unit)? = null,
    ): CmdResult {
        val p = proto
        val epoch = epoch0 ?: emergencyEpoch
        refusal(stop)?.let { return it }
        if (p == null) return CmdResult(false, NO_PROTOCOL_DETECTED)
        if (!keepSteps) stepJobs.toList().forEach { it.cancel(StepsReplaced()) }
        val job = scope.async {
            if (run != null) run(epoch) else runCommand(p, builder, label, epoch, startLatch, onSent, programmeRange, programmeActions)
        }
        val timeoutS = maxOf(timeoutS0, config.double("command_timeout_s") ?: COMMAND_TIMEOUT_S)
        val started = mono.now()
        val failure: Throwable? = try {
            if (withTimeoutOrNull(ms(timeoutS)) { job.await(); true } == null) {
                job.cancel()                        // a command reported as failed must never go out later
                addLog("error", note = "$label: $COMMAND_TIMED_OUT")
                return CmdResult(false, COMMAND_TIMED_OUT)
            }
            null
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                if (detached) {
                    // our caller gave up, the stop still goes out; the deadline still holds
                    val left = maxOf(0.0, timeoutS - (mono.now() - started))
                    scope.launch {
                        if (withTimeoutOrNull(ms(left)) { job.join(); true } == null) {
                            job.cancel()
                            addLog("error", note = "$label: $COMMAND_TIMED_OUT")
                            return@launch
                        }
                        // nobody awaits it any more: report its failure here, as the caller would have
                        val failure = try {
                            job.await()
                            null
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            CANCELLED_BY_EMERGENCY  // the command itself was cancelled
                        } catch (e: Exception) {
                            desc(e)
                        }
                        if (failure != null) addLog("error", note = "$label failed: $failure")
                    }
                } else {
                    job.cancel()                    // our caller gave up: it must not go out later either
                }
                throw e
            }
            if ((run != null || e is StepsReplaced) && epoch == emergencyEpoch) return CmdResult(true)    // a newer change took over
            IllegalStateException(CANCELLED_BY_EMERGENCY)   // the command itself was cancelled
        } catch (e: Exception) {
            e
        }
        if (failure != null) {
            val msg = desc(failure)
            addLog("error", note = "$label failed: $msg")
            return CmdResult(false, msg)
        }
        return CmdResult(true)
    }

    private suspend fun runCommand(
        p: Protocol, builder: (Protocol) -> List<ByteArray>, label: String, epoch: Int?,
        startLatch: Boolean = false, onSent: (() -> Unit)? = null,
        programmeRange: Pair<Int, Int>? = null, programmeActions: List<Action> = emptyList(),
        auto: Double? = null,
    ) {
        val job = currentCoroutineContext()[Job]!!
        cmdJobs += job                              // so an emergency stop can cancel it
        try {
            cmdLock.withLock {
                if (epoch != null && epoch != emergencyEpoch) throw IllegalStateException(CANCELLED_BY_EMERGENCY)
                // a stop that was still queued when this start was tapped may have gone out since
                if (startLatch && stopLatched()) throw IllegalStateException(STILL_RESPONDING)
                check(proto === p) { "The heater connection changed." }
                if (auto != null) {
                    check(programs.active?.startedAt == auto && programs.active?.reason == "start") {
                        "The automatic burn was cancelled or replaced."
                    }
                    if (!fresh || link != "connected" || p.state.phase != "running" ||
                        !p.canAutoBurn() || p.capabilities().levelRange != programmeRange) {
                        // Only discard the unsent automatic start that still owns this request.
                        programs.userOverride()
                        publish()
                        error("Heating controls changed before automatic burn.")
                    }
                }
                val relative = relativeAction(p, programmeActions)
                val frames = when {
                    programmeActions.firstOrNull() is Action.Level && !p.canAutoBurn() -> {
                        check(Action.Power(false) in programmeActions) {
                            "Level control is unavailable for the programme."
                        }
                        // A V2.1 restore can itself carry power-on. Only the stop is still eligible.
                        p.cmdPower(false)
                    }
                    relative != null -> relativeProgramme(p, programmeActions, relative, label, epoch)
                    else -> builder(p)
                }
                try {
                    for ((i, frame) in frames.withIndex()) {
                        if (i > 0) delay(250)
                        check(proto === p) { "The heater connection changed." }
                        if (programmeRange != null) {
                            check(fresh && p.controlsLocked == null && p.stopOnly == null &&
                                p.supportsProgrammes() && p.capabilities().levelRange == programmeRange) {
                                "Heating controls changed during the programme request."
                            }
                        }
                        p.noteSending(frame)
                        write(p.writeUuid, frame, label)
                    }
                } catch (e: Throwable) {
                    p.commandsCancelled()
                    throw e
                }
                onSent?.invoke()
            }
            delay(300)
            if (proto !== p) return
            try {                                   // just to refresh the readings sooner: never makes the command 'fail'
                write(p.writeUuid, p.statusRequest(), "status request")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("error", note = "Status request after $label failed: ${desc(e)}")
            }
        } finally {
            cmdJobs -= job
        }
    }

    private suspend fun <P : Protocol> waitStatus(
        p: P,
        startSeq: Long,
        pollActive: Boolean = false,
        timeoutMs: Long = 5_000L,
        predicate: (P) -> Boolean,
    ): Boolean {
        val poller = if (pollActive) {
            scope.launch {
                while (true) {
                    delay(500L)
                    if (proto !== p || link != "connected") break
                    try { write(p.writeUuid, p.statusRequest(), "status poll") } catch (_: Exception) {}
                }
            }
        } else null
        return try {
            withTimeoutOrNull(timeoutMs) {
                statusSeqFlow.first { seq ->
                    seq > startSeq && proto === p && link == "connected" && predicate(p)
                }
                true
            } ?: false
        } finally {
            poller?.cancel()
        }
    }

    private fun relativeAction(p: Protocol, actions: List<Action>): Pair<String, Double>? {
        val step = when (val first = actions.firstOrNull()) {
            is Action.Level -> "level" to first.n.toDouble()
            is Action.Temp -> "temperature" to first.c
            else -> return null
        }
        return step.takeIf { it.first in p.stepped }
    }

    /** Called under cmdLock. Never let a missing restore confirmation prevent the final Stop. */
    private suspend fun relativeProgramme(
        p: Protocol, actions: List<Action>, step: Pair<String, Double>, label: String, epoch: Int?,
    ): List<ByteArray> {
        val stopping = Action.Power(false) in actions
        val job = currentCoroutineContext()[Job]!!
        if (!stopping) stepJobs += job
        try {
            if (stopping) {
                try {
                    if (!pressOpen(p) && withTimeoutOrNull(1000L) {
                            programmeSteps(p, step, label, epoch)
                            true
                        } == null) info("Restore unconfirmed before Stop.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    info("Restore unconfirmed before Stop: ${desc(e)}")
                }
            } else {
                val owner = programs.active
                try {
                    programmeSteps(p, step, label, epoch, owner?.startedAt)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Tick copies the programme when it sees a heating status.
                    val current = programs.active
                    if (owner == null || current?.startedAt != owner.startedAt || current.kind != owner.kind ||
                        proto !== p || epoch != emergencyEpoch) throw e
                    // Preserve the owed ending after a possible partial change.
                    programs.cancel(p.state, mono.now())
                    if (owner.kind != "shutdown") throw e
                    info("Skipping shutdown burn and sending Stop: ${desc(e)}")
                    lastPower = false to mono.now()
                    return framesFor(p, listOf(Action.Power(false)))
                }
            }
            check(proto === p && epoch == emergencyEpoch) { "The heater connection or command changed." }
            return framesFor(p, actions.drop(1))
        } finally {
            stepJobs -= job
        }
    }

    /**
     * Whether the last press may still be on its way into the readings. Several readings after the
     * time a step may take settle it: it was lost, or had no effect.
     */
    private fun pressOpen(p: Protocol): Boolean {
        val (seq, at) = pressed
        if (stepUnsettled && p.stepSequence(statusSeqFlow.value) - seq >= 3 &&
            mono.now() - at >= STEP_CONFIRM_S - 0.05) stepUnsettled = false
        return stepUnsettled
    }

    private suspend fun programmeSteps(
        p: Protocol, step: Pair<String, Double>, label: String, epoch: Int?, owner: Double? = null,
    ) {
        val (kind, value) = step
        val target = p.stepTarget(kind, value)
        val initialPower = p.state.powerOn
        if (programmePending == Triple(p, kind, target) && pressOpen(p)) {
            waitStatus(p, statusSeqFlow.value, pollActive = true, timeoutMs = ms(STEP_CONFIRM_S)) {
                it.stepValue(kind) != target || !pressOpen(it)
            }
        }
        var moved = false
        var retried = false
        repeat(200) {
            val now = p.stepValue(kind)
            check(owner == null || programs.active?.startedAt == owner) { "The programme was cancelled or replaced." }
            check(proto === p && epoch == emergencyEpoch && fresh && link == "connected" &&
                p.controlsLocked == null && p.stopOnly == null && p.state.powerOn == initialPower && now != null &&
                p.state.phase !in setOf("cooldown", "shutting_down", "fault", "ventilation", "priming", "cleaning") &&
                (kind != "level" || p.supportsProgrammes()) && target == p.stepTarget(kind, value)) {
                "Heating controls changed during the programme request."
            }
            // A finishing retry can run seconds later on the same stale reading.
            val before = Triple(p, kind, now)
            check(programmePending != before || !pressOpen(p)) {
                "Waiting for the previous programme step to be confirmed."
            }
            if (now == target) return
            val seq = statusSeqFlow.value
            programmePending = before
            pressed = p.stepSequence(seq) to mono.now()
            val delta = if (target > now) 1 else -1
            stepUnsettled = true
            write(p.writeUuid, p.cmdStep(kind, delta > 0), label)
            write(p.writeUuid, p.statusRequest(), "status request")
            val confirmed = waitStatus(p, seq, pollActive = true, timeoutMs = ms(STEP_CONFIRM_S)) {
                it.stepValue(kind) != now || it.state.powerOn != initialPower
            }
            // The first change may only acknowledge the original press. Observe the retry too.
            if (retried && confirmed) {
                val after = statusSeqFlow.value
                val observed = p.stepSequence(after)
                val settled = waitStatus(p, after, pollActive = true, timeoutMs = ms(STEP_CONFIRM_S)) {
                    it.stepSequence(statusSeqFlow.value) - observed >= 3
                }
                check(settled) {
                    "Could not verify the level after retrying. Check the heater."
                }
            }
            val valueNow = p.stepValue(kind)
            if (confirmed && p.state.powerOn == initialPower &&
                (valueNow == now + delta || (retried && valueNow == now + 2 * delta))) {
                stepUnsettled = false
                programmePending = null
                moved = true
                retried = false
                return@repeat
            }
            if (confirmed || pressOpen(p)) {
                pressed = p.stepSequence(statusSeqFlow.value) to pressed.second
                error("The heater did not confirm the expected $kind step. Check its current setting.")
            }
            if (!retried) {                         // it answers, but didn't move: the press may have been lost
                retried = true
                return@repeat
            }
            if (delta > 0) {
                p.noteStepLimit(kind, now)
                if (moved) return                   // as high as this heater goes
                error("The heater stayed at $kind $now, which may be its highest.")
            }
            error("The heater stayed at $kind $now.")
        }
        error("Too many programme steps.")
    }

    /**
     * Move a level or target with up/down presses, one at a time: the next press goes out only once
     * the heater reports the one before it.
     */
    private suspend fun runSteps(p: Protocol, kind: String, value: Double, label: String, epoch: Int) {
        val job = currentCoroutineContext()[Job]!!
        cmdJobs += job
        stepJobs += job
        val noun = if (kind == "level") "level" else "target"
        suspend fun reading(predicate: (Protocol) -> Boolean): Boolean {
            val seq = statusSeqFlow.value
            write(p.writeUuid, p.statusRequest(), "status request")
            return waitStatus(p, seq, pollActive = true, timeoutMs = ms(STEP_CONFIRM_S), predicate = predicate)
        }
        try {
            cmdLock.withLock {
                if (epoch != emergencyEpoch) throw IllegalStateException(CANCELLED_BY_EMERGENCY)
                if (stepUnsettled) {                // an earlier press may still be on its way into the readings
                    repeat(2) { reading { true } }
                    stepUnsettled = false
                }
                for (frame in p.cmdMode(kind)) {
                    write(p.writeUuid, frame, label)
                    delay(250)
                }
                if (!reading { it.stepValue(kind) != null }) {
                    throw IllegalStateException(
                        if (p.state.powerOn == false) "Start the heater before changing its $noun."
                        else "The heater didn't report its $noun, so it was not changed.")
                }
                repeat(200) {
                    val now = p.stepValue(kind) ?: throw IllegalStateException(
                        "The heater left $kind mode, so its $noun was not changed further.")
                    val target = p.stepTarget(kind, value)
                    if (now == target) return
                    val seq = statusSeqFlow.value
                    val up = target > now
                    stepUnsettled = true
                    write(p.writeUuid, p.cmdStep(kind, up), label)
                    delay(100)
                    if (reading { it.stepValue(kind) != now }) {
                        stepUnsettled = false
                        return@repeat
                    }
                    if (link != "connected" || proto !== p || statusSeqFlow.value - seq < 3) {
                        throw IllegalStateException("The heater didn't confirm the change; its $noun was last $now.")
                    }
                    if (up) p.noteStepLimit(kind, now)
                    throw IllegalStateException(
                        "The heater stopped at $noun $now" + if (up) ", which may be its highest." else ".")
                }
            }
        } finally {
            cmdJobs -= job
            stepJobs -= job
        }
    }

    private suspend fun runHeatGeniePrime(p: HeatGenieProtocol, start: Boolean): CmdResult {
        val epoch = emergencyEpoch
        val timeoutS = config.double("command_timeout_s") ?: COMMAND_TIMEOUT_S
        val label = if (start) "prime pump" else "stop priming"
        val job = scope.async {
            val innerJob = currentCoroutineContext()[Job]!!
            cmdJobs += innerJob
            try {
                cmdLock.withLock {
                    if (epoch != emergencyEpoch) throw IllegalStateException(CANCELLED_BY_EMERGENCY)
                    if (start) {
                        val seq1 = statusSeqFlow.value
                        write(p.writeUuid, p.cmdPrimeSetup(), "prime pump setup")
                        val ready = waitStatus(p, seq1, pollActive = true) { pr ->
                            pr.state.phaseRaw == 7 &&
                                (pr.state.errorCode ?: 0) in pr.capabilities().primeFaults + 0 &&
                                !pr.fanActive && !pr.glowPlugActive && !pr.pumpActive &&
                                (pr.state.primingRemainingS ?: 0) > 0
                        }
                        if (!ready) {
                            if (p.state.phaseRaw == 7) {
                                try { write(p.writeUuid, p.cmdPrimeExit(), "prime pump exit") } catch (_: Exception) {}
                            }
                            throw IllegalStateException("The heater didn't enter fuel priming mode.")
                        }
                        val seq2 = statusSeqFlow.value
                        write(p.writeUuid, p.cmdPrimeStart(), "prime pump start")
                        val started = waitStatus(p, seq2, pollActive = true) { pr ->
                            pr.state.phaseRaw == 7 && pr.pumpActive
                        }
                        if (!started) {
                            if (p.state.phaseRaw == 7) {
                                try { write(p.writeUuid, p.cmdPrimeExit(), "prime pump exit") } catch (_: Exception) {}
                            }
                            throw IllegalStateException("The heater entered priming mode but didn't start the fuel pump.")
                        }
                    } else {
                        if (p.state.phaseRaw == 7 && p.pumpActive) {
                            val seq1 = statusSeqFlow.value
                            write(p.writeUuid, p.cmdPrimeStop(), "stop priming")
                            waitStatus(p, seq1) { pr -> pr.state.phaseRaw != 7 || !pr.pumpActive }
                        }
                        if (p.state.phaseRaw == 7) {
                            val seq2 = statusSeqFlow.value
                            write(p.writeUuid, p.cmdPrimeExit(), "exit priming")
                            waitStatus(p, seq2) { pr -> pr.state.phaseRaw != 7 }
                        }
                    }
                }
            } finally {
                cmdJobs -= innerJob
            }
        }
        return try {
            if (withTimeoutOrNull(ms(timeoutS)) { job.await(); true } == null) {
                job.cancel()
                addLog("error", note = "$label: $COMMAND_TIMED_OUT")
                CmdResult(false, COMMAND_TIMED_OUT)
            } else {
                CmdResult(true)
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            CmdResult(false, CANCELLED_BY_EMERGENCY)
        } catch (e: Exception) {
            val msg = desc(e)
            addLog("error", note = "$label failed: $msg")
            CmdResult(false, msg)
        }
    }

    /** A stop went out less than [POWER_REVERSAL_S] ago: no start yet. */
    private fun stopLatched(): Boolean {
        val last = lastPower ?: return false
        return !last.first && mono.now() - last.second < POWER_REVERSAL_S
    }

    private fun cancelCommands(current: Job?) {
        for (job in cmdJobs.toList()) if (job !== current) job.cancel()
    }

    // programmes -----------------------------------------------------------------
    private suspend fun programCall(
        fn: (Protocol, Double) -> List<Action>, label: String, requiresLevel: Boolean = false,
    ): CmdResult {
        val p = proto
        if (link != "connected" || p == null) return CmdResult(false, NOT_CONNECTED)
        p.controlsLocked?.let { return CmdResult(false, it) }
        if (!fresh) return CmdResult(false, NOT_FRESH)
        if (programs.emergencyActive()) return CmdResult(false, EMERGENCY_BUSY)
        // Stop and cancellation remain available for heaters that do not offer manual levels.
        if (requiresLevel && (p.stopOnly != null || !p.supportsProgrammes())) {
            return CmdResult(false, p.stopOnly ?: "This programme requires manual heating levels.")
        }
        val saved = programs.saveState()
        val actions = try {
            fn(p, mono.now())
        } catch (e: IllegalArgumentException) {      // e.g. not during fan-only / cool-down / shutdown
            programs.loadState(saved)
            return CmdResult(false, e.message)
        }
        val powers = actions.filterIsInstance<Action.Power>().map { it.on }
        val last = lastPower
        if (true in powers && last != null && !last.first && mono.now() - last.second < POWER_REVERSAL_S) {
            programs.loadState(saved)               // nothing sent yet, nothing else ran: safe to undo
            return CmdResult(false, STILL_RESPONDING)
        }
        val epoch = emergencyEpoch                  // read with the decision, not later
        if (actions.isEmpty()) {
            publish()
            return CmdResult(true)
        }
        if (!p.capabilities().absoluteLevel && false !in powers) {
            val needMode = actions.firstNotNullOfOrNull { a ->
                when {
                    a is Action.Level && (p.state.mode != "level" || p.stepValue("level") == null) ->
                        "Switch to level mode and wait for the heater to report its level first."
                    a is Action.Temp && p.state.mode != "temperature" ->
                        "Switch to temperature mode and wait for the heater to report its target first."
                    else -> null
                }
            }
            if (needMode != null) {
                programs.loadState(saved)
                return CmdResult(false, needMode)
            }
        }
        // From here on never roll the engine back: frames may have gone out, and the engine re-sends
        // stops/restores until the heater matches, and drops starts that never happened. (Rolling
        // back once erased an emergency stop pressed mid-call.)
        publish()
        // A batch that stops the heater still goes out if its caller leaves (the engine retries the
        // stop too); the latch is set when the frames have gone out.
        val res = command({ framesFor(it, actions) }, label, epoch, detached = false in powers, stop = true,   // new programmes were checked above
            programmeRange = if (requiresLevel) p.capabilities().levelRange else null,
            programmeActions = actions,
            timeoutS0 = if (relativeAction(p, actions) != null) STEP_TIMEOUT_S else 0.0,
            startLatch = true in powers,
            onSent = if (powers.isEmpty()) null else ({ lastPower = powers.last() to mono.now() }))
        publish()
        return res
    }

    private suspend fun runProgramActions(
        p: Protocol, actions: List<Action>, label: String, epoch: Int?,
        auto: Double? = null, limits: Pair<Int, Int>? = null,
    ) {
        val powers = actions.filterIsInstance<Action.Power>().map { it.on }
        try {
            runCommand(
                p,
                { framesFor(it, actions) },
                label,
                epoch,
                programmeRange = limits,
                auto = auto,
                programmeActions = actions,
                onSent = if (powers.isEmpty()) null else ({ lastPower = powers.last() to mono.now() }),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            addLog("error", note = "$label failed: ${desc(e)}")
        }
    }

    // teardown -------------------------------------------------------------------
    private suspend fun teardown() {
        userDisconnect = true
        val current = currentCoroutineContext()[Job]
        pollJob?.let { if (it !== current) it.cancel() }
        pollJob = null
        // What this teardown owns, captured before it waits: a newer connection installed meanwhile
        // (even on the same transport object) is never cleared or closed by it.
        val t = transport
        val mine = installs
        val loop = reconnectJob
        reconnectJob = null
        // Join, even a loop already being cancelled (isActive is false then, but it may still be
        // releasing its attempt), and even if we are cancelled meanwhile: nothing new may use the
        // transport until it is done.
        if (loop != null && loop !== current && !loop.isCompleted) {
            withContext(NonCancellable) { loop.cancelAndJoin() }
        }
        // an ending batch still going out (≤ 8 s) gets there before its link is closed
        val ending = finishJob
        if (ending != null && !ending.isCompleted) withContext(NonCancellable) { ending.join() }
        if (installs != mine) return                // a newer connection took over while we waited
        reconnectWaiting = false
        transport = null
        reassembler = null
        linkUp = false
        if (t != null) close(t)
    }

    /**
     * Leaving: never park the heater at full power (turbo/burn-off restore, a shutdown sequence stops now).
     * The ending batch runs on its own, limited to 8 s: whoever asked for it (e.g. a connect superseded
     * by another tap) can't cut it short, and the next caller waits for it too.
     */
    private suspend fun finishPrograms() {
        val p = proto
        val u = usage
        // link down: leave the programme in place so it finishes after reconnect/wake
        val actions = if (p != null && link == "connected") programs.onExit(p.state, mono.now()) else emptyList()
        val epoch = emergencyEpoch
        u?.save()
        if (p != null && actions.isNotEmpty()) {
            val job = scope.async { runProgramActions(p, actions, "finishing programme", epoch) }
            finishJob = job
            scope.launch { if (withTimeoutOrNull(8000) { job.join(); true } == null) job.cancel() }
        }
        // ours or one already in flight; an emergency stop cancels it (nothing else to send then)
        val job = finishJob
        if (job != null && !job.isCompleted) job.join()   // our own cancellation propagates; the batch carries on
        keepAwake(false)
        publish()
    }

    private suspend fun doDisconnect() = connectGate.withLock {
        gen += 1                                    // supersede any connect in progress
        cancelConnect()
        finishPrograms()
        teardown()
        usage?.save()
        link = "idle"
        proto = null
        device = null
        demo = false
        statusAt = null
        fresh = false
        lastHeaterTank = null
        exitPending = false                         // gone: nothing left to wait for
        info("Disconnected: $leaving")
    }

    // exit and persistence ---------------------------------------------------------
    /**
     * Something must still reach the heater, or be confirmed by it, before it is safe to leave: a
     * programme, an ending the engine is still re-sending (until the heater matches or it visibly fails),
     * or an emergency stop in its watch window.
     */
    private fun owesEnding(): Boolean = device != null && programs.busy()

    /** The last ending was given up after its retries (`program.finishing == "failed"`). */
    private fun endingFailed(): Boolean = programs.saveState().finishing?.state == "failed"

    /** Connected: give the heater a moment (a status or two) to confirm the ending just sent. */
    private suspend fun awaitConfirmation() {
        withTimeoutOrNull(ms(EXIT_CONFIRM_S)) {
            while (link == "connected" && programs.busy()) delay(100)
        }
    }

    private fun hasTimedProgramme(): Boolean {
        val act = programs.saveState().active
        return act != null && act.kind in setOf("turbo", "burn_off") &&
            act.durationS != null && !programs.emergencyActive()
    }

    private fun persistTimedProgramme() {
        val dev = device ?: return
        val store = programStore ?: return
        val saved = SavedProgramme(
            version = SavedProgramme.VERSION,
            address = dev.address,
            name = dev.name,
            savedAtWall = wall(),
            savedAtMono = mono.now(),
            engine = programs.saveState(),
            exitRequested = false,
        )
        try { store.save(saved) } catch (_: Exception) {}
        persisted = Persisted(dev, saved.engine, false)
        persistedKnown = true
    }

    private suspend fun doDisconnectWithoutEnding() = connectGate.withLock {
        persistFrozen = true
        try {
            gen += 1
            cancelConnect()
            keepAwake(false)
            teardown()
            usage?.save()
            link = "idle"
            proto = null
            device = null
            demo = false
            statusAt = null
            fresh = false
            lastHeaterTank = null
            exitPending = false
            info("Disconnected: $leaving (timed programme kept running on heater)")
        } finally {
            persistFrozen = false
            persistedKnown = false
            persisted = null
            keptSaved = true
        }
    }

    private suspend fun doExit(): ExitOutcome {
        if (hasTimedProgramme() && !demo) {
            persistTimedProgramme()
            wanted = null
            doDisconnectWithoutEnding()
            return ExitOutcome.DONE
        }
        requests += 1                               // connects queued before this are void
        // finish what can be finished now (on_exit), before anything that can wait or time out
        if (link == "connected") {
            finishPrograms()
            awaitConfirmation()
        }
        if (owesEnding()) {
            if (!exitPending) {
                exitPending = true
                info("Leaving once the heater has confirmed its ending: waiting for it…")
            }
            publish()                               // also saves the exit, so a restart carries on leaving
            startExitWatch()
            return ExitOutcome.WAITING_FOR_HEATER
        }
        wanted = null
        if (endingFailed()) leaveKeepingSaved() else {
            doDisconnect()
            clearSaved()
        }
        return ExitOutcome.DONE
    }

    private fun startExitWatch() {
        val job = exitJob
        if (job == null || job.isCompleted) exitJob = scope.launch { exitWatch() }
    }

    /**
     * Leave the heater but keep what is saved (an ending still owed or visibly failed), for [resumeSaved]
     * to try again on the next start. Afterwards this controller is "untouched" again: an idle state
     * writes nothing over it.
     */
    private suspend fun leaveKeepingSaved() {
        persistFrozen = true
        try {
            doDisconnect()
        } finally {
            persistFrozen = false
            persistedKnown = false
            persisted = null
            keptSaved = true
        }
    }

    /**
     * Exit waiting for the heater: whenever it is connected with a fresh status, end what is still running
     * (on_exit); once nothing is owed any more (the heater matched, or the ending visibly failed after its
     * retries) disconnect — clearing the saved programme, or keeping it when the ending failed. If nothing
     * is trying to reach it (a foreground connect failed, or no protocol answered), wait for it in the
     * background.
     */
    private suspend fun exitWatch() {
        while (exitPending) {
            val dev = device
            when {
                dev == null -> {                    // left meanwhile (disconnect or abandon)
                    exitPending = false
                    publish()
                }
                link == "connected" && proto != null && fresh -> {
                    if (programs.active != null) finishPrograms()
                    if (exitPending && link == "connected" && !programs.busy()) {
                        wanted = null
                        if (endingFailed()) {
                            // visible in the snapshot (and alerted); kept so the next start tries again
                            exitPending = false
                            info("The heater didn't confirm the programme's ending: leaving it saved to try again next time.")
                            leaveKeepingSaved()
                        } else {
                            doDisconnect()
                            clearSaved()
                        }
                        return
                    }
                }
                (link == "idle" || (link == "connected" && proto == null)) && connectJob?.isCompleted != false -> {
                    requests += 1
                    val req = requests
                    wanted = Target(dev.address, dev.name, demo)
                    beginBackground(req, null, null)
                }
            }
            delay(250)
        }
    }

    /**
     * Saves the running programme whenever its state changes (on every publish), with whether an exit is
     * waiting: while the engine is busy, or its last ending visibly failed (so a restart tries it again);
     * null once nothing is owed or the heater is left. Until this controller has saved something, an idle
     * state writes nothing, so a programme saved by a dead process is still there for [resumeSaved]. Demo
     * programmes are never saved.
     */
    private fun persist() {
        if (programStore == null || persistFrozen) return
        val dev = device
        val want = if (dev != null && !demo && (programs.busy() || endingFailed())) {
            Persisted(dev, programs.saveState(), exitPending)
        } else null
        if (want == null && !persistedKnown) return
        if (persistedKnown && want == persisted) return
        persistedKnown = true
        persisted = want                            // before writing: a failure logged below can't loop back here
        writeSaved(want?.let {
            SavedProgramme(SavedProgramme.VERSION, it.device.address, it.device.name, wall(), mono.now(), it.engine,
                exitRequested = it.exiting)
        })
    }

    /** A deliberate, clean exit (or nothing worth resuming): forget the saved programme. */
    private fun clearSaved() {
        persistedKnown = true
        persisted = null
        writeSaved(null)
    }

    private fun writeSaved(saved: SavedProgramme?) {
        val store = programStore ?: return
        keptSaved = false
        try {
            store.save(saved)
        } catch (e: Exception) {
            addLog("error", note = "Couldn't save the programme state: ${desc(e)}")
        }
    }

    companion object {
        /**
         * Build a batch so each frame sees the state the earlier frames leave behind. On some heaters
         * a level/target frame also carries the power state (Sunster V2.1) or a start carries the level
         * (Neo), so building every frame from the last *reported* state could restart a heater just
         * stopped, or start one at the old level. The real state is restored afterwards.
         */
        fun framesFor(p: Protocol, actions: List<Action>): List<ByteArray> {
            val real = p.state.copyDeep()
            try {
                val frames = mutableListOf<ByteArray>()
                for (a in actions) {
                    val s = p.state
                    when (a) {
                        is Action.Power -> {
                            frames += p.cmdPower(a.on)
                            s.powerOn = a.on
                            s.phase = if (a.on) "self_test" else "cooldown"
                        }
                        is Action.Level -> {
                            // A subsequent power frame may repeat the projected level.
                            val (low, high) = p.capabilities().levelRange
                            val level = a.n.coerceIn(low, high)
                            frames += p.cmdLevel(level)
                            s.mode = "level"
                            s.setLevel = level
                        }
                        is Action.Temp -> {
                            frames += p.cmdTemp(a.c)
                            s.mode = "temperature"
                            s.setTemp = a.c
                        }
                        is Action.Mode -> {
                            frames += p.cmdMode(a.mode)
                            s.mode = a.mode
                        }
                    }
                }
                return frames
            } finally {
                p.state.assignFrom(real)
            }
        }
    }
}
