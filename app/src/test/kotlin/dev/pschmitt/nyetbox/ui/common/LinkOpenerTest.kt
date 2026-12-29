package dev.pschmitt.nyetbox.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkOpenerTest {
    @Test
    fun `only an address without a scheme gets https`() {
        assertEquals("https://netbox.example.com", withDefaultScheme(" netbox.example.com "))
        assertEquals("https://10.0.0.5:8000/netbox", withDefaultScheme("10.0.0.5:8000/netbox"))
        assertEquals("http://10.0.0.5:8000", withDefaultScheme("http://10.0.0.5:8000"))
        assertEquals("https://", withDefaultScheme("https://"))
        assertEquals("ftp://example.com", withDefaultScheme("ftp://example.com"))
    }

    @Test
    fun `an address without a scheme is taken as https`() {
        assertEquals(
            "https://netbox.example.com/user/api-tokens/",
            apiTokensUrl(" netbox.example.com "),
        )
        assertEquals(
            "https://netbox.example.com:8443/user/api-tokens/",
            apiTokensUrl("netbox.example.com:8443"),
        )
    }

    @Test
    fun `scheme and path are kept`() {
        assertEquals(
            "http://netbox.example.com/user/api-tokens/",
            apiTokensUrl("http://netbox.example.com/"),
        )
        assertEquals(
            "https://example.com/netbox/user/api-tokens/",
            apiTokensUrl("HTTPS://example.com/netbox"),
        )
    }

    @Test
    fun `what is not a web address has no tokens page`() {
        listOf("", " ", "https:", "https://", "ftp://example.com", "not a host").forEach {
            assertNull(it, apiTokensUrl(it))
        }
    }
}
