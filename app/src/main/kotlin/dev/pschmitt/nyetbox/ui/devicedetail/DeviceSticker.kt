package dev.pschmitt.nyetbox.ui.devicedetail

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.qrsetup.QrBitmap
import dev.pschmitt.nyetbox.ui.common.formatNetBoxDateTime
import dev.pschmitt.nyetbox.ui.theme.OnTape
import dev.pschmitt.nyetbox.ui.theme.TapeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QR_PIXELS = 256

/** The device's label as it is stuck on the device, with the code another phone can scan. */
@Composable
internal fun DeviceSticker(
    name: String,
    assetTag: String?,
    model: String?,
    url: String?,
    modifier: Modifier = Modifier,
) {
    val code by
        produceState<ImageBitmap?>(initialValue = null, url) {
            value = url?.let {
                withContext(Dispatchers.Default) {
                    runCatching { QrBitmap.encode(it, QR_PIXELS).asImageBitmap() }.getOrNull()
                }
            }
        }
    Surface(
        color = TapeColor.Device.background,
        contentColor = OnTape,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().testTag("e2e-device-sticker"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            code?.let {
                Image(
                    bitmap = it,
                    contentDescription = stringResource(R.string.device_sticker_code),
                    filterQuality = FilterQuality.None,
                    // White becomes the colour of the tape, black stays black.
                    colorFilter = ColorFilter.tint(TapeColor.Device.background, BlendMode.Multiply),
                    modifier = Modifier.size(96.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
                assetTag?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium)
                }
                model?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** From here on both buttons need the full width for their label. */
private const val STACK_BUTTONS_FROM_FONT_SCALE = 1.3f

/** Where NetBox says the device is, "It is here" and "Moved", and when somebody last said so. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocationCheck(
    rackName: String?,
    position: Double?,
    siteName: String?,
    confirmation: LocationConfirmation?,
    isSaving: Boolean,
    onConfirm: () -> Unit,
    onMoved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stacked = LocalDensity.current.fontScale >= STACK_BUTTONS_FROM_FONT_SCALE
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        placeLabel(rackName, position, siteName)?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(it, style = MaterialTheme.typography.titleMedium)
            }
        }
        FlowRow(
            maxItemsInEachRow = if (stacked) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Button(
                onClick = onConfirm,
                enabled = !isSaving,
                modifier =
                    Modifier.weight(2f).heightIn(min = 52.dp).testTag("e2e-confirm-location"),
            ) {
                if (isSaving) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.device_location_confirm))
            }
            OutlinedButton(
                onClick = onMoved,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) {
                Icon(
                    Icons.Default.EditLocationAlt,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.device_location_moved), maxLines = 1)
            }
        }
        Text(
            when {
                confirmation == null -> stringResource(R.string.device_location_never_confirmed)
                confirmation.created == null ->
                    stringResource(R.string.device_location_confirmation_waiting)
                else ->
                    stringResource(
                        R.string.device_location_last_confirmed,
                        formatNetBoxDateTime(confirmation.created),
                    )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "Rack B04, unit 41"; a device outside a rack shows its site. */
@Composable
private fun placeLabel(rackName: String?, position: Double?, siteName: String?): String? {
    val rack = rackName?.takeIf(String::isNotBlank)
    return when {
        rack == null -> siteName?.takeIf(String::isNotBlank)
        position == null -> rack
        else -> stringResource(R.string.device_place_in_rack, rack, formatRackUnit(position))
    }
}
