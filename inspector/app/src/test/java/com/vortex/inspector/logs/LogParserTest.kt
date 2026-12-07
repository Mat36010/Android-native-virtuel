package com.vortex.inspector.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogParserTest {

    @Test
    fun parsesThreadtimeHeader() {
        val entry = LogParser.parse(
            "12-06 09:41:00.123  1234  5678 E AndroidRuntime: FATAL EXCEPTION: main",
            null
        )
        assertNotNull(entry)
        assertEquals(1234, entry!!.pid)
        assertEquals(5678, entry.tid)
        assertEquals(LogLevel.ERROR, entry.level)
        assertEquals("AndroidRuntime", entry.tag)
        assertEquals("FATAL EXCEPTION: main", entry.message)
        assertFalse(entry.continuation)
    }

    @Test
    fun parsesAllLevels() {
        for (level in LogLevel.entries) {
            val entry = LogParser.parse("12-06 09:41:00.123  10  20 ${level.label} Tag: message", null)
            assertNotNull(entry)
            assertEquals(level, entry!!.level)
        }
    }

    @Test
    fun mergesContinuationIntoPreviousEntry() {
        val first = LogParser.parse(
            "12-06 09:41:00.123  1234  5678 E AndroidRuntime: FATAL EXCEPTION: main",
            null
        )!!
        val merged = LogParser.parse(
            "    at com.vortex.droid.MainActivity.onCreate(MainActivity.kt:42)",
            first
        )
        assertNotNull(merged)
        assertTrue(merged!!.continuation)
        assertTrue(merged.message.contains("at com.vortex.droid.MainActivity"))
        assertEquals(1234, merged.pid)
    }

    @Test
    fun ignoresBlankAndOrphanLines() {
        assertNull(LogParser.parse("", null))
        assertNull(LogParser.parse("    at orphan.without.Previous(Frame.java:1)", null))
        assertNull(LogParser.parse("--------- beginning of crash", null))
    }

    @Test
    fun filtersByPidPackageLevelAndKeyword() {
        val entry = LogEntry("12-06 09:41:00.123", 1234, 5678, LogLevel.WARN, "MyTag", "le disque est plein")
        assertTrue(LogParser.matchesFilters(entry, emptySet(), "", "com.example", setOf(1234)))
        assertFalse(LogParser.matchesFilters(entry, setOf(LogLevel.ERROR), "", "com.example", setOf(1234)))
        assertTrue(LogParser.matchesFilters(entry, setOf(LogLevel.WARN, LogLevel.ERROR), "", "com.example", setOf(1234)))
        assertTrue(LogParser.matchesFilters(entry, emptySet(), "disque", "com.example", setOf(1234)))
        assertFalse(LogParser.matchesFilters(entry, emptySet(), "reseau", "com.example", setOf(1234)))
        assertFalse(LogParser.matchesFilters(entry, emptySet(), "", "com.example", setOf(9999)))
        assertTrue(LogParser.matchesFilters(entry, emptySet(), "", "com.example", setOf(9999, 1234)))
    }

    @Test
    fun keywordMatchesExactPid() {
        val entry = LogEntry("12-06 09:41:00.123", 1234, 5678, LogLevel.WARN, "MyTag", "le disque est plein")
        assertTrue(LogParser.matchesFilters(entry, emptySet(), "1234", "", emptySet()))
        assertTrue(LogParser.matchesFilters(entry, emptySet(), " 1234 ", "com.example", emptySet()))
        assertFalse(LogParser.matchesFilters(entry, emptySet(), "123", "", emptySet()))
        assertFalse(LogParser.matchesFilters(entry, emptySet(), "9999", "com.example", emptySet()))
    }

    @Test
    fun keepsLinesMentioningPackageWhenPidUnknown() {
        val amLine = LogEntry(
            "12-06 09:41:00.123", 999, 999, LogLevel.INFO,
            "ActivityManager", "Process com.example has died"
        )
        assertTrue(LogParser.matchesFilters(amLine, emptySet(), "", "com.example", emptySet()))
        assertFalse(LogParser.matchesFilters(amLine, emptySet(), "", "com.other", emptySet()))
    }
}
