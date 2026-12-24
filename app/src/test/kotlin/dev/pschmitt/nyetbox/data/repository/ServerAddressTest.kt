package dev.pschmitt.nyetbox.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `spelling does not make another server`() {
        assertTrue(isSameServerAddress("https://nb.example", " https://NB.example:443/ "))
        assertTrue(isSameServerAddress("https://nb.example/netbox/", "https://nb.example/netbox"))
    }

    @Test
    fun `scheme, host, port and path do`() {
        val url = "https://nb.example/a"
        listOf(
                "http://nb.example/a",
                "https://nb2.example/a",
                "https://nb.example:8443/a",
                "https://nb.example/b",
                "",
            )
            .forEach { assertFalse(it, isSameServerAddress(url, it)) }
        assertFalse(isSameServerAddress("", ""))
    }
}
