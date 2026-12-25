package com.dieselheater.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.dieselheater.core.controller.TransportException
import com.dieselheater.core.controller.TransportException.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Real BLE scan (unfiltered, low latency). Thin; exercised on the emulator/phone, not the JVM. */
@SuppressLint("MissingPermission") // checked explicitly below
class AndroidBleScanner(private val context: Context) : BleScanner {
    override suspend fun scan(timeoutMs: Long): List<ScanHit> {
        if (!context.hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            throw TransportException(Kind.FAILED, PERMISSION_MESSAGE)
        }
        val adapter = context.bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) throw TransportException(Kind.BLUETOOTH_OFF, "Bluetooth is off")
        val scanner = adapter.bluetoothLeScanner ?: throw TransportException(Kind.BLUETOOTH_OFF, "Bluetooth is off")

        val found = ConcurrentHashMap<String, ScanHit>()
        val failure = CompletableDeferred<Int>()

        fun record(r: ScanResult) {
            val address = r.device.address
            val record = r.scanRecord
            val name = record?.deviceName ?: try {
                r.device.name
            } catch (_: SecurityException) {
                null
            }
            val uuids = record?.serviceUuids.orEmpty().map { it.uuid.toString().lowercase() }.toSet()
            val maker = record?.manufacturerSpecificData?.let { d -> (0 until d.size()).associate { d.keyAt(it) to d.valueAt(it) } }.orEmpty()
            found.merge(address, ScanHit(address, name, r.rssi, uuids, advertHex(maker))) { old, new ->
                ScanHit(address, new.name ?: old.name, new.rssi, old.serviceUuids + new.serviceUuids, new.advert.ifEmpty { old.advert })
            }
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = record(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::record)
            override fun onScanFailed(errorCode: Int) {
                failure.complete(errorCode)
            }
        }

        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        } catch (e: SecurityException) {
            throw TransportException(Kind.FAILED, PERMISSION_MESSAGE)
        }
        val errorCode = try {
            withTimeoutOrNull(timeoutMs) { failure.await() }
        } finally {
            try {
                scanner.stopScan(callback)
            } catch (_: Exception) {
            }
        }
        errorCode?.let {
            if (it == 6) {
                throw TransportException(
                    Kind.FAILED,
                    "Bluetooth scanning is throttled by Android — wait a few seconds and try again.",
                )
            }
            throw TransportException(Kind.FAILED, "Bluetooth scan failed (code $it)")
        }
        return found.values.toList()
    }
}
