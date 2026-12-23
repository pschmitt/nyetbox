package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.content.ContextWrapper
import dev.pschmitt.nyetbox.data.backup.SettingsBackupSettings
import dev.pschmitt.nyetbox.ui.common.TestText
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NBC-508: seven sync settings became "Use mobile data"; nobody may be surprised by the upgrade.
 */
class SyncSettingsMigrationTest {
    private fun upgraded(vararg stored: Pair<String, Any>) = FakeSharedPreferences(mapOf(*stored))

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
    fun `Wi-Fi only becomes mobile data off`() {
        assertFalse(repository(upgraded("sync_only_on_wifi" to true)).useMobileData.value)
        assertTrue(repository(upgraded("sync_only_on_wifi" to false)).useMobileData.value)
    }

    @Test
    fun `an install in offline mode is freed without starting to use mobile data`() {
        val prefs = upgraded("offline_mode" to true, "sync_only_on_wifi" to false)

        val settings = repository(prefs)

        assertFalse(settings.offlineMode.value)
        assertFalse(settings.useMobileData.value)
        assertFalse(prefs.contains("offline_mode"))
    }

    @Test
    fun `mobile data stays allowed for installs that never blocked it`() {
        assertTrue(repository(upgraded()).useMobileData.value)
        assertTrue(repository(upgraded("sync_interval_hours" to 12)).useMobileData.value)
    }

    @Test
    fun `the choice about photos and files carries over`() {
        val off = upgraded("sync_attachments_to_disk" to false, "sync_only_on_wifi" to true)
        assertFalse(repository(off).syncAttachmentsToDisk.value)
        assertTrue(
            repository(upgraded("sync_attachments_to_disk" to true)).syncAttachmentsToDisk.value
        )
        assertTrue(repository(upgraded()).syncAttachmentsToDisk.value)
    }

    @Test
    fun `retired settings are removed and a later choice is kept`() {
        val prefs =
            upgraded(
                "sync_only_on_wifi" to true,
                "sync_while_roaming" to true,
                "sync_on_app_launch" to false,
                "sync_concurrency" to 8,
                "sync_only_when_charging" to true,
                "sync_interval_hours" to 1,
                "offline_mode" to false,
            )
        repository(prefs).setUseMobileData(true)

        val left = prefs.all.keys.filter { it.startsWith("sync_") || it == "offline_mode" }
        assertEquals(setOf(KEY_USE_MOBILE_DATA, "sync_state_version"), left.toSet())
        assertTrue(repository(prefs).useMobileData.value)
    }

    @Test
    fun `backups from before restore the same choice and never offline mode`() {
        val json = Json { ignoreUnknownKeys = true }
        fun restored(backup: String) =
            repository(upgraded()).apply {
                restoreBackupSettings(
                    json.decodeFromString(SettingsBackupSettings.serializer(), backup)
                )
            }

        assertFalse(restored("""{"syncOnlyOnWifi":true}""").useMobileData.value)
        val offline = restored("""{"offlineMode":true,"syncIntervalHours":12}""")
        assertFalse(offline.useMobileData.value)
        assertFalse(offline.offlineMode.value)
        assertTrue(restored("{}").useMobileData.value)
        assertTrue(restored("""{"useMobileData":true,"syncOnlyOnWifi":true}""").useMobileData.value)
    }
}
