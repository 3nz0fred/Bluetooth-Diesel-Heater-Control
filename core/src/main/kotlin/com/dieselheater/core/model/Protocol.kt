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
    /** (minutes, when) of the sync the heater's reported time comes from; kept between connections. */
    var clockSet: Pair<Int, Double>? = null

    /** The timers last sent to a heater that can't report them; kept between connections. */
    var savedTimers: List<Timer>? = null
        protected set

    fun restoreTimers(saved: List<Timer>?) {
        if (saved == null || capabilities().timers?.reported != false) return
        val timers = try { checkTimers(saved) } catch (e: IllegalArgumentException) { return }
        savedTimers = timers
        state.timers = timers
    }

    /**
     * Non-null while this protocol only reads: the text says why. The controller refuses every command
     * (including programmes and the emergency stop) with it and never builds a frame.
     */
    open val controlsLocked: String? get() = null

    /** Start and stop are the same button: never repeat it blindly. */
    open val togglePower: Boolean get() = false

    /** For such a heater: its last press is still unanswered, so another can't go out yet. Null for the others. */
    open val toggleWaiting: Boolean? get() = null

    /** "level" / "temperature": changed by up/down presses, one step each. */
    open val stepped: Set<String> get() = emptySet()

    /** The unit whose whole degrees the heater's target moves in. */
    open val countsIn: String get() = state.tempUnit ?: "C"

    /** Why nothing but Stop can be used: a fault to clear first, a password to enter. */
    open val stopOnly: String? get() = null

    open fun supportsProgrammes(): Boolean = "level" in capabilities().modes

    // Do not delay Stop while trying to discover a relative controller's starting step.
    fun canAutoBurn(): Boolean = stopOnly == null && controlsLocked == null && supportsProgrammes() &&
        (capabilities().absoluteLevel || stepValue("level") != null)

    /** The modes that can be chosen right now: the rest are shown, but can't be pressed. */
    fun openModes(): List<String> = if (stopOnly != null) emptyList() else capabilities().modes.filter {
        try { cmdMode(it); true } catch (e: IllegalArgumentException) { false }
    }

    // -- changing the PIN -----------------------------------------------------
    open var pin: Int = 0
    /** The heater's answer to the PIN being tried. */
    var pinAnswer: Boolean? = null
        protected set
    var tryingPin = false

    open fun tryPin(pin: Int): List<ByteArray> =
        throw IllegalArgumentException("This heater's PIN can't be changed over Bluetooth.")

    fun endPinTry() {
        pinAnswer = null
        tryingPin = false
    }

    open fun cmdFactoryReset(): List<ByteArray> =
        throw IllegalArgumentException("This heater can't be reset over Bluetooth.")

    /** Save, run or delete one of the saved targets. */
    open fun cmdScene(action: String, scene: Int, temp: Int? = null, diff: Int? = null): List<ByteArray> =
        throw IllegalArgumentException("Scenes are not supported by $family")

    protected var pending: MutableList<ByteArray> = mutableListOf()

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

    protected fun queueFirst(frames: List<ByteArray>) {
        pending.addAll(0, frames)
    }

    // -- timers and the slower readings ---------------------------------------
    protected var statuses = 0
        private set

    protected open fun readTimers(): ByteArray = throw UnsupportedOperationException()

    /** Requests for the slower readings the heater hasn't given yet. */
    protected open fun unanswered(): List<ByteArray> = if (state.timers != null) emptyList() else listOf(readTimers())

    /** Call once per status. */
    protected open fun ask() {
        statuses += 1
        if (statuses in ASK_AT) pending.addAll(unanswered())
        else if (statuses % REFRESH_EVERY == 0 && state.timers != null) pending.add(readTimers())
    }

    /** Replace the heater's own timers. */
    open fun cmdTimers(items: List<Timer>): List<ByteArray> =
        throw IllegalArgumentException("Timers are not supported by $family")

    /** The requested timers, checked: a timer starts a heater with nobody there, so nothing is guessed. */
    protected fun checkTimers(items: List<Timer>): List<Timer> {
        val spec = capabilities().timers
        require(spec != null && (!spec.reported || state.timers != null)) { "The heater hasn't reported its timers yet." }
        require(items.size <= spec.count && !((spec.fixed || spec.perDay) && items.size != spec.count)) {
            "This heater holds ${spec.count} timers."
        }
        return items.mapIndexed { i, item ->
            val days = if (spec.perDay) 1 shl i else if (spec.chooseDays) item.days and 127 else 127
            require(item.on in 0 until 1440 && item.off in 0 until 1440) { "Timer times must be between 00:00 and 23:59." }
            var t = item.copy(days = days, repeat = if (spec.perDay && spec.once) item.repeat else days != 0)
            if (spec.runTime) {
                t = t.copy(off = 0, minutes = item.minutes ?: 0)
                require(t.minutes in 0..MAX_RUN_MIN) { "A timer can run for up to $MAX_RUN_MIN minutes." }
            } else {
                t = t.copy(minutes = null)
                require(!t.enabled || t.on != t.off) { "A timer's start and stop times must differ." }
            }
            val choose = "Choose what the heater should do when the timer starts it."
            if (spec.modes.isEmpty()) {
                t = t.copy(mode = null, value = null)
            } else if (t.mode == null) {
                require(!t.enabled) { choose }
                t = t.copy(value = null)
            } else {
                require(t.mode in spec.modes && t.value != null) { choose }
            }
            t
        }
    }

    protected fun needStandby(what: String) {
        require(state.powerOn == false && state.phase in setOf("off", "standby")) {
            "$what can only be started while the heater is off and has cooled down."
        }
    }

    protected fun needStop() {
        require(state.phase !in setOf("ventilation", "cleaning", "waiting")) { "Press Stop first, then choose another mode." }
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

    /** Controllers with separate setting reports count only those replies. */
    open fun stepSequence(statusSeq: Long): Long = statusSeq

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

    companion object {
        const val MAX_RUN_MIN = 600
        private val ASK_AT = setOf(1, 11, 21)     // ask for the slower readings with these replies until they come
        const val REFRESH_EVERY = 60      // replies between reads of timers that may be changed on the heater
    }
}
