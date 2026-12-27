package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * FDIK A5.0. FFF0 service, WRITE = FFF2, NOTIFY = FFF1; no PIN.
 * Written from the protocol notes and hardware captures published by Menno000
 * (github.com/Menno000/fdik_heater). Power is a toggle, level and target are steps.
 */

private const val KEY_POWER = 1
private const val KEY_UP = 2
private const val KEY_DOWN = 3
private const val KEY_LEVEL = 5
private const val KEY_TEMP = 6
const val FDIK_STATUS = 0xBD
private const val FDIK_SETTING = 0xDD
private const val FDIK_FAULT = 0xED
private val FDIK_PHASES = mapOf(0 to "standby", 1 to "running", 2 to "cooldown", 4 to "ventilation")
private const val FAULT_CLEARS_AFTER = 5      // status replies in a row without the fault

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

fun buildFdik(op: Int, arg: Int): ByteArray {
    val p = intArrayOf(0xAA, 0x55, if (op == 0xCC) 2 else 3, op, arg)
    return ByteArray(6) { (if (it < 5) p[it] else p.sum()).toByte() }
}

fun validFdik(f: ByteArray, kinds: Set<Int> = setOf(FDIK_STATUS, FDIK_SETTING, FDIK_FAULT)): Boolean =
    f.size == 7 && f.u(0) == 0xAA && f.u(1) == 0x55 && f.u(2) in kinds &&
        ((0..5).sumOf { f.u(it) } and 0xFF) == f.u(6)

private const val KEY_PUMP = 4
private val PUMP_BUTTON = SettingSpec("fuel_pump", "Fuel pump", "action", button = "Press",
    help = "Fills the fuel line, like the pump button in the heater's own app. The heater doesn't " +
        "report whether its pump is running, so stay beside it.",
    confirm = "The app can't see or stop the pump once it runs. Are you beside the heater, able to switch it off?")

class FdikProtocol(mono: Mono = SystemMono) : ToggleProtocol(mono) {
    private var settingSeq = 0L
    override fun stepSequence(statusSeq: Long) = settingSeq
    override val serviceUuid: String = uuid16(0xFFF0)
    override val stepped: Set<String> = setOf("level", "temperature")
    override val powerFrame: ByteArray = buildFdik(0xBB, KEY_POWER)
    private var sinceFault = 0

    init {
        family = "FDIK"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildFdik(0xCC, 0)

    override fun cmdPower(on: Boolean): List<ByteArray> {
        require(!(on && state.phase == "cooldown")) {
            "The heater is still cooling down. Start it once it is in standby."
        }
        return super.cmdPower(on)
    }

    override fun cmdMode(mode: String): List<ByteArray> {
        val key = when (mode) {
            "level" -> KEY_LEVEL
            "temperature" -> KEY_TEMP
            else -> throw IllegalArgumentException("Unsupported mode $mode")
        }
        return if (state.mode == mode) emptyList() else listOf(buildFdik(0xBB, key))
    }

    override fun stepValue(kind: String): Int? = when {
        state.mode != kind -> null
        kind == "level" -> state.setLevel
        else -> state.setTemp?.toInt()
    }

    override fun cmdStep(kind: String, up: Boolean): ByteArray = buildFdik(0xBB, if (up) KEY_UP else KEY_DOWN)

    private fun steps(kind: String, target: Int): List<ByteArray> {
        val current = stepValue(kind)
            ?: throw IllegalArgumentException("Switch to $kind mode and wait for the heater to report it first.")
        return List(kotlin.math.abs(target - current)) { cmdStep(kind, target > current) }
    }

    override fun cmdLevel(n: Int): List<ByteArray> = steps("level", stepTarget("level", n.toDouble()))

    override fun cmdTemp(c: Double): List<ByteArray> = steps("temperature", stepTarget("temperature", c))

    override fun capabilities(): Capabilities =
        Capabilities(modes = listOf("level", "temperature"), levelRange = 1 to 6, absoluteLevel = false,
            settings = if (idle()) listOf(PUMP_BUTTON) else emptyList())

    private fun idle() = state.powerOn == false && state.phase == "standby"

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        if (key != "fuel_pump") return super.cmdSetting(key, value)
        require(idle()) { "The fuel pump button only works while the heater is off and has cooled down." }
        return listOf(buildFdik(0xBB, KEY_PUMP))
    }

    override fun frameLength(head: ByteArray): Int? =
        if (head.size >= 7 && validFdik(head.copyOf(7))) 7 else null

    override fun parse(frame: ByteArray): Boolean {
        if (!validFdik(frame)) return false
        val s = state
        val a = frame.u(3)
        val b = frame.u(4)
        val c = frame.u(5)
        when (frame.u(2)) {
            FDIK_STATUS -> {
                s.phaseRaw = a
                s.phase = FDIK_PHASES[a] ?: "unknown"
                s.powerOn = if (a in FDIK_PHASES) a == 1 || a == 4 else null
                s.cabinTemp = (b - 30).toDouble()
                s.voltage = c.toDouble()
                s.tempUnit = "C"
                toggleSeen()
                sinceFault += 1
                if (sinceFault > FAULT_CLEARS_AFTER || (s.errorCode ?: 0) == 0) {
                    s.errorCode = 0
                    s.errorText = ""
                }
            }
            FDIK_SETTING -> {
                if (a !in 0..1 || (a == 0 && b !in 1..6)) return false
                settingSeq++
                if (a == 1) {
                    s.mode = "temperature"
                    s.setTemp = b.toDouble()
                    s.gear = c
                } else {
                    s.mode = "level"
                    s.setLevel = b              // c only picks a picture in the maker's app
                    s.gear = null
                }
            }
            else -> {
                sinceFault = 0
                s.errorCode = a
                s.errorText = FaultText.of("FDIK", a)
            }
        }
        return true
    }
}
