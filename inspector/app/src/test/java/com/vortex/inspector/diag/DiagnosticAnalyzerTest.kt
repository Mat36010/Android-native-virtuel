package com.vortex.inspector.diag

import com.vortex.inspector.logs.LogEntry
import com.vortex.inspector.logs.LogLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticAnalyzerTest {

    private fun entry(
        tag: String,
        message: String,
        level: LogLevel = LogLevel.INFO,
        pid: Int = 11203
    ) = LogEntry(
        timestamp = "01-01 13:30:00.000",
        pid = pid,
        tid = pid,
        level = level,
        tag = tag,
        message = message
    )

    @Test
    fun `aucune anomalie sur des logs sains`() {
        val entries = listOf(
            entry("ActivityTaskManager", "Displayed com.vibe.container/.MainActivity for user 0"),
            entry("chatty", "uid=1000 com.vibe.container identical 5 lines")
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertTrue(report.findings.isEmpty())
        assertEquals(2, report.analyzedLines)
    }

    @Test
    fun `kill process adj detecte comme critique`() {
        val entries = listOf(
            entry(
                "ActivityManager",
                "Killing 11203:com.vibe.container/u0a448 (adj 900): crash",
                level = LogLevel.WARN
            )
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        val finding = report.findings.first()
        assertEquals("process_kill", finding.id)
        assertEquals(Severity.CRITICAL, finding.severity)
        assertTrue(finding.title.contains("adj 900"))
        assertTrue(finding.evidence.isNotEmpty())
        assertTrue(finding.recommendation.isNotBlank())
    }

    @Test
    fun `untrusted touch detecte comme avertissement`() {
        val entries = listOf(
            entry(
                "InputDispatcher",
                "Untrusted touch event due to occlusion from window",
                level = LogLevel.WARN
            )
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        val finding = report.findings.first()
        assertEquals("untrusted_touch", finding.id)
        assertEquals(Severity.WARNING, finding.severity)
        assertTrue(finding.title.contains("Untrusted touch"))
    }

    @Test
    fun `fatal exception detecte comme crash critique`() {
        val entries = listOf(
            entry("AndroidRuntime", "FATAL EXCEPTION: main", level = LogLevel.ERROR),
            entry(
                "AndroidRuntime",
                "Process: com.vibe.container, PID: 11203",
                level = LogLevel.ERROR
            )
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        val finding = report.findings.first()
        assertEquals("crash", finding.id)
        assertEquals(Severity.CRITICAL, finding.severity)
        assertTrue(finding.title.contains("exception fatale", ignoreCase = true))
    }

    @Test
    fun `anr detecte`() {
        val entries = listOf(
            entry("ActivityManager", "ANR in com.vibe.container (com.vibe.container/.MainActivity)")
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        assertTrue(report.findings.first().title.contains("ANR"))
    }

    @Test
    fun `crash natif sigsegv detecte`() {
        val entries = listOf(
            entry("DEBUG", "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0", level = LogLevel.FATAL)
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        assertTrue(report.findings.first().title.contains("natif", ignoreCase = true))
    }

    @Test
    fun `echec binder detecte comme avertissement`() {
        val entries = listOf(
            entry(
                "JavaBinder",
                "*** Uncaught remote exception! (Exceptions are not yet supported across processes.)",
                level = LogLevel.ERROR
            ),
            entry(" Binder ", "binder transaction failure", level = LogLevel.ERROR)
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(1, report.findings.size)
        assertEquals("binder_failure", report.findings.first().id)
    }

    @Test
    fun `anomalies multiples cumulees`() {
        val entries = listOf(
            entry("ActivityManager", "Killing 11203:com.vibe.container/u0a448 (adj 900): crash", level = LogLevel.WARN),
            entry("InputDispatcher", "Untrusted touch event due to occlusion", level = LogLevel.WARN),
            entry("AndroidRuntime", "FATAL EXCEPTION: main", level = LogLevel.ERROR)
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        assertEquals(3, report.findings.size)
    }

    @Test
    fun `callback de progression appelle jusqu a 100 pourcent`() {
        var lastProgress = 0f
        val report = DiagnosticAnalyzer.analyze(emptyList(), "com.vibe.container") { progress, _ ->
            lastProgress = progress
        }
        assertEquals(1f, lastProgress)
        assertNull(report.findings.firstOrNull())
        assertNotNull(report)
    }

    @Test
    fun `export texte contient les sections du rapport`() {
        val entries = listOf(
            entry("ActivityManager", "Killing 11203:com.vibe.container/u0a448 (adj 900): crash", level = LogLevel.WARN)
        )
        val report = DiagnosticAnalyzer.analyze(entries, "com.vibe.container")
        val text = report.toText()
        assertTrue(text.contains("# Vortex Inspector — rapport de diagnostic"))
        assertTrue(text.contains("com.vibe.container"))
        assertTrue(text.contains("Correctif recommandé"))
        assertTrue(text.contains("adj 900"))
    }
}
