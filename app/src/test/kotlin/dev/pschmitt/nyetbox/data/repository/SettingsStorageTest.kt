package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStorageTest {
    private val profile =
        ServerProfile(
            id = "p1",
            displayName = "Lab",
            baseUrl = "https://nb.example",
            token = "nbt_secret-token",
            cacheDatabaseName = "nyetbox-p1.db",
        )

    private fun oldProfilesJson(vararg profiles: ServerProfile) =
        Json.encodeToString(ListSerializer(ServerProfile.serializer()), profiles.toList())

    /** A secret store as written by v1.5.17: everything, tokens included, in one file. */
    private fun oldSecureStore() =
        FakeSharedPreferences(
            mapOf(
                "server_profiles" to oldProfilesJson(profile),
                "active_server_id" to "p1",
                "theme_mode" to "dark",
                "theme_accent" to "teal",
                "offline_mode" to true,
                "sync_interval_hours" to 12,
                "last_backup_at" to 1234L,
                "hidden_stats" to setOf("a", "b"),
                "last_full_sync_at:p1" to 99L,
                "scheduled_backup_password" to "hunter2",
            )
        )

    private class Fixture(
        val plain: FakeSharedPreferences,
        val secure: FakeSharedPreferences,
        legacyStoreExists: Boolean,
        mainThread: Boolean = true,
    ) {
        var secureOpens = 0
        val storage =
            SettingsStorage(
                plain = plain,
                secureProvider = {
                    secureOpens++
                    secure
                },
                legacyStoreExists = { legacyStoreExists },
                isMainThread = { mainThread },
            )
    }

    private fun upgrading(secure: FakeSharedPreferences = oldSecureStore()) =
        Fixture(FakeSharedPreferences(), secure, legacyStoreExists = true)

    private fun repository(fixture: Fixture) = SettingsRepository(stubContext(), fixture.storage)

    // The repository only touches the Context lazily (strings for sync issues), never while being
    // constructed or while reading the settings exercised here.
    private fun stubContext(): Context {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(ContextWrapper::class.java) as Context
    }

    @Test
    fun `non-secret settings move to the plain store and secrets stay`() {
        val fixture = upgrading()

        fixture.storage.ensureMigrated()

        val plain = fixture.plain
        assertEquals("dark", plain.getString("theme_mode", null))
        assertEquals("teal", plain.getString("theme_accent", null))
        assertTrue(plain.getBoolean("offline_mode", false))
        assertEquals(12, plain.getInt("sync_interval_hours", 0))
        assertEquals(1234L, plain.getLong("last_backup_at", 0))
        assertEquals(setOf("a", "b"), plain.getStringSet("hidden_stats", null))
        assertEquals(99L, plain.getLong("last_full_sync_at:p1", 0))
        assertEquals("p1", plain.getString("active_server_id", null))
        assertTrue(plain.getBoolean("scheduled_backup_password_set", false))
        assertEquals(SettingsMigration.CLEANED, plain.getInt("settings_split_version", 0))

        // Profile metadata is there, the token is not anywhere in the plain store.
        val meta = decodeProfileMeta(plain.getString("server_profile_meta", null))
        assertEquals(listOf("p1"), meta.map { it.id })
        assertEquals("https://nb.example", meta.single().baseUrl)
        assertTrue(meta.single().hasToken)
        assertFalse(plain.all.values.any { it.toString().contains("nbt_secret-token") })
        assertFalse(plain.all.values.any { it.toString().contains("hunter2") })
        assertFalse(plain.contains("server_profiles"))

        val secure = fixture.secure
        assertEquals("nbt_secret-token", secure.getString("server_token:p1", null))
        assertEquals("hunter2", secure.getString("scheduled_backup_password", null))
        assertEquals(
            setOf("server_token:p1", "scheduled_backup_password"),
            secure.all.keys.toSet(),
        )
    }

    @Test
    fun `migration is idempotent and never overwrites later plain edits`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        fixture.plain.edit().putString("theme_mode", "light").apply()
        val opensAfterFirst = fixture.secureOpens

        fixture.storage.ensureMigrated()
        fixture.storage.finishMigration()

        assertEquals("light", fixture.plain.getString("theme_mode", null))
        assertEquals(opensAfterFirst, fixture.secureOpens)
        assertEquals("nbt_secret-token", fixture.secure.getString("server_token:p1", null))
    }

    @Test
    fun `a crash before the marker is written redoes the whole copy`() {
        val secure = oldSecureStore()
        // First attempt died right after writing tokens: the token key exists, no marker.
        secure.edit().putString("server_token:p1", "nbt_secret-token").apply()
        val fixture = upgrading(secure)

        fixture.storage.ensureMigrated()

        assertEquals("dark", fixture.plain.getString("theme_mode", null))
        assertEquals("nbt_secret-token", fixture.secure.getString("server_token:p1", null))
        assertFalse(fixture.secure.contains("theme_mode"))
    }

    @Test
    fun `a crash after the copy keeps reads correct and defers the cleanup to the warm-up`() {
        val secure = oldSecureStore()
        secure.edit().putString("server_token:p1", "nbt_secret-token").apply()
        val plain =
            FakeSharedPreferences(
                mapOf(
                    "settings_split_version" to SettingsMigration.COPIED,
                    "theme_mode" to "dark",
                    "server_profile_meta" to encodeProfileMeta(listOf(profile)),
                    "active_server_id" to "p1",
                )
            )
        val fixture = Fixture(plain, secure, legacyStoreExists = true)

        // Construction must not open the Keystore store in this state.
        fixture.storage.ensureMigrated()
        assertEquals(0, fixture.secureOpens)
        assertTrue(secure.contains("theme_mode"))

        fixture.storage.finishMigration()

        assertEquals(1, fixture.secureOpens)
        assertFalse(secure.contains("theme_mode"))
        assertFalse(secure.contains("server_profiles"))
        assertTrue(secure.contains("server_token:p1"))
        assertEquals(SettingsMigration.CLEANED, plain.getInt("settings_split_version", 0))
    }

    @Test
    fun `a fresh install never opens the secret store while starting`() {
        val fixture = Fixture(FakeSharedPreferences(), FakeSharedPreferences(), false)

        val repo = repository(fixture)

        assertEquals(0, fixture.secureOpens)
        assertFalse(repo.isConfigured)
        assertEquals(SettingsMigration.CLEANED, fixture.plain.getInt("settings_split_version", 0))
    }

    @Test
    fun `pre 1_2 single server keys become the legacy profile`() {
        val secure =
            FakeSharedPreferences(
                mapOf("base_url" to "https://old.example/", "token" to "legacy-token")
            )
        val fixture = upgrading(secure)

        fixture.storage.ensureMigrated()

        val meta = decodeProfileMeta(fixture.plain.getString("server_profile_meta", null))
        assertEquals("legacy", meta.single().id)
        assertEquals("nyetbox.db", meta.single().cacheDatabaseName)
        assertEquals("legacy", fixture.plain.getString("active_server_id", null))
        assertEquals("legacy-token", secure.getString("server_token:legacy", null))
        assertFalse(secure.contains("token"))
        assertFalse(secure.contains("base_url"))
    }

    @Test
    fun `secret keys are exactly tokens and the backup passphrase`() {
        assertTrue(isSecretSettingKey("server_token:abc"))
        assertTrue(isSecretSettingKey("scheduled_backup_password"))
        assertFalse(isSecretSettingKey("scheduled_backup_password_set"))
        assertFalse(isSecretSettingKey("server_profile_meta"))
        assertFalse(isSecretSettingKey("theme_mode"))
        assertFalse(isSecretSettingKey("token"))
    }

    @Test
    fun `repository reads settings and isConfigured without opening the secret store`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        val opens = fixture.secureOpens

        val repo = repository(fixture)

        assertEquals(opens, fixture.secureOpens)
        assertEquals(ThemeMode.Dark, repo.themeMode.value)
        assertEquals(ThemeAccent.Teal, repo.themeAccent.value)
        assertTrue(repo.offlineMode.value)
        assertEquals(12, repo.syncIntervalHours.value)
        assertTrue(repo.isConfigured)
        assertTrue(repo.scheduledBackupPasswordSet.value)
        assertEquals("p1", repo.activeServerId.value)
        assertEquals("https://nb.example", repo.activeServer.value?.baseUrl)
        // Main-thread `.value` reads show the profile without its token and never decrypt.
        assertEquals("", repo.activeServer.value?.token)
        assertEquals(opens, fixture.secureOpens)
    }

    @Test
    fun `off-main reads and backups get the decrypted tokens`() {
        val upgraded = upgrading()
        val fixture = Fixture(upgraded.plain, upgraded.secure, true, mainThread = false)
        fixture.storage.ensureMigrated()
        val repo = repository(fixture)

        assertEquals("nbt_secret-token", repo.credentials.value.token)
        assertEquals("nbt_secret-token", repo.serverProfiles.value.single().token)
        assertEquals("nbt_secret-token", repo.serverProfilesWithTokens().single().token)
        assertEquals("hunter2", repo.scheduledBackupPassword())
        assertTrue(repo.isConfigured)
    }

    @Test
    fun `saving a server writes the token to the secret store only`() {
        val fixture = Fixture(FakeSharedPreferences(), FakeSharedPreferences(), false)
        val repo = repository(fixture)
        assertFalse(repo.isConfigured)

        repo.save("https://new.example/", " tok-123 ")

        assertTrue(repo.isConfigured)
        val id = repo.activeServerId.value!!
        assertEquals("tok-123", fixture.secure.getString("server_token:$id", null))
        assertFalse(fixture.plain.all.values.any { it.toString().contains("tok-123") })
        assertEquals(
            "https://new.example",
            decodeProfileMeta(fixture.plain.getString("server_profile_meta", null))
                .single()
                .baseUrl,
        )

        // A second launch is configured straight from the plain store.
        val again = Fixture(fixture.plain, fixture.secure, true)
        assertTrue(repository(again).isConfigured)
        assertEquals(0, again.secureOpens)
    }

    @Test
    fun `clear keeps the migration marker and empties both stores`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        val repo = repository(fixture)

        repo.clear()

        assertEquals(setOf("settings_split_version"), fixture.plain.all.keys.toSet())
        assertTrue(fixture.secure.all.isEmpty())
        assertFalse(repo.isConfigured)
        assertNull(repo.activeServer.value)
    }

    @Test
    fun `saving the server dialog without touching the token keeps the stored token`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        // Main thread, tokens not decrypted yet: the dialog only knows a blank placeholder.
        val repo = repository(fixture)
        assertEquals("", repo.serverProfiles.value.single().token)

        // The untouched dialog submits a blank token (see ServerProfilesDialog).
        val updated = repo.updateServer("p1", "https://renamed.example/", "", "Renamed")

        assertEquals("nbt_secret-token", updated?.token)
        assertEquals("nbt_secret-token", fixture.secure.getString("server_token:p1", null))
        assertEquals("nbt_secret-token", repo.credentials.value.token)
        assertEquals("https://renamed.example", repo.activeServer.value?.baseUrl)
        assertTrue(
            decodeProfileMeta(fixture.plain.getString("server_profile_meta", null))
                .single()
                .hasToken
        )
    }

    @Test
    fun `an edited token replaces the stored one`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        val repo = repository(fixture)

        repo.updateServer("p1", "https://nb.example", " new-token ", null)

        assertEquals("new-token", fixture.secure.getString("server_token:p1", null))
    }

    @Test
    fun `tokenFor awaits the decryption and save with a blank token keeps the token`() {
        val fixture = upgrading()
        fixture.storage.ensureMigrated()
        val repo = repository(fixture)

        assertEquals("nbt_secret-token", runBlocking { repo.tokenFor("p1") })
        assertTrue(repo.tokensReady.value)
        assertEquals("", runBlocking { repo.tokenFor("unknown") })

        repo.save("https://other.example", "")

        assertEquals("nbt_secret-token", fixture.secure.getString("server_token:p1", null))
        assertEquals("nbt_secret-token", runBlocking { repo.awaitCredentials() }.token)
    }
}
