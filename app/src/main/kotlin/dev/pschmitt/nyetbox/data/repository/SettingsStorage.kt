// commit() is deliberate in the migration (it must know the write reached disk before the next
// step); the plain SharedPreferences editor is used directly like in SettingsRepository.
@file:Suppress("UseKtx", "ApplySharedPref")

package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Preference keys shared by [SettingsRepository] and [SettingsMigration]. */
internal object SettingsKeys {
    /** Pre-NBC-496 profile list, token included. Only ever read by the migration. */
    const val LEGACY_SERVER_PROFILES = "server_profiles"
    const val LEGACY_BASE_URL = "base_url"
    const val LEGACY_TOKEN = "token"

    /** Profile list without tokens (plain store). */
    const val SERVER_PROFILE_META = "server_profile_meta"
    const val ACTIVE_SERVER_ID = "active_server_id"
    const val LEGACY_SERVER_ID = "legacy"
    const val LEGACY_DATABASE_NAME = "nyetbox.db"
    const val LEGACY_CACHE_NAMESPACE = "legacy"

    /** Secret store: one API token per profile, `server_token:<profile id>`. */
    const val SERVER_TOKEN_PREFIX = "server_token:"
    const val SCHEDULED_BACKUP_PASSWORD = "scheduled_backup_password"

    /** Plain store: whether [SCHEDULED_BACKUP_PASSWORD] is set, so the UI needs no decryption. */
    const val SCHEDULED_BACKUP_PASSWORD_SET = "scheduled_backup_password_set"

    /**
     * Plain store: 0 = not migrated, 1 = copied from the secret store, 2 = secret store cleaned.
     */
    const val SPLIT_VERSION = "settings_split_version"

    fun serverTokenKey(profileId: String): String = SERVER_TOKEN_PREFIX + profileId
}

internal const val PLAIN_PREFS_NAME = "netbox_settings_plain"
internal const val SECURE_PREFS_NAME = "netbox_settings"

/**
 * The only keys that stay in the Keystore-backed store (NBC-496): the API token of every server
 * profile and the scheduled-backup passphrase. Everything else is a plain, non-secret preference.
 */
internal fun isSecretSettingKey(key: String): Boolean =
    key == SettingsKeys.SCHEDULED_BACKUP_PASSWORD ||
        key.startsWith(SettingsKeys.SERVER_TOKEN_PREFIX)

/** A [ServerProfile] without its token, as persisted in the plain store. */
@Serializable
internal data class StoredServerProfile(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val cacheDatabaseName: String,
    val cacheNamespace: String = id,
    /** Lets `isConfigured` be answered without decrypting the token. */
    val hasToken: Boolean = false,
) {
    fun toProfile(token: String = ""): ServerProfile =
        ServerProfile(id, displayName, baseUrl, token, cacheDatabaseName, cacheNamespace)

    companion object {
        fun of(profile: ServerProfile) =
            StoredServerProfile(
                profile.id,
                profile.displayName,
                profile.baseUrl,
                profile.cacheDatabaseName,
                profile.cacheNamespace,
                profile.token.isNotBlank(),
            )
    }
}

private val storageJson = Json { ignoreUnknownKeys = true }

internal fun encodeProfileMeta(profiles: List<ServerProfile>): String =
    storageJson.encodeToString(
        ListSerializer(StoredServerProfile.serializer()),
        profiles.map(StoredServerProfile::of),
    )

internal fun decodeProfileMeta(stored: String?): List<StoredServerProfile> =
    if (stored.isNullOrBlank()) emptyList()
    else
        runCatching {
                storageJson.decodeFromString(
                    ListSerializer(StoredServerProfile.serializer()),
                    stored,
                )
            }
            .getOrDefault(emptyList())

/**
 * Where [SettingsRepository] keeps its preferences (NBC-496): [plain] holds everything that is not
 * a secret and is safe to read synchronously on the first frame; [secure] is the Keystore-backed
 * store for API tokens and the backup passphrase and is only opened on first secret access.
 *
 * The constructor takes the stores as seams so the migration and the split are unit testable with
 * in-memory fakes.
 */
internal class SettingsStorage(
    val plain: SharedPreferences,
    secureProvider: () -> SharedPreferences,
    private val legacyStoreExists: () -> Boolean,
    val isMainThread: () -> Boolean,
) {
    private val secureLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED, secureProvider)

    /** Opens the Keystore-backed store on first use. Do not call this on the main thread. */
    val secure: SharedPreferences
        get() = secureLazy.value

    val isSecureOpen: Boolean
        get() = secureLazy.isInitialized()

    /**
     * Makes the plain store authoritative. A no-op once the one-time copy has happened (every
     * launch after the first on the new version); a fresh install has nothing to migrate and never
     * opens the Keystore here. Only an upgrading install pays for the Keystore, once, and blocks
     * the repository's construction while it does.
     */
    @Synchronized
    fun ensureMigrated() {
        val state = plain.getInt(SettingsKeys.SPLIT_VERSION, 0)
        if (state >= SettingsMigration.CLEANED) return
        if (state == 0 && !legacyStoreExists()) {
            plain.edit().putInt(SettingsKeys.SPLIT_VERSION, SettingsMigration.CLEANED).commit()
            return
        }
        if (state == 0) SettingsMigration.copy(plain, secure)
        // state == 1 means a previous run copied but died before cleaning up: reads are already
        // correct, so the cleanup is left to the background warm-up (finishMigration).
    }

    /** Removes migrated non-secret keys from the secret store, if a previous step left them. */
    @Synchronized
    fun finishMigration() {
        if (plain.getInt(SettingsKeys.SPLIT_VERSION, 0) != SettingsMigration.COPIED) return
        SettingsMigration.cleanUp(plain, secure)
    }

    companion object {
        // AndroidX Security Crypto deprecates EncryptedSharedPreferences without a replacement.
        @Suppress("DEPRECATION")
        fun create(context: Context): SettingsStorage =
            SettingsStorage(
                plain = context.getSharedPreferences(PLAIN_PREFS_NAME, Context.MODE_PRIVATE),
                secureProvider = {
                    EncryptedSharedPreferences.create(
                        context,
                        SECURE_PREFS_NAME,
                        MasterKey.Builder(context)
                            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                            .build(),
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                    )
                },
                legacyStoreExists = {
                    File(context.dataDir, "shared_prefs/$SECURE_PREFS_NAME.xml").exists()
                },
                isMainThread = { Looper.getMainLooper() == Looper.myLooper() },
            )
    }
}

/**
 * One-time move of the non-secret settings out of the Keystore-backed store (NBC-496).
 *
 * Crash safety, in order: (1) tokens are written to the secret store under their per-profile key
 * (idempotent); (2) every non-secret key is copied into the plain store together with the [COPIED]
 * marker in a single `commit()`; (3) the migrated keys are removed from the secret store and the
 * marker moves to [CLEANED]. A crash before (2) leaves the plain store without a marker, so
 * everything is redone from the untouched secret store; a crash between (2) and (3) leaves harmless
 * stale copies that the next warm-up removes. The secret store's old non-secret keys are never read
 * again once the marker is set.
 */
internal object SettingsMigration {
    const val COPIED = 1
    const val CLEANED = 2

    /** Copies everything. [secure] is only opened (read) here. */
    fun copy(plain: SharedPreferences, secure: SharedPreferences) {
        val all = secure.all
        val profiles = legacyProfiles(all)

        // (1) tokens first: they only ever add keys under the secret prefix.
        val secureEditor = secure.edit()
        profiles
            .filter { it.token.isNotBlank() }
            .forEach { secureEditor.putString(SettingsKeys.serverTokenKey(it.id), it.token) }
        check(secureEditor.commit()) { "Could not persist server tokens" }

        // (2) non-secret keys plus the marker, atomically.
        val plainEditor = plain.edit()
        all.forEach { (key, value) ->
            if (isSecretSettingKey(key) || key in LEGACY_SECRET_BEARING_KEYS) return@forEach
            when (value) {
                is String -> plainEditor.putString(key, value)
                is Boolean -> plainEditor.putBoolean(key, value)
                is Int -> plainEditor.putInt(key, value)
                is Long -> plainEditor.putLong(key, value)
                is Float -> plainEditor.putFloat(key, value)
                is Set<*> -> plainEditor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        if (profiles.isNotEmpty()) {
            plainEditor.putString(SettingsKeys.SERVER_PROFILE_META, encodeProfileMeta(profiles))
            if (SettingsKeys.LEGACY_SERVER_PROFILES !in all) {
                plainEditor.putString(SettingsKeys.ACTIVE_SERVER_ID, profiles.first().id)
            }
        }
        plainEditor.putBoolean(
            SettingsKeys.SCHEDULED_BACKUP_PASSWORD_SET,
            !(all[SettingsKeys.SCHEDULED_BACKUP_PASSWORD] as? String).isNullOrEmpty(),
        )
        plainEditor.putInt(SettingsKeys.SPLIT_VERSION, COPIED)
        check(plainEditor.commit()) { "Could not persist migrated settings" }

        // (3) best effort: the copy is already authoritative, a failure here is retried by
        // SettingsStorage.finishMigration from the warm-up.
        runCatching { cleanUp(plain, secure) }
    }

    /** Drops every non-secret key (and the token-bearing legacy ones) from the secret store. */
    fun cleanUp(plain: SharedPreferences, secure: SharedPreferences) {
        val secureEditor = secure.edit()
        secure.all.keys.filterNot(::isSecretSettingKey).forEach { secureEditor.remove(it) }
        check(secureEditor.commit()) { "Could not clean the secret store" }
        plain.edit().putInt(SettingsKeys.SPLIT_VERSION, CLEANED).apply()
    }

    private val LEGACY_SECRET_BEARING_KEYS =
        setOf(
            SettingsKeys.LEGACY_SERVER_PROFILES,
            SettingsKeys.LEGACY_TOKEN,
            SettingsKeys.LEGACY_BASE_URL,
        )

    /** Profiles of the old token-bearing format, including the pre-1.2 single-server keys. */
    private fun legacyProfiles(all: Map<String, *>): List<ServerProfile> {
        val stored = all[SettingsKeys.LEGACY_SERVER_PROFILES] as? String
        if (!stored.isNullOrBlank()) {
            runCatching {
                    storageJson.decodeFromString(ListSerializer(ServerProfile.serializer()), stored)
                }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let {
                    return it
                }
        }
        val baseUrl = (all[SettingsKeys.LEGACY_BASE_URL] as? String).orEmpty().trim().trimEnd('/')
        val token = (all[SettingsKeys.LEGACY_TOKEN] as? String).orEmpty().trim()
        if (baseUrl.isBlank() || token.isBlank()) return emptyList()
        return listOf(
            ServerProfile(
                id = SettingsKeys.LEGACY_SERVER_ID,
                displayName = baseUrl.substringAfter("://", baseUrl).substringBefore('/'),
                baseUrl = baseUrl,
                token = token,
                cacheDatabaseName = SettingsKeys.LEGACY_DATABASE_NAME,
                cacheNamespace = SettingsKeys.LEGACY_CACHE_NAMESPACE,
            )
        )
    }
}
