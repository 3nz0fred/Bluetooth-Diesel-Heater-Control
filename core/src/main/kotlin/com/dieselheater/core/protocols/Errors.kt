package com.dieselheater.core.protocols

/** Fault-code tables per protocol family (port of errors.py). */
object FaultText {
    private val TABLES: Map<String, Map<Int, String>> = mapOf(
        "AA55" to mapOf(
            1 to "Startup failure", 2 to "Lack of fuel", 3 to "Supply voltage overrun",
            4 to "Outlet sensor fault", 5 to "Inlet sensor fault", 6 to "Pulse pump fault",
            7 to "Fan fault", 8 to "Ignition unit fault", 9 to "Overheating",
            10 to "Overheat sensor fault", 11 to "CO warning", 50 to "Low battery"),
        "AA66" to mapOf(
            1 to "Supply voltage overrun", 2 to "Low battery", 3 to "Ignition unit fault",
            4 to "Pulse pump fault", 5 to "Overheating", 6 to "Fan fault",
            7 to "Intake air sensor fault", 8 to "Lack of fuel", 9 to "Overheat sensor fault",
            10 to "Startup failure", 11 to "CO warning"),
        "TWX" to mapOf(
            1 to "Startup failed", 2 to "Out of fuel", 3 to "Voltage fault",
            4 to "Exhaust sensor fault", 6 to "Intake sensor fault", 7 to "Oil pump fault",
            8 to "Fan fault", 9 to "Ignition plug fault", 10 to "Overheat protection",
            11 to "Heater temperature sensor fault"),
        "TY" to mapOf(
            1 to "Startup failed", 2 to "Out of fuel", 3 to "Voltage anomaly",
            4 to "Exhaust sensor fault", 5 to "Intake sensor fault", 6 to "Oil pump fault",
            7 to "Fan fault", 8 to "Ignition plug fault", 9 to "Overheat protection",
            10 to "Heater temperature sensor fault", 11 to "CO over limit", 50 to "Low battery"),
        "XMZ" to mapOf(
            1 to "Voltage fault", 2 to "Low battery", 3 to "Ignition plug fault",
            4 to "Oil pump fault", 5 to "Overheating", 6 to "Fan fault",
            7 to "Intake air sensor fault", 8 to "Out of fuel", 9 to "Overheat sensor fault",
            10 to "Second startup failed", 11 to "CO over limit"),
        "JW" to mapOf(
            0 to "Combustion sensor open", 1 to "Load short circuit", 2 to "Voltage too high",
            3 to "Voltage too low", 4 to "Combustion sensor short", 5 to "Overheat sensor open",
            6 to "Overheat sensor short", 8 to "Pump short circuit", 13 to "Ignition failure",
            14 to "Flame-out", 18 to "Glow plug open", 19 to "Glow plug short",
            21 to "Main motor short", 25 to "Pressure sensor low", 26 to "Pressure sensor high",
            27 to "Heater overheating", 29 to "Motor not rotating", 32 to "Control abnormal"),
        "ABBA" to mapOf(
            2 to "Voltage fault", 3 to "Igniter fault", 4 to "Fuel pump fault",
            5 to "Over-temperature", 6 to "Fan fault", 7 to "Communication fault",
            8 to "Flame-out", 9 to "Sensor fault", 10 to "Startup failure", 11 to "CO alarm",
            192 to "CO alarm"),
        "FDIK" to mapOf(
            2 to "Voltage fault", 3 to "Glow plug fault", 4 to "Fuel pump fault", 5 to "Overheating",
            6 to "Fan fault", 8 to "Flame-out", 9 to "Temperature sensor fault", 10 to "Ignition failed"),
        "NEO" to mapOf(                                                     // air heaters
            1 to "Supply voltage low", 2 to "Supply voltage high", 3 to "Igniter fault", 4 to "Fuel pump fault",
            5 to "Overheating", 6 to "Fan motor fault", 7 to "Wiring fault", 8 to "Flame-out",
            9 to "Case temperature sensor fault", 10 to "Ignition failure"),
        "HEATGENIE" to mapOf(
            1 to "E01 - Undervoltage fault", 2 to "E02 - Overvoltage fault",
            4 to "E03 - Ignition plug fault", 8 to "E04 - Oil pump failure",
            16 to "E05 - Machine overheating fault", 32 to "E06 - Motor fault",
            64 to "E07 - Short line fault", 128 to "E08 - Flame extinction fault",
            256 to "E09 - Sensor fault", 512 to "E10 - Ignition fault",
            1024 to "E11 - Temperature sensor fault", 2048 to "E12 - Overtemperature fault",
            4096 to "E13 - Air inlet high temperature protection",
            8192 to "E14 - Air outlet high temperature protection",
            16384 to "E15 - Air inlet temperature sensor fault",
            32768 to "E16 - Air outlet temperature sensor fault"),
    )

    /** Raw table entry (including code 0), or null when the table or code is unknown. */
    fun entry(table: String, code: Int): String? = TABLES[table]?.get(code)

    /**
     * Plain-language fault text; "" when there is no fault (code 0/null).
     * Never null (kept nullable-compatible with the brief's signature).
     */
    fun of(table: String, code: Int?): String {
        if (code == null || code == 0) return ""
        return TABLES[table]?.get(code) ?: "Unknown fault (code $code)"
    }
}
