package com.dieselheater.core.model

/**
 * One heater family. Holds the last parsed state so commands can be built
 * read-modify-write where the family needs it.
 */
abstract class Protocol {
    var family: String = "?"
    var writeUuid: String = ""
    var notifyUuid: String = ""
    open val serviceUuid: String = ""
    val state: HeaterState = HeaterState()
    /** User-facing link problem (e.g. PIN refused). */
    var problem: String? = null

    /**
     * Non-null while this protocol only reads: the text says why. The controller refuses every command
     * (including programmes and the emergency stop) with it and never builds a frame.
     */
    open val controlsLocked: String? get() = null

    private var pending: MutableList<ByteArray> = mutableListOf()

    open fun handshake(): List<ByteArray> = emptyList()

    /** Frames the protocol wants sent unprompted; clears the queue. */
    fun takePending(): List<ByteArray> {
        val out = pending
        pending = mutableListOf()
        return out
    }

    /** Non-clearing view of the queue (used by the vector harness). */
    fun peekPending(): List<ByteArray> = pending.toList()

    protected fun queue(f: ByteArray) {
        pending.add(f)
    }

    abstract fun statusRequest(): ByteArray
    abstract fun parse(frame: ByteArray): Boolean
    abstract fun cmdPower(on: Boolean): List<ByteArray>
    abstract fun cmdMode(mode: String): List<ByteArray>
    abstract fun cmdLevel(n: Int): List<ByteArray>
    abstract fun cmdTemp(c: Double): List<ByteArray>
    open fun cmdSetting(key: String, value: Int): List<ByteArray> =
        throw IllegalArgumentException("Setting '$key' is not supported by $family")
    open fun cmdPrime(start: Boolean): List<ByteArray> =
        throw IllegalArgumentException("Fuel pump priming is not supported by $family")
    abstract fun capabilities(): Capabilities

    /** This command frame is about to be written. */
    open fun noteSending(frame: ByteArray) {}

    /** Queued command frames were dropped before they were written. */
    open fun commandsCancelled() {}

    /** [chunk] is certainly the start of a new frame, whatever was being assembled. */
    open fun startsFrame(chunk: ByteArray): Boolean = false

    /** Minimum header bytes required before [frameLength] can recognise a frame. */
    open val minHeadLength: Int get() = 6

    /** True when [head] is a recognised partial frame header that needs more bytes. */
    open fun isPartialHead(head: ByteArray): Boolean = false

    /** Full frame length from the first bytes, or null if [head] is too short to tell. */
    abstract fun frameLength(head: ByteArray): Int?

    protected fun tempRange(): Pair<Int, Int> = capabilities().tempRange
    protected fun levelRange(): Pair<Int, Int> = capabilities().levelRange
}
