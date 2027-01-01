package com.dieselheater.app.ui.screens

import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalConfiguration
import com.dieselheater.app.ui.scene.LocalScene
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dieselheater.app.service.owedWording
import com.dieselheater.app.ui.disconnectWarning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.Haptics
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.EStopButton
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.components.ProgramCard
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.heaterNames
import com.dieselheater.app.ui.string
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.DeviceInfo
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.programs.ProgramStatus

/** Bars of the signal meter, as the Windows list (app.js renderConnection). */
internal fun signalBars(rssi: Int?): Int = when {
    rssi == null -> 1
    rssi > -60 -> 4
    rssi > -70 -> 3
    rssi > -82 -> 2
    else -> 1
}

/** Heaters first (the name/service hint), then the strongest signal. */
internal fun sortedDevices(devices: List<DeviceInfo>): List<DeviceInfo> =
    devices.sortedWith(compareByDescending<DeviceInfo> { it.heaterHint }.thenByDescending { it.rssi ?: -127 })

private val BtPermissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

private fun hasBluetoothPermissions(ctx: Context): Boolean =
    BtPermissions.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private fun hasNotificationPermission(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** True when Bluetooth is on; false when it is off (or the phone has none). Follows the system's state changes. */
@Composable
private fun rememberBluetoothOn(): Boolean {
    val ctx = LocalContext.current
    fun read(): Boolean = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    var on by remember { mutableStateOf(read()) }
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                on = read()
            }
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else ctx.registerReceiver(receiver, filter)
        onDispose { ctx.unregisterReceiver(receiver) }
    }
    return on
}

/**
 * The Heater tab when no heater is showing: the permission flow (Bluetooth scan + connect, then notifications),
 * the Bluetooth-off prompt, the last heater as a one-tap reconnect, the scan list and the demo heater.
 * Every action that needs Bluetooth goes through [ensure], which asks for the permissions first.
 */
@Composable
fun ConnectScreen(vm: HeaterViewModel) {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    val snap by vm.snapshot.collectAsState()
    val cfg by vm.config.collectAsState()
    val startNotice by vm.startNotice.collectAsState()
    val btOn = rememberBluetoothOn()

    var granted by remember { mutableStateOf(hasBluetoothPermissions(ctx)) }
    var notificationsAsked by remember { mutableStateOf(false) }
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Permissions can also change in the system settings while the app is open.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = hasBluetoothPermissions(ctx) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasBluetoothPermissions(ctx)
        if (!granted) vm.message("Bluetooth access was not allowed, so the app can't find or connect to a heater. Allow \"Nearby devices\" for Bluetooth Diesel Heater Control in the phone's settings.", error = true)
        if (granted) {
            vm.clearStartNotice()
            afterPermission?.invoke()
            // then notifications (optional: the in-app alerts work without them)
            if (!notificationsAsked && !hasNotificationPermission(ctx)) {
                notificationsAsked = true
                com.dieselheater.app.service.HeaterService.expectSystemFlow()
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        afterPermission = null
    }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    fun ensure(action: () -> Unit) {
        if (hasBluetoothPermissions(ctx)) action()
        else {
            afterPermission = action
            com.dieselheater.app.service.HeaterService.expectSystemFlow()
            btLauncher.launch(BtPermissions)
        }
    }

    var confirmStop by remember { mutableStateOf<String?>(null) }
    val busy = snap.link in setOf("connecting", "detecting", "reconnecting")
    val lastAddress = cfg.string("last_device")
    val lastName = cfg.string("last_device_name").ifEmpty { lastAddress }
    val names = cfg.heaterNames()
    val devices = remember(snap.devices) { sortedDevices(snap.devices) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StopTryingDialog(confirmStop, { confirmStop = null }, { confirmStop = null; vm.disconnect() })
            // the heater itself, at rest, where the screen has room to spare for it
            val scene = LocalScene.current
            if (scene != null && LocalConfiguration.current.screenHeightDp > 640) HeaterWindow(scene, Modifier.fillMaxWidth().height(200.dp))
            val (title, text) = connectTexts(snap)
            Text(
                title,
                style = TextStyle(
                    color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                ),
            )
            Text(text, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 14.sp))

            // The controller's notice ("The phone stopped the app — resumed turbo", a discarded old programme...)
            snap.notice?.let { n -> Notice(n, onDismiss = vm::clearNotice) }
            // A programme the heater still owes something for (e.g. resumed after Android stopped the app) while the
            // heater is out of reach: show it, and keep the emergency stop one tap away.
            owedProgramme(snap)?.let { owed ->
                OwedProgramme(owed, onEStop = {
                    Haptics.strongBuzz(ctx)
                    vm.emergencyStop()
                })
            }

            startNotice?.let { notice ->
                Notice(notice, action = if (!granted) "Allow" else null, onAction = { ensure {} }, onDismiss = vm::clearStartNotice)
            }

            if (!granted) {
                Notice(
                    "Allow \"Nearby devices\" so the app can find and talk to the heater. Notifications are optional: they let it warn you with the screen off.",
                    action = "Allow Bluetooth access", onAction = { ensure {} },
                )
            } else if (!btOn) {
                Notice(
                    "Bluetooth is turned off. Turn it on to find your heater (the demo heater works without it).",
                    action = "Turn on Bluetooth",
                    onAction = { com.dieselheater.app.service.HeaterService.expectSystemFlow(); enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                )
            }

            if (busy) {
                TapButton(if (snap.link == "reconnecting") "Stop trying" else "Cancel", Modifier.fillMaxWidth(), kind = ActionKind.Burn) {
                    val warn = disconnectWarning(snap)
                    if (warn != null) confirmStop = warn else vm.disconnect()
                }
                if (snap.link in setOf("connecting", "detecting") && owedProgramme(snap) == null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Need the heater off now? E-STOP goes out the moment it answers.",
                            Modifier.weight(1f), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp),
                        )
                        EStopButton({
                            Haptics.strongBuzz(ctx)
                            vm.emergencyStop()
                        })
                    }
                }
            } else {
                if (lastAddress.isNotEmpty()) {
                    TapButton("Reconnect to ${names[lastAddress] ?: lastName}", Modifier.fillMaxWidth()) { ensure { vm.connect(lastAddress, lastName) } }
                }
                TapButton(
                    if (snap.scanning) "Searching…" else "Find heaters", Modifier.fillMaxWidth(),
                    enabled = !snap.scanning && granted && btOn, kind = if (lastAddress.isNotEmpty()) ActionKind.Burn else ActionKind.Main,
                ) { ensure { vm.scan() } }
            }

            if (!busy && (snap.scanning || devices.isNotEmpty())) {
                Panel(Modifier.fillMaxWidth()) {
                    if (snap.scanning) {
                        Text("Searching for about six seconds…", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp))
                    }
                    if (devices.isEmpty() && !snap.scanning) {
                        Text(
                            "No Bluetooth devices found. Check the heater has power and is within a few metres.",
                            style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp),
                        )
                    }
                    devices.forEach { d -> DeviceRow(d, names[d.address]) { ensure { vm.connect(d.address, d.name) } } }
                }
            }

            if (!busy) {
                TapButton("Try the demo heater", Modifier.fillMaxWidth(), kind = ActionKind.Turbo) { ensure { vm.startDemo() } }
                Text(
                    "The demo heater is a simulated heater inside the app. Nothing is sent over Bluetooth. It has the features of every make, so your own heater may show fewer.",
                    style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
                )
            }
            Text(
                "The heater talks to one device at a time: close the PC app or the heater maker's phone app first.",
                style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
            )
        }
    }
}

/**
 * What is still owed to the heater while it is out of reach and nothing about it is known yet (the Connect screen is
 * showing): a running programme, a stop or restore being sent, or an exit waiting. Null when nothing is.
 */
internal fun owedProgramme(snap: Snapshot): ProgramStatus? {
    val p = snap.program ?: return null
    // a first connection owes nothing but an emergency stop pressed while it was being made
    if (snap.link != "reconnecting" && !(snap.link in setOf("connecting", "detecting") && p.emergency == "sending")) return null
    val owed = p.program != null || p.emergency == "sending" || p.finishing == "restore" || p.finishing == "stop"
    return if (owed || snap.exitPending) p else null
}

/** The programme card, the explanation, and the always-available E-STOP (queued, sent first when the heater answers). */
@Composable
private fun OwedProgramme(status: ProgramStatus, onEStop: () -> Unit) {
    val t = LocalHeaterTokens.current
    Panel(Modifier.fillMaxWidth().testTag("owed_programme"), border = t.dangerText) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProgramCard(status, connected = false)
            Text(
                owedWording(status),
                style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 13.sp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { EStopButton(onEStop) }
        }
    }
}

@Composable
private fun StopTryingDialog(question: String?, onStay: () -> Unit, onDisconnect: () -> Unit) {
    if (question == null) return
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("Disconnect?") },
        text = { Text(question) },
        confirmButton = { TextButton(onClick = onDisconnect) { Text("Disconnect") } },
        dismissButton = { TextButton(onClick = onStay) { Text("Stay connected") } },
    )
}

/** Title and explanation for the connect pane (app.js renderConnection). */
internal fun connectTexts(snap: Snapshot): Pair<String, String> {
    val name = snap.ownName ?: snap.device?.name ?: ""
    return when {
        snap.link == "connecting" -> "Connecting to $name" to "This can take up to 20 seconds."
        snap.link == "detecting" -> "Identifying the heater" to "Trying each supported protocol to find the one this heater speaks."
        snap.link == "reconnecting" -> "Reconnecting to $name" to (snap.error ?: "Looking for the heater. This connects by itself when it is back in range.")
        snap.link == "connected" && snap.error == null -> "Waiting for the heater" to "Connected. Waiting for its first reading before showing controls."
        snap.link == "connected" -> (if (snap.state != null) "The heater needs attention" else "Heater not recognised") to
            (snap.error ?: "The device did not answer in a supported protocol.")
        else -> "No heater connected" to (snap.error ?: "Close the heater's own phone app first: the heater only talks to one device at a time. Then find it here, or try the demo heater.")
    }
}

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}, onDismiss: (() -> Unit)? = null) {
    val t = LocalHeaterTokens.current
    Panel(Modifier.fillMaxWidth(), border = t.accent) {
        Text(text, style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 13.sp))
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (action != null) LinkText(action, onAction)
            if (onDismiss != null) LinkText("Dismiss", onDismiss)
        }
    }
}

@Composable
internal fun LinkText(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    Box(modifier.clickable(onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.CenterStart) {
        Text(label, style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
    }
}

@Composable
private fun DeviceRow(d: DeviceInfo, ownName: String?, onClick: () -> Unit) {
    val bluetoothName = d.name.ifEmpty { "Unnamed device" }
    val t = LocalHeaterTokens.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${if (ownName != null) "$ownName, " else ""}${d.name}${if (d.heaterHint) ", likely a heater" else ""}, signal ${signalBars(d.rssi)} of 4" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(ownName ?: bluetoothName, style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (ownName != null) "$bluetoothName · ${d.address}" else d.address, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp))
                if (d.heaterHint) Text("Likely a heater", style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 11.sp))
            }
        }
        SignalBars(signalBars(d.rssi))
    }
}

@Composable
private fun SignalBars(bars: Int) {
    val t = LocalHeaterTokens.current
    Canvas(Modifier.size(width = 22.dp, height = 16.dp)) {
        val w = 4.dp.toPx()
        val gap = (size.width - 4 * w) / 3f
        for (i in 0..3) {
            val h = size.height * (0.35f + 0.65f * i / 3f)
            drawRoundRect(
                if (i < bars) t.accent else t.line,
                Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}

/** For the activity: start the demo heater after the permissions (used by the `demo` intent extra). */
fun bluetoothPermissions(): Array<String> = BtPermissions

