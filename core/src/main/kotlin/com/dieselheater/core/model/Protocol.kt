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

    /** Start and stop are the same button: never repeat it blindly. */
    open val togglePower: Boolean get() = false

    /** "level" / "temperature": changed by up/down presses, one step each. */
    open val stepped: Set<String> get() = emptySet()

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

    /** The reported value in the heater's own unit; null while it isn't in that mode. */
    open fun stepValue(kind: String): Int? = null

    fun stepTarget(kind: String, value: Double): Int {
        val (lo, hi) = if (kind == "level") levelRange() else tempRange()
        val v = clamp(value, lo, hi)
        return if (kind == "temperature" && state.tempUnit == "F") cToF(v) else pyRound(v)
    }

    open fun cmdStep(kind: String, up: Boolean): ByteArray =
        throw IllegalArgumentException("$family has no $kind steps")

    /** The heater would not go above this value. */
    open fun noteStepLimit(kind: String, value: Int) {}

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
