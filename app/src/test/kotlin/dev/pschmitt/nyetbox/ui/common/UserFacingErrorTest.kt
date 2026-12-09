package dev.pschmitt.nyetbox.ui.common

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.OfflineModeException
import dev.pschmitt.nyetbox.data.backup.SettingsBackupCrypto
import dev.pschmitt.nyetbox.data.backup.SettingsBackupFormatException
import dev.pschmitt.nyetbox.data.backup.SettingsBackupWrongPasswordException
import dev.pschmitt.nyetbox.printing.parseBrotherPrinterStatus
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UserFacingErrorTest {
    @Test
    fun `plain throwables show their own message`() {
        assertEquals("boom", IOException("boom").displayMessage(TestText))
        assertEquals(null, IllegalStateException().displayMessage(TestText))
    }

    @Test
    fun `user facing exceptions keep a technical message and resolve resource text`() {
        val error = OfflineModeException()

        assertEquals("Offline mode is enabled", error.message)
        assertEquals("Offline mode is enabled", error.displayMessage(TestText))
        assertTrue(error is IOException)
    }

    @Test
    fun `resource arguments are resolved at display time`() {
        val error =
            UserFacingException(
                R.string.file_download_failed_http,
                "Download failed: HTTP 503",
                503,
            )

        assertEquals("Download failed: HTTP 503", error.message)
        assertEquals("Download failed: HTTP 503", error.displayMessage(TestText))
        assertEquals("Download failed: HTTP 503", error.displayText().text())
    }

    @Test
    fun `backup codec failures expose resource text`() {
        try {
            SettingsBackupCrypto.decode(ByteArray(2), null)
            fail("expected a format failure")
        } catch (error: SettingsBackupFormatException) {
            assertEquals("Not a valid Nyetbox settings backup", error.displayMessage(TestText))
        }
        assertEquals(
            "Incorrect backup password",
            SettingsBackupWrongPasswordException().displayMessage(TestText),
        )
    }

    @Test
    fun `printer protocol failures expose resource text`() {
        try {
            parseBrotherPrinterStatus(ByteArray(3))
            fail("expected a status failure")
        } catch (error: UserFacingException) {
            assertEquals("Brother status must be exactly 32 bytes", error.displayMessage(TestText))
        }
    }
}
