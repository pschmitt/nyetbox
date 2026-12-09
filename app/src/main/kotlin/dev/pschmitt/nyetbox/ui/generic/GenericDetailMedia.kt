package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.ImageViewerItem
import dev.pschmitt.nyetbox.ui.common.MediaUploadKind

@Composable
internal fun deviceTypePhotoItems(
    rows: List<FieldRow.Image>,
    title: String?,
): List<ImageViewerItem> {
    val itemTitle =
        title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.device_detail_device_type)
    return rows
        .filter { deviceTypePhotoUploadKind(it.label) != null }
        .map { row ->
            ImageViewerItem(
                url = row.url,
                title = stringResource(R.string.generic_of, row.label, itemTitle),
                metadata = listOf(stringResource(R.string.media_metadata_view) to row.label),
                canEdit = true,
                photoKind = deviceTypePhotoUploadKind(row.label),
            )
        }
}

internal fun deviceTypePhotoUploadKind(label: String): MediaUploadKind? =
    when {
        label.contains("front", ignoreCase = true) -> MediaUploadKind.DeviceTypeFront
        label.contains("rear", ignoreCase = true) -> MediaUploadKind.DeviceTypeRear
        else -> null
    }
