package dev.pschmitt.nyetbox.ui.settings

import androidx.annotation.Keep
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AppShortcut
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.ui.graphics.vector.ImageVector
import dev.pschmitt.nyetbox.R
import kotlinx.serialization.Serializable

@Serializable
@Keep
enum class SettingsCategory(@StringRes val titleRes: Int, @StringRes val subtitleRes: Int) {
    Connection(
        R.string.settings_category_connection,
        R.string.settings_category_connection_subtitle,
    ),
    Backup(R.string.settings_category_backup, R.string.settings_category_backup_subtitle),
    Sync(R.string.settings_category_sync, R.string.settings_category_sync_subtitle),
    Camera(R.string.settings_category_camera, R.string.settings_category_camera_subtitle),
    Printing(R.string.settings_category_printing, R.string.settings_category_printing_subtitle),
    Gestures(R.string.settings_category_gestures, R.string.settings_category_gestures_subtitle),
    NavigationBar(
        R.string.settings_category_navigation_bar,
        R.string.settings_category_navigation_bar_subtitle,
    ),
    Shortcuts(R.string.settings_category_shortcuts, R.string.settings_category_shortcuts_subtitle),
    Display(R.string.settings_category_display, R.string.settings_category_display_subtitle),
    Notifications(
        R.string.settings_category_notifications,
        R.string.settings_category_notifications_subtitle,
    ),
    About(R.string.settings_category_about, R.string.settings_category_about_subtitle);

    val icon: ImageVector
        get() =
            when (this) {
                Connection -> Icons.Default.Dns
                Backup -> Icons.Default.FolderSpecial
                Sync -> Icons.Default.Storage
                Camera -> Icons.Default.Cameraswitch
                Printing -> Icons.Default.Print
                Gestures -> Icons.Default.TouchApp
                NavigationBar -> Icons.Default.ViewCarousel
                Shortcuts -> Icons.Default.AppShortcut
                Display -> Icons.Default.Visibility
                Notifications -> Icons.Default.Notifications
                About -> Icons.Default.Info
            }
}
