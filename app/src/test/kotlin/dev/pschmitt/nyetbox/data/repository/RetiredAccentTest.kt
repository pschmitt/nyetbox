package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.content.ContextWrapper
import dev.pschmitt.nyetbox.data.backup.SettingsBackupSettings
import dev.pschmitt.nyetbox.ui.common.TestText
import org.junit.Assert.assertEquals
import org.junit.Test

/** The orange accent is gone (NBC-509): it means "offline". */
class RetiredAccentTest {
    private fun repository(prefs: FakeSharedPreferences) =
        SettingsRepository(
            stubContext(),
            SettingsStorage(
                plain = prefs,
                secureProvider = { FakeSharedPreferences() },
                legacyStoreExists = { false },
                isMainThread = { true },
            ),
            TestText,
        )

    private fun stubContext(): Context {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(ContextWrapper::class.java) as Context
    }

    @Test
    fun `whoever had orange gets the colours of the phone`() {
        val settings =
            repository(
                FakeSharedPreferences(
                    mapOf(
                        "theme_accent" to "orange",
                        "object_type_accent:api/dcim/racks" to "orange",
                        "object_type_accent:api/dcim/sites" to "pink",
                    )
                )
            )

        assertEquals(ThemeAccent.System, settings.themeAccent.value)
        assertEquals(mapOf("api/dcim/sites" to ThemeAccent.Pink), settings.objectTypeAccents.value)
    }

    @Test
    fun `so does a restored backup`() {
        val settings = repository(FakeSharedPreferences(mapOf("theme_accent" to "blue")))

        settings.restoreBackupSettings(
            SettingsBackupSettings(
                themeAccent = "orange",
                objectTypeAccents =
                    mapOf("api/dcim/racks" to "orange", "api/dcim/sites" to "green"),
            )
        )

        assertEquals(ThemeAccent.System, settings.themeAccent.value)
        assertEquals(mapOf("api/dcim/sites" to ThemeAccent.Green), settings.objectTypeAccents.value)
    }
}
