package com.dieselheater.app.service

import android.Manifest
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.dieselheater.app.HeaterApp
import com.dieselheater.app.ble.AndroidBleTransport
import com.dieselheater.app.ble.AndroidGattPort
import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.alertEnabled
import com.dieselheater.core.alerts.statusNotificationEnabled
import com.dieselheater.core.hints.endingHintTriggered
import com.dieselheater.core.controller.CmdResult
import com.dieselheater.core.controller.DEMO_ADDRESS
import com.dieselheater.core.controller.ExitOutcome
import com.dieselheater.core.controller.HeaterController
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.controller.Transport
import com.dieselheater.core.sim.SimTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Owns the [HeaterController] for as long as the app is talking to a heater, independent of the screen
 * (design: ":app -> HeaterService"). A foreground service of type `connectedDevice`, `START_STICKY`.
 *
 * - The activity starts it with [start] (a foreground start), binds with [bind] and uses [LocalBinder.service]:
 *   [controller] for commands, [snapshot] / [alerts] for state.
 * - The ongoing notification follows [notificationModel]; alerts come from the controller's `alerts` flow.
 * - A partial wake lock is held while [shouldHoldWakeLock] says so.
 * - Swiping the app away calls `exit()`; the service lives on while an ending is still owed (Abandon in the
 *   notification) and stops itself once the controller is idle and nothing is pending.
 * - After Android restarts it (or the app starts it in a new process) `resumeSaved()` runs first.
 *
 * Nothing here blocks the main thread: controller calls are launched.
 */
class HeaterService : Service() {
    inner class LocalBinder : Binder() {
        val service: HeaterService get() = this@HeaterService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var executor: ExecutorService
    private lateinit var dispatcher: CoroutineDispatcher
    private lateinit var controllerScope: CoroutineScope      // on the controller's dispatcher: the demo heater's clock
    private val work = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(TAG, "service work failed", e) },
    )
    private val alertWork = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The controller. Its `config`, `programs` and `usage` belong to its dispatcher: use [config] or the snapshot. */
    lateinit var controller: HeaterController
        private set
    val snapshot: StateFlow<Snapshot> get() = controller.snapshot
    val alerts: SharedFlow<Alert> get() = controller.alerts

    /** The settings as stored (a suspend call: the controller's config may only be read on its dispatcher). */
    suspend fun config(): Map<String, JsonElement> = withContext(dispatcher) { controller.config.toMap() }

    /** The notification settings, as last saved (from the file at start, then from [onConfigChanged]). */
    @Volatile private var notifySettings: Map<String, JsonElement> = emptyMap()
    private val quietStatus get() = !statusNotificationEnabled(notifySettings)

    /**
     * The app saved settings: alerts follow them from now on, and the ongoing notification switches between the normal
     * and the minimal (silent, collapsed) channel. Android requires a foreground notification while the service runs,
     * so it is never removed, only made minimal.
     */
    fun onConfigChanged(cfg: Map<String, JsonElement>) {
        val wasQuiet = quietStatus
        notifySettings = cfg
        if (wasQuiet != quietStatus) main.post { refreshOngoing() }
    }

    private fun refreshOngoing() {
        if (destroyed || !foreground) return
        val model = notificationModel(controller.snapshot.value).bindButtons(lastModel)
        lastModel = model
        try {
            // a notification keeps the channel it was first posted on: post it again, from scratch
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
            startForeground(Notifications.ONGOING_ID, Notifications.ongoing(this, model, quietStatus), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            foreground = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "couldn't switch the ongoing notification's channel", e)
            reconcile()
        }
    }

    private lateinit var wake: WakeLockHolder
    private var lastModel: NotificationModel? = null          // main thread only, like every foreground change
    @Volatile private var lastStartId = 0
    @Volatile private var destroyed = false
    private var lastPromoteAt: Long? = null                  // main thread: when the last promotion was tried
    private var resumeJob: Job? = null
    @Volatile private var resumed = false
    @Volatile private var foreground = false
    @Volatile private var armed = false                      // the controller has been busy since this start
    @Volatile private var appVisible = true                  // the app (any activity) is on screen
    @Volatile private var leaveWaiting = false               // left the app while an emergency stop was still being sent
    private var graceJob: Job? = null
    private val leaveBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val processObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> {
                appVisible = true
                leaveWaiting = false
                systemFlowAt = null
            }
            Lifecycle.Event.ON_STOP -> {
                appVisible = false
                work.launch { applyLeaveSetting() }
            }
            else -> Unit
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    lastPromoteAt = null                     // a user-visible event: promote at once if needed
                    work.launch { controller.kickReconnect() }   // Bluetooth is back: try the heater now, not after the back-off
                }
                // Not every phone delivers the GATT disconnect when Bluetooth is switched off: say it ourselves, so the
                // link goes to reconnecting (owed endings kept, the loss alerted) instead of staying "connected".
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF ->
                    work.launch { controller.linkLost() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        val stores = (application as HeaterApp).stores
        executor = Executors.newSingleThreadExecutor { r -> Thread(r, "heater-controller").apply { isDaemon = true } }
        dispatcher = executor.asCoroutineDispatcher()
        controllerScope = CoroutineScope(SupervisorJob() + dispatcher)
        wake = WakeLockHolder(getSystemService(PowerManager::class.java))
        val loaded = stores.config.load()
        notifySettings = loaded.toMap()
        controller = HeaterController(
            config = loaded,
            transportFactory = ::transportFor,
            saveConfig = { stores.config.save(it) },
            usageStoreFor = { stores.usage },
            programStore = stores.program,
            dispatcher = dispatcher,
        )

        // Subscribe before anything can publish: the alerts flow has no replay.
        alertWork.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.alerts.collect {
                if (endingHintTriggered(it)) _endingHint.value = true       // independent of the notification settings
                if (alertEnabled(it.kind, notifySettings)) Notifications.postAlert(this@HeaterService, it.title, it.text)
            }
        }
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.snapshot.collect { onSnapshot(it) }
        }

        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(bluetoothReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(bluetoothReceiver, filter)

        main.post { if (!destroyed) ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver) }

        // A programme saved by a dead process is picked up first. Started undispatched so its call is queued on
        // the controller before any command the activity sends after binding.
        resumeJob = work.launch(start = CoroutineStart.UNDISPATCHED) {
            resumed = controller.resumeSaved()
            if (resumed) armed = true
        }
    }

    /** Waits until a saved programme has been looked for (and resumed if there was one: the link is then reconnecting). */
    suspend fun awaitStartup() {
        resumeJob?.join()
    }

    override fun onBind(intent: Intent?): IBinder {
        lastPromoteAt = null                             // the app is open: a promotion is allowed straight away
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            null, ACTION_START -> {
                if (!ensureForeground()) return START_NOT_STICKY
                armed = armed || resumed
                // not armed within a while (the activity never connected): don't linger as an empty foreground service
                work.launch {
                    delay(START_GRACE_MS)
                    if (!armed) stopWhenIdle()
                }
                reconcile()
                if (intent == null) {
                    // Android restarted us: if there was nothing to resume there is nothing to do. With no app on screen
                    // (no activity has been started in this process), the leave rule applies at once.
                    if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) appVisible = false
                    work.launch {
                        resumeJob?.join()
                        if (!resumed) stopWhenIdle()
                        applyLeaveSetting()
                    }
                }
            }
            ACTION_STOP -> perform(intent.identifier, NotifAction.STOP, "Stop") {
                // a second tap during the shutdown burn-off means "stop now" (as in the app)
                controller.stopHeater(skipBurnOff = controller.snapshot.value.program?.program == "shutdown")
            }
            ACTION_EMERGENCY_STOP -> perform(intent.identifier, NotifAction.EMERGENCY_STOP, "Emergency stop") { controller.emergencyStop() }
            ACTION_DISCONNECT -> perform(intent.identifier, NotifAction.DISCONNECT, "Disconnect") { controller.disconnect() }
            ACTION_ABANDON -> perform(intent.identifier, NotifAction.ABANDON, "Abandon") {
                _leftInBackground.value = false
                controller.abandonExit()
                CmdResult(true)
            }
        }
        if (!foreground) stopWhenIdle()                  // a stray button press on a service that isn't running
        return if (foreground) START_STICKY else START_NOT_STICKY
    }

    /** A notification button: runs on the controller without blocking the main thread; a refusal is shown. */
    private fun perform(id: String?, action: NotifAction, label: String, block: suspend () -> CmdResult) {
        val shown = lastModel
        work.launch {
            val r = try {
                val stale = CmdResult(false, "This notification is out of date. Check the heater in the app.")
                if (shown == null || !shown.accepts(id, action)) stale
                else controller.forHeater(shown.owner) {
                    if (action in notificationModel(it.snapshot.value).actions) block() else stale
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CmdResult(false, e.message ?: e.javaClass.simpleName)
            }
            if (!r.ok) Notifications.postAlert(this@HeaterService, "$label didn't go through", r.error ?: "Try again from the app.")
        }
    }

    /**
     * The app left the screen (or an emergency stop that held that up has settled): with "Stay connected in the
     * background" off, end the connection as [backgroundAction] says. Never abandons an emergency stop in flight.
     */
    private suspend fun applyLeaveSetting(retry: Boolean = true) {
        if (!leaveBusy.compareAndSet(false, true)) return
        try {
            if (appVisible) return
            val flowAt = systemFlowAt
            val now = SystemClock.elapsedRealtime()
            if (leaveIgnored(flowAt, now)) {                // a system screen the app opened, not leaving: look again when the grace is over
                val wait = SYSTEM_FLOW_GRACE_MS - (now - flowAt!!) + 500
                graceJob?.cancel()
                graceJob = work.launch { delay(wait); applyLeaveSetting() }   // ON_START in between makes this a no-op
                return
            }
            val cfg = try {
                config()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                leaveWaiting = false
                if (retry) work.launch { delay(2_000); applyLeaveSetting(retry = false) }
                return
            }
            val stay = (cfg["background_connection"] as? JsonPrimitive)?.booleanOrNull ?: true
            val mode = (cfg["background_leave_mode"] as? JsonPrimitive)?.contentOrNull ?: LEAVE_FINISH
            val s = controller.snapshot.value
            when (backgroundAction(stay, mode, s)) {
                BackgroundAction.KEEP -> leaveWaiting = false
                BackgroundAction.WAIT_EMERGENCY -> leaveWaiting = true
                BackgroundAction.EXIT_FINISH -> {
                    leaveWaiting = false
                    if (leaveEndsProgramme(stay, mode, s)) _endingHint.value = true
                    markLeft(s)
                    if (controller.exit("the app left the screen") == ExitOutcome.DONE) stopWhenIdle()
                }
                BackgroundAction.DISCONNECT_NOW -> {
                    leaveWaiting = false
                    markLeft(s)
                    // the ending is sent once if the link is up; an unconfirmed one stays saved for when the app is opened
                    if (!controller.disconnectKeepingEnding().ok) leaveWaiting = true   // an emergency stop slipped in: decide again when it settles
                    stopWhenIdle()
                }
            }
        } finally {
            leaveBusy.set(false)
        }
    }

    /** Remember that leaving ended a real heater's connection, so coming back reconnects (the demo heater is not reconnected). */
    private fun markLeft(s: Snapshot) {
        if (!s.demo) _leftInBackground.value = true
    }

    /** Swiping the app away: finish programmes safely and leave. An ending still owed keeps the service alive. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        work.launch {
            if (controller.exit() == ExitOutcome.DONE) stopWhenIdle()
            // WAITING_FOR_HEATER: the snapshot has exitPending; the stop rule ends the service after it clears
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (e: IllegalArgumentException) {
            // never registered
        }
        destroyed = true
        main.removeCallbacksAndMessages(null)
        main.post { ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver) }
        work.cancel()
        wake.set(false)
        // let a last alert (e.g. a failed ending, raised just before the service stopped) reach the notification
        alertWork.launch { delay(ALERT_DRAIN_MS); alertWork.cancel() }
        val c = controller
        CoroutineScope(Dispatchers.Default).launch {
            try {
                c.shutdown()
            } finally {
                controllerScope.cancel()
                executor.shutdown()
            }
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ foreground and stopping
    /** Enter the foreground. Without BLUETOOTH_CONNECT a `connectedDevice` service may not (Android 14+): stop instead. */
    private fun ensureForeground(): Boolean {
        if (foreground) return true
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            refuse(NO_PERMISSION_NOTICE)
            return false
        }
        return try {
            val model = notificationModel(controller.snapshot.value).bindButtons(lastModel)
            lastModel = model
            startForeground(Notifications.ONGOING_ID, Notifications.ongoing(this, model, quietStatus), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            foreground = true
            lastPromoteAt = null
            if (_startNotice.value == BACKGROUND_NOTICE) _startNotice.value = null
            true
        } catch (e: RuntimeException) {                  // SecurityException, ForegroundServiceStartNotAllowedException
            refuse(NOT_ALLOWED_NOTICE)
            false
        }
    }

    private fun refuse(notice: String) {
        _startNotice.value = notice
        Notifications.postAlert(this, "Can't keep the heater connected", notice)
        // We were probably started with startForegroundService: try to show a minimal notice in the foreground
        // first, so Android sees the promised foreground start. Best effort: if even that throws, Android has
        // refused foreground entirely and there is nothing more to do but stop.
        try {
            val model = NotificationModel(NOTIFICATION_APP_TITLE, notice, null, emptyList())
            startForeground(Notifications.ONGOING_ID, Notifications.ongoing(this, model, quietStatus), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: RuntimeException) {
            // not permitted to be a foreground service at all
        }
        // never end a service that still owes the heater something (e.g. permission revoked while leaving)
        if (mayStopAfterRefusal(controller.snapshot.value)) {
            if (lastStartId > 0) stopSelf(lastStartId) else stopSelf()
        }
    }

    /** Stop if the controller is idle and nothing is pending (re-checked on the main thread). */
    private fun stopWhenIdle() {
        main.post {
            val s = controller.snapshot.value
            if (s.link == "idle" && !s.exitPending) doStop()
        }
    }

    /** Main thread. Leave the foreground, release the wake lock, stop (the id of the latest start only). */
    private fun doStop() {
        if (destroyed) return
        foreground = false
        lastPromoteAt = null
        armed = false
        resumed = false
        lastModel = null
        wake.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (lastStartId > 0) stopSelf(lastStartId) else stopSelf()
    }

    // ------------------------------------------------------------------ following the controller
    private fun onSnapshot(s: Snapshot) {
        if (s.link != "idle" || s.exitPending) armed = true
        if (leaveWaiting && s.program?.emergency != "sending") work.launch { applyLeaveSetting() }   // the emergency stop has settled
        main.post { reconcile() }
    }

    /**
     * Main thread, the only place the foreground state, the ongoing notification and the wake lock change, so a
     * late update can never re-post the notification after the service stopped. Works from the latest snapshot.
     */
    private fun reconcile() {
        if (destroyed) return
        val s = controller.snapshot.value
        val granted = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        when (serviceDecision(s, foreground, armed, granted)) {
            ServiceDecision.ENTER_FOREGROUND -> {
                // e.g. the activity connected through the binder after an idle stop: become a foreground service again
                val now = SystemClock.elapsedRealtime()
                if (promotionAllowed(now, lastPromoteAt)) {
                    lastPromoteAt = now
                    try {
                        startForegroundService(Intent(this, HeaterService::class.java).setAction(ACTION_START))
                    } catch (e: RuntimeException) {
                        // Background foreground-starts are refused on Android 12+ unless the app is exempt or visible
                        Log.w(TAG, "couldn't promote to a foreground service", e)
                        if (_startNotice.value == null) _startNotice.value = BACKGROUND_NOTICE
                    }
                }
            }
            ServiceDecision.STOP -> {
                doStop()
                return
            }
            ServiceDecision.NONE -> Unit
        }
        wake.set(shouldHoldWakeLock(s))
        if (foreground) {
            val model = stabilised(notificationModel(s).bindButtons(lastModel), lastModel)
            if (model != lastModel) {
                lastModel = model
                Notifications.updateOngoing(this, model, quietStatus)
            }
        }
    }

    private fun transportFor(address: String): Transport =
        if (address == DEMO_ADDRESS) SimTransport(scope = controllerScope)
        else AndroidBleTransport(applicationContext) { AndroidGattPort(applicationContext, it) }   // "" (scans) too

    companion object {
        const val ACTION_START = "com.dieselheater.app.action.START"
        const val ACTION_STOP = "com.dieselheater.app.action.STOP"
        const val ACTION_EMERGENCY_STOP = "com.dieselheater.app.action.EMERGENCY_STOP"
        const val ACTION_DISCONNECT = "com.dieselheater.app.action.DISCONNECT"
        const val ACTION_ABANDON = "com.dieselheater.app.action.ABANDON"

        const val NO_PERMISSION_NOTICE =
            "Allow \"Nearby devices\" for Bluetooth Diesel Heater Control in the phone's settings, so it can stay connected to the heater in the background."
        const val BACKGROUND_NOTICE =
            "Couldn't keep running in the background — allow background activity for Bluetooth Diesel Heater Control in Settings."
        const val NOT_ALLOWED_NOTICE =
            "Android wouldn't let Bluetooth Diesel Heater Control keep running in the background. Open the app and connect again."

        private const val TAG = "HeaterService"
        private const val START_GRACE_MS = 30_000L
        private const val ALERT_DRAIN_MS = 3_000L

        private val _startNotice = MutableStateFlow<String?>(null)
        private val _leftInBackground = MutableStateFlow(false)
        private val _endingHint = MutableStateFlow(false)
        @Volatile private var systemFlowAt: Long? = null

        /** Call right before the app starts a system screen (file picker, share sheet, settings): the next stop within 60 s is not "leaving". */
        fun cancelSystemFlow() {
            systemFlowAt = null
        }

        fun expectSystemFlow() {
            systemFlowAt = SystemClock.elapsedRealtime()
        }

        /** True after leaving the app ended a real heater's connection (switch off); the app reconnects when it is back. */
        val leftInBackground: StateFlow<Boolean> = _leftInBackground.asStateFlow()

        fun clearLeftInBackground() {
            _leftInBackground.value = false
        }

        /**
         * True after the app finished a turbo or burn-off by itself (the link was lost and the ending sent on return,
         * or leaving the app ended it): the screen explains why once, when the app is next in front. Lives beyond the service.
         */
        val endingHint: StateFlow<Boolean> = _endingHint.asStateFlow()

        fun raiseEndingHint() {
            _endingHint.value = true
        }

        fun clearEndingHint() {
            _endingHint.value = false
        }

        /** Why the last [start] could not run in the background (null if it could); the UI shows it. */
        val startNotice: StateFlow<String?> = _startNotice.asStateFlow()

        fun clearStartNotice() {
            _startNotice.value = null
        }

        /**
         * Start the service in the foreground (call before connecting). Returns false, with [startNotice] set,
         * when BLUETOOTH_CONNECT is not granted: the service would not be allowed to run, so it is not started.
         */
        fun start(context: Context): Boolean {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                _startNotice.value = NO_PERMISSION_NOTICE
                return false
            }
            _startNotice.value = null
            return try {
                context.startForegroundService(Intent(context, HeaterService::class.java).setAction(ACTION_START))
                true
            } catch (e: RuntimeException) {
                _startNotice.value = NOT_ALLOWED_NOTICE
                false
            }
        }

        /** Bind to the service (creating it if needed, without making it a foreground service). */
        fun bind(context: Context, connection: ServiceConnection): Boolean =
            context.bindService(Intent(context, HeaterService::class.java), connection, Context.BIND_AUTO_CREATE)
    }
}

/** The partial wake lock, with a timeout that is renewed while it is still wanted. */
private class WakeLockHolder(pm: PowerManager) {
    private val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DieselHeaterControl:running").apply { setReferenceCounted(false) }
    private var acquiredAt = 0L

    @Synchronized
    fun set(hold: Boolean) {
        if (hold) {
            val now = SystemClock.elapsedRealtime()
            if (!lock.isHeld || now - acquiredAt > RENEW_MS) {
                lock.acquire(MAX_HOLD_MS)
                acquiredAt = now
            }
        } else if (lock.isHeld) {
            lock.release()
        }
    }

    private companion object {
        const val MAX_HOLD_MS = 6 * 3_600_000L
        const val RENEW_MS = 3 * 3_600_000L
    }
}
