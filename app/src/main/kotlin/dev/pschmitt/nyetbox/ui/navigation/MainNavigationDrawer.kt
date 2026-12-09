package dev.pschmitt.nyetbox.ui.navigation

import androidx.compose.material3.DrawerState
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.ui.directory.Sidebar
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** Application drawer shell kept separate from lifecycle/intent orchestration in MainActivity. */
@Composable
internal fun MainNavigationDrawer(
    drawerState: DrawerState,
    onDeviceListClick: () -> Unit,
    onModelClick: (NetBoxModelEntity) -> Unit,
    onTopologyClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onAboutClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    fun dismissKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    fun closeThen(action: () -> Unit) {
        // The sidebar's section search keeps focus otherwise, leaving the IME open over the
        // destination screen.
        dismissKeyboard()
        scope.launch { drawerState.close() }
        action()
    }
    // Same for closing the drawer by swipe, scrim tap or back - but only on an actual open ->
    // closed transition, so a screen's own autofocus at launch is left alone.
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.isClosed }.drop(1).filter { it }.collect { dismissKeyboard() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            Sidebar(
                onDeviceListClick = { closeThen(onDeviceListClick) },
                onModelClick = { model -> closeThen { onModelClick(model) } },
                onTopologyClick = { closeThen(onTopologyClick) },
                onSettingsClick = { closeThen(onSettingsClick) },
                onAboutClick = { closeThen(onAboutClick) },
            )
        },
        content = content,
    )
}
