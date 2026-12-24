package dev.pschmitt.nyetbox.ui.stocktake

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.scanner.NetBoxTarget
import dev.pschmitt.nyetbox.ui.common.AppMessages
import dev.pschmitt.nyetbox.ui.common.centeredMaxWidth
import dev.pschmitt.nyetbox.ui.devicedetail.breakableName
import dev.pschmitt.nyetbox.ui.devicedetail.formatRackUnit
import dev.pschmitt.nyetbox.ui.scanner.ScannerPanel
import dev.pschmitt.nyetbox.ui.theme.OnTape
import dev.pschmitt.nyetbox.ui.theme.TapeColor

/** Scan or tick what is in a rack. Found devices look like their sticker, the others stay grey. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StocktakeScreen(
    onBack: () -> Unit,
    onOpenDevice: (Int) -> Unit,
    viewModel: StocktakeViewModel = hiltViewModel(),
) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val misplaced by viewModel.misplaced.collectAsStateWithLifecycle()
    val lastScan by viewModel.lastScan.collectAsStateWithLifecycle()
    val isFinishing by viewModel.isFinishing.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val finished by viewModel.finished.collectAsStateWithLifecycle()
    var scanning by rememberSaveable { mutableStateOf(false) }
    var askFinish by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            // Only now: clearing it restarts this effect, which would dismiss the snackbar.
            viewModel.messageShown()
        }
    }
    LaunchedEffect(finished) {
        finished?.let {
            AppMessages.post(it)
            onBack()
        }
    }
    BackHandler(enabled = scanning) { scanning = false }

    val found = rows.orEmpty().count { it.found }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.stocktake_title, viewModel.route.rackName))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (found > 0) {
                        IconButton(onClick = viewModel::startOver, enabled = !isFinishing) {
                            Icon(
                                Icons.Default.RestartAlt,
                                contentDescription = stringResource(R.string.stocktake_start_over),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!rows.isNullOrEmpty()) {
                StocktakeActions(
                    scanning = scanning,
                    canFinish = found > 0,
                    isFinishing = isFinishing,
                    onScan = { scanning = !scanning },
                    onFinish = { askFinish = true },
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (scanning) {
                ScannerPanel(
                    onTargetFound = { target ->
                        if (target is NetBoxTarget.Device) viewModel.onDeviceScanned(target.id)
                        else viewModel.onOtherCodeScanned()
                    },
                    keepScanning = true,
                    allowServerSwitch = false,
                    onNothingFound = viewModel::onNothingFound,
                    onAmbiguous = viewModel::onAmbiguousSerial,
                    modifier =
                        Modifier.padding(horizontal = 16.dp)
                            .clip(MaterialTheme.shapes.extraLarge)
                            .weight(1f)
                            .fillMaxWidth(),
                )
                lastScan?.let { ScanAnswer(it) }
            }
            StocktakeList(
                rows = rows,
                misplaced = misplaced,
                enabled = !isFinishing,
                onToggle = viewModel::toggle,
                onOpenDevice = onOpenDevice,
                onDismissMisplaced = viewModel::dismissMisplaced,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (askFinish) {
        FinishDialog(
            found = found,
            missing = rows.orEmpty().size - found,
            onConfirm = {
                askFinish = false
                scanning = false
                viewModel.finish()
            },
            onDismiss = { askFinish = false },
        )
    }
}

@Composable
private fun StocktakeList(
    rows: List<StocktakeRow>?,
    misplaced: List<MisplacedDevice>,
    enabled: Boolean,
    onToggle: (Int) -> Unit,
    onOpenDevice: (Int) -> Unit,
    onDismissMisplaced: (Int) -> Unit,
    modifier: Modifier,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxSize().centeredMaxWidth().testTag("e2e-stocktake"),
    ) {
        item {
            val found = rows.orEmpty().count { it.found }
            Text(
                when {
                    rows == null -> stringResource(R.string.dashboard_loading)
                    rows.isEmpty() -> stringResource(R.string.stocktake_empty)
                    found == rows.size -> stringResource(R.string.stocktake_complete, found)
                    else ->
                        stringResource(
                            R.string.stocktake_progress,
                            found,
                            rows.size,
                            rows.size - found,
                        )
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        items(rows.orEmpty(), key = { it.deviceId }) { row ->
            ExpectedDevice(row, enabled) { onToggle(row.deviceId) }
        }
        if (misplaced.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.stocktake_not_expected),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp).semantics { heading() },
                )
            }
            items(misplaced, key = { "misplaced-${it.deviceId}" }) { device ->
                MisplacedCard(
                    device,
                    onOpen = { onOpenDevice(device.deviceId) },
                    onDismiss = { onDismissMisplaced(device.deviceId) },
                )
            }
        }
    }
}

@Composable
private fun ExpectedDevice(row: StocktakeRow, enabled: Boolean, onToggle: () -> Unit) {
    val unit = row.position?.let(::formatRackUnit)
    Surface(
        shape = MaterialTheme.shapes.large,
        color =
            if (row.found) TapeColor.Device.background
            else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (row.found) OnTape else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.toggleable(
                        value = row.found,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = { onToggle() },
                    )
                    .heightIn(min = 60.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Icon(
                if (row.found) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    breakableName(row.name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        unit == null && row.found -> stringResource(R.string.stocktake_found)
                        unit == null -> stringResource(R.string.stocktake_open)
                        row.found -> stringResource(R.string.stocktake_unit_found, unit)
                        else -> stringResource(R.string.stocktake_unit_open, unit)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun MisplacedCard(device: MisplacedDevice, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                breakableName(device.name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                device.place?.let { stringResource(R.string.stocktake_belongs_to, it) }
                    ?: stringResource(R.string.stocktake_belongs_nowhere),
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow {
                CardAction(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    stringResource(R.string.common_open, device.name),
                    onOpen,
                )
                CardAction(
                    Icons.Default.Close,
                    stringResource(R.string.common_dismiss),
                    onDismiss,
                )
            }
        }
    }
}

@Composable
private fun CardAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(
            icon,
            contentDescription = null,
            Modifier.size(18.dp),
            tint = LocalContentColor.current,
        )
        Spacer(Modifier.width(8.dp))
        Text(label, color = LocalContentColor.current)
    }
}

/** What the last code was, right below the camera where the user is looking. */
@Composable
private fun ScanAnswer(scan: StocktakeScan) {
    Text(
        when (scan) {
            is StocktakeScan.Expected -> stringResource(R.string.stocktake_scanned, scan.name)
            is StocktakeScan.Misplaced ->
                stringResource(R.string.stocktake_scanned_misplaced, scan.device.name)
            is StocktakeScan.Ambiguous ->
                stringResource(R.string.stocktake_scanned_ambiguous, scan.serial)
        },
        style = MaterialTheme.typography.titleMedium,
        color =
            if (scan is StocktakeScan.Expected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.error,
        modifier =
            Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp).semantics {
                liveRegion = LiveRegionMode.Polite
            },
    )
}

@Composable
private fun StocktakeActions(
    scanning: Boolean,
    canFinish: Boolean,
    isFinishing: Boolean,
    onScan: () -> Unit,
    onFinish: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier =
                Modifier.navigationBarsPadding()
                    .centeredMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                stringResource(R.string.stocktake_offline_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onScan,
                    enabled = !isFinishing,
                    modifier = Modifier.heightIn(min = 52.dp).weight(1f),
                ) {
                    Icon(
                        if (scanning) Icons.Default.VideocamOff else Icons.Default.QrCodeScanner,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (scanning) R.string.stocktake_stop_scanning
                            else R.string.stocktake_scan_next
                        )
                    )
                }
                OutlinedButton(
                    onClick = onFinish,
                    enabled = canFinish && !isFinishing,
                    modifier = Modifier.heightIn(min = 52.dp),
                ) {
                    if (isFinishing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Check, contentDescription = null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.stocktake_finish))
                }
            }
        }
    }
}

@Composable
private fun FinishDialog(
    found: Int,
    missing: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stocktake_finish_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(pluralStringResource(R.plurals.stocktake_finish_text, found, found))
                if (missing > 0) Text(stringResource(R.string.stocktake_finish_missing))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.stocktake_finish))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
