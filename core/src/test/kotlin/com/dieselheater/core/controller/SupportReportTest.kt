package com.dieselheater.core.controller

import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** The same cases as tests/test_support_report.py. */
class SupportReportTest {
    private fun file(name: String) = javaClass.getResourceAsStream("/support/support-report.$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    private val json = Json { ignoreUnknownKeys = true }
    private val sample = json.parseToJsonElement(file("json")).jsonObject
    private val snap = json.decodeFromJsonElement(Snapshot.serializer(), sample.getValue("snapshot"))
    private val history = sample.getValue("history").jsonArray.map { json.decodeFromJsonElement(HistoryPoint.serializer(), it) }
    private val events = sample.getValue("events").jsonArray.map { ReportEvent(it.jsonArray[0].jsonPrimitive.double, it.jsonArray[1].jsonPrimitive.content) }

    private fun report(s: Snapshot = snap, h: List<HistoryPoint> = history, e: List<ReportEvent> = events, recording: Boolean = true) =
        formatSupportReport(s, h, e, "3.4.0", "abc", "Windows 11", Instant.ofEpochSecond(1_800_003_600), recording, ZoneOffset.UTC)

    @Test
    fun `the_report_matches_the_one_windows_writes`() = assertEquals(file("txt").replace("\r\n", "\n"), report())

    @Test
    fun `nothing_in_it_identifies_the_heater_or_its_owner`() {
        for (secret in listOf("AABBCCDDEEFF", "AA:BB:CC", "EE:FF", "aa-bb-cc", "0011223344556677", "12 34 56 78", "Jane"))
            assertFalse(secret.lowercase() in report().lowercase(), secret)
        assertEquals(emptySet<String>(), SAFE_INFO intersect PRIVATE_INFO)
        val van = snap.copy(device = DeviceRef("AA:BB:CC:DD:EE:FF", "Jane's van"))
        val text = report(van, e = listOf(ReportEvent(1.8e9, "Trying Jane's van again in 2s")))
        assertTrue("Jane" !in text && "Trying [heater] again" in text && "Name starts with: not shown" in text)
    }

    @Test
    fun `without_a_heater_or_a_log`() {
        val none = snap.copy(device = null, state = null, caps = null, family = null, familyLabel = null, link = "idle", statusAge = null)
        assertTrue("Type: not identified" in report(none, emptyList(), emptyList(), recording = false))
        assertTrue("Not recorded" in report(none, emptyList(), emptyList(), recording = false))
        assertTrue("Nothing yet" in report(none, emptyList(), emptyList()))
    }

    @Test
    fun `old_events_give_way_to_new_ones`() {
        val text = report(e = (0 until SHOWN_EVENTS + 5).map { ReportEvent(1.8e9 + it, "Sent: number $it.") })
        assertTrue("(5 earlier events left out)" in text && "number 4." !in text && "number 5." in text)
    }

    @Test
    fun `the_controller_keeps_events_without_polls_or_bytes`() = ctest { r ->
        val (c, _) = connected(r)
        assertTrue(c.setLevel(4).ok)
        suspend fun text() = c.supportReport("x", "1", "Android", ZoneOffset.UTC).substringAfter("EVENTS\n")
        val text = text()
        assertTrue("  Connecting to [" in text && "  Heater: running" in text && "  Sent: level 4" in text, text)
        assertFalse("status request" in text || "handshake" in text || ADDR in text, text)
        c.setConfig(buildJsonObject { put("diagnostics_log", false) })
        assertTrue(text().startsWith("Not recorded"))
        c.setConfig(buildJsonObject { put("diagnostics_log", true) })
        c.clearLog()
        assertFalse("level 4" in text())
    }
}
