package dev.pschmitt.nyetbox.ui.generic

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.NyetboxCard
import dev.pschmitt.nyetbox.ui.common.NyetboxListItem
import dev.pschmitt.nyetbox.ui.common.centeredMaxWidth
import dev.pschmitt.nyetbox.ui.directory.AppIcons

/** NetBox component models that can be attached to a device. */
data class DeviceComponentKind(
    @StringRes val labelRes: Int,
    val endpointPath: String,
    val icon: ImageVector,
)

val deviceComponentKinds =
    listOf(
        component(R.string.generic_component_interface, "api/dcim/interfaces/"),
        component(R.string.generic_component_front_port, "api/dcim/front-ports/"),
        component(R.string.generic_component_rear_port, "api/dcim/rear-ports/"),
        component(R.string.generic_component_console_port, "api/dcim/console-ports/"),
        component(R.string.generic_component_power_port, "api/dcim/power-ports/"),
        component(R.string.generic_component_power_outlet, "api/dcim/power-outlets/"),
        component(R.string.generic_component_module_bay, "api/dcim/module-bays/"),
        component(R.string.generic_component_device_bay, "api/dcim/device-bays/"),
        component(R.string.generic_component_inventory_item, "api/dcim/inventory-items/"),
    )

private fun component(@StringRes labelRes: Int, endpointPath: String) =
    DeviceComponentKind(labelRes, endpointPath, AppIcons.forEndpointPath(endpointPath))

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun AddComponentScreen(
    onBack: () -> Unit,
    onComponentClick: (DeviceComponentKind) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.device_detail_add_component)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).centeredMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.generic_choose_the_component_type_to),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            items(deviceComponentKinds, key = DeviceComponentKind::endpointPath) { component ->
                val componentLabel = stringResource(component.labelRes)
                NyetboxCard(modifier = Modifier.padding(vertical = 4.dp)) {
                    NyetboxListItem(
                        leadingContent = { Icon(component.icon, contentDescription = null) },
                        headlineContent = { Text(componentLabel) },
                        supportingContent = {
                            Text(
                                stringResource(
                                    R.string.generic_create_a_on_this_device,
                                    componentLabel.lowercase(),
                                )
                            )
                        },
                        modifier = Modifier.clickable { onComponentClick(component) },
                    )
                }
            }
        }
    }
}
