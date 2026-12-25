package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * Webasto "Cronus" controller (the ThermoConnect app's heaters): readings only.
 *
 * Records are read one at a time: 00 00 00 00 55 00 01 ID, answered by .. 56 00 LEN ID STATUS TOTAL DATA. There is no
 * checksum. From the maker's app, not tried on a heater. How it starts and stops one isn't known, so nothing but
 * those questions is ever sent: not even the clock, which the maker's app sets on connecting.
 */
internal const val CRONUS_WRITE = "2ed964d9-1371-45ee-a84b-1d134d5ce7b7"
internal const val CRONUS_NOTIFY = "4229d528-33d0-4aa7-9af1-00b03fc128f9"
private const val REPLY = 0x56
private const val KIND = 17
private const val TEMP = 32
private const val VOLTS = 24
private const val MALFUNCTION = 6
private const val ANSWER_S = 2.0

/** The record number of each reading; null: this kind of heater has none. */
private class Records(val state: Int, val real: Int, val mode: Int, val target: Int?, val run: Int, val interlock: Int, val level: Int?) {
    val all = listOfNotNull(state, real, mode, target, run, interlock, level)
}

private val AIR = Records(26, 36, 40, 50, 53, 48, 49)
private val WATER = Records(25, 37, 16, null, 18, 39, null)
private val KNOWN = AIR.all + WATER.all + listOf(KIND, TEMP, VOLTS)
private val CRONUS_MODES = listOf("temperature", "ventilation", "boost", "level")
private val CRONUS_MODE_NAMES = listOf("Heating", "Ventilation", "Boost", "Eco")

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

private fun request(record: Int) = byteArrayOf(0, 0, 0, 0, 0x55, 0, 1, record.toByte())

fun validCronus(f: ByteArray): Boolean = f.size >= 10 && f.u(4) == REPLY && f.u(7) in KNOWN

class CronusProtocol(private val mono: Mono = SystemMono) : Protocol() {
    private val values = HashMap<Int, Long>()
    private val missing = HashSet<Int>()
    private var todo: List<Int> = emptyList()
    private var asked: Int? = null
    private var askedAt = 0.0

    init {
        family = "CRONUS"
        writeUuid = CRONUS_WRITE
        notifyUuid = CRONUS_NOTIFY
    }

    override val controlsLocked: String get() = "Readings only: this app can't control Webasto heaters yet."

    private val water get() = values[KIND] == 1L

    private fun records(): List<Int> = ((if (KIND in values) emptyList() else listOf(KIND)) + TEMP + VOLTS +
        (if (water) WATER else AIR).all).filter { it !in missing }

    private fun next(): ByteArray {
        if (todo.isEmpty()) todo = records().ifEmpty { listOf(TEMP) }
        val record = todo.first()
        todo = todo.drop(1)
        asked = record
        askedAt = mono.now()
        return request(record)
    }

    /** One question at a time: the same one again until it is answered or has had its time. */
    override fun statusRequest(): ByteArray {
        val waiting = asked
        return if (waiting != null && mono.now() - askedAt < ANSWER_S) request(waiting) else next()
    }

    override fun parse(frame: ByteArray): Boolean {
        if (!validCronus(frame)) return false
        val record = frame.u(7)
        val refused = frame.u(8) != 0
        val size = frame.u(9)
        if (refused) {
            missing += record
        } else if (size in 1..5 && frame.size >= 10 + size) {
            values[record] = (10 until 10 + size).fold(0L) { v, i -> v shl 8 or frame.u(i).toLong() }
            show()
        }
        if (record == asked) {
            asked = null
            if (todo.isNotEmpty()) queue(next())
        }
        return !refused
    }

    private fun show() {
        val s = state
        val r = if (water) WATER else AIR
        s.tempUnit = "C"
        values[TEMP]?.let { s.cabinTemp = (it - 50).toDouble() }
        values[VOLTS]?.let { s.voltage = pyRound1(it / 1000.0) }
        val mode = values[r.mode]
        s.mode = mode?.let { CRONUS_MODES.getOrNull(it.toInt()) }
        s.setTemp = r.target?.let { values[it] }?.let { (it - 50).toDouble() }
        s.setLevel = r.level?.let { values[it] }?.toInt()
        val fault = values[r.real] == MALFUNCTION.toLong()
        s.phase = if (fault) "fault" else "unknown"              // what the other states mean isn't known
        s.errorCode = if (fault) 1 else 0
        s.errorText = if (fault) "Heater malfunction" else ""
        if (KIND in values) s.info["Heater type"] = if (water) "Water heater" else "Air heater"
        mode?.let { s.info["Work mode"] = CRONUS_MODE_NAMES.getOrNull(it.toInt()) ?: "Unknown ($it)" }
        values[r.run]?.let { s.info["Run time set"] = "$it min" }
        values[r.interlock]?.let { s.info["Interlock"] = if (it != 0L) "Active" else "Off" }
        values[r.state]?.let { s.info["Run state (raw)"] = "$it" }
    }

    private fun refuse(): Nothing = throw IllegalArgumentException(controlsLocked)

    override fun cmdPower(on: Boolean): List<ByteArray> = refuse()
    override fun cmdMode(mode: String): List<ByteArray> = refuse()
    override fun cmdLevel(n: Int): List<ByteArray> = refuse()
    override fun cmdTemp(c: Double): List<ByteArray> = refuse()

    override fun capabilities(): Capabilities = Capabilities(modes = emptyList())

    override fun frameLength(head: ByteArray): Int? = null
}
