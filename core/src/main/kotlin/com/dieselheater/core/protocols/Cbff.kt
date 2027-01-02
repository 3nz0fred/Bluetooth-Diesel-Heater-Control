package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

private val KEY1 = "passwordA2409PW".encodeToByteArray()
const val CBFF_PIN_PROBLEM = "The heater refused the PIN. Check it in Settings (the factory PIN is 1234), " +
    "then reconnect."
private const val HANDSHAKE_MIN_GAP_S = 2.0
private const val MAX_LOCKED_BEACONS = 3
private val FAULT_FAMILIES = mapOf(128 to "XMZ", 129 to "TY", 130 to "JW")
private val CBFF_MODES = mapOf(1 to "level", 2 to "temperature", 3 to "ventilation", 4 to "boost")
private val CBFF_MODE_CODES = CBFF_MODES.entries.associate { (k, v) -> v to k }
private val TIMER_MODES = CBFF_MODES + (6 to "smart")              // only ever seen in timers
private val TIMER_CODES = TIMER_MODES.entries.associate { (k, v) -> v to k }
private val ON_STATES = setOf(2, 5, 6)
private val FAN_BOARDS = setOf(1, 11, 21)            // as the Sunster app offers them
private val BOOST_BOARDS = setOf(1, 10)
private const val NO_TANK_OR_PUMP = 0x11240905L      // a model whose tank and pump values mean nothing
private const val CO_NONE = 65530                    // tenths of a ppm; from here up there is no sensor
private const val EVERY_DAY = 255                    // a timer's day byte; else bit 0 is Monday, and
private const val BOOST_PARAM = 11                    // what the maker's app sends with a boost timer
private val ONCE = setOf(0, 254)                     // these mean just once
private const val BY_TIMES = 128                     // set in a timer that has an end time, not a run time

/** setting key -> (index in the 13-byte 03/01 payload, status byte offset) */
private val SETTING_SLOTS: Map<String, Pair<Int, Int>> = linkedMapOf(
    "altitude_unit" to (0 to 20), "temp_unit" to (1 to 17), "temp_offset" to (4 to 34),
    "language" to (5 to 35), "tank_volume" to (6 to 36), "pump_type" to (7 to 37),
    "backlight" to (8 to 38), "startup_temp_diff" to (9 to 39), "shutdown_temp_diff" to (10 to 40),
    "wifi" to (11 to 41), "auto_start_stop" to (12 to 42),
)

fun normalizeMac(mac: String): String =
    mac.uppercase().filter { it in "0123456789ABCDEF" }

fun crypt(frame: ByteArray, mac: String): ByteArray {
    val key2 = normalizeMac(mac).encodeToByteArray()
    val out = frame.copyOf()
    for (i in out.indices) {
        var v = out[i].toInt() xor KEY1[i % KEY1.size].toInt()
        if (key2.isNotEmpty()) v = v xor key2[i % key2.size].toInt()
        out[i] = v.toByte()
    }
    return out
}

fun buildFeaa(cmd1: Int, cmd2: Int, payload: ByteArray = ByteArray(0)): ByteArray {
    val total = 8 + payload.size + 1
    val p = ByteArray(total)
    p[0] = 0xFE.toByte(); p[1] = 0xAA.toByte(); p[2] = 0; p[3] = 0
    p[4] = (total and 0xFF).toByte(); p[5] = ((total shr 8) and 0xFF).toByte()
    p[6] = cmd1.toByte(); p[7] = cmd2.toByte()
    payload.copyInto(p, 8)
    var sum = 0
    for (i in 0 until total - 1) sum += p[i].toInt() and 0xFF
    p[total - 1] = (sum and 0xFF).toByte()
    return p
}

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF
private fun ByteArray.u16le(i: Int): Int = u(i) or (u(i + 1) shl 8)
private fun ByteArray.s16le(i: Int): Int = u16le(i).toShort().toInt()

fun validFeaa(frame: ByteArray): Boolean {
    if (frame.size < 9 || frame.u(0) != 0xFE || frame.u(1) != 0xAA) return false
    if (frame.u(2) == 0x0A) return false                 // an air conditioner
    if ((frame.u(4) or (frame.u(5) shl 8)) != frame.size) return false
    var sum = 0
    for (i in 0 until frame.size - 1) sum += frame.u(i)
    return (sum and 0xFF) == frame.u(frame.size - 1)
}

private fun isStatus(f: ByteArray): Boolean {
    if (f.size >= 46 && f.u(0) == 0xCB && f.u(1) == 0xFF) return true
    return f.size >= 47 && validFeaa(f) && f.u(6) == 0x80 && f.u(7) == 0x00
}

class CbffProtocol(
    override var pin: Int = 1234,
    mac: String? = null,
    var allowVentilation: Boolean = false,
    private val clock: WallClock = SystemWallClock,
    private val mono: Mono = SystemMono,
) : Protocol() {
    override val serviceUuid: String = uuid16(0xFFE0)

    /** Normalised 12-hex MAC; null when none given or when the identifier is not a 12-hex BD_ADDR. */
    var mac: String? = mac?.let { normalizeMac(it) }?.takeIf { it.length == 12 }
    var encrypt: Boolean = !this.mac.isNullOrEmpty()
    var authenticated: Boolean? = null

    private var raw: ByteArray? = null  // last decrypted status frame
    private var locked = 0
    private var lastHandshake = Double.NEGATIVE_INFINITY
    private var assumeOffUntil = 0.0
    private var assumeOnUntil = 0.0
    private var board: Int? = null
    private var languages = 0                  // bit n: language n + 1 is installed; 0 while unknown
    private var maxLevel = 10
    private var metadata = false
    private var modes: Int? = null             // bit 2: fan only, bit 3: boost; null: go by the board
    private var part = 0L
    private var timerKind = 0                  // 1: timers without a mode of their own
    private var timerSlots: List<ByteArray> = emptyList()
    private var fineTimers = false             // start times to 5 minutes, run times to 10

    init {
        family = "CBFF"
        writeUuid = uuid16(0xFFE1)
        notifyUuid = uuid16(0xFFE1)
    }

    // -- framing ------------------------------------------------------------
    private fun out(frame: ByteArray): ByteArray {
        val m = mac
        return if (encrypt && !m.isNullOrEmpty()) crypt(frame, m) else frame
    }

    override fun statusRequest(): ByteArray = out(buildFeaa(0x00, 0x00))

    override fun handshake(): List<ByteArray> = listOf(
        out(buildFeaa(0x06, 0x00,
            byteArrayOf(pin.mod(100).toByte(), pin.floorDiv(100).mod(256).toByte()))))

    /**
     * Full frame length from the first bytes. A FEAA frame (plain, or encrypted with the MAC key)
     * carries its length in bytes 4..5, so 6 bytes are enough. The 10-byte "locked" beacon is
     * fixed length. A CB FF status frame (plain, or after MAC decryption) is 47 bytes; unrecognised
     * heads return null and pass through whole.
     */
    override fun isPartialHead(head: ByteArray): Boolean {
        if (head.size !in 2..5) return false
        val candidates = mutableListOf(head)
        val m = mac
        if (!m.isNullOrEmpty()) candidates.add(crypt(head, m))
        return candidates.any { h -> h.u(0) == 0xFE && h.u(1) == 0xAA }
    }

    override fun frameLength(head: ByteArray): Int? {
        val candidates = mutableListOf(head)
        val m = mac
        if (!m.isNullOrEmpty()) candidates.add(crypt(head, m))
        for (h in candidates) {
            if (h.size >= 2 && h.u(0) == 0xCB && h.u(1) == 0xFF) return 47
            if (h.size >= 2 && h.u(0) == 0xAA && h.u(1) == 0x77) return 10
            if (h.size >= 2 && h.u(0) == 0xFE && h.u(1) == 0xAA) {
                if (h.size < 6) return null
                val n = h.u(4) or (h.u(5) shl 8)
                return if (n >= 9) n else null
            }
        }
        return null
    }

    // -- control ------------------------------------------------------------
    private fun run(power: Boolean, mode: String, param: Int): List<ByteArray> {
        val payload = byteArrayOf(
            (CBFF_MODE_CODES[mode] ?: 1).toByte(), (param and 0xFF).toByte(), 0xFF.toByte(), 0xFF.toByte())
        return listOf(out(buildFeaa(0x01, if (power) 0x01 else 0x00, payload)))
    }

    private fun paramFor(mode: String): Int {
        val s = state
        if (mode == "temperature") {
            val t = s.setTemp ?: 20.0
            return if (s.tempUnit == "F") cToF(t) else pyRound(t)
        }
        val lvl = s.setLevel ?: 0
        return if (lvl == 0) 5 else lvl
    }

    /**
     * Power state to put in a setpoint frame. Every frame carries it, so right after a
     * stop (before the heater has reported it) it must say 'off', or it restarts the heater;
     * right after a start it must say 'on', or it cancels the start.
     */
    private fun on(): Boolean {
        val now = mono.now()
        if (now < assumeOnUntil) return true
        return (state.powerOn == true) && now >= assumeOffUntil
    }

    override fun cmdPower(on: Boolean): List<ByteArray> {
        assumeOffUntil = if (on) 0.0 else mono.now() + STOP_GRACE_S
        assumeOnUntil = if (on) mono.now() + START_GRACE_S else 0.0
        val mode = state.mode
        if (mode == "level" || mode == "temperature" || mode == "ventilation") return run(on, mode, paramFor(mode))
        val named = raw?.takeIf { it.u(11) != 0 }          // none: let the heater use its own
        val payload = named?.let { byteArrayOf(it[11], it[12], 0xFF.toByte(), 0xFF.toByte()) } ?: ByteArray(0)
        return listOf(out(buildFeaa(0x01, if (on) 0x01 else 0x00, payload)))
    }

    /** The heater itself lists fan only. */
    private fun ventOffered(): Boolean = modes?.let { it and 4 != 0 } ?: (board in FAN_BOARDS)

    private fun ventSupported(): Boolean = allowVentilation || state.mode == "ventilation" || ventOffered()

    private fun boostSupported(): Boolean = modes?.let { it and 8 != 0 } ?: (board in BOOST_BOARDS)

    override fun cmdMode(mode: String): List<ByteArray> {
        if (mode !in CBFF_MODE_CODES) throw IllegalArgumentException("Unsupported mode $mode")
        if (mode == "boost") {
            require(boostSupported()) { "This heater doesn't offer Boost." }
            require(on()) { "Start the heater before switching to Boost." }
            return run(true, mode, raw?.u(12) ?: 0)
        }
        val power = if (mode == "ventilation") true else on()
        return run(power, mode, paramFor(mode))
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        val mode = if (state.mode == "ventilation") "ventilation" else "level"
        return run(on(), mode, clamp(n, lo, hi))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val cc = clamp(c, lo, hi)
        val value = if (state.tempUnit == "F") cToF(cc) else pyRound(cc)
        return run(on(), "temperature", value)
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        if (raw == null) { // settings are written read-modify-write
            throw IllegalArgumentException("Waiting for the heater to report its settings first.")
        }
        if (key == "sync_clock") return listOf(out(buildFeaa(0x03, 0x01, clockPayload())))
        // the maker's app uses the older heaters' command for this one, unencrypted
        if (key == "rf433") return listOf(build(17, if (value != 0) 21 else 20, pin))
        val slot = SETTING_SLOTS[key] ?: return super.cmdSetting(key, value)
        if (key !in state.settings) {
            throw IllegalArgumentException("The heater reports '$key' as unsupported")
        }
        val payload = settingsPayload()
        if (key == "temp_unit" && value != payload[slot.first].toInt()) convertDifferences(payload, value != 0)
        payload[slot.first] = value.toByte()
        return listOf(out(buildFeaa(0x03, 0x01, payload)))
    }

    /** Offset and differences go along with a new unit, converted as the maker's app does. */
    private fun convertDifferences(p: ByteArray, toF: Boolean) {
        for (idx in listOf(4, 9, 10)) {
            val v = if (idx == 4) p[idx].toInt() else p[idx].toInt() and 0xFF
            if (idx == 4 || v != 255) p[idx] = Math.floor((if (toF) v * 1.8 else v / 1.8) + 0.5).toInt().toByte()
        }
    }

    /** The heater's settings as last reported. Bytes 2-3 stay 0: a time there makes it a clock write. */
    private fun settingsPayload(): ByteArray {
        val r = raw ?: ByteArray(47)
        val p = ByteArray(13)
        for ((idx, off) in SETTING_SLOTS.values) {
            p[idx] = if (off == 17 || off == 20) (r[off].toInt() and 0x0F).toByte() else r[off]
        }
        if (p[5] == 0xFF.toByte()) p[5] = 0               // no language: the maker's app writes 0
        if (part == NO_TANK_OR_PUMP) p.fill(0xFF.toByte(), 6, 8)
        return p
    }

    /** A unit byte as shown: the status marks a fixed one with a high nibble of F. 255: not supported. */
    private fun unitSlot(v: Int, altitude: Boolean): Int {
        val unit = v and 0x0F
        return if (v shr 4 != 0x0F) unit else if (unit < (if (altitude) 4 else 2)) 128 + (unit and 1) else 255
    }

    /** The clock form: the date takes the place of offset, language, tank and pump. */
    private fun clockPayload(): ByteArray {
        val now = clock.now()
        val p = settingsPayload()
        val v = 0x8000 + 60 * now.hour + now.minute
        val date = intArrayOf(v and 0xFF, v shr 8, now.year and 0xFF, now.monthValue, now.dayOfMonth, now.dayOfWeek.value % 7)   // Sunday is 0
        for ((i, b) in date.withIndex()) p[2 + i] = b.toByte()
        return p
    }

    // A previously observed mode may still be displayed after it has been excluded.
    override fun supportsProgrammes(): Boolean = metadata && (modes?.and(1) ?: 1) != 0

    override fun capabilities(): Capabilities {
        val st = state.settings
        val inF = state.tempUnit == "F"            // offsets and differences are in the heater's own unit
        val unit = if (inF) "F" else "C"
        val offset = if (inF) 27 else 15
        val (startMin, diffMax) = if (inF) 2 to 18 else 1 to 10
        val installed = V21_LANGUAGES.filter { (code, _) ->
            languages == 0 || code == 0 || code == st["language"] || (languages shr (code - 1)) and 1 == 1
        }
        val specs = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("language", "Voice / display language", "choice", installed),
            SettingSpec("tank_volume", "Fuel tank volume", "choice", TANKS),
            SettingSpec("pump_type", "Fuel pump type", "choice", PUMPS, help = "Must match the pump that is fitted.", group = "installer", confirm = FITTED),
            SettingSpec("temp_offset", "Temperature sensor offset", "int", min = -offset, max = offset, unit = unit,
                help = "Calibrates the room-temperature reading."),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            SettingSpec("startup_temp_diff", "Restart below target by", "int", min = startMin, max = diffMax, unit = unit),
            SettingSpec("shutdown_temp_diff", "Stop above target by", "int", min = 0, max = diffMax, unit = unit),
            SettingSpec("backlight", "Display backlight", "int", min = 0, max = 10),
            SettingSpec("rf433", "433 MHz remote", "bool"),
        )
        val visible = specs.filter { it.key in st && (it.key != "auto_start_stop" || state.mode == "temperature") }.toMutableList()
        visible.add(SettingSpec("sync_clock", "Sync heater clock to PC", "action"))
        val listed = modes?.and(3) ?: 3
        val offered = listOf(1 to "level", 2 to "temperature").filter { (bit, m) -> listed and bit != 0 || state.mode == m }
            .map { it.second } + (if (ventSupported()) listOf("ventilation") else emptyList()) +
            (if (boostSupported() || state.mode == "boost") listOf("boost") else emptyList())
        return Capabilities(modes = offered, levelRange = 1 to maxLevel, settings = visible, timers = timerSpec(),
            credential = "pin", pinChange = PAIRING, factoryReset = true, fanOptIn = modes == null && board !in FAN_BOARDS)
    }

    override fun tryPin(pin: Int): List<ByteArray> {
        pinAnswer = null
        return listOf(out(buildFeaa(0x06, 0x00, byteArrayOf((pin % 100).toByte(), (pin / 100).toByte()))))
    }

    override fun cmdFactoryReset(): List<ByteArray> = listOf(out(buildFeaa(0x03, 0x03)))

    // -- timers ---------------------------------------------------------------
    override fun readTimers(): ByteArray = out(buildFeaa(0x02, 0x00))

    override fun unanswered(): List<ByteArray> =
        (if (metadata) emptyList() else listOf(out(buildFeaa(0x00, 0x03)))) +
            (if (raw?.u(0) == 0xFE) super.unanswered() else emptyList())

    private fun parseTimers(f: ByteArray) {
        val count = f.u(8) and 0x0F
        val size = if (f.u(8) shr 4 == 1) 6 else 8
        if (f.size != 10 + count * size) return
        timerKind = f.u(8) shr 4
        timerSlots = (0 until count).map { f.copyOfRange(9 + it * size, 9 + (it + 1) * size) }
        state.timers = timerSlots.map { timer(it) }
    }

    private fun timer(t: ByteArray): Timer {
        val byTimes = t.u(0) and BY_TIMES != 0
        val mode = if (t.size == 8 && t.u(6) !in setOf(0, 255)) TIMER_MODES[t.u(6)] ?: "other" else null
        return Timer(t.u(0) and 1 != 0, if (t.u(1) == EVERY_DAY) 127 else if (t.u(1) in ONCE) 0 else t.u(1) and 127,
            (t.u(2) * 60 + t.u(3)) % 1440, off = if (byTimes) (t.u(4) * 60 + t.u(5)) % 1440 else 0,
            minutes = if (byTimes) null else t.u16le(4), repeat = t.u(1) !in ONCE,
            mode = mode, value = if (mode != null) t.u(7) else null)
    }

    private fun timerSpec(): TimerSpec? {
        if (timerSlots.isEmpty()) return null
        val modes = (if (timerKind == 1) emptyList() else listOf("level", "temperature")) +
            (if (timerKind != 1 && timerSlots.size > 1) listOfNotNull("ventilation".takeIf { ventOffered() },     // trying it by hand gives no right to a timer
                "boost".takeIf { boostSupported() }) else emptyList())
        val kept = (state.timers.orEmpty().mapNotNull { it.mode }.toSet() - modes.toSet()).sorted()
        return TimerSpec(timerSlots.size, fixed = true, chooseDays = timerSlots.size > 1,
            runTime = timerSlots.none { it.u(0) and BY_TIMES != 0 },
            modes = modes + kept, kept = kept,
            minuteStep = if (fineTimers) 5 else 1, runStep = if (fineTimers) 10 else 30)
    }

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val wanted = checkTimers(items)
        val kept = timerSpec()?.kept.orEmpty()
        val inF = state.tempUnit == "F"
        val (lo, hi) = tempRange().let { (a, b) -> if (inF) cToF(a.toDouble()) to cToF(b.toDouble()) else a to b }
        val frames = mutableListOf<ByteArray>()
        for ((i, item) in wanted.withIndex()) {
            val old = timerSlots[i]
            if (item == timer(old)) continue
            require(item.mode !in kept || item.mode == timer(old).mode) { "That mode can only be kept by a timer that already has it." }
            val t = if (item.mode == "boost") item.copy(value = BOOST_PARAM) else item
            val top = when (t.mode) { "temperature", "smart" -> lo to hi; "level", "ventilation" -> 1 to maxLevel; else -> null }
            require(top == null || (t.value ?: 0) in top.first..top.second) {
                "The timer's ${if (t.mode == "temperature") "target" else "level"} must be between ${top!!.first} and ${top.second}."
            }
            val week = if (t.days == 127 && wanted.size == 1) EVERY_DAY else if (t.days != 0) t.days else 254
            val end = t.minutes?.let { listOf(it and 0xFF, it shr 8) } ?: listOf(t.off / 60, t.off % 60)
            val body = mutableListOf(timerKind shl 4 or wanted.size)
            if (wanted.size > 1) body += i
            body += listOf(if (t.enabled) 1 else 0, week, t.on / 60, t.on % 60) + end
            if (timerKind != 1) body += t.mode?.let { listOf((TIMER_CODES[it] ?: old.u(6)), t.value ?: 0) } ?: listOf(255, 255)
            frames += out(buildFeaa(0x02, 0x02, ByteArray(body.size) { body[it].toByte() }))
        }
        return cmdSetting("sync_clock", 0) + frames + readTimers()
    }

    // -- parsing ------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.isEmpty()) return false
        return try {
            parseInner(frame)
        } catch (e: IndexOutOfBoundsException) {
            false
        }
    }

    private fun parseInner(frame: ByteArray): Boolean {
        val candidates = mutableListOf(frame to false)
        val m = mac
        if (!m.isNullOrEmpty()) candidates.add(crypt(frame, m) to true)
        for ((f, wasEnc) in candidates) {
            if (f.size == 10 && f.u(0) == 0xAA && f.u(1) == 0x77) {
                onLocked()
                return false
            }
            if (isStatus(f)) {
                encrypt = wasEnc
                locked = 0
                problem = null
                decodeStatus(f)
                ask()
                return true
            }
            if (validFeaa(f)) {
                encrypt = wasEnc
                if (f.u(6) == 0x86 && f.size > 9) {
                    authenticated = f.u(8) == 0x01
                    pinAnswer = authenticated
                    if (authenticated != true && !tryingPin) problem = CBFF_PIN_PROBLEM
                } else if (f.u(6) == 0x82 && f.u(7) <= 4 && f.size >= 10) {
                    parseTimers(f)
                } else if (f.u(6) == 0x80 && f.u(7) == 0x03 && f.size >= 29) {
                    metadata = true
                    fineTimers = f.size > 29 && f.u(28) == 1
                    languages = f.u16le(16)
                    maxLevel = when (f.u(27)) { 1 -> 4; 2 -> 5; else -> 10 }
                    modes = f.u(26).takeIf { it and 0x80 != 0 }
                    part = f.u16le(8).toLong() or (f.u16le(10).toLong() shl 16)
                    if (part != 0L) state.info["Part number"] = part.toString(16).uppercase().padStart(8, '0')
                    if (part == NO_TANK_OR_PUMP) {
                        state.settings.remove("tank_volume")
                        state.settings.remove("pump_type")
                    }
                }
                return false
            }
        }
        return false
    }

    /**
     * The heater says it is locked: re-send the PIN, but never in a tight
     * loop, and give up with an explanation if it keeps refusing.
     */
    private fun onLocked() {
        locked += 1
        val now = mono.now()
        if (locked >= MAX_LOCKED_BEACONS) {
            problem = CBFF_PIN_PROBLEM
        } else if (now - lastHandshake >= HANDSHAKE_MIN_GAP_S) {
            lastHandshake = now
            for (fr in handshake()) queue(fr)
        }
    }

    private fun decodeStatus(f: ByteArray) {
        raw = f.copyOf()
        val s = state
        val version = if (f.u(0) == 0xCB) f.u(2) else 0
        board = if (f.u(0) == 0xFE) f.u(8) else null
        val runState = f.u(10)
        val runMode = f.u(11)
        val runParam = f.u(12)
        val step = f.u(14)
        s.powerOn = runState in ON_STATES && step !in listOf(4, 5)
        s.phaseRaw = step
        s.mode = CBFF_MODES[runMode] ?: s.mode
        val resting = runState == 5 && s.mode != "ventilation"
        if (resting) s.powerOn = true          // "Standby" in the maker's app, which counts the heater as on
        s.phase = when {
            resting -> "waiting"
            step == 4 -> "cooldown"           // run_step 4 'Cooling down' (Booyood app)
            step == 5 -> "shutting_down"
            runState == 6 && (s.mode != "ventilation" || f.u(15) != 0) -> "fault"
            s.powerOn == true -> when {
                s.mode == "ventilation" || step == 6 || step == 7 -> "ventilation"
                step == 1 -> "self_test"
                step == 2 -> "ignition"
                else -> "running"
            }
            runState == 3 -> "cooldown"
            runState == 4 -> "priming"
            else -> "standby"
        }
        s.tempUnit = if ((f.u(17) and 0x0F) == 1) "F" else "C"
        if (s.mode == "temperature") {
            s.setTemp = if (s.tempUnit == "F") fToC(runParam.toDouble()) else runParam.toDouble()
        } else if ((s.mode == "level" || s.mode == "ventilation") && runParam != 0) {
            s.setLevel = runParam
        }
        s.gear = if (f.u(13) != 0) f.u(13) else null
        s.cabinTemp = f.s16le(18).toDouble()               // in the unit the heater shows
        s.altitudeUnit = if ((unitSlot(f.u(20), true) and 0x0F) == 1) "ft" else "m"
        val alt = f.u16le(21)
        s.altitude = if (version == 1) alt else pyRound(alt / 10.0)
        s.voltage = pyRound1(f.u16le(23) / 10.0)
        s.caseTemp = pyRound1(f.s16le(25) / 10.0)
        if (s.tempUnit == "F") {
            s.cabinTemp = s.cabinTemp?.let { fToC(it) }
            s.caseTemp = s.caseTemp?.let { fToC(it) }
        }
        val co = f.u16le(27)
        s.coPpm = if (co >= CO_NONE) null else pyRound1(co / 10.0)
        val remain = if (f.size >= 46) f.u16le(44) else 65535
        s.remainingMin = if (remain <= 1440) remain else null

        val st = linkedMapOf<String, Int>()
        for ((key, slot) in SETTING_SLOTS) {
            val off = slot.second
            var v = f.u(off)
            if (key == "temp_offset") {
                st[key] = f[off].toInt()
                continue
            }
            val unit = key == "temp_unit" || key == "altitude_unit"
            if (unit) v = unitSlot(v, key == "altitude_unit")
            if (key == "pump_type" && v in 20..21) {          // remote control off/on, not a pump
                st["rf433"] = v - 20
                continue
            }
            if (v == 255) continue
            if ((key == "tank_volume" || key == "pump_type") && part == NO_TANK_OR_PUMP) continue
            if (unit) v = v and 0x0F
            st[key] = v
        }
        s.settings = st

        s.info["Hardware version"] = f.u16le(30).toString()
        s.info["Software version"] = f.u16le(32).toString()
        s.info["Run state (raw)"] = runState.toString()
        s.info["Run step (raw)"] = f.u(14).toString()
        decodeFault(f.u(15), f.u(16))
    }

    private fun decodeFault(b15: Int, b16: Int) {
        val s = state
        val table: String
        val code: Int
        if (b16 >= 128) {
            table = FAULT_FAMILIES[b16] ?: "TY"
            code = b15 and 0x3F
            if (table == "JW" && code == 33) {
                s.errorCode = 0
                s.errorText = FaultText.entry("JW", 0) ?: ""
                s.info["Fault family"] = table
                return
            }
        } else if (b15 and 0x3F != 0) {
            table = listOf("XMZ", "TY", "DD1", "DD2")[b15 shr 6]            // the top two bits of the display byte
            code = b15 and 0x3F
        } else {
            table = "TY"
            code = 0                           // a low number here is no fault in the maker's app
        }
        s.errorCode = code
        s.errorText = FaultText.of(table, code)
        s.info["Fault family"] = table
    }

    companion object {
        const val STOP_GRACE_S = 10.0
        const val START_GRACE_S = 10.0
    }
}
