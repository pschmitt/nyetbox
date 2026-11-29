package dev.pschmitt.nyetbox.crash

import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ErrorReportingTest {
    @Test
    fun `scrubbing removes private fields but keeps crash location`() {
        val frame =
            SentryStackFrame().apply {
                function = "loadDevice"
                vars = mapOf("token" to "private")
            }
        val exception =
            SentryException().apply {
                type = "IOException"
                value = "private server and token"
                stacktrace = SentryStackTrace(listOf(frame))
            }
        val event =
            SentryEvent().apply {
                user = User().apply { email = "private@example.com" }
                request = Request().apply { url = "https://private.example.com" }
                message = Message().apply { message = "private" }
                exceptions = listOf(exception)
                setExtra("token", "private")
            }

        scrubErrorEvent(event)

        assertNull(event.user)
        assertNull(event.request)
        assertNull(event.message)
        assertEquals(emptyMap<String, Any>(), event.extras)
        assertNull(exception.value)
        assertNull(frame.vars)
        assertEquals("IOException", exception.type)
        assertEquals("loadDevice", frame.function)
    }
}
