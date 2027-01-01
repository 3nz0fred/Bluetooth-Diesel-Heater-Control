package com.dieselheater.app.ui

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewModelScope
import com.dieselheater.app.BuildConfig
import com.dieselheater.app.HeaterApp
import com.dieselheater.app.update.GitHubReleaseSource
import com.dieselheater.app.update.ReleaseInfo
import com.dieselheater.app.update.ReleaseSource
import com.dieselheater.app.update.BetaPreferences
import com.dieselheater.app.update.UpdateState
import com.dieselheater.app.update.Updater
import com.dieselheater.app.update.autoCheckDue
import com.dieselheater.app.update.updateBlock
import com.dieselheater.app.ui.components.ColourMath
import com.dieselheater.app.service.BatteryExemption
import com.dieselheater.app.service.HeaterService
import com.dieselheater.core.alerts.alertEnabled
import com.dieselheater.core.hints.HINT_PROGRAMME_ENDING
import com.dieselheater.core.hints.HINTS_DISMISSED_KEY
import com.dieselheater.core.hints.withHintDismissed
import com.dieselheater.app.service.shouldReturnConnect
import com.dieselheater.core.controller.CANCELLED_BY_EMERGENCY
import com.dieselheater.core.controller.CmdResult
import com.dieselheater.core.controller.ConfigResult
import com.dieselheater.core.controller.HeaterController
import com.dieselheater.core.controller.HistoryPoint
import com.dieselheater.core.controller.LogEntry
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Timer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** A line for the snackbar: [error] ones stay longer and read as problems. */
data class UiMessage(val text: String, val error: Boolean = false)

/** What the screens show before the service has been bound: no heater, nothing happening. */
val EmptySnapshot = Snapshot(
    seq = 0, link = "idle", demo = false, device = null, family = null, familyLabel = null, state = null, caps = null,
    statusAge = null, fresh = false, program = null, usage = null, devices = emptyList(), scanning = false, error = null,
)

/** A reading is live: connected, a status has arrived, and it is recent (app.js `live()`). */
val Snapshot.live: Boolean get() = link == "connected" && state != null && statusAge != null && fresh

/** Live and allowed to be commanded. */
val Snapshot.controllable: Boolean get() = live && controlsLocked == null

/** No reply from the heater for more than 6 s while connected (app.js `stale`). */
val Snapshot.stale: Boolean get() = link == "connected" && statusAge != null && statusAge!! > STALE_AFTER_S

const val STALE_AFTER_S = 6.0

fun Map<String, JsonElement>.heaterNames(): Map<String, String> =
    (this["heater_names"] as? JsonObject).orEmpty().mapValues { (it.value as JsonPrimitive).content }

fun Map<String, JsonElement>.string(key: String, default: String = ""): String =
    (this[key] as? JsonPrimitive)?.contentOrNull ?: default

fun Map<String, JsonElement>.bool(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

fun Map<String, JsonElement>.int(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

/**
 * The screens' one source of truth. It binds [HeaterService] (which owns the controller, so nothing is lost
 * when the activity is recreated or the phone is folded) and turns it into flows and actions.
 *
 * - Flows: [snapshot], [history], [log], [config]. Config is the settings as the controller stores them; it is only
 *   ever read through the service's suspend call or a [ConfigResult], never from the controller directly.
 * - Actions: one function per controller action. Each launches in [viewModelScope] (connect, reconnect, setConfig and
 *   exit can take seconds): nothing here blocks the main thread. A refused action (`ok = false`) becomes a snackbar
 *   message ([messages]). A change the heater has to confirm is [pendingFor] until it reports the value (as Windows
 *   `S.pending`), is never shown as done before, and is dropped with a message after nine seconds.
 * - The `...Now` suspend variants exist for tests and callers that need the result.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HeaterViewModel(private val app: Application) : AndroidViewModel(app) {
    private val service = MutableStateFlow<HeaterService?>(null)
    private var bound = false
    private var released = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service.value = (binder as HeaterService.LocalBinder).service
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service.value = null
        }
    }

    val snapshot: StateFlow<Snapshot> = service
        .flatMapLatest { it?.snapshot ?: flowOf(EmptySnapshot) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, EmptySnapshot)

    val history: StateFlow<List<HistoryPoint>> = service
        .flatMapLatest { it?.controller?.history ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val log: StateFlow<List<LogEntry>> = service
        .flatMapLatest { it?.controller?.log ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _config = MutableStateFlow<Map<String, JsonElement>>(emptyMap())

    /** The settings as stored (every key of `AppConfig.DEFAULTS`). */
    val config: StateFlow<Map<String, JsonElement>> = _config

    /** A turbo or burn-off was finished by the app itself (see [HeaterService.endingHint]); the hint dialog follows it. */
    val endingHintPending: StateFlow<Boolean> = HeaterService.endingHint

    /** Close the hint; [dontShowAgain] remembers it in the settings. */
    fun dismissEndingHint(dontShowAgain: Boolean) {
        HeaterService.clearEndingHint()
        if (dontShowAgain) {
            val now = _config.value.string(HINTS_DISMISSED_KEY)
            saveConfig(mapOf(HINTS_DISMISSED_KEY to JsonPrimitive(withHintDismissed(now, HINT_PROGRAMME_ENDING))))
        }
    }

    /** Why the service could not be started in the background (null when it could); show it and offer the permission. */
    val startNotice: StateFlow<String?> = HeaterService.startNotice

    private val messageChannel = Channel<UiMessage>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Snackbar lines: refused actions, confirmations, and (while the app is open) the controller's alerts. */
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    /** True while the activity is visible: alerts are shown in the app then, and only then (the service notifies otherwise). */
    @Volatile var visible = false

    // ---------------------------------------------------------------- pending changes
    private val pending = mutableStateMapOf<String, PendingChange>()

    /**
     * The change the user asked for on [control] ("power", "mode", "temp", "level" or "set:<key>") that the heater
     * has not reported yet, or null. Reading it in a composable recomposes when it settles.
     */
    fun pendingFor(control: String): PendingChange? = pending[control]

    /** The target (degrees C) being dragged or nudged and not sent yet; the dial and the stepper show it. */
    var targetDraft by mutableStateOf<Double?>(null)
        private set
    private var draftJob: Job? = null

    /** First heater connect: explain the battery exemption (once, `battery_prompt_shown`). */
    var batteryPrompt by mutableStateOf(false)
        private set

    private var lastDevice: String? = null

    init {
        bound = HeaterService.bind(app, connection)
        // The saved settings, read off the main thread, so the first frames already have the theme; the service's own
        // copy (below) replaces them as soon as it is bound.
        viewModelScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) { (app as HeaterApp).stores.config.load().toMap() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            if (_config.value.isEmpty()) _config.value = saved
        }
        viewModelScope.launch {
            service.filterNotNull().collect { svc ->
                try {
                    _config.value = svc.config()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // keep the file's values
                }
            }
        }
        viewModelScope.launch {
            service.filterNotNull().flatMapLatest { it.alerts }.collect { a ->
                // the same switches as the notifications; carbon monoxide and the emergency stop always show
                if (visible && alertEnabled(a.kind, _config.value)) message("${a.title}. ${a.text}", error = true)
            }
        }
        var lastLink = ""
        viewModelScope.launch {
            snapshot.collect { s ->
                val key = s.device?.address
                if (key != lastDevice || !s.free) discardDraft()
                if (key != null && key != lastDevice) pending.clear()      // a different heater: nothing pending carries over
                if ((key != null && key != lastDevice) || (s.link == "connected" && lastLink != "connected")) {
                    service.value?.let { svc ->
                        try { _config.value = svc.config() } catch (_: Exception) {}
                    }
                }
                if (key != null) lastDevice = key
                lastLink = s.link
                settlePending(s)
                considerBatteryPrompt(s)
                if (visible) returnedToApp()
            }
        }
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun settlePending(s: Snapshot) {
        if (pending.isEmpty()) return
        val r = settle(pending, s.state, now())
        r.confirmed.forEach { pending.remove(it) }
        for ((key, p) in r.expired) {
            pending.remove(key)
            message("The heater didn't confirm the change to ${p.label}. It may not support it.", error = true)
        }
    }

    private var promptHandled = false
    private var lastStopAt = -DOUBLE_TAP_MS

    private fun considerBatteryPrompt(s: Snapshot) {
        val cfg = _config.value
        if (promptHandled || cfg.isEmpty() || s.link != "connected" || s.demo) return
        if (cfg.bool("battery_prompt_shown")) {
            promptHandled = true
            return
        }
        promptHandled = true
        // already exempt (or not a phone that needs asking): just remember; otherwise explain, once, whatever the answer
        if (!BatteryExemption.isExempt(app)) batteryPrompt = true
        viewModelScope.launch { saveConfigNow(mapOf("battery_prompt_shown" to JsonPrimitive(true))) }
    }

    fun dismissBatteryPrompt() {
        batteryPrompt = false
    }

    fun message(text: String, error: Boolean = false) {
        messageChannel.trySend(UiMessage(text, error))
    }

    // ---------------------------------------------------------------- plumbing
    private suspend fun controller(): HeaterController = service.filterNotNull().first().controller

    /** Run [block] on the controller; an exception becomes a refusal (a cancelled coroutine still cancels). */
    suspend fun <T> withController(block: suspend (HeaterController) -> T): T = block(controller())

    private suspend fun call(block: suspend (HeaterController) -> CmdResult): CmdResult = try {
        block(controller())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CmdResult(false, e.message ?: e.javaClass.simpleName)
    }

    /**
     * Send a command. With [pendKey] the change is pending (not shown as done) until the heater reports [pendValue];
     * a refusal removes it again and says so: "Couldn't [what]: [error]".
     */
    private fun command(
        what: String,
        pendKey: String? = null,
        pendValue: Any? = null,
        pendLabel: String = what,
        onOk: ((CmdResult) -> Unit)? = null,
        owner: String? = snapshot.value.device?.address,
        block: suspend (HeaterController) -> CmdResult,
    ): Job = viewModelScope.launch {
        if (pendKey != null && pendValue != null) pending[pendKey] = PendingChange(pendValue, now(), pendLabel)
        val res = call { controller ->
            if (owner == null && controller.snapshot.value.device == null) block(controller)
            else controller.forHeater(owner, block)
        }
        if (!res.ok) {
            if (pendKey != null) pending.remove(pendKey)
            // the emergency stop's own message says what happened; the command it cancelled must not cover that up
            if (res.error != CANCELLED_BY_EMERGENCY) message("Couldn't $what: ${res.error ?: "no response"}", error = true)
        } else {
            onOk?.invoke(res)
        }
    }

    /** Any other controller action with the standard refusal message (the settings screens use this). */
    fun run(what: String, success: String? = null, block: suspend (HeaterController) -> CmdResult): Job =
        command(what, onOk = { if (success != null) message(success) }, block = block)

    // ---------------------------------------------------------------- connection
    /** Start the service (it checks BLUETOOTH_CONNECT; false means [startNotice] says why) before any connect. */
    private fun startService(): Boolean = HeaterService.start(app)

    fun scan() {
        viewModelScope.launch {
            controller().clearError()
            call { it.scan() }.also { if (!it.ok) message("Couldn't search: ${it.error}", error = true) }
        }
    }

    fun connect(address: String, name: String?) {
        viewModelScope.launch { connectNow(address, name) }
    }

    suspend fun connectNow(address: String, name: String?) {
        HeaterService.clearLeftInBackground()        // a deliberate connect replaces any return reconnect
        if (!startService()) return
        controller().clearError()
        val r = call { it.connect(address, name) }
        if (!r.ok) message("Couldn't connect: ${r.error ?: "no response"}", error = true)
    }

    private var autoConnectTried = false

    /**
     * "Reconnect on launch": once per view model (a rotation keeps it, so it does not repeat), after the service has
     * picked up any saved programme, connect to the last heater if [shouldAutoConnect] allows. [bluetoothOn] is
     * replaceable for tests.
     */
    // ---------------------------------------------------------------- updates
    private val updatePrefs = app.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
    var betaPreferences by mutableStateOf(BetaPreferences(
        requested = updatePrefs.getBoolean("beta", false),
        acknowledged = updatePrefs.getBoolean("betaAcknowledged", false),
    ))
        private set
    @Volatile var releaseSource: ReleaseSource = GitHubReleaseSource(beta = betaPreferences.enabled)

    fun changeBetaUpdates(preferences: BetaPreferences) {
        if (updater.busy) return
        betaPreferences = preferences
        updatePrefs.edit().putBoolean("beta", preferences.requested)
            .putBoolean("betaAcknowledged", preferences.acknowledged).apply()
        releaseSource = GitHubReleaseSource(beta = preferences.enabled)
        updater.resetChannel()
    }

    val updater = Updater(app, viewModelScope, { releaseSource }, BuildConfig.VERSION_NAME)

    fun checkForUpdates() = updater.checkAsync()

    /** "Check for updates automatically": at most once a day, silently; only a newer release says anything. */
    fun autoUpdateCheck() {
        viewModelScope.launch {
            val svc = service.filterNotNull().first()
            val cfg = try { svc.config() } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
            val prefs = app.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (!autoCheckDue(cfg.bool("update_check"), prefs.getLong("last_check", 0L), now)) return@launch
            prefs.edit().putLong("last_check", now).apply()
            updater.check(silent = true)
            (updater.state.value as? UpdateState.Available)?.let { message("Version ${it.info.version} of Bluetooth Diesel Heater Control is available. See the Info tab.") }
        }
    }

    /** "Download and install": refused during a programme; first sends the user to allow installs from this app. */
    fun downloadUpdate(ctx: android.content.Context, info: ReleaseInfo) {
        updateBlock(snapshot.value)?.let { message(it, error = true); return }
        if (!Updater.mayInstall(ctx)) {
            message("Allow Bluetooth Diesel Heater Control to install apps, then come back and tap Download and install again.")
            launchSafely(ctx, Updater.allowInstallIntent(ctx), BatteryExemption.appDetailsIntent(ctx))
            return
        }
        updater.installWhenReady = true
        updater.download(info)
    }

    /** Start Android's installer for the verified download (checked again here: nothing may have changed it since). */
    fun installUpdate(ctx: android.content.Context) {
        val ready = updater.state.value as? UpdateState.Ready ?: return
        updateBlock(snapshot.value)?.let { message(it, error = true); return }
        viewModelScope.launch {
            val problem = withContext(Dispatchers.IO) { Updater.verify(ctx, ready.file) }
            if (problem != null) {
                ready.file.delete()
                message(problem, error = true)
                updater.reset()
                return@launch
            }
            if (!Updater.mayInstall(ctx)) {
                message("Allow Bluetooth Diesel Heater Control to install apps, then tap Install again.")
                launchSafely(ctx, Updater.allowInstallIntent(ctx), BatteryExemption.appDetailsIntent(ctx))
                return@launch
            }
            launchSafely(ctx, Updater.installIntent(ctx, ready.file), BatteryExemption.appDetailsIntent(ctx))
        }
    }

    private val connectMutex = Mutex()

    fun autoConnectOnLaunch(bluetoothOn: () -> Boolean = ::bluetoothIsOn) {
        if (autoConnectTried) return
        autoConnectTried = true
        viewModelScope.launch {
            connectMutex.withLock {
                val svc = service.filterNotNull().first()
                svc.awaitStartup()                       // a resumed programme leaves the link reconnecting, not idle
                if (HeaterService.leftInBackground.value) return@withLock
                val cfg = try {
                    svc.config()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withLock
                }
                if (!shouldAutoConnect(cfg, svc.snapshot.value, hasBluetoothPermissions(), bluetoothOn())) return@withLock
                val address = cfg.string("last_device")
                connectNow(address, cfg.string("last_device_name").ifEmpty { address })
            }
        }
    }

    private var returning = false

    /**
     * The app is on screen again. When "Stay connected in the background" is off and leaving ended the connection, pick up a
     * programme kept saved ([HeaterController.resumeSaved]) or connect to the last heater again, whatever "Reconnect on
     * launch" says ([shouldAutoConnect] without the setting: a last heater, permissions, Bluetooth on). The demo heater is not reconnected. If the leave is still finishing (an ending is owed),
     * this waits: it runs again when the controller has gone idle.
     */
    fun returnedToApp(bluetoothOn: () -> Boolean = ::bluetoothIsOn) {
        if (returning || !HeaterService.leftInBackground.value) return
        returning = true
        viewModelScope.launch {
            try {
                connectMutex.withLock {
                    val svc = service.filterNotNull().first()
                    if (!shouldReturnConnect(HeaterService.leftInBackground.value, svc.snapshot.value)) return@withLock
                    val cfg = try {
                        svc.config()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withLock
                    }
                    // a programme kept saved by "Disconnect at once" carries on first: its ending goes out on reconnect
                    if (svc.snapshot.value.link != "idle") return@withLock
                    if (svc.controller.resumeSaved()) {
                        HeaterService.clearLeftInBackground()
                        return@withLock
                    }
                    if (!shouldAutoConnect(cfg, svc.snapshot.value, hasBluetoothPermissions(), bluetoothOn(), requireSetting = false)) return@withLock
                    if (svc.snapshot.value.link != "idle") return@withLock          // something connected meanwhile: no double connect
                    val address = cfg.string("last_device")
                    HeaterService.clearLeftInBackground()     // only now: a return that dropped out earlier retries on the next snapshot
                    connectNow(address, cfg.string("last_device_name").ifEmpty { address })
                }
            } finally {
                returning = false
            }
        }
    }

    private fun hasBluetoothPermissions(): Boolean =
        listOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
            .all { app.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

    private fun bluetoothIsOn(): Boolean =
        app.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled == true

    fun startDemo() {
        viewModelScope.launch { startDemoNow() }
    }

    suspend fun startDemoNow() {
        HeaterService.clearLeftInBackground()
        if (!startService()) return
        controller().clearError()
        val r = call { it.startDemo() }
        if (!r.ok) message("Couldn't start the demo heater: ${r.error ?: "no response"}", error = true)
    }

    fun disconnect() {
        viewModelScope.launch { disconnectNow() }
    }

    suspend fun disconnectNow() {
        HeaterService.clearLeftInBackground()
        val r = call { it.disconnect() }
        if (!r.ok) message("Couldn't disconnect: ${r.error ?: "no response"}", error = true)
    }

    fun clearError() {
        viewModelScope.launch { controller().clearError() }
    }

    fun clearNotice() {
        viewModelScope.launch { controller().clearNotice() }
    }

    fun clearStartNotice() = HeaterService.clearStartNotice()

    // ---------------------------------------------------------------- heater controls
    fun startHeater() {
        command("start the heater", "power", true, pendLabel = "starting") { it.power(true) }
    }

    /**
     * The Stop button. A second press during the shutdown burn-off means "stop now". With burn-off on stop the heater
     * stays lit for a while, so the programme card (not a pending marker) shows progress.
     */
    fun stopHeater() {
        val s = snapshot.value
        val skip = s.program?.program == "shutdown"
        val burnFirst = _config.value.bool("burn_off_on_stop") && s.state?.phase == "running"
        if (burnFirst) {
            // the burn-off keeps the heater lit, so there is no pending marker: a quick second tap must not mean "stop now"
            if (now() - lastStopAt < DOUBLE_TAP_MS) return
            lastStopAt = now()
            command("stop the heater") { it.stopHeater(false) }
        }
        else command("stop the heater", if (skip) null else "power", false, pendLabel = "stopping") { it.stopHeater(skip) }
    }

    fun setMode(mode: String) {
        draftJob?.cancel()                      // a queued target must not land after the mode changed
        targetDraft = null
        command("set the mode", "mode", mode, pendLabel = "the mode to ${modeName(mode).lowercase()}") { it.setMode(mode) }
    }

    fun setLevel(n: Int) {
        command("set the heat output", "level", n, pendLabel = "the heat output to level $n") { it.setLevel(n) }
    }

    fun primePump(start: Boolean) {
        command(
            if (start) "prime the fuel pump" else "stop priming",
            "prime",
            start,
            pendLabel = if (start) "priming" else "stopping priming",
        ) { it.primePump(start) }
    }

    private fun tempRange(): IntRange = snapshot.value.caps?.tempRange?.let { it.first..it.second } ?: (8..36)

    /** The unit the heater counts in, whatever is shown: targets are whole numbers of it. */
    private fun tempUnit(): String = snapshot.value.shown.stepUnit

    /** The target shown while it is dragged (nothing is sent until [sendTarget]). */
    fun draftTarget(c: Double) {
        draftJob?.cancel()
        targetDraft = DialMath.clamp(c, tempRange())
    }

    /** A drag was cancelled (a parent took the gesture over): the draft is dropped and nothing is sent. */
    fun discardDraft() {
        draftJob?.cancel()
        targetDraft = null
    }

    /** Send the target (degrees C): whole degrees in the heater's unit, as `sendTarget` in app.js. */
    fun sendTarget(c: Double) {
        draftJob?.cancel()
        val v = DialMath.clamp(if (DialMath.isF(tempUnit())) c else Math.rint(c), tempRange())
        targetDraft = null
        command("set the target temperature", "temp", v, pendLabel = "the target temperature") { it.setTemp(v) }
    }

    /** The target's - / + buttons: one display step, sent 600 ms after the last press (app.js `nudgeTarget`). */
    fun nudgeTarget(dir: Int) {
        val current = snapshot.value
        val owner = current.device?.address ?: return
        val s = current.state ?: return
        val base = targetDraft ?: (pending["temp"]?.value as? Double) ?: s.setTemp ?: 20.0
        val next = DialMath.clamp(DialMath.nudge(base, dir, tempUnit()), tempRange())
        targetDraft = next
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(600)
            val latest = snapshot.value
            if (owner == latest.device?.address && latest.free) sendTarget(next) else discardDraft()
        }
    }

    /** Turbo for [minutes] (0 = until changed; null = the configured default). Starts the heater when it is off. */
    fun turbo(minutes: Double?) {
        command("start turbo") { it.turbo(minutes) }
    }

    fun burnOff() {
        command("start the burn-off") { it.burnOffNow(null) }
    }

    fun cancelProgram(what: String = "end the programme") {
        command(what) { it.cancelProgram() }
    }

    /** One tap, no confirmation: a stop must never be harder to do than a start. */
    fun emergencyStop() {
        command("send the emergency stop", onOk = {
            message(
                if (it.queued) "Emergency stop armed. It will be sent the moment the heater connects."
                else "Emergency stop sent. Waiting for the heater to confirm.",
                error = true,
            )
        }) { it.emergencyStop() }
    }

    /** The tank was filled to the top; [litres] is what went in, if known. */
    fun refill(litres: Double?) {
        command("record the refill", onOk = { r ->
            if (r.notice != null) message(r.notice!!, error = true)
            else message(
                if (litres != null && r.factor != null) "Tank marked full. Fuel-use calibration is now ${Math.round(r.factor!! * 100)} % of the standard figures."
                else "Tank marked full.",
            )
        }) { it.refill(litres) }
    }

    /** Some fuel was added. */
    fun addFuel(litres: Double?) {
        command("add the fuel", onOk = { sayFuelLeft() }) { it.addFuel(litres) }
    }

    /** What is in the tank now. */
    fun setFuelLeft(litres: Double?) {
        if (litres == null || litres < 0) message("Enter how much is in the tank first.", error = true)
        else command("set the fuel left", onOk = { sayFuelLeft() }) { it.setFuelLeft(litres) }
    }

    private fun sayFuelLeft() {
        val snap = snapshot.value
        snap.usage?.let { message("Fuel left is now about ${snap.shown.volume(it.fuelLeftL)}.") }
    }

    fun setFuelType(type: String) {
        viewModelScope.launch {
            run("set the fuel type") { it.setFuelType(type) }
        }
    }

    fun setTank(litres: Double) {
        if (!litres.isFinite() || litres < 0.5 || litres > 200.0) {
            message("Tank size must be between 0.5 and 200 litres.", error = true)
            return
        }
        command("set the tank size", onOk = { r -> r.notice?.let { message(it, error = true) } }) { it.setTank(litres) }
    }

    fun resetSoot() {
        viewModelScope.launch {
            run("reset the soot estimate") { it.resetSoot() }
        }
    }

    // ---------------------------------------------------------------- settings
    fun saveConfig(patch: Map<String, JsonElement>) {
        viewModelScope.launch { saveConfigNow(patch) }
    }

    /** Save settings; the result is the settings as stored (invalid values come back unchanged). */
    suspend fun saveConfigNow(patch: Map<String, JsonElement>): ConfigResult? = try {
        val r = controller().setConfig(JsonObject(patch))
        _config.value = r.config
        service.value?.onConfigChanged(r.config)
        r.notice?.let { message(it) }
        r
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        message("Couldn't save the settings: ${e.message ?: e.javaClass.simpleName}", error = true)
        null
    }

    /** Your own name for a heater; empty: back to the one it sends over Bluetooth. */
    suspend fun saveHeaterName(address: String, name: String) {
        saveConfigNow(mapOf("heater_names" to JsonObject(
            mapOf(address to JsonPrimitive(name)) + _config.value.heaterNames().filterKeys { it != address }.mapValues { JsonPrimitive(it.value) })))
    }

    /** A setting of the heater itself (its own menu): pending until the heater's status carries the value. */
    /** A setting that is a button (the fuel pump, the clock, the fuel level). */
    fun pressAction(spec: com.dieselheater.core.model.SettingSpec, done: String = "${spec.label}: sent to the heater.") {
        run("send \"${spec.label}\"", done) { it.setSetting(spec.key, 0) }
    }

    fun setHeaterSetting(key: String, value: Int, label: String) {
        command("change ${label.lowercase()}", "set:$key", value, pendLabel = label.lowercase()) { it.setSetting(key, value) }
    }

    /** Give the heater a new PIN: null when it took it, else why not. It is finished even if the screen is left. */
    suspend fun changePinNow(pin: String, owner: String?): String? = viewModelScope.async {
        val r = call { c -> c.forHeater(owner) { it.changePin(pin) } }
        refreshConfig()
        if (r.ok) {
            message("The heater took the new PIN.")
            null
        } else r.error ?: "No response."
    }.await()

    fun factoryReset(owner: String?) {
        viewModelScope.launch {
            val r = call { c -> c.forHeater(owner) { it.factoryReset() } }
            refreshConfig()
            if (r.ok) message("The heater has been reset.") else message("Couldn't reset the heater: ${r.error ?: "no response"}", error = true)
        }
    }

    /** The controller has changed a setting by itself. */
    private suspend fun refreshConfig() {
        service.value?.config()?.let { _config.value = it }
    }

    /** Timers being edited; null shows what the heater reports. */
    var timerDraft by mutableStateOf<TimerDraft?>(null)
        private set

    fun editTimers(address: String?, items: List<Timer>) {
        timerDraft = TimerDraft(address, items, dirty = true)
    }

    fun undoTimers() {
        timerDraft = null
    }

    fun saveTimers(reported: Boolean) {
        val sent = timerDraft ?: return
        viewModelScope.launch {
            if (snapshot.value.device?.address != sent.address) return@launch
            val res = call { c -> c.forHeater(sent.address) { it.setTimers(sent.items) } }
            if (!res.ok) return@launch message("Couldn't save the timers: ${res.error ?: "no response"}", error = true)
            message("Timers sent to the heater.")
            if (timerDraft != sent) return@launch
            val shown = sent.copy(dirty = false)
            timerDraft = shown
            if (!reported) return@launch               // it can't tell us: keep showing what was sent
            delay(TIMER_READ_BACK_MS)
            if (timerDraft == shown) timerDraft = null  // from here on, only what the heater itself says
        }
    }

    /** The custom colour being picked and not saved yet: the theme shows it live. */
    var lookPreview by mutableStateOf<Color?>(null)
        private set
    private var lookSaves = 0

    fun previewLook(colour: Color) {
        lookPreview = colour
    }

    /** The picker went away mid-drag: drop the unsaved colour (a save in flight keeps its own). */
    fun discardLookPreview() {
        if (lookSaves == 0) lookPreview = null
    }

    /** Save the custom colour; the preview stays until the stored value has replaced it, and only if no newer pick replaced it. */
    fun saveLook(colour: Color) {
        lookPreview = colour
        lookSaves++
        viewModelScope.launch {
            try {
                saveConfigNow(mapOf("look_custom" to JsonPrimitive(ColourMath.toHex(colour)), "look_colour" to JsonPrimitive("custom")))
            } finally {
                lookSaves--
                lookPreview = previewAfterSave(lookPreview, colour)
            }
        }
    }

    /** Write the diagnostics text to [uri] on this view model's scope, so it completes even if the Log tab is left. */
    fun exportLog(resolver: android.content.ContentResolver, uri: android.net.Uri) {
        viewModelScope.launch {
            try {
                com.dieselheater.app.ui.screens.writeLogExport(this@HeaterViewModel, resolver, uri)
                message("Log saved.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("Couldn't save the log: ${e.message ?: e.javaClass.simpleName}", error = true)
            }
        }
    }

    // ---------------------------------------------------------------- lifecycle
    /** Unbind from the service. Called when the view model is cleared; tests that make their own call it too. */
    fun release() {
        if (released) return
        released = true
        if (bound) {
            try {
                app.unbindService(connection)
            } catch (e: IllegalArgumentException) {
                // already unbound
            }
        }
    }

    override fun onCleared() = release()
}

private const val DOUBLE_TAP_MS = 1_500L
private const val TIMER_READ_BACK_MS = 4_000L

/** The mode names the Windows UI uses (app.js `MODE_NAMES`). */
fun modeName(mode: String): String = when (mode) {
    "temperature" -> "Thermostat"
    "level" -> "Fixed level"
    "ventilation" -> "Fan only"
    "boost" -> "Boost"
    "start_stop" -> "Auto start/stop"
    "cleaning" -> "Clean-out"
    "smart" -> "Smart"
    "other" -> "As set on the heater"
    else -> mode
}

/** After a save finished: the preview is cleared unless a newer pick (a drag still running) replaced the one just saved. */
fun previewAfterSave(current: Color?, saved: Color): Color? =
    if (current == saved) null else current
