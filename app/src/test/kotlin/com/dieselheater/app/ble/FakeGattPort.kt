package com.dieselheater.app.ble

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

const val CHAR_A = "0000ffe1-0000-1000-8000-00805f9b34fb"
const val CHAR_B = "0000ffe2-0000-1000-8000-00805f9b34fb"

/** Scriptable [GattPort]: records calls, auto-replies per operation unless switched off. */
class FakeGattPort(
    var chars: List<GattChar> = listOf(
        GattChar(CHAR_A, setOf("read", "write", "notify")),
        GattChar(CHAR_B, setOf("write-without-response")),
    ),
    var connectReply: GattEvent? = GattEvent.Connected,
    var autoDiscover: Boolean = true,
    var autoMtu: Boolean = true,
    var autoWrite: Boolean = true,
    var mtuStarts: Boolean = true,
    var refuseWrites: Int = 0,
) : GattPort {
    val channel = Channel<GattEvent>(Channel.UNLIMITED)
    override val events: Flow<GattEvent> = channel.receiveAsFlow()
    val calls = mutableListOf<String>()
    val writtenPayloads = mutableListOf<ByteArray>()
    var closeCount = 0

    fun emit(e: GattEvent) {
        channel.trySend(e)
    }

    override fun connect(autoConnect: Boolean): Boolean {
        calls += "connect($autoConnect)"
        connectReply?.let(::emit)
        return true
    }

    override fun discoverServices(): Boolean {
        calls += "discover"
        if (autoDiscover) emit(GattEvent.ServicesDiscovered(chars))
        return true
    }

    override fun requestMtu(mtu: Int): Boolean {
        calls += "mtu($mtu)"
        if (!mtuStarts) return false
        if (autoMtu) emit(GattEvent.MtuChanged(mtu))
        return true
    }

    override fun writeDescriptor(uuid: String, value: ByteArray): Boolean {
        calls += "descriptor($uuid,${value.joinToString(",")})"
        if (autoWrite) emit(GattEvent.DescriptorDone(0))
        return true
    }

    override fun write(uuid: String, data: ByteArray, withResponse: Boolean): Boolean {
        if (refuseWrites > 0) {
            refuseWrites--
            calls += "write-refused"
            return false
        }
        writtenPayloads += data.copyOf()
        calls += "write($uuid,$withResponse)"
        if (autoWrite) emit(GattEvent.WriteDone(0))
        return true
    }

    override fun close() {
        closeCount++
        channel.close()
    }
}
