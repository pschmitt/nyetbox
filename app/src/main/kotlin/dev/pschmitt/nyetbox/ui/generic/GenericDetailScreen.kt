package dev.pschmitt.nyetbox.ui.generic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.ImageAttachmentEntity
import dev.pschmitt.nyetbox.data.repository.CachedDocument
import dev.pschmitt.nyetbox.data.repository.DeleteSubmission
import dev.pschmitt.nyetbox.data.repository.RackFace
import dev.pschmitt.nyetbox.data.repository.hiddenFieldObjectKey
import dev.pschmitt.nyetbox.data.schema.AssetTagState
import dev.pschmitt.nyetbox.data.schema.Humanize
import dev.pschmitt.nyetbox.ui.common.AppMessages
import dev.pschmitt.nyetbox.ui.common.CommentCard
import dev.pschmitt.nyetbox.ui.common.DeleteConfirmationDialog
import dev.pschmitt.nyetbox.ui.common.FieldActionDialog
import dev.pschmitt.nyetbox.ui.common.ImageAttachmentEntitySaver
import dev.pschmitt.nyetbox.ui.common.ImageViewerDialog
import dev.pschmitt.nyetbox.ui.common.ImageViewerItem
import dev.pschmitt.nyetbox.ui.common.ItemDetailScaffold
import dev.pschmitt.nyetbox.ui.common.ItemDetailTab
import dev.pschmitt.nyetbox.ui.common.ItemDetailTabLayout
import dev.pschmitt.nyetbox.ui.common.ItemDetailTopBar
import dev.pschmitt.nyetbox.ui.common.JournalEntryEditorDialog
import dev.pschmitt.nyetbox.ui.common.JournalEntryUiSaver
import dev.pschmitt.nyetbox.ui.common.MatterPairingCodeDialog
import dev.pschmitt.nyetbox.ui.common.MediaCarousel
import dev.pschmitt.nyetbox.ui.common.MediaUploadDialog
import dev.pschmitt.nyetbox.ui.common.MediaUploadKind
import dev.pschmitt.nyetbox.ui.common.PrintLabelDialog
import dev.pschmitt.nyetbox.ui.common.PrintLabelRequest
import dev.pschmitt.nyetbox.ui.common.PrintLabelRequestSaver
import dev.pschmitt.nyetbox.ui.common.SuppressiblePullToRefreshBox
import dev.pschmitt.nyetbox.ui.common.SvgDiagramView
import dev.pschmitt.nyetbox.ui.common.SyncPulseIcon
import dev.pschmitt.nyetbox.ui.common.deleteResultMessage
import dev.pschmitt.nyetbox.ui.common.detailAccentFor
import dev.pschmitt.nyetbox.ui.common.displayName
import dev.pschmitt.nyetbox.ui.common.fileViewIntent
import dev.pschmitt.nyetbox.ui.common.formatNetBoxDateTime
import dev.pschmitt.nyetbox.ui.common.journalKindPresentation
import dev.pschmitt.nyetbox.ui.common.objectTypeLabel
import dev.pschmitt.nyetbox.ui.common.shareIntent
import dev.pschmitt.nyetbox.ui.common.toImageViewerItem
import dev.pschmitt.nyetbox.ui.directory.AppIcons

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GenericDetailScreen(
    highlightDeviceId: Int? = null,
    onBack: () -> Unit,
    onNavigateToReference: (endpointPath: String, id: Int, breadcrumb: String?) -> Unit,
    onCreateLinkedItem:
        (
            fieldKey: String,
            endpointPath: String,
            label: String,
            reopenFocusedEditor: Boolean,
        ) -> Unit,
    onAddComponent: () -> Unit,
    onAddDeviceToRack: (siteId: Int?, rackId: Int, position: Int, face: String) -> Unit,
    onStocktake: (rackId: Int, rackName: String) -> Unit,
    onOpenRack: (rackId: Int, deviceId: Int) -> Unit,
    onChangeDiffClick: (changeId: Int) -> Unit,
    viewModel: GenericDetailViewModel = hiltViewModel(),
) {
    val title by viewModel.title.collectAsStateWithLifecycle()
    val assetTag by viewModel.assetTag.collectAsStateWithLifecycle()
    val hasCheckedCache by viewModel.hasCheckedCache.collectAsStateWithLifecycle()
    val journalTabReady by viewModel.journalTabReady.collectAsStateWithLifecycle()
    val fields by viewModel.fields.collectAsStateWithLifecycle()
    val editableFields by viewModel.editableFields.collectAsStateWithLifecycle()
    val referenceOptions by viewModel.referenceOptions.collectAsStateWithLifecycle()
    val choiceOptions by viewModel.choiceOptions.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val isDeleting by viewModel.isDeleting.collectAsStateWithLifecycle()
    val deleteResult by viewModel.deleteResult.collectAsStateWithLifecycle()
    val bookmark by viewModel.bookmark.collectAsStateWithLifecycle()
    val isTogglingBookmark by viewModel.isTogglingBookmark.collectAsStateWithLifecycle()
    val isEditing by viewModel.isEditing.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val refreshedMessage by viewModel.refreshedMessage.collectAsStateWithLifecycle()
    val refreshToastMessage by viewModel.refreshToastMessage.collectAsStateWithLifecycle()
    val webUrl by viewModel.webUrl.collectAsStateWithLifecycle()
    val netboxBaseUrl by viewModel.netboxBaseUrl.collectAsStateWithLifecycle()
    val isDownloading by viewModel.isDownloading.collectAsStateWithLifecycle()
    val fileToOpen by viewModel.fileToOpen.collectAsStateWithLifecycle()
    val journalEntries by viewModel.journalEntries.collectAsStateWithLifecycle()
    val changelog by viewModel.changelog.collectAsStateWithLifecycle()
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val documentDeleteResult by viewModel.documentDeleteResult.collectAsStateWithLifecycle()
    val documentPluginAvailable by viewModel.documentPluginAvailable.collectAsStateWithLifecycle()
    val supportsImageAttachments by viewModel.supportsImageAttachments.collectAsStateWithLifecycle()
    val supportsDocuments by viewModel.supportsDocuments.collectAsStateWithLifecycle()
    val imageAttachments by viewModel.imageAttachments.collectAsStateWithLifecycle()
    val journalMutationState by viewModel.journalMutationState.collectAsStateWithLifecycle()
    val hiddenFieldKeys by viewModel.hiddenFieldKeys.collectAsStateWithLifecycle()
    val objectTypeAccent by viewModel.objectTypeAccent.collectAsStateWithLifecycle()
    val frontElevation by viewModel.frontElevation.collectAsStateWithLifecycle()
    val rearElevation by viewModel.rearElevation.collectAsStateWithLifecycle()
    val rackDevicePreviews by viewModel.rackDevicePreviews.collectAsStateWithLifecycle()
    val offlineDeviceIds by viewModel.offlineDeviceIds.collectAsStateWithLifecycle()
    val rackSite by viewModel.rackSite.collectAsStateWithLifecycle()
    val otherRacks by viewModel.otherRacks.collectAsStateWithLifecycle()
    val traceSegments by viewModel.traceSegments.collectAsStateWithLifecycle()
    val tracePlaces by viewModel.tracePlaces.collectAsStateWithLifecycle()
    val traceCableFacts by viewModel.traceCableFacts.collectAsStateWithLifecycle()
    val rackElevationSvg by viewModel.rackElevationSvg.collectAsStateWithLifecycle()
    val traceSvg by viewModel.traceSvg.collectAsStateWithLifecycle()
    val relatedTarget by viewModel.relatedTarget.collectAsStateWithLifecycle()
    val relatedObjects by viewModel.relatedObjects.collectAsStateWithLifecycle()
    val relatedPreviewUrls by viewModel.relatedPreviewUrls.collectAsStateWithLifecycle()
    val isRelatedRefreshing by viewModel.isRelatedRefreshing.collectAsStateWithLifecycle()
    val editDraftValues by viewModel.editDraftValues.collectAsStateWithLifecycle()
    val linkedCreateResult by viewModel.linkedCreateResult.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val assetTagLabel = stringResource(R.string.device_detail_asset_tag)
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }

    var copiedMessage by remember { mutableStateOf<String?>(null) }
    var printRequest by
        rememberSaveable(stateSaver = PrintLabelRequestSaver) {
            mutableStateOf<PrintLabelRequest?>(null)
        }
    var showMediaUpload by rememberSaveable { mutableStateOf(false) }
    var mediaUploadInitialKind by rememberSaveable { mutableStateOf<MediaUploadKind?>(null) }
    var mediaUploadInitialUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var imageAttachmentAction by
        rememberSaveable(stateSaver = ImageAttachmentEntitySaver) {
            mutableStateOf<ImageAttachmentEntity?>(null)
        }
    var imageAttachmentToEdit by
        rememberSaveable(stateSaver = ImageAttachmentEntitySaver) {
            mutableStateOf<ImageAttachmentEntity?>(null)
        }
    var showJournalEditor by rememberSaveable { mutableStateOf(false) }
    var journalEditorKind by rememberSaveable { mutableStateOf<String?>(null) }
    var journalEditorEntry by
        rememberSaveable(stateSaver = JournalEntryUiSaver) { mutableStateOf<JournalEntryUi?>(null) }
    var imageViewer by remember { mutableStateOf<Pair<List<ImageViewerItem>, Int>?>(null) }
    var matterPairingCode by rememberSaveable { mutableStateOf<String?>(null) }
    var actionMenuExpanded by remember { mutableStateOf(false) }
    var showDeleteConfirmation by rememberSaveable { mutableStateOf(false) }
    var showHiddenFields by rememberSaveable { mutableStateOf(false) }
    var showRackElevationSvg by rememberSaveable { mutableStateOf(false) }
    var showTraceSvg by rememberSaveable { mutableStateOf(false) }
    var fieldActionLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingEdits by remember { mutableStateOf<Map<String, Pair<EditFieldKind, String>>?>(null) }
    var pendingEditFieldKey by remember { mutableStateOf<String?>(null) }
    var focusedEditFieldKey by remember { mutableStateOf<String?>(null) }
    var focusedEditValue by remember { mutableStateOf("") }
    var routeFocusHandled by rememberSaveable { mutableStateOf(false) }
    var automaticEditStarted by rememberSaveable { mutableStateOf(false) }
    // Racks and cables open on their drawing.
    var selectedTab by rememberSaveable {
        mutableIntStateOf(if (viewModel.isRack || viewModel.isCable) 1 else 0)
    }
    var openChangelogRequested by rememberSaveable { mutableStateOf(false) }
    val hiddenObjectKey = hiddenFieldObjectKey(viewModel.route.endpointPath)
    val isRouteFocusedEditor = viewModel.route.focusFieldKey != null
    val hiddenFieldsForObject = hiddenFieldKeys.filter { it.startsWith("$hiddenObjectKey/") }
    val visibleFields =
        visibleFieldRows(
            fields,
            viewModel.route.endpointPath,
            hiddenFieldKeys,
            showHiddenFields,
        )
    val statusField =
        visibleFields.firstOrNull { it.label.equals("Status", ignoreCase = true) }
            as? FieldRow.PlainText
    val visibleOverviewFields = visibleFields.filterNot { it == statusField }
    val deviceTypePhotoRows =
        if (viewModel.isDeviceType) visibleOverviewFields.filterIsInstance<FieldRow.Image>()
        else emptyList()
    val detailOverviewFields = visibleOverviewFields.filterNot {
        viewModel.isDeviceType && it is FieldRow.Image
    }
    val imageAttachmentViewerItems = imageAttachments.map {
        it.toImageViewerItem(LocalContext.current)
    }
    // Resolved off the main thread by the ViewModel (NBC-480) - no file-system probing or PDF page
    // counting while composing.
    val documentMedia by viewModel.documentMedia.collectAsStateWithLifecycle()
    val documentViewerItems: Map<CachedDocument, ImageViewerItem> = documentMedia.viewerItems
    val deviceTypePhotoViewerItems = deviceTypePhotoItems(deviceTypePhotoRows, title)
    val mediaViewerItems = imageAttachmentViewerItems + documentViewerItems.values
    val allMediaViewerItems = deviceTypePhotoViewerItems + mediaViewerItems
    val deviceTypePreviewIndex =
        deviceTypePhotoRows
            .indexOfFirst { it.label.contains("front", ignoreCase = true) }
            .takeIf { it >= 0 }
            ?.coerceAtMost(deviceTypePhotoViewerItems.lastIndex)
            ?: deviceTypePhotoViewerItems.indices.firstOrNull()
            ?: -1
    val deviceTypePreview = deviceTypePhotoViewerItems.getOrNull(deviceTypePreviewIndex)
    val deviceTypePreviewLabel = deviceTypePhotoRows.getOrNull(deviceTypePreviewIndex)?.label
    val openDeviceTypePreview = {
        if (deviceTypePreviewIndex >= 0) {
            imageViewer = allMediaViewerItems to deviceTypePreviewIndex
        }
    }
    val onDeviceTypePreviewLongPress = {
        if (deviceTypePreviewLabel != null) {
            fieldActionLabel = deviceTypePreviewLabel
        } else if (viewModel.isDeviceType) {
            // The identity card's placeholder is also the entry point for the first photo. The
            // upload dialog defaults to the front face and still lets the user switch to rear.
            mediaUploadInitialKind = MediaUploadKind.DeviceTypeFront
            showMediaUpload = true
        }
    }
    val modelLabel =
        endpointModelLabel(
            viewModel.route.endpointPath,
            stringResource(R.string.common_details),
        )
    val detailAccent =
        MaterialTheme.colorScheme.detailAccentFor(viewModel.route.endpointPath, objectTypeAccent)
    val focusedEditField = focusedEditFieldKey?.let { key ->
        editableFields.firstOrNull { it.key == key }
    }
    LaunchedEffect(isEditing, editableFields) {
        if (isEditing) viewModel.initializeEditDraftIfNeeded()
    }
    LaunchedEffect(linkedCreateResult, editableFields) {
        val result = linkedCreateResult ?: return@LaunchedEffect
        val field = editableFields.firstOrNull { it.key == result.fieldKey }
        if (field != null && field.referenceEndpointPath == result.endpointPath) {
            val nextValue =
                if (field.kind == EditFieldKind.MULTI_REFERENCE) {
                    selectedValuesToJson(
                        (selectedValuesFromJson(editDraftValues[field.key] ?: field.value) +
                                result.id.toString())
                            .distinct()
                    )
                } else {
                    result.id.toString()
                }
            viewModel.addReferenceOption(
                field.key,
                EditOption(result.id.toString(), result.display),
            )
            if (result.reopenFocusedEditor) {
                focusedEditFieldKey = field.key
                focusedEditValue = nextValue
                viewModel.startFieldEditing(field.key)
            } else {
                viewModel.setEditDraftValue(field.key, nextValue)
            }
        }
        viewModel.consumeLinkedCreateResult()
    }
    LaunchedEffect(viewModel.route.focusFieldKey, editableFields) {
        val fieldKey = viewModel.route.focusFieldKey ?: return@LaunchedEffect
        if (
            shouldLaunchRouteFocusedEditor(
                routeFocusHandled = routeFocusHandled,
                focusFieldKey = fieldKey,
                focusedEditFieldKey = focusedEditFieldKey,
                hasPendingEdits = pendingEdits != null,
            )
        ) {
            editableFields
                .firstOrNull { it.key == fieldKey }
                ?.let { field ->
                    routeFocusHandled = true
                    focusedEditFieldKey = field.key
                    focusedEditValue = field.value
                    viewModel.startFieldEditing(field.key)
                }
        }
    }
    LaunchedEffect(viewModel.route.startInEdit, title, editableFields) {
        if (
            viewModel.route.startInEdit &&
                !automaticEditStarted &&
                title != null &&
                editableFields.isNotEmpty()
        ) {
            automaticEditStarted = true
            viewModel.startEditing()
        }
    }

    LaunchedEffect(errorMessage) {
        val message = errorMessage ?: return@LaunchedEffect
        // While editing, the bold inline banner in EditForm below is the primary signal - a
        // Snackbar on top of that (and, on smaller screens, behind the open keyboard) is both
        // redundant and easy to miss, and dismissing it here would also clear the banner before
        // the user has a chance to read it. Outside of editing (e.g. a refresh failure), the
        // Snackbar is still the only signal.
        if (!isEditing) {
            snackbarHostState.showSnackbar(message)
            viewModel.errorShown()
        }
    }

    LaunchedEffect(documentDeleteResult) {
        val result = documentDeleteResult ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            if (result == DeleteSubmission.Queued)
                resources.getString(R.string.common_document_deletion_queued)
            else resources.getString(R.string.common_document_deleted)
        )
        viewModel.documentDeleteResultShown()
    }

    LaunchedEffect(refreshedMessage) {
        refreshedMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.refreshedMessageShown()
        }
    }

    LaunchedEffect(refreshToastMessage) {
        refreshToastMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.refreshToastShown()
        }
    }

    LaunchedEffect(journalMutationState.message) {
        journalMutationState.message?.let {
            showJournalEditor = false
            snackbarHostState.showSnackbar(it)
            viewModel.journalMutationMessageShown()
        }
    }

    LaunchedEffect(deleteResult) {
        deleteResult?.let { result ->
            showDeleteConfirmation = false
            AppMessages.post(deleteResultMessage(context, result))
            viewModel.deleteResultShown()
            onBack()
        }
    }

    LaunchedEffect(copiedMessage) {
        copiedMessage?.let {
            snackbarHostState.showSnackbar(it)
            copiedMessage = null
        }
    }

    val onCopyValue: (String, String) -> Unit = { label, value ->
        context
            .getSystemService<ClipboardManager>()
            ?.setPrimaryClip(ClipData.newPlainText(label, value))
        copiedMessage = resources.getString(R.string.common_copied, label)
    }

    LaunchedEffect(fileToOpen) {
        val file = fileToOpen ?: return@LaunchedEffect
        runCatching { context.startActivity(fileViewIntent(context, file)) }
            .onFailure {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.common_no_app_found_to_open, file.name)
                )
            }
        viewModel.fileOpened()
    }

    // Racks always have the elevation as their second tab.
    val showsStocktake =
        viewModel.isRack && selectedTab == 1 && !isEditing && rackDevicePreviews.isNotEmpty()
    ItemDetailScaffold(
        snackbarHostState = snackbarHostState,
        // In the scaffold's own slot, so that a message pushes it up instead of covering it.
        floatingActionButton = {
            if (showsStocktake)
                ExtendedFloatingActionButton(
                    onClick = { onStocktake(viewModel.route.id, title.orEmpty()) },
                    // The button hides its text from screen readers and relies on the icon.
                    icon = {
                        Icon(
                            Icons.Default.Checklist,
                            contentDescription = stringResource(R.string.stocktake_start),
                        )
                    },
                    text = { Text(stringResource(R.string.stocktake_start)) },
                )
        },
        topBar = {
            ItemDetailTopBar(
                onBack = onBack,
                isEditing = isEditing,
                onCancelEditing = viewModel::cancelEditing,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SyncPulseIcon(
                            AppIcons.forEndpointPath(viewModel.route.endpointPath),
                            tint = detailAccent,
                            syncing = isRefreshing,
                        )
                        Column(modifier = Modifier.padding(start = 8.dp)) {
                            Text(
                                title
                                    ?: objectTypeLabel(
                                        modelLabel,
                                        viewModel.route.endpointPath,
                                        stringResource(R.string.common_object),
                                    ),
                                maxLines = 1,
                            )
                            if (viewModel.route.breadcrumb != null) {
                                Text(
                                    stringResource(
                                        R.string.generic_from,
                                        viewModel.route.breadcrumb,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (isEditing) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            IconButton(
                                onClick = {
                                    val kindByKey = editableFields.associateBy { it.key }
                                    // Only the fields actually changed from their original value -
                                    // editDraftValues holds the *entire* form's current state (it's
                                    // seeded from every editable field when entering edit mode),
                                    // so PATCHing all of it back unconditionally resends untouched
                                    // fields too. Beyond the unnecessary noise in NetBox's own
                                    // change log, this can outright break the save: a field NetBox
                                    // computes itself (e.g. an absolute media URL) may reject being
                                    // resent as-is even when nothing about it changed.
                                    val edits =
                                        editDraftValues
                                            .mapNotNull { (key, value) ->
                                                kindByKey[key]?.let { field ->
                                                    if (value != field.value)
                                                        key to (field.kind to value)
                                                    else null
                                                }
                                            }
                                            .toMap()
                                    if (edits.isEmpty()) {
                                        viewModel.save(emptyMap())
                                    } else {
                                        pendingEdits = edits
                                        pendingEditFieldKey = null
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = stringResource(R.string.common_save),
                                )
                            }
                        }
                    } else {
                        Box {
                            IconButton(onClick = { actionMenuExpanded = true }) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription =
                                        stringResource(R.string.device_detail_more_actions),
                                )
                            }
                            DropdownMenu(
                                expanded = actionMenuExpanded,
                                onDismissRequest = { actionMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (bookmark != null)
                                                stringResource(
                                                    R.string.device_detail_remove_bookmark
                                                )
                                            else stringResource(R.string.device_detail_add_bookmark)
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            if (bookmark != null) Icons.Default.Bookmark
                                            else Icons.Default.BookmarkBorder,
                                            contentDescription = null,
                                        )
                                    },
                                    enabled = title != null && !isTogglingBookmark,
                                    onClick = {
                                        viewModel.toggleBookmark()
                                        actionMenuExpanded = false
                                    },
                                )
                                if (viewModel.isPrintableDevice) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.device_detail_print_label))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Print, contentDescription = null)
                                        },
                                        enabled = webUrl != null,
                                        onClick = {
                                            webUrl?.let { url ->
                                                printRequest =
                                                    PrintLabelRequest(
                                                        objectUrl = url,
                                                        labelText = title.orEmpty(),
                                                        longLabelText =
                                                            buildList {
                                                                    title
                                                                        ?.takeIf { it.isNotBlank() }
                                                                        ?.let(::add)
                                                                    fields
                                                                        .filterIsInstance<
                                                                            FieldRow.PlainText
                                                                        >()
                                                                        .firstOrNull {
                                                                            it.label.equals(
                                                                                Humanize.label(
                                                                                    "asset_tag"
                                                                                ),
                                                                                ignoreCase = true,
                                                                            )
                                                                        }
                                                                        ?.value
                                                                        ?.takeIf { it.isNotBlank() }
                                                                        ?.let(::add)
                                                                    fields
                                                                        .filterIsInstance<
                                                                            FieldRow.PlainText
                                                                        >()
                                                                        .firstOrNull {
                                                                            it.label.equals(
                                                                                Humanize.label(
                                                                                    "serial"
                                                                                ),
                                                                                ignoreCase = true,
                                                                            )
                                                                        }
                                                                        ?.value
                                                                        ?.takeIf { it.isNotBlank() }
                                                                        ?.let(::add)
                                                                }
                                                                .joinToString("\n")
                                                                .takeIf { it.isNotBlank() },
                                                    )
                                            }
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                webUrl?.let { url ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.device_detail_share))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Share, contentDescription = null)
                                        },
                                        onClick = {
                                            context.startActivity(shareIntent(context, url))
                                            actionMenuExpanded = false
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    R.string.device_detail_open_in_browser
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.OpenInBrowser,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, url.toUri())
                                            )
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.device_detail_sync)) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Refresh, contentDescription = null)
                                    },
                                    enabled = !isRefreshing,
                                    onClick = {
                                        viewModel.refresh(showConfirmation = true)
                                        actionMenuExpanded = false
                                    },
                                )
                                if (editableFields.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.device_detail_edit))
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Edit, contentDescription = null)
                                        },
                                        onClick = {
                                            viewModel.startEditing()
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                if (viewModel.isPrintableDevice) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.device_detail_add_component)
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Cable, contentDescription = null)
                                        },
                                        enabled = !isRefreshing,
                                        onClick = {
                                            onAddComponent()
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                if (
                                    supportsImageAttachments ||
                                        (documentPluginAvailable && supportsDocuments)
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.generic_upload_media))
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.UploadFile,
                                                contentDescription = null,
                                            )
                                        },
                                        enabled = !isRefreshing,
                                        onClick = {
                                            showMediaUpload = true
                                            mediaUploadInitialKind =
                                                if (supportsImageAttachments) null
                                                else MediaUploadKind.Document
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.device_detail_add_journal_entry)
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.History, contentDescription = null)
                                    },
                                    enabled = !isRefreshing,
                                    onClick = {
                                        journalEditorEntry = null
                                        journalEditorKind = null
                                        showJournalEditor = true
                                        actionMenuExpanded = false
                                    },
                                )
                                HorizontalDivider()
                                if (hiddenFieldsForObject.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    R.string.device_detail_show_hidden_fields
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Visibility,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showHiddenFields = true
                                            actionMenuExpanded = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.common_delete)) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    enabled = title != null && !isDeleting,
                                    onClick = {
                                        showDeleteConfirmation = true
                                        actionMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (isEditing) {
            EditForm(
                fields = editableFields,
                values = editDraftValues,
                referenceOptions = referenceOptions,
                choiceOptions = choiceOptions,
                onValueChange = viewModel::setEditDraftValue,
                errorMessage = errorMessage,
                onCreateLinkedItem = { field ->
                    field.referenceEndpointPath?.let { endpoint ->
                        onCreateLinkedItem(field.key, endpoint, field.label, false)
                    }
                },
                modifier = Modifier.padding(padding).fillMaxSize(),
            )
        } else {
            SuppressiblePullToRefreshBox(
                // Sync has a global progress bar and Android notification; avoid the large
                // circular indicator over the item while that background work is running.
                isRefreshing = false,
                onRefresh = { viewModel.refresh(showConfirmation = true) },
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                when {
                    title == null || !journalTabReady ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (!hasCheckedCache || (title != null && !journalTabReady)) {
                                CircularProgressIndicator()
                            } else {
                                Text(
                                    if (isRefreshing) stringResource(R.string.dashboard_loading)
                                    else
                                        stringResource(
                                            R.string.device_detail_not_cached_yet_connect_and
                                        ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    else -> {
                        val hasJournal = journalEntries.isNotEmpty()
                        val tabCount =
                            1 +
                                (if (viewModel.isRack) 1 else 0) +
                                (if (viewModel.isCable) 1 else 0) +
                                (if (hasJournal) 1 else 0) +
                                1
                        val visibleSelectedTab = selectedTab.coerceIn(0, tabCount - 1)
                        LaunchedEffect(
                            viewModel.isRack,
                            viewModel.isCable,
                            hasJournal,
                            changelog.size,
                        ) {
                            selectedTab = visibleSelectedTab
                        }
                        LaunchedEffect(highlightDeviceId, viewModel.isRack) {
                            if (highlightDeviceId != null && viewModel.isRack) {
                                selectedTab = 1
                                // Already the default on a fresh navigation - explicit safeguard
                                // so the highlight (only drawn in the non-SVG view) is visible.
                                showRackElevationSvg = false
                            }
                        }
                        var traceTabIndex = -1
                        var journalTabIndex = -1
                        val tabs = buildList {
                            add(
                                ItemDetailTab(
                                    stringResource(R.string.common_overview),
                                    Icons.Default.Info,
                                )
                            )
                            if (viewModel.isRack) {
                                add(
                                    ItemDetailTab(
                                        stringResource(R.string.generic_elevation),
                                        Icons.Default.Storage,
                                    )
                                )
                            }
                            if (viewModel.isCable) {
                                traceTabIndex = size
                                add(
                                    ItemDetailTab(
                                        stringResource(R.string.generic_tab_trace),
                                        Icons.Default.Route,
                                        traceSegments.size,
                                    )
                                )
                            }
                            if (hasJournal) {
                                journalTabIndex = size
                                add(
                                    ItemDetailTab(
                                        stringResource(R.string.device_related_tab_journal),
                                        Icons.Default.History,
                                        journalEntries.size,
                                    )
                                )
                            }
                            add(
                                ItemDetailTab(
                                    stringResource(R.string.device_detail_changelog),
                                    Icons.Default.Difference,
                                    changelog.size,
                                )
                            )
                        }
                        val changelogTabIndex = tabs.lastIndex
                        LaunchedEffect(openChangelogRequested, changelogTabIndex) {
                            if (openChangelogRequested) {
                                selectedTab = changelogTabIndex
                                openChangelogRequested = false
                            }
                        }
                        val showsRack = viewModel.isRack && visibleSelectedTab == 1
                        ItemDetailTabLayout(
                            tabs = tabs,
                            selectedTab = visibleSelectedTab,
                            onTabSelected = { selectedTab = it },
                            tabCount = tabCount,
                            hasFloatingButton = showsStocktake,
                        ) {
                            // A drawing needs the space, and the title is in the top bar.
                            if (!showsRack && visibleSelectedTab != traceTabIndex)
                                item {
                                    GenericDetailIdentityCard(
                                        id = viewModel.route.id,
                                        endpointPath = viewModel.route.endpointPath,
                                        title = title,
                                        preview = deviceTypePreview,
                                        onPreviewClick = openDeviceTypePreview,
                                        onPreviewLongPress = onDeviceTypePreviewLongPress,
                                        statusField = statusField,
                                        detailAccent = detailAccent,
                                        onStatusLongPress = {
                                            fieldActionLabel = statusField?.label
                                        },
                                        // Racks rarely have one, so its absence is not worth a
                                        // warning.
                                        assetTag =
                                            if (viewModel.isRack && assetTag.value == null)
                                                AssetTagState(hasField = false, value = null)
                                            else assetTag,
                                        onAssetTagLongPress = { onCopyValue(assetTagLabel, it) },
                                    )
                                }
                            if (visibleSelectedTab == 0) {
                                item { Spacer(Modifier.height(8.dp)) }
                                val showDocuments = documentPluginAvailable && supportsDocuments
                                if (supportsImageAttachments || showDocuments)
                                    item {
                                        MediaCarousel(
                                            attachments =
                                                if (supportsImageAttachments) imageAttachments
                                                else emptyList(),
                                            documents =
                                                if (showDocuments) documents else emptyList(),
                                            onImageClick = { index ->
                                                imageViewer = mediaViewerItems to index
                                            },
                                            onDocumentClick = { document ->
                                                documentViewerItems[document]?.let { item ->
                                                    imageViewer =
                                                        mediaViewerItems to
                                                            mediaViewerItems.indexOf(item)
                                                }
                                                    ?: document.documentUrl?.let { url ->
                                                        viewModel.downloadAttachment(
                                                            url,
                                                            document.filename,
                                                        )
                                                    }
                                                    ?: document.externalUrl?.let { url ->
                                                        context.startActivity(
                                                            Intent(
                                                                Intent.ACTION_VIEW,
                                                                url.toUri(),
                                                            )
                                                        )
                                                    }
                                            },
                                            onAddMedia = { uri, defaultKind ->
                                                mediaUploadInitialKind = defaultKind
                                                mediaUploadInitialUri = uri
                                                showMediaUpload = true
                                            },
                                            supportsImageAttachments = supportsImageAttachments,
                                            supportsDocuments = showDocuments,
                                            onAttachmentLongPress = { imageAttachmentAction = it },
                                            localFileFor = { document ->
                                                documentMedia.localFiles[document.id]
                                            },
                                            onDeleteDocument =
                                                if (showDocuments) viewModel::deleteDocument
                                                else null,
                                        )
                                    }
                                fieldRows(
                                    detailOverviewFields,
                                    onNavigateToReference = { endpointPath, id ->
                                        onNavigateToReference(
                                            endpointPath,
                                            id,
                                            title ?: modelLabel,
                                        )
                                    },
                                    viewModel::showRelatedItems,
                                    onOpenUrl = { url ->
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, url.toUri())
                                        )
                                    },
                                    netboxBaseUrl = netboxBaseUrl,
                                    onDownloadAttachment = viewModel::downloadAttachment,
                                    onImageClick = { imageViewer = listOf(it) to 0 },
                                    isDownloading = isDownloading,
                                    onCopyValue = onCopyValue,
                                    onFieldLongPress = { fieldActionLabel = it },
                                    onMatterPairingCode = { matterPairingCode = it },
                                )
                            } else if (showsRack) {
                                item {
                                    RackElevationView(
                                        front = frontElevation,
                                        rear = rearElevation,
                                        devices = rackDevicePreviews,
                                        offlineDeviceIds = offlineDeviceIds,
                                        siteName = rackSite?.display,
                                        otherRacks = otherRacks,
                                        isLoading = isRefreshing,
                                        highlightDeviceId = highlightDeviceId,
                                        onDeviceClick = { id ->
                                            onNavigateToReference(
                                                "api/dcim/devices/",
                                                id,
                                                title ?: modelLabel,
                                            )
                                        },
                                        onRackClick = { id ->
                                            onNavigateToReference(
                                                viewModel.route.endpointPath,
                                                id,
                                                title ?: modelLabel,
                                            )
                                        },
                                        showDiagram = showRackElevationSvg,
                                        onShowDiagram = { show ->
                                            showRackElevationSvg = show
                                            if (show) {
                                                viewModel.loadRackElevationSvg(RackFace.FRONT)
                                                viewModel.loadRackElevationSvg(RackFace.REAR)
                                            }
                                        },
                                        diagram = {
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.generic_front),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                )
                                                SvgDiagramView(
                                                    svg = rackElevationSvg[RackFace.FRONT],
                                                    baseUrl = netboxBaseUrl.orEmpty(),
                                                    onNavigate = { endpointPath, id ->
                                                        onNavigateToReference(
                                                            endpointPath,
                                                            id,
                                                            title ?: modelLabel,
                                                        )
                                                    },
                                                )
                                                Text(
                                                    stringResource(R.string.generic_rear),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                )
                                                SvgDiagramView(
                                                    svg = rackElevationSvg[RackFace.REAR],
                                                    baseUrl = netboxBaseUrl.orEmpty(),
                                                    onNavigate = { endpointPath, id ->
                                                        onNavigateToReference(
                                                            endpointPath,
                                                            id,
                                                            title ?: modelLabel,
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                        onAddDevice = { position, face ->
                                            onAddDeviceToRack(
                                                rackSite?.id,
                                                viewModel.route.id,
                                                position,
                                                face.apiValue,
                                            )
                                        },
                                    )
                                }
                            } else if (visibleSelectedTab == traceTabIndex) {
                                item {
                                    CableTraceHeader(
                                        traceSegments,
                                        showDiagram = showTraceSvg,
                                        onShowDiagram = { show ->
                                            showTraceSvg = show
                                            if (show) viewModel.loadCableTraceSvg()
                                        },
                                    )
                                }
                                if (showTraceSvg) {
                                    item {
                                        SvgDiagramView(
                                            svg = traceSvg,
                                            baseUrl = netboxBaseUrl.orEmpty(),
                                            onNavigate = { endpointPath, id ->
                                                onNavigateToReference(
                                                    endpointPath,
                                                    id,
                                                    title ?: modelLabel,
                                                )
                                            },
                                        )
                                    }
                                } else if (traceSegments.isEmpty()) {
                                    item {
                                        Text(
                                            stringResource(R.string.generic_no_cable_path_to_trace),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontStyle = FontStyle.Italic,
                                            modifier = Modifier.padding(vertical = 16.dp),
                                        )
                                    }
                                } else {
                                    item {
                                        CableTraceView(
                                            segments = traceSegments,
                                            places = tracePlaces,
                                            facts = traceCableFacts,
                                            onOpenRack = onOpenRack,
                                            onNavigate = { endpointPath, id ->
                                                val isThisCable =
                                                    id == viewModel.route.id &&
                                                        endpointPath == viewModel.route.endpointPath
                                                if (!isThisCable) {
                                                    onNavigateToReference(
                                                        endpointPath,
                                                        id,
                                                        title ?: modelLabel,
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                                item {
                                    val ends =
                                        remember(traceSegments) {
                                            cableEndNames(traceSegments, viewModel.route.id)
                                        }
                                    val url = webUrl
                                    CableTraceActions(
                                        onPrintLabels =
                                            if (ends == null || url == null) null
                                            else {
                                                {
                                                    // The same text on both ends, as a label should
                                                    // say where the cable comes from and goes to.
                                                    val text = "${ends.first}\n${ends.second}"
                                                    printRequest =
                                                        PrintLabelRequest(
                                                            objectUrl = url,
                                                            labelText = text,
                                                            copies = 2,
                                                        )
                                                }
                                            },
                                        onReportFault = {
                                            journalEditorEntry = null
                                            journalEditorKind = "danger"
                                            showJournalEditor = true
                                        },
                                    )
                                }
                            } else if (visibleSelectedTab == journalTabIndex) {
                                if (journalEntries.isEmpty()) {
                                    item {
                                        Text(
                                            stringResource(
                                                R.string.generic_no_journal_entries_found_for
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontStyle = FontStyle.Italic,
                                            modifier = Modifier.padding(vertical = 16.dp),
                                        )
                                    }
                                } else {
                                    items(journalEntries, key = { it.id }) { entry ->
                                        JournalEntryItem(
                                            entry,
                                            onEdit = {
                                                journalEditorEntry = entry
                                                showJournalEditor = true
                                            },
                                        )
                                    }
                                }
                            } else {
                                if (changelog.isEmpty()) {
                                    item {
                                        Text(
                                            stringResource(
                                                R.string.generic_no_changelog_entries_found_for
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontStyle = FontStyle.Italic,
                                            modifier = Modifier.padding(vertical = 16.dp),
                                        )
                                    }
                                } else {
                                    items(changelog, key = { it.id }) { change ->
                                        GenericDetailChangelogRow(
                                            change = change,
                                            onClick = { onChangeDiffClick(change.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showDeleteConfirmation) {
        DeleteConfirmationDialog(
            title = stringResource(R.string.device_detail_delete, title ?: "item"),
            noun = "item",
            isDeleting = isDeleting,
            onConfirm = viewModel::delete,
            onDismiss = { showDeleteConfirmation = false },
        )
    }
    printRequest?.let { request ->
        PrintLabelDialog(request = request, onDismiss = { printRequest = null })
    }
    if (showMediaUpload) {
        MediaUploadDialog(
            endpointPath = viewModel.route.endpointPath,
            objectId = viewModel.route.id,
            onDismiss = {
                showMediaUpload = false
                imageAttachmentToEdit = null
                mediaUploadInitialKind = null
                mediaUploadInitialUri = null
            },
            onUploaded = {
                showMediaUpload = false
                imageAttachmentToEdit = null
                mediaUploadInitialKind = null
                mediaUploadInitialUri = null
                viewModel.refresh(showConfirmation = false)
            },
            initialKind = mediaUploadInitialKind,
            initialUri = mediaUploadInitialUri,
            imageAttachmentId = imageAttachmentToEdit?.id,
            supportsImageAttachments = supportsImageAttachments,
            supportsDocuments = documentPluginAvailable && supportsDocuments,
        )
    }
    if (showJournalEditor) {
        JournalEntryEditorDialog(
            entry = journalEditorEntry,
            initialKind = journalEditorKind,
            state = journalMutationState,
            onDismiss = { if (!journalMutationState.isSaving) showJournalEditor = false },
            onSave = { kind, comments ->
                viewModel.saveJournalEntry(journalEditorEntry, kind, comments)
            },
        )
    }
    imageViewer?.let { (items, index) ->
        ImageViewerDialog(
            items = items,
            initialIndex = index,
            onDismiss = { imageViewer = null },
            onEdit = { item ->
                val kind = item.photoKind
                if (kind != null) {
                    imageViewer = null
                    mediaUploadInitialKind = kind
                    showMediaUpload = true
                }
            },
            onOpenExternally = { item ->
                documentViewerItems.entries
                    .firstOrNull { it.value == item }
                    ?.key
                    ?.let { document ->
                        document.documentUrl?.let { url ->
                            viewModel.downloadAttachment(url, document.filename)
                        }
                            ?: document.externalUrl?.let { url ->
                                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                            }
                    }
            },
        )
    }
    matterPairingCode?.let { code ->
        MatterPairingCodeDialog(code = code, onDismiss = { matterPairingCode = null })
    }
    fieldActionLabel?.let { label ->
        FieldActionDialog(
            fieldLabel = label,
            fieldValue = fields.firstOrNull { it.label == label }?.actionValue(context),
            canEdit =
                deviceTypePhotoUploadKind(label) != null ||
                    editableFields.any { it.label == label },
            onCopy = {
                fields
                    .firstOrNull { it.label == label }
                    ?.actionValue(context)
                    ?.let { onCopyValue(label, it) }
                fieldActionLabel = null
            },
            onChangelog = {
                fieldActionLabel = null
                openChangelogRequested = true
            },
            onEdit = {
                val photoKind = deviceTypePhotoUploadKind(label)
                val field = editableFields.firstOrNull { it.label == label }
                fieldActionLabel = null
                if (photoKind != null) {
                    mediaUploadInitialKind = photoKind
                    showMediaUpload = true
                } else if (field != null) {
                    focusedEditFieldKey = field.key
                    focusedEditValue = field.value
                    viewModel.startFieldEditing(field.key)
                }
            },
            onHide = {
                viewModel.hideField(label)
                fieldActionLabel = null
            },
            onDismiss = { fieldActionLabel = null },
        )
    }
    imageAttachmentAction?.let { attachment ->
        FieldActionDialog(
            fieldLabel = attachment.displayName(context),
            fieldValue = attachment.imageUrl,
            canEdit = true,
            editLabel = stringResource(R.string.common_edit_image),
            showHide = false,
            onCopy = {
                attachment.imageUrl?.let { onCopyValue(attachment.displayName(context), it) }
                imageAttachmentAction = null
            },
            onEdit = {
                imageAttachmentAction = null
                imageAttachmentToEdit = attachment
                mediaUploadInitialKind = MediaUploadKind.ImageAttachment
                showMediaUpload = true
            },
            onHide = { imageAttachmentAction = null },
            onDismiss = { imageAttachmentAction = null },
        )
    }
    focusedEditField?.let { field ->
        FocusedEditFieldDialog(
            field = field,
            value = focusedEditValue,
            referenceOptions = referenceOptions,
            choiceOptions = choiceOptions,
            onCreateLinkedItem = { linkedField ->
                linkedField.referenceEndpointPath?.let { endpoint ->
                    onCreateLinkedItem(
                        linkedField.key,
                        endpoint,
                        linkedField.label,
                        true,
                    )
                }
            },
            onValueChange = { focusedEditValue = it },
            onDismiss = {
                routeFocusHandled = true
                viewModel.cancelFieldEditing()
                focusedEditFieldKey = null
                if (isRouteFocusedEditor) onBack()
            },
            onReview = { editedValue ->
                // The route is retained for back-stack/breadcrumb state, but it must not relaunch
                // the focused editor after this review has been confirmed.
                routeFocusHandled = true
                if (editedValue == field.value) {
                    viewModel.cancelFieldEditing()
                    focusedEditFieldKey = null
                    if (isRouteFocusedEditor) onBack()
                } else {
                    pendingEdits = mapOf(field.key to (field.kind to editedValue))
                    pendingEditFieldKey = field.key
                    focusedEditFieldKey = null
                }
            },
        )
    }
    pendingEdits?.let { edits ->
        EditDiffDialog(
            fields = editableFields,
            edits = edits,
            referenceOptions = referenceOptions,
            choiceOptions = choiceOptions,
            onDismiss = {
                pendingEdits = null
                val wasFocusedEdit = pendingEditFieldKey != null
                if (wasFocusedEdit) viewModel.cancelFieldEditing()
                pendingEditFieldKey = null
                if (wasFocusedEdit && isRouteFocusedEditor) onBack()
            },
            onConfirm = {
                viewModel.save(edits)
                // Confirmation ends the focused-edit session. The route keeps its focus key for
                // breadcrumb/back-stack state, so clear the local guard explicitly as well; a
                // cache update from save must not reopen the editor through the route effect.
                routeFocusHandled = true
                focusedEditFieldKey = null
                pendingEdits = null
                pendingEditFieldKey = null
            },
        )
    }
    relatedTarget?.let { target ->
        RelatedItemsBottomSheet(
            target = target,
            objects = relatedObjects,
            previewUrls = relatedPreviewUrls,
            isRefreshing = isRelatedRefreshing,
            onObjectClick = { id ->
                viewModel.dismissRelatedItems()
                onNavigateToReference(target.endpointPath, id, title ?: modelLabel)
            },
            onDismiss = viewModel::dismissRelatedItems,
        )
    }
}

@Composable
private fun JournalEntryItem(entry: JournalEntryUi, onEdit: () -> Unit) {
    val kindPresentation = journalKindPresentation(entry.kind)
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                kindPresentation.option.icon,
                contentDescription = entry.kindLabel,
                tint = kindPresentation.foreground,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "${entry.kindLabel} · ${formatNetBoxDateTime(entry.created)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.device_detail_edit_journal_entry),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        CommentCard(content = entry.comments, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FieldLabel(text: String, onLongPress: (() -> Unit)? = null) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            onLongPress?.let { Modifier.combinedClickable(onClick = {}, onLongClick = it) }
                ?: Modifier,
    )
}
