package dev.pschmitt.nyetbox.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationFilter
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.ThemeAccent
import dev.pschmitt.nyetbox.data.repository.normalizeHiddenFieldPreferenceKey
import dev.pschmitt.nyetbox.ui.common.ServerUrlKeyboard
import dev.pschmitt.nyetbox.ui.common.TokenKeyboard
import dev.pschmitt.nyetbox.ui.common.visualColorForEndpointPath
import dev.pschmitt.nyetbox.ui.directory.AppIcons

@Composable
internal fun selectedChangeNotificationSummary(filters: Set<String>): String {
    val selected =
        if (ChangeNotificationFilter.All.storageKey in filters) {
            listOf(stringResource(ChangeNotificationFilter.All.labelRes))
        } else {
            ChangeNotificationFilter.entries
                .filter { it.storageKey in filters }
                .map { stringResource(it.labelRes) }
        }
    return if (selected.isEmpty()) {
        stringResource(R.string.settings_no_change_types_selected)
    } else {
        stringResource(R.string.settings_notify_about, selected.joinToString(", "))
    }
}

@Composable
internal fun ChangeNotificationsDialog(
    filters: Set<String>,
    onFilterChanged: (ChangeNotificationFilter, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_netbox_change_notifications)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.settings_choose_which_new_changes_should),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                ChangeNotificationFilter.entries.forEach { filter ->
                    val checked =
                        if (ChangeNotificationFilter.All.storageKey in filters) {
                            filter == ChangeNotificationFilter.All
                        } else {
                            filter.storageKey in filters
                        }
                    Row(
                        modifier =
                            Modifier.fillMaxWidth().clickable { onFilterChanged(filter, !checked) },
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onFilterChanged(filter, it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(filter.labelRes))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
        },
    )
}

@Composable
internal fun HiddenFieldsDialog(
    keys: Set<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newKey by remember { mutableStateOf("") }
    val normalizedKey = normalizeHiddenFieldPreferenceKey(newKey)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_hidden_fields)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.settings_use_object_field_keys_such),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                keys.sorted().forEach { key ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(key, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onRemove(key) }) {
                            Icon(
                                Icons.Default.Clear,
                                contentDescription =
                                    stringResource(R.string.settings_remove_2, key),
                            )
                        }
                    }
                }
                if (keys.isEmpty()) {
                    Text(
                        stringResource(R.string.settings_no_fields_are_hidden_by),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    label = { Text(stringResource(R.string.settings_object_field_key)) },
                    placeholder = { Text(stringResource(R.string.settings_device_model)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        normalizedKey?.let {
                            onAdd(it)
                            newKey = ""
                        }
                    },
                    enabled = normalizedKey != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_hide_field_by_default))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
        },
    )
}

/**
 * Edit the configured NetBox base URL (NBC-39). Save triggers [SettingsViewModel.updateBaseUrl],
 * which validates reachability before committing and reverts on failure - this dialog doesn't wait
 * around for that, it dismisses immediately and any failure surfaces via the screen's existing
 * Snackbar, same as every other async action here.
 */
@Composable
internal fun EditServerDialog(
    currentBaseUrl: String,
    isUpdating: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(currentBaseUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_change_netbox_server)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.onboarding_netbox_url)) },
                singleLine = true,
                keyboardOptions = ServerUrlKeyboard,
                enabled = !isUpdating,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = !isUpdating && text.isNotBlank()) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isUpdating) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun ServerProfilesDialog(
    profiles: List<ServerProfile>,
    activeServerId: String?,
    onSwitch: (String) -> Unit,
    onAdd: (String, String, String?) -> Unit,
    onUpdate: (String, String, String, String?) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
    updateWipesCache: (String, String) -> Boolean = { _, _ -> false },
    queuedMutationCount: suspend () -> Int = { 0 },
    // Awaits the Keystore decryption of a profile's token (NBC-496); never a blank placeholder.
    tokenFor: suspend (String) -> String = { id ->
        profiles.firstOrNull { it.id == id }?.token.orEmpty()
    },
) {
    var adding by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<ServerProfile?>(null) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    // The edit field is prefilled asynchronously; an untouched token is never written back
    // (a blank update keeps the stored token), so saving while it still loads is harmless.
    var tokenLoading by remember { mutableStateOf(false) }
    var tokenEdited by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<ServerProfile?>(null) }
    var confirmingHostChange by remember { mutableStateOf(false) }
    var unsyncedChangeCount by remember { mutableIntStateOf(0) }
    // Saving a different host wipes this server's cache and outbox (NBC-466): warn up front and
    // require an explicit confirmation before the update is submitted (NBC-488).
    val wipesCache = editingProfile?.let { updateWipesCache(it.id, url) } == true
    LaunchedEffect(editingProfile?.id) {
        val id = editingProfile?.id ?: return@LaunchedEffect
        tokenLoading = true
        val stored = tokenFor(id)
        if (!tokenEdited) token = stored
        tokenLoading = false
    }
    LaunchedEffect(wipesCache) {
        unsyncedChangeCount = if (wipesCache) queuedMutationCount() else 0
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    adding -> stringResource(R.string.settings_add_netbox_instance)
                    editingProfile != null -> stringResource(R.string.settings_edit_netbox_instance)
                    else -> stringResource(R.string.settings_server_connections)
                }
            )
        },
        text = {
            if (adding || editingProfile != null) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.settings_name_optional)) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null)
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(stringResource(R.string.onboarding_netbox_url)) },
                        leadingIcon = { Icon(Icons.Default.Dns, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = ServerUrlKeyboard,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = token,
                        onValueChange = {
                            token = it
                            tokenEdited = true
                        },
                        enabled = !tokenLoading,
                        supportingText =
                            if (tokenLoading) {
                                { Text(stringResource(R.string.settings_api_token_loading)) }
                            } else null,
                        label = { Text(stringResource(R.string.settings_api_token)) },
                        leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = TokenKeyboard,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (wipesCache) {
                        Spacer(Modifier.height(12.dp))
                        HostChangeWarning(unsyncedChangeCount)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (profiles.isEmpty()) {
                        Text(stringResource(R.string.settings_no_saved_netbox_instances))
                    }
                    profiles.forEach { profile ->
                        SettingsListItem(
                            modifier =
                                Modifier.clickable {
                                    onSwitch(profile.id)
                                    onDismiss()
                                },
                            leadingContent = {
                                Icon(
                                    if (profile.id == activeServerId)
                                        Icons.Default.RadioButtonChecked
                                    else Icons.Default.Dns,
                                    contentDescription = null,
                                    tint =
                                        if (profile.id == activeServerId)
                                            MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            headlineContent = { Text(profile.displayName) },
                            supportingContent = { Text(profile.baseUrl) },
                            trailingContent = {
                                Row {
                                    IconButton(
                                        onClick = {
                                            editingProfile = profile
                                            adding = false
                                            name = profile.displayName
                                            url = profile.baseUrl
                                            token = ""
                                            tokenEdited = false
                                            tokenLoading = true
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription =
                                                stringResource(
                                                    R.string.generic_edit,
                                                    profile.displayName,
                                                ),
                                        )
                                    }
                                    IconButton(onClick = { pendingRemoval = profile }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription =
                                                stringResource(
                                                    R.string.settings_remove_2,
                                                    profile.displayName,
                                                ),
                                        )
                                    }
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            adding = true
                            editingProfile = null
                            name = ""
                            url = ""
                            token = ""
                            tokenEdited = true
                            tokenLoading = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_add_server))
                    }
                }
            }
        },
        confirmButton = {
            if (adding || editingProfile != null) {
                TextButton(
                    onClick = {
                        if (wipesCache) {
                            confirmingHostChange = true
                        } else {
                            editingProfile?.let { profile ->
                                onUpdate(
                                    profile.id,
                                    url,
                                    if (tokenEdited) token else "",
                                    name.takeIf { it.isNotBlank() },
                                )
                            } ?: onAdd(url, token, name.takeIf { it.isNotBlank() })
                            adding = false
                            editingProfile = null
                            name = ""
                            url = ""
                            token = ""
                        }
                    },
                    enabled = url.isNotBlank() && token.isNotBlank() && !tokenLoading,
                ) {
                    Text(
                        stringResource(
                            if (editingProfile != null) R.string.common_save
                            else R.string.settings_add
                        )
                    )
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
            }
        },
        dismissButton =
            if (adding || editingProfile != null) {
                {
                    TextButton(
                        onClick = {
                            adding = false
                            editingProfile = null
                        }
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            } else null,
    )

    if (confirmingHostChange) {
        AlertDialog(
            onDismissRequest = { confirmingHostChange = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_change_server_host_title)) },
            text = { HostChangeWarning(unsyncedChangeCount) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingHostChange = false
                        editingProfile?.let { profile ->
                            onUpdate(
                                profile.id,
                                url,
                                if (tokenEdited) token else "",
                                name.takeIf { it.isNotBlank() },
                            )
                        }
                        adding = false
                        editingProfile = null
                        name = ""
                        url = ""
                        token = ""
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text(stringResource(R.string.settings_change_server_host_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingHostChange = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    pendingRemoval?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_remove_3, profile.displayName)) },
            text = {
                Text(stringResource(R.string.settings_this_removes_the_saved_connection))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(profile.id)
                        pendingRemoval = null
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text(stringResource(R.string.settings_remove_and_delete_cache))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
internal fun SetupQrDialog(bitmap: Bitmap, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_share_netbox_setup)) },
        text = {
            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.settings_netbox_setup_qr_code),
                    modifier = Modifier.size(280.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.settings_this_qr_code_contains_the),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

@Composable
internal fun ObjectTypeColorsDialog(
    models: List<NetBoxModelEntity>,
    accents: Map<String, ThemeAccent>,
    onAccentChanged: (String, ThemeAccent?) -> Unit,
    onDismiss: () -> Unit,
) {
    val distinctModels =
        models.distinctBy { it.endpointPath }.sortedBy { it.modelLabel.lowercase() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_object_type_colors)) },
        text = {
            if (distinctModels.isEmpty()) {
                Text(stringResource(R.string.settings_object_types_will_appear_here))
            } else {
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        stringResource(R.string.settings_choose_a_color_for_each),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    distinctModels.forEach { model ->
                        val key = model.endpointPath.trim('/')
                        var menuExpanded by remember(key) { mutableStateOf(false) }
                        val selected = accents[key]
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { menuExpanded = true }
                                .padding(top = 12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Surface(
                                color =
                                    visualColorForEndpointPath(
                                            model.endpointPath,
                                            selected,
                                            MaterialTheme.colorScheme,
                                        )
                                        .copy(alpha = 0.18f),
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Icon(
                                    AppIcons.forEndpointPath(model.endpointPath),
                                    contentDescription = null,
                                    tint =
                                        visualColorForEndpointPath(
                                            model.endpointPath,
                                            selected,
                                            MaterialTheme.colorScheme,
                                        ),
                                    modifier = Modifier.padding(8.dp),
                                )
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(model.modelLabel, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource((selected ?: ThemeAccent.System).labelRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                Icon(Icons.Default.ExpandMore, contentDescription = null)
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(ThemeAccent.System.labelRes))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Palette, contentDescription = null)
                                        },
                                        onClick = {
                                            onAccentChanged(model.endpointPath, null)
                                            menuExpanded = false
                                        },
                                    )
                                    ThemeAccent.entries
                                        .filter { it != ThemeAccent.System }
                                        .forEach { accent ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(accent.labelRes)) },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Palette,
                                                        contentDescription = null,
                                                    )
                                                },
                                                onClick = {
                                                    onAccentChanged(model.endpointPath, accent)
                                                    menuExpanded = false
                                                },
                                            )
                                        }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
        },
    )
}

/** Inline warning shown while editing a server whose new host would clear its cached data. */
@Composable
private fun HostChangeWarning(unsyncedChangeCount: Int) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            Icons.Default.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text =
                if (unsyncedChangeCount > 0) {
                    pluralStringResource(
                        R.plurals.settings_server_host_change_warning_unsynced,
                        unsyncedChangeCount,
                        unsyncedChangeCount,
                    )
                } else {
                    stringResource(R.string.settings_server_host_change_warning)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
