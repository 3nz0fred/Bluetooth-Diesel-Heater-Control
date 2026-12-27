package com.dieselheater.core.protocols

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.*
import java.time.LocalDateTime
import java.time.ZoneOffset

/** A (family, write uuid, notify uuid) candidate for a GATT layout. */
data class Candidate(val family: String, val writeUuid: String, val notifyUuid: String)

/** Works out which heater family is on the other end of a BLE link. */
object Detect {
    private val FFE1 = uuid16(0xFFE1)
    private val FFF1 = uuid16(0xFFF1)
    private val FFF2 = uuid16(0xFFF2)
    private val WRITES = setOf("write", "write-without-response")
    private val NEO_HEADS = setOf(0x5A, 0x5C, 0xA5, 0x5D)

    val LABELS: Map<String, String> = linkedMapOf(
        "AA" to "AirHeaterBLE (AA55/AA66)",
        "CBFF" to "Sunster V2.1 (CBFF)",
        "NEO" to "Sunster Neo (DZ06)",
        "ABBA" to "HeaterCC (ABBA)",
        "HCALORY" to "Hcalory (MVP1)",
        "HCALORY2" to "Hcalory (MVP2)",
        "HCALORY12" to "Hcalory (MVP1.2)",
        "FDIK" to "FDIK A5.0",
        "HEATGENIE" to "HeatGenie / Boygu",
        "CRONUS" to "Webasto Cronus",
    )

    private val BD39 = "0000bd39-0000-1000-8000-00805f9b34fb"
    private val BDF7 = "0000bdf7-0000-1000-8000-00805f9b34fb"
    private val BDF8 = "0000bdf8-0000-1000-8000-00805f9b34fb"
    private val ENV_SENSING = uuid16(0x181A)

    /**
     * A heater family we recognise from its GATT layout but have no protocol for. Never probed or written to.
     * Null when it is not one of them, or when a supported layout is present.
     */
    fun recognisedOnly(chars: Map<String, Set<String>>, services: Set<String>): String? {
        val c = chars.keys.map { it.lowercase() }.toSet()
        val sv = services.map { it.lowercase() }.toSet()
        if (familiesForGatt(chars).isNotEmpty() || hasHcalory2(chars) || hasCronus(chars)) return null
        return when {
            BD39 in sv || (BDF7 in c && BDF8 in c) -> "Hcalory MVP2 (BD39)"
            CRONUS_NOTIFY in c || CRONUS_WRITE in c -> "Webasto Cronus"
            ENV_SENSING in sv -> "HeatGenie / Boygu"
            else -> null
        }
    }

    private fun hasHcalory2(chars: Map<String, Set<String>>): Boolean {
        val c = chars.entries.associate { (k, v) -> k.lowercase() to v }
        return c[BDF7].orEmpty().any { it in WRITES } && c[BDF8].orEmpty().any { it == "notify" || it == "indicate" }
    }

    private fun hasCronus(chars: Map<String, Set<String>>): Boolean {
        val c = chars.entries.associate { (k, v) -> k.lowercase() to v }
        return c[CRONUS_WRITE].orEmpty().any { it in WRITES } && c[CRONUS_NOTIFY].orEmpty().any { it == "notify" || it == "indicate" }
    }

    fun unsupportedMessage(family: String): String =
        "This heater ($family) is recognised but not supported yet. " +
            "Please send a diagnostics log so support can be added."

    private fun localEpoch(): Long = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)

    private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

    /** Ordered (family, write_uuid, notify_uuid) candidates for a GATT layout. */
    fun familiesForGatt(chars: Map<String, Set<String>>): List<Candidate> {
        val c = chars.entries.associate { (k, v) -> k.lowercase() to v.toSet() }
        val out = mutableListOf<Candidate>()
        if (FFE1 in c) {
            out += Candidate("AA", FFE1, FFE1)
            out += Candidate("CBFF", FFE1, FFE1)
            out += Candidate("ABBA", FFE1, FFE1)        // AirHeaterCC takes this layout too
        }
        val p1 = c[FFF1]
        val p2 = c[FFF2]
        if (p1 != null && p2 != null) {
            if (p1.any { it in WRITES } && "notify" in p2) out += Candidate("NEO", FFF1, FFF2)
            if ("notify" in p1 && p2.any { it in WRITES }) out += Candidate("ABBA", FFF2, FFF1)
        } else if (p1 != null && p1.any { it in WRITES } && "notify" in p1 && FFE1 !in c) {
            out += Candidate("CBFF", FFF1, FFF1)
            out += Candidate("AA", FFF1, FFF1)
        }
        return out
    }

    /** [familiesForGatt] plus families that share a layout with an earlier one and are told apart by their reply. */
    fun candidates(
        chars: Map<String, Set<String>>,
        services: Set<String> = emptySet(),
        serviceChars: Map<String, Set<String>> = emptyMap(),
    ): List<Candidate> {
        val base = familiesForGatt(chars).toMutableList()
        val abba = base.firstOrNull { it.family == "ABBA" && it.writeUuid == FFF2 }
        if (abba != null) {
            base += Candidate("HCALORY", abba.writeUuid, abba.notifyUuid)   // FFF2 write / FFF1 notify, like ABBA
            base += Candidate("FDIK", abba.writeUuid, abba.notifyUuid)
            base += Candidate("NEO", abba.writeUuid, abba.notifyUuid)        // older units, as the maker's app falls back to
            base += Candidate("HCALORY12", abba.writeUuid, abba.notifyUuid)
        }
        if (hasHcalory2(chars)) base += Candidate("HCALORY2", BDF7, BDF8)
        if (hasCronus(chars)) base += Candidate("CRONUS", CRONUS_WRITE, CRONUS_NOTIFY)
        val sv = services.map { it.lowercase() }.toSet()
        if (ENV_SENSING in sv) {
            val lower = chars.entries.associate { (k, v) -> k.lowercase() to v }
            val scopedKeys = serviceChars[ENV_SENSING]?.map { it.lowercase() }?.toSet().orEmpty()
            val pool = if (scopedKeys.isNotEmpty()) lower.filterKeys { it in scopedKeys } else lower
            val writes = pool.entries.filter { (_, props) -> props.any { it in WRITES } }.map { it.key }
            val notifies = pool.entries.filter { (_, props) -> "notify" in props }.map { it.key } +
                pool.entries.filter { (_, props) -> "notify" !in props && "indicate" in props }.map { it.key }
            for (w in writes) {
                for (n in notifies) {
                    base += Candidate("HEATGENIE", w, n)
                }
            }
        }
        return base
    }

    /**
     * Twice round: a first reply that was slow or lost must not write off a working heater. The later Hcalory
     * models come after that: an older one that was only slow would be taken for them.
     */
    fun probeOrder(candidates: List<Candidate>, advert: String = ""): List<Candidate> {
        val (last, first) = candidates.partition { it.family == "HCALORY12" }
        val own = when (hcaloryVersion(advert)) { "MVP1" -> "HCALORY"; "MVP1_2", "MVP1_3" -> "HCALORY12"; else -> null }
        return candidates.filter { it.family == own } + first + first + last     // an Hcalory heater that says what it is
    }

    fun classify(frame: ByteArray, mac: String?): String? {
        if (frame.isEmpty()) return null
        val aa = AaProtocol()
        if (aa.parse(frame) || (frame.size == 48 && aa.startsFrame(frame))) return "AA"   // even a blank reply names the family
        if (frame.size == 10 && frame.u(0) == 0xAA && frame.u(1) == 0x77) return "CBFF-locked"
        if (CbffProtocol(mac = mac).parse(frame)) return "CBFF"
        if (validFeaa(frame) || (!mac.isNullOrEmpty() && validFeaa(crypt(frame, mac)))) return "CBFF"
        if (frame.size >= 2 && frame.u(0) == 0xAB && frame.u(1) == 0xBA) return "ABBA"
        if (validCronus(frame)) return "CRONUS"
        if (validFdik(frame, setOf(FDIK_STATUS))) return "FDIK"
        if (frame.hasHcaloryPrefix()) return "HCALORY"
        if (HeatGenieProtocol().parse(frame)) return "HEATGENIE"
        if (frame.size >= 4 && frame.u(0) in NEO_HEADS && frame.u(1) == frame.size - 2) return "NEO"
        return null
    }

    /** True when [head] is a known partial header that needs more bytes before length can be read. */
    fun isPartialHead(head: ByteArray, mac: String?): Boolean =
        CbffProtocol(mac = mac).isPartialHead(head) || HcaloryProtocol().isPartialHead(head) ||
            HeatGenieProtocol().isPartialHead(head)

    /** Full frame length from a frame head, trying each family in turn; null if none recognises it. */
    fun frameLength(head: ByteArray, mac: String?): Int? =
        AaProtocol().frameLength(head)
            ?: CbffProtocol(mac = mac).frameLength(head)
            ?: NeoProtocol().frameLength(head)
            ?: AbbaProtocol().frameLength(head)
            ?: FdikProtocol().frameLength(head)
            ?: HcaloryProtocol().frameLength(head)
            ?: HeatGenieProtocol().frameLength(head)

    fun make(
        family: String, pin: Int, neoPassword: Long, fanOnlyOptIn: Boolean, mac: String?,
        uuids: Pair<String, String>? = null, now: () -> Long = ::localEpoch, advert: String = "",
        mono: Mono = SystemMono,
    ): Protocol {
        val p: Protocol = when (family) {
            "AA" -> AaProtocol(pin = pin, allowVentilation = fanOnlyOptIn)
            "DEMO" -> DemoProtocol(pin = pin)      // never detected: the controller picks it for the simulated heater
            "CBFF" -> CbffProtocol(pin = pin, mac = mac, allowVentilation = fanOnlyOptIn)
            "NEO" -> NeoProtocol(password = neoPassword, now = now)
            "ABBA" -> AbbaProtocol(mono)
            "HCALORY" -> HcaloryProtocol()
            "HCALORY2" -> Hcalory2Protocol(pin = pin)
            "HCALORY12" -> Hcalory12Protocol(pin = pin)
            "FDIK" -> FdikProtocol(mono)
            "CRONUS" -> CronusProtocol()
            "HEATGENIE" -> HeatGenieProtocol()
            else -> throw IllegalArgumentException("Unknown heater family $family")
        }
        if (p is HcaloryProtocol) p.version = hcaloryVersion(advert)
        if (uuids != null) {
            p.writeUuid = uuids.first
            p.notifyUuid = uuids.second
        }
        return p
    }

    /** Python `make(family, cfg, mac, uuids)`: pin, Neo password and fan-only opt-in come from the settings. */
    fun make(
        family: String, cfg: AppConfig, mac: String?,
        uuids: Pair<String, String>? = null, now: () -> Long = ::localEpoch, advert: String = "",
        mono: Mono = SystemMono,
    ): Protocol = make(
        family, cfg.pin, cfg.neoPassword, cfg.fanOnlyOptIn, mac, uuids, now, advert, mono,
    )

    fun probeFrames(family: String, cfg: AppConfig, mac: String?, now: () -> Long = ::localEpoch, advert: String = ""): List<ByteArray> =
        probeFrames(family, cfg.pin, cfg.neoPassword, cfg.fanOnlyOptIn, mac, now, advert)

    fun probeFrames(
        family: String, pin: Int, neoPassword: Long, fanOnlyOptIn: Boolean, mac: String?,
        now: () -> Long = ::localEpoch, advert: String = "",
    ): List<ByteArray> {
        val p = make(family, pin, neoPassword, fanOnlyOptIn, mac, now = now, advert = advert)
        if (family == "CBFF") {
            var frames = p.handshake() + listOf(p.statusRequest())
            if (!mac.isNullOrEmpty()) { // also try the unencrypted dialect
                val plain = CbffProtocol(pin = pin)
                frames = frames + plain.handshake() + listOf(plain.statusRequest())
            }
            return frames
        }
        if (family == "NEO") return p.handshake() // its replies identify the heater; polling waits for its altitude
        if (family == "FDIK") return List(2) { p.statusRequest() } // it answers with its status and its settings in turn
        return p.handshake() + listOf(p.statusRequest())
    }
}
