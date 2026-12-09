package dev.pschmitt.nyetbox.crash

import dev.pschmitt.nyetbox.ui.common.TestText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportTest {
    @Test
    fun `format includes diagnostics and redacts NetBox credentials`() {
        val record =
            CrashReportFormatter.format(
                threadName = "main",
                throwable =
                    IllegalStateException(
                        "request failed with nbp_privateName.privateValue and Authorization: Bearer nbt_privateName.privateValue"
                    ),
                versionName = "1.2.3",
                revision = "abc1234",
                buildDate = "2026-08-02",
                timestamp = "2026-08-02T12:00:00Z",
                device = "test device",
            )
        val report = CrashReportFormatter.display(record, TestText)

        assertTrue(report.contains("Nyetbox crash report"))
        assertTrue(report.contains("Time: 2026-08-02T12:00:00Z"))
        assertTrue(report.contains("Build: 1.2.3 (abc1234, 2026-08-02)"))
        assertTrue(report.contains("Device: test device"))
        assertTrue(report.contains("Thread: main"))
        assertFalse(report.contains("privateName"))
        assertFalse(report.contains("privateValue"))
        assertTrue(report.contains("[REDACTED_NETBOX_TOKEN]"))
        assertFalse(record.contains("privateName"))
    }

    @Test
    fun `stored record keeps raw data free of resource text`() {
        val record =
            CrashReportFormatter.format(
                threadName = "main",
                throwable = IllegalStateException("boom"),
                versionName = "1.2.3",
                revision = "abc1234",
                buildDate = "2026-08-02",
                timestamp = "2026-08-02T12:00:00Z",
                device = "test device",
            )

        assertTrue(record.startsWith("#nyetbox-crash-report/1\n"))
        assertTrue(record.contains("\nversion=1.2.3\n"))
        assertFalse(record.contains("Nyetbox crash report"))
    }

    @Test
    fun `plain text reports saved by older versions are displayed unchanged`() {
        val legacy = "Nyetbox crash report\nTime: x\n"

        assertEquals(legacy, CrashReportFormatter.display(legacy, TestText))
    }

    @Test
    fun `handler persists report and delegates original exception`() {
        var saved: String? = null
        var delegated: Throwable? = null
        val throwable = IllegalArgumentException("boom")
        val handler =
            CrashReportHandler(
                save = { saved = it },
                delegate = Thread.UncaughtExceptionHandler { _, error -> delegated = error },
                formatter = { _, error -> "formatted: ${error.message}" },
            )

        handler.uncaughtException(Thread.currentThread(), throwable)

        assertEquals("formatted: boom", saved)
        assertEquals(throwable, delegated)
    }
}
