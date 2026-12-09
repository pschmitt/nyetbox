package dev.pschmitt.nyetbox.ui.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.MediaUploadRepository
import java.io.File

@Composable
fun MediaUploadDialog(
    endpointPath: String,
    objectId: Int,
    onDismiss: () -> Unit,
    onUploaded: () -> Unit,
    initialKind: MediaUploadKind? = null,
    imageAttachmentId: Int? = null,
    initialUri: Uri? = null,
    initialFilename: String? = null,
    initialMimeType: String? = null,
    supportsImageAttachments: Boolean = true,
    supportsDocuments: Boolean = false,
    viewModel: MediaUploadViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val documentEndpointPath by viewModel.documentEndpointPath.collectAsStateWithLifecycle()
    val documentTypeOptions by viewModel.documentTypeOptions.collectAsStateWithLifecycle()
    val defaultKind =
        if (endpointPath == "api/dcim/device-types/") MediaUploadKind.DeviceTypeFront
        else MediaUploadKind.ImageAttachment
    var kind by remember(endpointPath, initialKind) { mutableStateOf(initialKind ?: defaultKind) }
    var selectedUri by remember(initialUri) { mutableStateOf(initialUri) }
    var selectedFilename by
        remember(initialUri, initialFilename) {
            mutableStateOf(
                (initialFilename ?: initialUri?.let { displayName(context, it) })?.let {
                    filenameForUpload(
                        it,
                        initialMimeType ?: initialUri?.let(context.contentResolver::getType),
                    )
                }
            )
        }
    val selectedMimeType =
        remember(selectedUri, initialUri, initialMimeType) {
            selectedUri?.let { uri ->
                if (uri == initialUri) initialMimeType ?: context.contentResolver.getType(uri)
                else context.contentResolver.getType(uri)
            }
        }
    var documentTypeValue by remember { mutableStateOf<String?>(null) }
    var documentTypeMenuExpanded by remember { mutableStateOf(false) }
    var kindMenuExpanded by remember { mutableStateOf(false) }

    fun setSelected(uri: Uri) {
        selectedUri = uri
        selectedFilename =
            filenameForUpload(displayName(context, uri), context.contentResolver.getType(uri))
        viewModel.clearMessage()
    }

    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let(::setSelected)
        }
    val takePhoto = rememberCameraCaptureLauncher(onCaptured = ::setSelected)

    LaunchedEffect(state.message) { if (state.message != null) selectedUri = null }

    val isDocument = kind == MediaUploadKind.Document
    val isDeviceTypePhoto =
        kind == MediaUploadKind.DeviceTypeFront || kind == MediaUploadKind.DeviceTypeRear
    val isReplacingImage = kind == MediaUploadKind.ImageAttachment && imageAttachmentId != null
    val canTakePhoto = !isDocument
    val kindOptions: List<MediaUploadKind> =
        when {
            imageAttachmentId != null -> emptyList()
            endpointPath == "api/dcim/device-types/" ->
                listOf(
                    MediaUploadKind.ImageAttachment,
                    MediaUploadKind.DeviceTypeFront,
                    MediaUploadKind.DeviceTypeRear,
                )
            supportsImageAttachments && supportsDocuments ->
                listOf(MediaUploadKind.ImageAttachment, MediaUploadKind.Document)
            else -> emptyList()
        }
    val canUpload =
        selectedUri != null && !state.isUploading && (!isDocument || documentTypeValue != null)
    val dialogTitle =
        when {
            isReplacingImage -> stringResource(R.string.common_replace_image_attachment)
            isDocument -> stringResource(R.string.common_upload_document)
            isDeviceTypePhoto -> stringResource(R.string.common_upload_device_type_photo)
            else -> stringResource(R.string.common_upload_image_attachment)
        }
    val dialogDescription =
        when {
            isReplacingImage -> stringResource(R.string.common_choose_a_replacement_image_or)
            isDocument -> stringResource(R.string.common_choose_a_document_file_and)
            isDeviceTypePhoto -> stringResource(R.string.common_choose_or_capture_the_device)
            else -> stringResource(R.string.common_choose_an_image_file_or)
        }

    AlertDialog(
        onDismissRequest = { if (!state.isUploading) onDismiss() },
        icon = {
            Icon(
                if (isDocument) Icons.Default.Description else Icons.Default.Image,
                contentDescription = null,
            )
        },
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    dialogDescription,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (kindOptions.size > 1) {
                    // Anchor the popup to the kind button rather than to the dialog's scrolling
                    // column. This keeps it directly below the trigger on phones and tablets.
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { kindMenuExpanded = true },
                            enabled = !state.isUploading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(kindIcon(kind), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(kind.labelRes))
                        }
                        DropdownMenu(
                            expanded = kindMenuExpanded,
                            onDismissRequest = { kindMenuExpanded = false },
                        ) {
                            kindOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(option.labelRes)) },
                                    onClick = {
                                        kind = option
                                        kindMenuExpanded = false
                                    },
                                    leadingIcon = {
                                        Icon(kindIcon(option), contentDescription = null)
                                    },
                                )
                            }
                        }
                    }
                }
                if (isDocument) {
                    OutlinedButton(
                        onClick = { documentTypeMenuExpanded = true },
                        enabled = !state.isUploading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            documentTypeOptions.firstOrNull { it.value == documentTypeValue }?.label
                                ?: stringResource(R.string.common_choose_document_type)
                        )
                    }
                    DropdownMenu(
                        expanded = documentTypeMenuExpanded,
                        onDismissRequest = { documentTypeMenuExpanded = false },
                    ) {
                        documentTypeOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    documentTypeValue = option.value
                                    documentTypeMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { filePicker.launch(if (isDocument) "*/*" else "image/*") },
                        enabled = !state.isUploading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (isDocument) stringResource(R.string.common_choose_document)
                            else stringResource(R.string.common_choose_image)
                        )
                    }
                    if (canTakePhoto) {
                        OutlinedButton(
                            onClick = takePhoto,
                            enabled = !state.isUploading,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.common_take_photo))
                        }
                    }
                }
                selectedUri?.let { uri ->
                    SharedMediaPreview(
                        uri = uri,
                        mimeType = selectedMimeType,
                        filename = selectedFilename,
                    )
                }
                selectedFilename?.let { Text(stringResource(R.string.common_selected, it)) }
                state.error?.let { Text(it) }
                state.message?.let { Text(it) }
                if (state.isUploading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(4.dp).width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.common_uploading))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.isUploading) {
                Text(stringResource(R.string.common_close))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val uri = selectedUri ?: return@Button
                    viewModel.upload(
                        kind = kind,
                        endpointPath = endpointPath,
                        objectId = objectId,
                        uri = uri,
                        filename =
                            filenameForUpload(selectedFilename ?: "upload", selectedMimeType),
                        documentEndpointPath = documentEndpointPath,
                        documentTypeValue = documentTypeValue,
                        imageAttachmentId = imageAttachmentId,
                        onUploaded = onUploaded,
                    )
                },
                enabled = canUpload,
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        isDocument -> stringResource(R.string.common_upload_document)
                        isReplacingImage -> stringResource(R.string.common_replace_image)
                        else -> stringResource(R.string.common_upload_image)
                    }
                )
            }
        },
    )
}

private fun kindIcon(kind: MediaUploadKind) =
    if (kind == MediaUploadKind.Document) Icons.Default.Description else Icons.Default.Image

/**
 * Camera-capture flow (permission check, capture [Uri], [ActivityResultContracts.TakePicture]
 * launcher) shared by [MediaUploadDialog]'s own "Take photo" button and [MediaCarousel]'s merged
 * "Add" chooser. Returns a trigger function: call it to request the permission if needed and launch
 * the camera, invoking [onCaptured] with the resulting file's [Uri] once a photo is taken.
 */
@Composable
internal fun rememberCameraCaptureLauncher(onCaptured: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    var captureUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
            val uri = captureUri
            if (captured && uri != null) onCaptured(uri) else if (!captured) captureUri = null
        }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val uri = createCaptureUri(context)
                captureUri = uri
                cameraLauncher.launch(uri)
            }
        }
    return {
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            val uri = createCaptureUri(context)
            captureUri = uri
            cameraLauncher.launch(uri)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

private fun createCaptureUri(context: Context): Uri {
    val directory = File(context.cacheDir, "uploads").apply { mkdirs() }
    val file = File(directory, "capture-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver
        .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
        ?.takeIf(String::isNotBlank)
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)
        ?: "upload"

private fun filenameForUpload(
    filename: String,
    mimeType: String?,
): String {
    return MediaUploadRepository.filenameWithMimeExtension(filename, mimeType)
}
