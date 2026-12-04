package com.dieselheater.core.sim

import com.dieselheater.core.controller.DeviceInfo
import com.dieselheater.core.controller.Transport
import com.dieselheater.core.model.uuid16
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/** Async stand-in for the Bluetooth transport, backed by [SimHeater]. Timing runs on [scope]. */
class SimTransport(
    private val timeScale: Double = 1.0,
    val heater: SimHeater = SimHeater(),
    private val scope: CoroutineScope,
) : Transport {
    override val mac: String? = null
    @Volatile private var onFrame: ((ByteArray) -> Unit)? = null
    @Volatile private var ticker: Job? = null

    override suspend fun scan(timeoutS: Double): List<DeviceInfo> =
        listOf(DeviceInfo("DEMO", "Demo heater 8 kW", -42, true))

    override suspend fun connect(
        address: String,
        onFrame: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
        background: Boolean,
    ): Map<String, Set<String>> {
        delay(300)
        this.onFrame = onFrame
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(100)
                heater.advance(0.1 * timeScale)
            }
        }
        return mapOf(uuid16(0xFFE1) to setOf("read", "write", "notify"))
    }

    override suspend fun startNotify(uuid: String) {}

    override suspend fun write(uuid: String, data: ByteArray) {
        for (reply in heater.handle(data.copyOf())) {
            scope.launch {
                delay(40)
                onFrame?.invoke(reply)
            }
        }
    }

    override suspend fun disconnect() {
        ticker?.cancel()
        ticker = null
        onFrame = null
    }
}
