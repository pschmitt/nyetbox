package dev.pschmitt.nyetbox.ui.devicedetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.NyetboxCard

private const val PORTS_PER_ROW = 8

/** More than this and the grid pushes the rest of the page away, so it starts folded. */
private const val PORTS_WHEN_FOLDED = 48

private val PortShape = RoundedCornerShape(12.dp)

/** The front of the device: every socket, which ones have a cable, and where that cable goes. */
@Composable
internal fun DevicePortGrid(
    ports: List<DevicePort>,
    onOpenPort: (DevicePort) -> Unit,
    onTraceCable: (cableId: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (ports.isEmpty()) return
    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var unfolded by rememberSaveable { mutableStateOf(false) }
    val details = remember { BringIntoViewRequester() }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(taps) {
        if (taps > 0) {
            // The details of the tapped port have to be laid out first.
            withFrameNanos {}
            details.bringIntoView()
        }
    }
    val selected =
        ports.firstOrNull { it.id == selectedId }
            ?: ports.firstOrNull { it.cableId != null }
            ?: ports.first()
    val shown = if (unfolded) ports else ports.take(PORTS_WHEN_FOLDED)
    NyetboxCard(modifier = modifier.testTag("e2e-port-grid")) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                groupPorts(shown).forEach { group ->
                    group.title?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                        )
                    }
                    group.ports.chunked(PORTS_PER_ROW).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { port ->
                                PortSquare(
                                    port = port,
                                    selected = port.id == selected.id,
                                    onClick = {
                                        selectedId = port.id
                                        taps++
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(PORTS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (ports.size > PORTS_WHEN_FOLDED) {
                TextButton(onClick = { unfolded = !unfolded }) {
                    Icon(
                        if (unfolded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (unfolded) stringResource(R.string.device_ports_show_fewer)
                        else stringResource(R.string.device_ports_show_all, ports.size)
                    )
                }
            }
            Box(Modifier.bringIntoViewRequester(details)) {
                SelectedPort(
                    selected,
                    onOpen = { onOpenPort(selected) },
                    onTraceCable = onTraceCable,
                )
            }
        }
    }
}

@Composable
private fun PortSquare(
    port: DevicePort,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val cabled = port.cableId != null
    val state =
        when {
            cabled -> stringResource(R.string.device_port_cabled)
            !port.enabled -> stringResource(R.string.device_port_disabled)
            else -> stringResource(R.string.device_port_free)
        }
    val description = stringResource(R.string.device_port_description, port.name, state)
    Surface(
        shape = PortShape,
        color = if (cabled) colors.primaryContainer else colors.surfaceContainerLowest,
        contentColor =
            when {
                cabled -> colors.onPrimaryContainer
                port.enabled -> colors.onSurface
                else -> colors.onSurface.copy(alpha = 0.5f)
            },
        border =
            if (selected) BorderStroke(3.dp, colors.primary)
            else BorderStroke(1.dp, colors.outlineVariant),
        modifier =
            modifier
                .clip(PortShape)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .semantics { contentDescription = description },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.heightIn(min = 44.dp).clearAndSetSemantics {},
        ) {
            Text(
                port.shortLabel,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SelectedPort(
    port: DevicePort,
    onOpen: () -> Unit,
    onTraceCable: (cableId: Int) -> Unit,
) {
    // Below each other, not side by side: with a large font or a long name both need the width.
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onOpen) {
            Icon(
                Icons.Default.Cable,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                port.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            portDestination(port),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        port.cableId?.let { cableId ->
            Button(onClick = { onTraceCable(cableId) }, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    Icons.Default.Cable,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.device_port_trace))
            }
        }
    }
}

@Composable
private fun portDestination(port: DevicePort): String =
    when {
        port.farDevice != null && port.farPort != null ->
            stringResource(R.string.device_port_goes_to_port, port.farDevice, port.farPort)
        port.farPort != null -> stringResource(R.string.device_port_goes_to, port.farPort)
        port.cableId != null -> stringResource(R.string.device_port_far_end_unknown)
        !port.enabled -> stringResource(R.string.device_port_disabled)
        else -> stringResource(R.string.device_port_free)
    }
