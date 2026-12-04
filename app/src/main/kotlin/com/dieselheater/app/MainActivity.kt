package com.dieselheater.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.screens.bluetoothPermissions

/**
 * The one activity. State lives in [HeaterViewModel] (and, behind it, the service), so rotating or folding the phone
 * loses nothing.
 *
 * Intent extra `demo` (Boolean): start straight into the demo heater, like `--demo` on Windows
 * (`adb shell am start -n com.dieselheater.app/.MainActivity --ez demo true`). If the Bluetooth permissions are
 * not granted yet it asks for them first (the service needs BLUETOOTH_CONNECT to run in the background).
 */
class MainActivity : ComponentActivity() {
    private val vm: HeaterViewModel by viewModels()
    private var demoWaitingForPermission = false

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (demoWaitingForPermission) {
            demoWaitingForPermission = false
            if (bluetoothPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) vm.startDemo()
            else vm.message("Bluetooth access was not allowed, so the app can't start in the background. Allow \"Nearby devices\" for Bluetooth Diesel Heater Control in the phone's settings.", error = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { HeaterRoot(vm) }
        if (savedInstanceState == null) handleDemo(intent)
        // "Reconnect on launch": not when the demo heater was asked for
        if (!isDemoExtra(intent)) vm.autoConnectOnLaunch()
        if (savedInstanceState == null) vm.autoUpdateCheck()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDemo(intent)
    }

    private fun isDemoExtra(intent: Intent?): Boolean =
        runCatching { intent?.getBooleanExtra(EXTRA_DEMO, false) == true }.getOrDefault(false)

    private fun handleDemo(intent: Intent?) {
        if (!isDemoExtra(intent)) return
        if (!BuildConfig.DEBUG && vm.snapshot.value.link != "idle") return
        intent?.removeExtra(EXTRA_DEMO)              // once: a rotation must not restart it
        if (bluetoothPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            vm.startDemo()
        } else {
            demoWaitingForPermission = true
            // Bluetooth first (the service needs it), notifications (optional) in the same prompt sequence
            com.dieselheater.app.service.HeaterService.expectSystemFlow()
            permissions.launch(if (Build.VERSION.SDK_INT >= 33) bluetoothPermissions() + Manifest.permission.POST_NOTIFICATIONS else bluetoothPermissions())
        }
    }

    override fun onStart() {
        super.onStart()
        vm.visible = true
        vm.returnedToApp()
    }

    override fun onStop() {
        vm.visible = false
        super.onStop()
    }

    companion object {
        const val EXTRA_DEMO = "demo"
    }
}
