package dev.pschmitt.nyetbox.crash

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import dev.pschmitt.nyetbox.BuildConfig
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.TextResolver
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant

private const val CRASH_PREFS = "crash-report"
private const val PENDING_REPORT = "pending-report"

/** Stores one report synchronously so it survives the process termination caused by a crash. */
class CrashReportStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)

    fun save(report: String) {
        // The process may be killed immediately after an uncaught exception; apply() is not
        // sufficient here because its asynchronous write could be lost.
        preferences.edit(commit = true) { putString(PENDING_REPORT, report) }
    }

    fun takePending(): String? {
        val report = preferences.getString(PENDING_REPORT, null)
        if (report != null) {
            preferences.edit(commit = true) { remove(PENDING_REPORT) }
        }
        return report
    }
}

/**
 * Formats only diagnostic data and redacts the token forms used by Nyetbox.
 *
 * [format] runs inside the crash handler and therefore never touches resources: it stores the raw
 * facts in a small line-oriented record ([RECORD_MARKER], `key=value` lines, a [BODY_SEPARATOR]
 * line, then the sanitized stack trace). [display] turns such a record into the human-readable
 * report, resolving the headings from resources when the report is shown, copied or shared. Reports
 * saved as plain text by older versions have no marker and are displayed unchanged.
 */
object CrashReportFormatter {
    internal const val RECORD_MARKER = "#nyetbox-crash-report/1"
    private const val BODY_SEPARATOR = "---"

    private val netBoxToken = Regex("(?i)\\bnb[tp]_[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b")
    private val authorizationHeader =
        Regex("(?i)(authorization\\s*[:=]\\s*(?:bearer|token)\\s+)[^\\s]+")
    private val tokenParameter = Regex("(?i)((?:api[-_ ]?token|token)\\s*[:=]\\s*)[^\\s,;}\\]]+")

    fun format(
        threadName: String,
        throwable: Throwable,
        versionName: String,
        revision: String,
        buildDate: String,
        timestamp: String = Instant.now().toString(),
        device: String = "${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})",
    ): String {
        val stackTrace =
            StringWriter().also { writer -> throwable.printStackTrace(PrintWriter(writer)) }
        return buildString {
            appendLine(RECORD_MARKER)
            appendLine("time=${timestamp.oneLine()}")
            appendLine("version=${versionName.oneLine()}")
            appendLine("revision=${revision.oneLine()}")
            appendLine("buildDate=${buildDate.oneLine()}")
            appendLine("device=${device.oneLine()}")
            appendLine("thread=${threadName.oneLine()}")
            appendLine(BODY_SEPARATOR)
            appendLine(sanitize(stackTrace.toString()).trimEnd())
        }
    }

    /** The report to show, copy or share: [record] with its headings resolved from resources. */
    fun display(record: String, text: TextResolver): String {
        if (!record.startsWith(RECORD_MARKER)) return record
        val head = record.substringBefore("\n$BODY_SEPARATOR\n")
        val stackTrace = record.substringAfter("\n$BODY_SEPARATOR\n", missingDelimiterValue = "")
        val fields =
            head
                .lineSequence()
                .drop(1)
                .mapNotNull { line ->
                    line
                        .indexOf('=')
                        .takeIf { it > 0 }
                        ?.let { line.substring(0, it) to line.substring(it + 1) }
                }
                .toMap()
        fun field(key: String) = fields[key].orEmpty()
        return buildString {
            appendLine(text.string(R.string.crash_report_title))
            appendLine(text.string(R.string.crash_report_time, field("time")))
            appendLine(
                text.string(
                    R.string.crash_report_build,
                    field("version"),
                    field("revision"),
                    field("buildDate"),
                )
            )
            appendLine(text.string(R.string.crash_report_device, field("device")))
            appendLine(text.string(R.string.crash_report_thread, field("thread")))
            appendLine()
            appendLine(stackTrace.trimEnd())
        }
    }

    private fun String.oneLine(): String = replace('\n', ' ').replace('\r', ' ')

    internal fun sanitize(value: String): String =
        value
            .replace(netBoxToken, "[REDACTED_NETBOX_TOKEN]")
            .replace(authorizationHeader, "$1[REDACTED]")
            .replace(tokenParameter, "$1[REDACTED]")
}

/** Installs a delegating handler, preserving Android's normal fatal-exception behavior. */
object CrashReportInstaller {
    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashReportHandler) return
        val store = CrashReportStore(context)
        Thread.setDefaultUncaughtExceptionHandler(
            CrashReportHandler(
                save = store::save,
                delegate = previous,
                formatter = { thread, throwable ->
                    CrashReportFormatter.format(
                        threadName = thread.name ?: "unknown",
                        throwable = throwable,
                        versionName = BuildConfig.VERSION_NAME,
                        revision = BuildConfig.GIT_REVISION,
                        buildDate = BuildConfig.BUILD_DATE,
                    )
                },
            )
        )
    }
}

internal class CrashReportHandler(
    private val save: (String) -> Unit,
    private val delegate: Thread.UncaughtExceptionHandler?,
    private val formatter: (Thread, Throwable) -> String,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        runCatching { save(formatter(thread, throwable)) }
        delegate?.uncaughtException(thread, throwable)
    }
}
