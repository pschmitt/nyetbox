package dev.pschmitt.nyetbox.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit

internal const val KEY_USE_MOBILE_DATA = "sync_use_mobile_data"
internal const val DEFAULT_USE_MOBILE_DATA = true

private const val KEY_ONLY_ON_WIFI = "sync_only_on_wifi"
private const val KEY_OFFLINE_MODE = "offline_mode"

/** Settings that are fixed since NBC-508, plus the two folded into [KEY_USE_MOBILE_DATA]. */
private val RETIRED_KEYS =
    listOf(
        KEY_ONLY_ON_WIFI,
        KEY_OFFLINE_MODE,
        "sync_while_roaming",
        "sync_on_app_launch",
        "sync_concurrency",
        "sync_only_when_charging",
        "sync_interval_hours",
    )

/**
 * Whether sync may use mobile data, for settings from before NBC-508. Both old switches that kept
 * the app off mobile data count: offline mode blocked every network, and ending it must not be the
 * reason someone starts using mobile data.
 */
internal fun useMobileDataFrom(onlyOnWifi: Boolean, offlineMode: Boolean): Boolean =
    !onlyOnWifi && !offlineMode

/** Folds the old sync switches into "Use mobile data" and forgets them (NBC-508). Runs once. */
internal fun migrateSyncSettings(prefs: SharedPreferences) {
    val retired = RETIRED_KEYS.filter(prefs::contains)
    if (retired.isEmpty()) return
    prefs.edit {
        if (!prefs.contains(KEY_USE_MOBILE_DATA)) {
            putBoolean(
                KEY_USE_MOBILE_DATA,
                useMobileDataFrom(
                    onlyOnWifi = prefs.getBoolean(KEY_ONLY_ON_WIFI, false),
                    offlineMode = prefs.getBoolean(KEY_OFFLINE_MODE, false),
                ),
            )
        }
        retired.forEach(::remove)
    }
}
