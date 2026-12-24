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
private val ON_STATES = setOf(2, 5, 6)
private val FAN_BOARDS = setOf(1, 11, 21)            // as the Sunster app offers them
private val BOOST_BOARDS = setOf(1, 10)
private val METADATA_AT = setOf(1, 11, 21)           // ask with these status replies until it answers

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
    var pin: Int = 1234,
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
    private var statuses = 0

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

    private fun currentMode(): String {
        val m = state.mode
        return if (m != null && m in CBFF_MODE_CODES) m else "level"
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
        val mode = currentMode()
        return run(on, mode, paramFor(mode))
    }

    private fun ventSupported(): Boolean = allowVentilation || board in FAN_BOARDS || state.mode == "ventilation"

    override fun cmdMode(mode: String): List<ByteArray> {
        if (mode !in CBFF_MODE_CODES) throw IllegalArgumentException("Unsupported mode $mode")
        if (mode == "boost") {
            require(board in BOOST_BOARDS) { "This heater doesn't offer Boost." }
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
        val slot = SETTING_SLOTS[key] ?: return super.cmdSetting(key, value)
        if (key !in state.settings) {
            throw IllegalArgumentException("The heater reports '$key' as unsupported")
        }
        val payload = settingsPayload()
        val marked = (key == "temp_unit" || key == "altitude_unit") && (payload[slot.first].toInt() and 0xFF) in 128..129
        payload[slot.first] = (if (marked) 128 + (value and 1) else value and 0xFF).toByte()
        return listOf(out(buildFeaa(0x03, 0x01, payload)))
    }

    /** The heater's settings as last reported. Bytes 2-3 stay 0: a time there makes it a clock write. */
    private fun settingsPayload(): ByteArray {
        val r = raw ?: ByteArray(47)
        val p = ByteArray(13)
        for ((idx, off) in SETTING_SLOTS.values) {
            p[idx] = if (off == 17 || off == 20) unitSlot(r[off].toInt() and 0xFF, off == 20).toByte() else r[off]
        }
        return p
    }

    /** A unit byte as the 03/01 write wants it: the status marks some with a high nibble of F. */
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

    override fun capabilities(): Capabilities {
        val st = state.settings
        val installed = V21_LANGUAGES.filter { (code, _) ->
            languages == 0 || code == 0 || code == st["language"] || (languages shr (code - 1)) and 1 == 1
        }
        val specs = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("language", "Voice / display language", "choice", installed),
            SettingSpec("tank_volume", "Fuel tank volume", "choice", TANKS),
            SettingSpec("pump_type", "Fuel pump type", "choice", PUMPS),
            SettingSpec("temp_offset", "Temperature sensor offset", "int", min = -9, max = 9,
                help = "Calibrates the room-temperature reading (°C)."),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            SettingSpec("startup_temp_diff", "Restart below target by (°C)", "int", min = 1, max = 10),
            SettingSpec("shutdown_temp_diff", "Stop above target by (°C)", "int", min = 1, max = 10),
            SettingSpec("backlight", "Display backlight", "int", min = 0, max = 10),
            SettingSpec("wifi", "Wi-Fi module", "bool"),
        )
        val visible = specs.filter { it.key in st }.toMutableList()
        visible.add(SettingSpec("sync_clock", "Sync heater clock to PC", "action"))
        val modes = listOf("level", "temperature") + (if (ventSupported()) listOf("ventilation") else emptyList()) +
            (if (board in BOOST_BOARDS || state.mode == "boost") listOf("boost") else emptyList())
        return Capabilities(modes = modes, levelRange = 1 to maxLevel, settings = visible)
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
                statuses += 1
                if (!metadata && statuses in METADATA_AT) queue(out(buildFeaa(0x00, 0x03)))
                return true
            }
            if (validFeaa(f)) {
                encrypt = wasEnc
                if (f.u(6) == 0x86 && f.size > 9) {
                    authenticated = f.u(8) == 0x01
                    if (authenticated != true) problem = CBFF_PIN_PROBLEM
                } else if (f.u(6) == 0x80 && f.u(7) == 0x03 && f.size >= 29) {
                    metadata = true
                    languages = f.u16le(16)
                    maxLevel = when (f.u(27)) { 1 -> 4; 2 -> 5; else -> 10 }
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
        s.phase = when {
            step == 4 -> "cooldown"           // run_step 4 'Cooling down' (Booyood app)
            step == 5 -> "shutting_down"
            s.powerOn == true ->
                if (s.mode == "ventilation" || step == 6 || step == 7) "ventilation" else "running"
            else -> "standby"
        }
        s.tempUnit = if ((f.u(17) and 0x0F) == 1) "F" else "C"
        if (s.mode == "temperature") {
            s.setTemp = if (s.tempUnit == "F") fToC(runParam.toDouble()) else runParam.toDouble()
        } else if ((s.mode == "level" || s.mode == "ventilation") && runParam != 0) {
            s.setLevel = runParam
        }
        s.gear = if (f.u(13) != 0) f.u(13) else null
        s.cabinTemp = f.s16le(18).toDouble()
        s.altitudeUnit = if ((unitSlot(f.u(20), true) and 0x0F) == 1) "ft" else "m"
        val alt = f.u16le(21)
        s.altitude = if (version == 1) alt else pyRound(alt / 10.0)
        s.voltage = pyRound1(f.u16le(23) / 10.0)
        s.caseTemp = pyRound1(f.s16le(25) / 10.0)
        val co = f.u16le(27)
        s.coPpm = if (co >= 6553) null else pyRound1(co / 10.0)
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
            if (v == 255 || (key == "pump_type" && v in 20..21)) continue   // 20/21: remote control off/on, not a pump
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
            code = b16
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
