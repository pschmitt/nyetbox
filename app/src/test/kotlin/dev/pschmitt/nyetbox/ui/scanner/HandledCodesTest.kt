package dev.pschmitt.nyetbox.ui.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandledCodesTest {
    private var now = 0L
    private val codes = HandledCodes { now }

    @Test
    fun `a code held in view is not handled again, however long it stays`() {
        codes.add("a")
        repeat(300) {
            now += 200
            assertTrue("after $now ms", codes.isStillInView("a"))
        }
    }

    @Test
    fun `a code that comes back later is handled again`() {
        codes.add("a")
        now += HandledCodes.GONE_AFTER_MS
        assertFalse(codes.isStillInView("a"))
    }

    @Test
    fun `two codes next to each other are each handled once`() {
        codes.add("a")
        now += 200
        assertFalse(codes.isStillInView("b"))
        codes.add("b")
        repeat(100) {
            now += 200
            assertTrue(codes.isStillInView(if (it % 2 == 0) "a" else "b"))
        }
    }
}
