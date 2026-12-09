package dev.pschmitt.nyetbox.ui.topology

import android.graphics.Paint
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.topology.TopologyGraph
import dev.pschmitt.nyetbox.data.topology.TopologyNode
import dev.pschmitt.nyetbox.data.topology.TopologyPosition
import dev.pschmitt.nyetbox.ui.common.RemoteThumbnail
import dev.pschmitt.nyetbox.ui.common.SearchQueryVisualTransformation
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopologyScreen(
    onBack: () -> Unit,
    focusedDeviceId: Int? = null,
    onOpenDevice: (Int) -> Unit = {},
    viewModel: TopologyViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedNodeId by remember { mutableStateOf<String?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    LaunchedEffect(focusedDeviceId) { viewModel.focusDevice(focusedDeviceId) }
    LaunchedEffect(focusedDeviceId, state.focusedNodeId) {
        if (focusedDeviceId != null) selectedNodeId = state.focusedNodeId
    }
    val selectedInfo = selectedNodeId?.let(state.nodeInfo::get)
    val selectedGraph = selectedNodeId?.let { id ->
        state.graph?.nodes?.firstOrNull { it.id == id }
    }
    val connectedInfos =
        selectedNodeId
            ?.let { selected ->
                state.graph?.edges.orEmpty().mapNotNull { edge ->
                    when (selected) {
                        edge.source -> state.nodeInfo[edge.target]
                        edge.target -> state.nodeInfo[edge.source]
                        else -> null
                    }
                }
            }
            .orEmpty()
            .distinctBy { it.nodeId }
    LaunchedEffect(searchOpen) { if (searchOpen) viewModel.searchDevices("") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sidebar_topology)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription =
                                stringResource(R.string.topology_search_topology_devices),
                        )
                    }
                    IconButton(onClick = viewModel::refresh, enabled = !state.isRefreshing) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.topology_refresh_topology),
                        )
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.graph?.let { graph ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Hub,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(
                            R.string.topology_nodes_connections,
                            graph.nodes.size,
                            graph.edges.size,
                        ),
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    state.cachedAt?.let { cachedAt ->
                        Text(
                            " · ${DateUtils.getRelativeTimeSpanString(cachedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    TopologyGraphCanvas(
                        graph = graph,
                        nodeInfo = state.nodeInfo,
                        showDeviceTypeImages = state.showDeviceTypeImages,
                        focusedNodeId = state.focusedNodeId,
                        onNodeClick = { selectedNodeId = it },
                        onNodeDragEnd = viewModel::moveNode,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                    )
                }
                Text(
                    stringResource(R.string.topology_pinch_ctrl_scroll_or_use),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
                ?: run {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(PaddingValues(24.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isRefreshing || state.isLoading) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Text(
                                    stringResource(R.string.topology_loading_topology),
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    Icons.Default.Hub,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    state.errorMessage
                                        ?: stringResource(
                                            R.string.topology_no_topology_export_is_cached
                                        ),
                                    modifier = Modifier.padding(top = 12.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                IconButton(onClick = viewModel::refresh) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription =
                                            stringResource(
                                                R.string.topology_retry_topology_refresh
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
        }
    }

    if (selectedInfo != null) {
        ModalBottomSheet(onDismissRequest = { selectedNodeId = null }) {
            TopologyNodeSheet(
                info = selectedInfo,
                graphNode = selectedGraph,
                connectedDevices = connectedInfos,
                showDeviceTypeImages = state.showDeviceTypeImages,
                onOpenDevice = { deviceId ->
                    selectedNodeId = null
                    onOpenDevice(deviceId)
                },
                onSelectConnected = { selectedNodeId = it.nodeId },
            )
        }
    }
    if (searchOpen) {
        TopologyDeviceSearchSheet(
            devices = state.deviceSearchResults,
            onDismiss = { searchOpen = false },
            onQueryChange = viewModel::searchDevices,
            onSelect = { info ->
                searchOpen = false
                viewModel.focusDevice(info.deviceId)
                selectedNodeId = info.nodeId
            },
        )
    }
}

@Composable
private fun TopologyGraphCanvas(
    graph: TopologyGraph,
    nodeInfo: Map<String, TopologyNodeInfo>,
    showDeviceTypeImages: Boolean,
    focusedNodeId: String?,
    onNodeClick: (String) -> Unit,
    onNodeDragEnd: (String, TopologyPosition) -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewportSize by remember(graph) { mutableStateOf(IntSize.Zero) }
    var zoom by remember(graph) { mutableFloatStateOf(1f) }
    var pan by remember(graph) { mutableStateOf(Offset.Zero) }
    val dragOffsets = remember(graph) { mutableStateMapOf<String, Offset>() }
    val latestOnNodeDragEnd by rememberUpdatedState(onNodeDragEnd)
    val latestOnNodeClick by rememberUpdatedState(onNodeClick)
    var ctrlPressed by remember { mutableStateOf(false) }
    var initialized by remember(graph) { mutableStateOf(false) }
    val transformState = rememberTransformableState { _, zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(MIN_TOPOLOGY_ZOOM, MAX_TOPOLOGY_ZOOM)
        pan += panChange
    }
    // NBC-494: the zoom the edge/box GraphicsLayer was recorded at. During a pinch it is only
    // refreshed when the live zoom drifts more than TOPOLOGY_RERECORD_TOLERANCE from it (the
    // recording is scaled by the ratio in between) and once the gesture ends or any non-gesture
    // zoom
    // (buttons, double tap, scroll, reset) happens, so a settled view is always recorded crisp.
    var recordZoom by remember(graph) { mutableFloatStateOf(1f) }
    LaunchedEffect(graph) {
        snapshotFlow { zoom to transformState.isTransformInProgress }
            .collect { (liveZoom, pinching) ->
                if (!pinching || topologyNeedsRerecord(recordZoom, liveZoom)) recordZoom = liveZoom
            }
    }
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme
    val labelPaint =
        remember(colorScheme.onSurface, density.density) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorScheme.onSurface.toArgb()
                textAlign = Paint.Align.CENTER
            }
        }
    val renderData =
        remember(graph, colorScheme.outline) { buildTopologyRenderData(graph, colorScheme.outline) }
    val graphBounds = renderData.bounds
    val focusedPoint = focusedNodeId?.let { id ->
        graph.nodes
            .firstOrNull { it.id == id }
            ?.let { Offset(it.x + it.width / 2f, it.y + it.height / 2f) }
    }

    fun updateZoom(requestedZoom: Float) {
        val nextZoom = requestedZoom.coerceIn(MIN_TOPOLOGY_ZOOM, MAX_TOPOLOGY_ZOOM)
        pan =
            topologyButtonZoomPan(
                bounds = graphBounds,
                viewportSize = viewportSize,
                currentZoom = zoom,
                nextZoom = nextZoom,
                currentPan = pan,
                focusedPoint = focusedPoint,
            )
        zoom = nextZoom
    }

    fun zoomAt(position: Offset) {
        val nextZoom =
            (zoom * TOPOLOGY_DOUBLE_TAP_ZOOM_FACTOR).coerceIn(MIN_TOPOLOGY_ZOOM, MAX_TOPOLOGY_ZOOM)
        if (nextZoom == zoom || viewportSize == IntSize.Zero) return
        pan =
            topologyDoubleTapZoomPan(
                viewportSize = viewportSize,
                currentZoom = zoom,
                nextZoom = nextZoom,
                currentPan = pan,
                tapPosition = position,
            )
        zoom = nextZoom
    }

    // NBC-485: the gesture handlers below are keyed on stable inputs only and read zoom / pan /
    // viewportSize through their State objects at event time. Keying them on zoom and pan (as
    // before) cancelled and restarted every gesture detector on every pan/zoom frame - and any
    // in-flight long-press drag with it.
    val currentUpdateZoom by rememberUpdatedState { requested: Float -> updateZoom(requested) }
    val currentZoomAt by rememberUpdatedState { position: Offset -> zoomAt(position) }

    LaunchedEffect(graph, viewportSize, focusedNodeId) {
        if (!initialized && viewportSize != IntSize.Zero) {
            zoom = initialTopologyZoom(graph.nodes.size, viewportSize.width.toFloat())
            pan =
                focusedPoint?.let { topologyFocusPan(graphBounds, viewportSize, zoom, it) }
                    ?: Offset.Zero
            initialized = true
        } else if (focusedPoint != null && viewportSize != IntSize.Zero) {
            pan = topologyFocusPan(graphBounds, viewportSize, zoom, focusedPoint)
        }
    }

    // Which node thumbnails to compose. A derived state: pan/zoom frames recompute it but only a
    // change of the *set* (a node scrolling into or out of the viewport, the image scale threshold
    // being crossed) recomposes anything. Off-screen nodes are never composed (NBC-485).
    val renderNodesById = remember(renderData) { renderData.nodes.associateBy { it.node.id } }
    val visibleImageNodeIds by
        remember(renderData, nodeInfo, showDeviceTypeImages) {
            derivedStateOf {
                if (
                    !showDeviceTypeImages ||
                        topologyTotalScale(renderData.bounds, viewportSize, zoom) <
                            TOPOLOGY_IMAGE_SCALE
                ) {
                    emptyList()
                } else {
                    topologyNodeLayouts(renderData, viewportSize, zoom, pan, dragOffsets)
                        .filter {
                            nodeInfo[it.node.id]?.localImageFile != null &&
                                topologyNodeIsVisible(it.topLeft, it.size, viewportSize)
                        }
                        .map { it.node.id }
                }
            }
        }

    val graphDescription =
        stringResource(
            R.string.topology_topology_graph_with_nodes_and,
            graph.nodes.size,
            graph.edges.size,
        )
    Box(
        modifier =
            modifier
                .onSizeChanged { viewportSize = it }
                .background(colorScheme.surfaceContainerLow)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.key == Key.CtrlLeft || event.key == Key.CtrlRight) {
                        ctrlPressed = event.type == KeyEventType.KeyDown
                        true
                    } else {
                        false
                    }
                }
                .pointerInput(graph) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            val scrollY = change.scrollDelta.y
                            if (ctrlPressed && scrollY != 0f) {
                                change.consume()
                                currentUpdateZoom(topologyZoomForScroll(zoom, scrollY, ctrlPressed))
                            }
                        }
                    }
                }
                .semantics {
                    contentDescription = graphDescription
                }
    ) {
        Spacer(
            modifier =
                Modifier.fillMaxSize()
                    .pointerInput(renderData) {
                        detectTapGestures(
                            onDoubleTap = { position -> currentZoomAt(position) },
                            onTap = { position ->
                                topologyNodeAt(
                                        position,
                                        renderData,
                                        viewportSize,
                                        zoom,
                                        pan,
                                        dragOffsets,
                                    )
                                    ?.let { latestOnNodeClick(it.node.id) }
                            },
                        )
                    }
                    .pointerInput(renderData) {
                        var activeNodeId: String? = null
                        detectDragGesturesAfterLongPress(
                            onDragStart = { position ->
                                activeNodeId =
                                    topologyNodeAt(
                                            position,
                                            renderData,
                                            viewportSize,
                                            zoom,
                                            pan,
                                            dragOffsets,
                                        )
                                        ?.node
                                        ?.id
                            },
                            onDrag = { change, dragAmount ->
                                val nodeId = activeNodeId ?: return@detectDragGesturesAfterLongPress
                                change.consume()
                                val liveScale =
                                    topologyTotalScale(renderData.bounds, viewportSize, zoom)
                                val delta = dragAmount / liveScale.coerceAtLeast(0.001f)
                                val current = dragOffsets[nodeId] ?: Offset.Zero
                                dragOffsets[nodeId] = current + delta
                            },
                            onDragEnd = {
                                val nodeId = activeNodeId
                                activeNodeId = null
                                if (nodeId != null) {
                                    val delta = dragOffsets.remove(nodeId) ?: Offset.Zero
                                    if (delta != Offset.Zero) {
                                        latestOnNodeDragEnd(
                                            nodeId,
                                            TopologyPosition(delta.x, delta.y),
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                activeNodeId?.let(dragOffsets::remove)
                                activeNodeId = null
                            },
                        )
                    }
                    .transformable(transformState)
                    // NBC-490/NBC-494: edges and node boxes are recorded once into a GraphicsLayer
                    // in "pan-zero" screen space at the layer's own zoom (recordZoom) and replayed
                    // per frame under a pure translate by the pan (plus a scale by
                    // zoom / recordZoom while a pinch is between re-records). The cache block reads
                    // only the graph data, colors, viewport size, recordZoom and the drag offsets,
                    // so a pan frame neither recomposes nor re-executes any graph drawing; only the
                    // cheap, viewport-culled icon and label overlay below runs per frame.
                    .drawWithCache {
                        val availableWidth = (size.width - 32f).coerceAtLeast(1f)
                        val availableHeight = (size.height - 32f).coerceAtLeast(1f)
                        val fitScale =
                            topologyFitScale(graphBounds, availableWidth, availableHeight)
                        val graphCenter = graphBounds.center
                        val screenOrigin = Offset(size.width / 2f, size.height / 2f)
                        val edgeCount = renderData.edges.size
                        // Undragged world-space edge endpoints: sx, sy, tx, ty per edge.
                        val edgeEnds = FloatArray(edgeCount * 4)
                        renderData.edges.forEachIndexed { index, edge ->
                            val source = renderData.nodes[edge.sourceIndex].node
                            val target = renderData.nodes[edge.targetIndex].node
                            edgeEnds[index * 4] = source.x + source.width / 2f
                            edgeEnds[index * 4 + 1] = source.y + source.height / 2f
                            edgeEnds[index * 4 + 2] = target.x + target.width / 2f
                            edgeEnds[index * 4 + 3] = target.y + target.height / 2f
                        }
                        val fill = colorScheme.surfaceContainerHighest
                        val border = colorScheme.primary
                        val focusedBorder = colorScheme.tertiary

                        // The scale the layer is recorded at; a change re-records (re-runs this
                        // block), the per-frame zoom only ever scales the recording by a ratio.
                        val recordedZoom = recordZoom
                        val recordScale = fitScale * recordedZoom
                        val safeRecordScale = recordScale.coerceAtLeast(0.0001f)
                        val layer = obtainGraphicsLayer()
                        var layerLeft = 0f
                        var layerTop = 0f
                        var layerRecorded = false
                        if (size.width > 0f && size.height > 0f && renderData.nodes.isNotEmpty()) {
                            // World bounds of the boxes as drawn now (drag offsets included).
                            var minX = Float.MAX_VALUE
                            var minY = Float.MAX_VALUE
                            var maxX = -Float.MAX_VALUE
                            var maxY = -Float.MAX_VALUE
                            renderData.nodes.forEach { renderNode ->
                                val node = renderNode.node
                                val offset = dragOffsets[node.id] ?: Offset.Zero
                                minX = min(minX, node.x + offset.x)
                                minY = min(minY, node.y + offset.y)
                                maxX = max(maxX, node.x + node.width + offset.x)
                                maxY = max(maxY, node.y + node.height + offset.y)
                            }
                            val pad = TOPOLOGY_LAYER_PADDING
                            layerLeft = screenOrigin.x + (minX - graphCenter.x) * recordScale - pad
                            layerTop = screenOrigin.y + (minY - graphCenter.y) * recordScale - pad
                            val layerWidth =
                                ceil((maxX - minX) * recordScale + 2f * pad)
                                    .toInt()
                                    .coerceAtLeast(1)
                            val layerHeight =
                                ceil((maxY - minY) * recordScale + 2f * pad)
                                    .toInt()
                                    .coerceAtLeast(1)
                            layer.record(
                                density = this,
                                layoutDirection = layoutDirection,
                                size = IntSize(layerWidth, layerHeight),
                            ) {
                                val corner = 8f * recordScale.coerceAtLeast(0.5f) / safeRecordScale
                                withTransform({
                                    translate(screenOrigin.x - layerLeft, screenOrigin.y - layerTop)
                                    scale(recordScale, recordScale, pivot = Offset.Zero)
                                    translate(-graphCenter.x, -graphCenter.y)
                                }) {
                                    val noDrags = dragOffsets.isEmpty()
                                    val edgeStroke = max(1.5f, 2.5f * recordScale) / safeRecordScale
                                    renderData.edges.forEachIndexed { index, edge ->
                                        var start =
                                            Offset(edgeEnds[index * 4], edgeEnds[index * 4 + 1])
                                        var end =
                                            Offset(edgeEnds[index * 4 + 2], edgeEnds[index * 4 + 3])
                                        if (!noDrags) {
                                            dragOffsets[renderData.nodes[edge.sourceIndex].node.id]
                                                ?.let { start += it }
                                            dragOffsets[renderData.nodes[edge.targetIndex].node.id]
                                                ?.let { end += it }
                                        }
                                        drawLine(
                                            color = edge.color,
                                            start = start,
                                            end = end,
                                            strokeWidth = edgeStroke,
                                        )
                                    }
                                    val boxStroke = max(1f, 1.5f * recordScale) / safeRecordScale
                                    renderData.nodes.forEach { renderNode ->
                                        val node = renderNode.node
                                        val offset = if (noDrags) null else dragOffsets[node.id]
                                        val topLeft =
                                            Offset(
                                                node.x + (offset?.x ?: 0f),
                                                node.y + (offset?.y ?: 0f),
                                            )
                                        val nodeSize = Size(node.width, node.height)
                                        drawRoundRect(
                                            color = fill,
                                            topLeft = topLeft,
                                            size = nodeSize,
                                            cornerRadius = CornerRadius(corner),
                                        )
                                        drawRoundRect(
                                            color =
                                                if (node.id == focusedNodeId) focusedBorder
                                                else border,
                                            topLeft = topLeft,
                                            size = nodeSize,
                                            cornerRadius = CornerRadius(corner),
                                            style = Stroke(width = boxStroke),
                                        )
                                    }
                                }
                            }
                            layerRecorded = true
                        }

                        onDrawBehind {
                            val totalScale = fitScale * zoom
                            val screenCenter = screenOrigin + pan

                            fun map(x: Float, y: Float): Offset =
                                screenCenter + (Offset(x, y) - graphCenter) * totalScale

                            if (layerRecorded) {
                                val ratio = zoom / recordedZoom
                                withTransform({
                                    translate(screenCenter.x, screenCenter.y)
                                    scale(ratio, ratio, pivot = Offset.Zero)
                                    translate(layerLeft - screenOrigin.x, layerTop - screenOrigin.y)
                                }) {
                                    drawLayer(layer)
                                }
                            }

                            // Icons and labels keep their screen-space sizing rules, so they are
                            // drawn outside the world transform at mapped positions.
                            renderData.nodes.forEach { renderNode ->
                                val node = renderNode.node
                                val offset = dragOffsets[node.id] ?: Offset.Zero
                                val topLeft = map(node.x + offset.x, node.y + offset.y)
                                val nodeSize =
                                    Size(node.width * totalScale, node.height * totalScale)
                                if (!topologyOverlayIsVisible(topLeft, nodeSize, size)) {
                                    return@forEach
                                }
                                drawTopologyNodeIcon(
                                    kind = renderNode.iconKind,
                                    center =
                                        topLeft + Offset(nodeSize.width / 2f, nodeSize.height / 2f),
                                    radius = max(3f, min(nodeSize.width, nodeSize.height) * 0.26f),
                                    color = border,
                                )
                            }

                            if (totalScale >= TOPOLOGY_LABEL_SCALE) {
                                drawIntoCanvas { canvas ->
                                    labelPaint.textSize =
                                        (10f * density.density * totalScale).coerceIn(8f, 24f)
                                    renderData.nodes.forEach { renderNode ->
                                        val node = renderNode.node
                                        val offset = dragOffsets[node.id] ?: Offset.Zero
                                        val topLeft = map(node.x + offset.x, node.y + offset.y)
                                        val nodeSize =
                                            Size(node.width * totalScale, node.height * totalScale)
                                        if (!topologyOverlayIsVisible(topLeft, nodeSize, size)) {
                                            return@forEach
                                        }
                                        val lineCount =
                                            if (totalScale < TOPOLOGY_DETAIL_SCALE) 1
                                            else renderNode.labelLines.size
                                        repeat(
                                            lineCount.coerceAtMost(renderNode.labelLines.size)
                                        ) { index ->
                                            canvas.nativeCanvas.drawText(
                                                renderNode.labelLines[index],
                                                topLeft.x + nodeSize.width / 2f,
                                                topLeft.y +
                                                    nodeSize.height +
                                                    labelPaint.textSize * (index + 1.2f),
                                                labelPaint,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
        )

        visibleImageNodeIds.forEach { nodeId ->
            val renderNode = renderNodesById[nodeId] ?: return@forEach
            val info = nodeInfo[nodeId]
            key(nodeId) {
                val nodeDescription =
                    stringResource(
                        R.string.topology_topology_node,
                        info?.displayName ?: renderNode.node.label,
                    )
                Box(
                    modifier =
                        Modifier.topologyNodePlacement {
                                topologyNodeLayout(
                                    renderNode,
                                    renderData,
                                    viewportSize,
                                    zoom,
                                    pan,
                                    dragOffsets,
                                )
                            }
                            .semantics {
                                contentDescription = nodeDescription
                            }
                ) {
                    if (showDeviceTypeImages && info?.localImageFile != null) {
                        RemoteThumbnail(
                            imageUrl = info.frontImageUrl,
                            localFile = info.localImageFile,
                            contentDescription = info.displayName,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        Row(
            modifier =
                Modifier.align(Alignment.TopEnd)
                    .padding(8.dp)
                    .background(
                        colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        RoundedCornerShape(14.dp),
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { updateZoom(zoom / ZOOM_STEP) },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.Default.ZoomOut,
                    contentDescription = stringResource(R.string.topology_zoom_out),
                )
            }
            // Its own composable so a pinch only recomposes the label, not the whole canvas.
            ZoomPercentLabel(zoomProvider = { zoom })
            IconButton(
                onClick = {
                    val resetZoom =
                        initialTopologyZoom(graph.nodes.size, viewportSize.width.toFloat())
                    zoom = resetZoom
                    pan =
                        focusedPoint?.let {
                            topologyFocusPan(graphBounds, viewportSize, resetZoom, it)
                        } ?: Offset.Zero
                },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.Default.RestartAlt,
                    contentDescription = stringResource(R.string.topology_reset_topology_view),
                )
            }
            IconButton(
                onClick = { updateZoom(zoom * ZOOM_STEP) },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.Default.ZoomIn,
                    contentDescription = stringResource(R.string.topology_zoom_in),
                )
            }
        }
    }
}

@Composable
private fun TopologyNodeSheet(
    info: TopologyNodeInfo,
    graphNode: TopologyNode?,
    connectedDevices: List<TopologyNodeInfo>,
    showDeviceTypeImages: Boolean,
    onOpenDevice: (Int) -> Unit,
    onSelectConnected: (TopologyNodeInfo) -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showDeviceTypeImages && !info.frontImageUrl.isNullOrBlank()) {
                RemoteThumbnail(
                    imageUrl = info.frontImageUrl,
                    localFile = info.localImageFile,
                    contentDescription = info.displayName,
                    modifier = Modifier.size(72.dp),
                )
            } else {
                Icon(
                    Icons.Default.Hub,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                Text(info.displayName, style = MaterialTheme.typography.titleLarge)
                info.deviceTypeModel?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                info.statusLabel?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            }
        }
        info.deviceId?.let { deviceId ->
            Button(onClick = { onOpenDevice(deviceId) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Text(
                    stringResource(R.string.topology_open_device),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        if (connectedDevices.isNotEmpty()) {
            Text(
                stringResource(R.string.topology_connected_devices),
                style = MaterialTheme.typography.titleMedium,
            )
            connectedDevices.forEach { connected ->
                ListItem(
                    leadingContent = {
                        if (showDeviceTypeImages && !connected.frontImageUrl.isNullOrBlank()) {
                            RemoteThumbnail(
                                imageUrl = connected.frontImageUrl,
                                localFile = connected.localImageFile,
                                contentDescription = connected.displayName,
                                modifier = Modifier.size(56.dp),
                            )
                        } else {
                            Icon(Icons.Default.Hub, contentDescription = null)
                        }
                    },
                    headlineContent = { Text(connected.displayName) },
                    supportingContent = { connected.deviceTypeModel?.let { Text(it) } },
                    modifier = Modifier.clickable { onSelectConnected(connected) },
                )
            }
        } else {
            Text(
                stringResource(R.string.topology_no_connected_devices_in_the),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        graphNode?.let { node ->
            Text(
                stringResource(R.string.topology_node, node.id),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopologyDeviceSearchSheet(
    devices: List<TopologyNodeInfo>,
    onDismiss: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelect: (TopologyNodeInfo) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                stringResource(R.string.topology_find_a_device),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(R.string.topology_search_the_cached_topology_devices),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    onQueryChange(it)
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation =
                    SearchQueryVisualTransformation(MaterialTheme.colorScheme.primary),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.device_list_search_devices)) },
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                if (devices.isEmpty()) {
                    item {
                        Text(
                            if (query.isBlank())
                                stringResource(R.string.topology_no_device_nodes_are_cached)
                            else stringResource(R.string.topology_no_matching_device_nodes),
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                } else {
                    items(devices, key = { it.nodeId }) { info ->
                        ListItem(
                            leadingContent = {
                                if (info.localImageFile != null) {
                                    RemoteThumbnail(
                                        imageUrl = info.frontImageUrl,
                                        localFile = info.localImageFile,
                                        contentDescription = info.displayName,
                                        modifier = Modifier.size(48.dp),
                                    )
                                } else {
                                    Icon(Icons.Default.Hub, contentDescription = null)
                                }
                            },
                            headlineContent = { Text(info.displayName) },
                            supportingContent = {
                                Column {
                                    info.deviceTypeModel?.let { Text(it) }
                                    info.matchHint?.let {
                                        Text(
                                            stringResource(R.string.generic_matched, it),
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.clickable { onSelect(info) },
                        )
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_close))
            }
        }
    }
}

internal data class TopologyRenderNode(
    val node: TopologyNode,
    val iconKind: TopologyNodeIconKind,
    val labelLines: List<String>,
)

internal data class TopologyRenderEdge(
    val sourceIndex: Int,
    val targetIndex: Int,
    val color: Color,
)

internal data class TopologyRenderData(
    val nodes: List<TopologyRenderNode>,
    val edges: List<TopologyRenderEdge>,
    val bounds: Rect,
)

internal fun buildTopologyRenderData(
    graph: TopologyGraph,
    fallbackEdgeColor: Color,
): TopologyRenderData {
    val nodes =
        graph.nodes.map { node ->
            TopologyRenderNode(
                node = node,
                iconKind = topologyNodeIconKind(node.label),
                labelLines = topologyLabelParts(node.label),
            )
        }
    val indexById = nodes.mapIndexed { index, node -> node.node.id to index }.toMap()
    val edges =
        graph.edges.mapNotNull { edge ->
            val sourceIndex = indexById[edge.source] ?: return@mapNotNull null
            val targetIndex = indexById[edge.target] ?: return@mapNotNull null
            TopologyRenderEdge(
                sourceIndex = sourceIndex,
                targetIndex = targetIndex,
                color = parseColor(edge.color, fallbackEdgeColor),
            )
        }
    return TopologyRenderData(nodes = nodes, edges = edges, bounds = graph.bounds())
}

private data class TopologyNodeLayout(
    val node: TopologyNode,
    val topLeft: Offset,
    val size: Size,
    val totalScale: Float,
)

private fun topologyNodeLayouts(
    renderData: TopologyRenderData,
    viewportSize: IntSize,
    zoom: Float,
    pan: Offset,
    dragOffsets: Map<String, Offset>,
): List<TopologyNodeLayout> {
    if (viewportSize == IntSize.Zero) return emptyList()
    val bounds = renderData.bounds
    val fitScale =
        topologyFitScale(
            bounds,
            (viewportSize.width - 32).coerceAtLeast(1).toFloat(),
            (viewportSize.height - 32).coerceAtLeast(1).toFloat(),
        )
    val totalScale = fitScale * zoom
    val screenCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f) + pan
    return renderData.nodes.map { renderNode ->
        val node = renderNode.node
        val offset = dragOffsets[node.id] ?: Offset.Zero
        val topLeft =
            screenCenter +
                (Offset(node.x + offset.x, node.y + offset.y) - bounds.center) * totalScale
        TopologyNodeLayout(
            node = node,
            topLeft = topLeft,
            size = Size(node.width * totalScale, node.height * totalScale),
            totalScale = totalScale,
        )
    }
}

private fun topologyTotalScale(bounds: Rect, viewportSize: IntSize, zoom: Float): Float {
    if (viewportSize == IntSize.Zero) return 0f
    return topologyFitScale(
        bounds,
        (viewportSize.width - 32).coerceAtLeast(1).toFloat(),
        (viewportSize.height - 32).coerceAtLeast(1).toFloat(),
    ) * zoom
}

private fun topologyNodeAt(
    position: Offset,
    renderData: TopologyRenderData,
    viewportSize: IntSize,
    zoom: Float,
    pan: Offset,
    dragOffsets: Map<String, Offset>,
): TopologyRenderNode? {
    val totalScale = topologyTotalScale(renderData.bounds, viewportSize, zoom)
    if (totalScale <= 0f) return null
    val screenCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f) + pan
    val boundsCenter = renderData.bounds.center
    return renderData.nodes.asReversed().firstOrNull { renderNode ->
        val node = renderNode.node
        val offset = dragOffsets[node.id] ?: Offset.Zero
        val topLeft =
            screenCenter +
                (Offset(node.x + offset.x, node.y + offset.y) - boundsCenter) * totalScale
        position.x >= topLeft.x &&
            position.x <= topLeft.x + node.width * totalScale &&
            position.y >= topLeft.y &&
            position.y <= topLeft.y + node.height * totalScale
    }
}

internal fun topologyFocusPan(
    bounds: Rect,
    viewportSize: IntSize,
    zoom: Float,
    focusedPoint: Offset,
): Offset {
    val fitScale =
        topologyFitScale(
            bounds,
            (viewportSize.width - 32).coerceAtLeast(1).toFloat(),
            (viewportSize.height - 32).coerceAtLeast(1).toFloat(),
        )
    return Offset(viewportSize.width / 2f, viewportSize.height / 2f) -
        (focusedPoint - bounds.center) * (fitScale * zoom) -
        Offset(viewportSize.width / 2f, viewportSize.height / 2f)
}

internal fun topologyButtonZoomPan(
    bounds: Rect,
    viewportSize: IntSize,
    currentZoom: Float,
    nextZoom: Float,
    currentPan: Offset,
    focusedPoint: Offset?,
): Offset {
    val fitScale =
        topologyFitScale(
            bounds,
            (viewportSize.width - 32).coerceAtLeast(1).toFloat(),
            (viewportSize.height - 32).coerceAtLeast(1).toFloat(),
        )
    val currentScale = (fitScale * currentZoom).coerceAtLeast(0.001f)
    val viewportCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
    val visiblePoint = bounds.center - currentPan / currentScale
    val target =
        focusedPoint
            ?: Offset(
                visiblePoint.x.coerceIn(bounds.left, bounds.right),
                visiblePoint.y.coerceIn(bounds.top, bounds.bottom),
            )
    return -(target - bounds.center) * (fitScale * nextZoom)
}

/** Keeps the point under a double-tap stationary while increasing the topology zoom. */
internal fun topologyDoubleTapZoomPan(
    viewportSize: IntSize,
    currentZoom: Float,
    nextZoom: Float,
    currentPan: Offset,
    tapPosition: Offset,
): Offset {
    val viewportCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
    val zoomRatio = nextZoom / currentZoom.coerceAtLeast(0.001f)
    return (tapPosition - viewportCenter) - (tapPosition - viewportCenter - currentPan) * zoomRatio
}

internal fun topologyZoomForScroll(
    currentZoom: Float,
    scrollY: Float,
    ctrlPressed: Boolean,
): Float =
    if (!ctrlPressed || scrollY == 0f) {
        currentZoom
    } else {
        (currentZoom * if (scrollY < 0f) ZOOM_STEP else 1f / ZOOM_STEP).coerceIn(
            MIN_TOPOLOGY_ZOOM,
            MAX_TOPOLOGY_ZOOM,
        )
    }

private const val TOPOLOGY_LAYER_PADDING = 24f
private const val TOPOLOGY_RERECORD_TOLERANCE = 0.05f
private const val TOPOLOGY_OVERLAY_MARGIN = 300f
private const val MIN_TOPOLOGY_ZOOM = 0.35f
private const val MAX_TOPOLOGY_ZOOM = 8f
private const val ZOOM_STEP = 1.4f
private const val TOPOLOGY_DOUBLE_TAP_ZOOM_FACTOR = 2f
private const val TOPOLOGY_LABEL_SCALE = 0.55f
private const val TOPOLOGY_DETAIL_SCALE = 1.4f
private const val TOPOLOGY_IMAGE_SCALE = 1.4f

internal enum class TopologyNodeIconKind {
    Generic,
    Compute,
    Network,
    Power,
    Wireless,
}

internal fun topologyNodeIconKind(label: String): TopologyNodeIconKind {
    val normalized = label.lowercase()
    return when {
        listOf("power", "pdu", "ups", "breaker", "outlet", "feed").any(normalized::contains) ->
            TopologyNodeIconKind.Power
        listOf("switch", "router", "firewall", "gateway", "access point", " wi-fi", "wifi")
            .any(normalized::contains) -> TopologyNodeIconKind.Network
        listOf("server", "nuc", "nas", "kvm", "proxmox", "compute").any(normalized::contains) ->
            TopologyNodeIconKind.Compute
        listOf(
                "sensor",
                "thermostat",
                "motion",
                "button",
                "plug",
                "light",
                "cube",
                "door",
                "wireless",
            )
            .any(normalized::contains) -> TopologyNodeIconKind.Wireless
        else -> TopologyNodeIconKind.Generic
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTopologyNodeIcon(
    kind: TopologyNodeIconKind,
    center: Offset,
    radius: Float,
    color: Color,
) {
    val strokeWidth = max(1f, radius * 0.22f)
    when (kind) {
        TopologyNodeIconKind.Generic -> drawCircle(color = color, radius = radius, center = center)
        TopologyNodeIconKind.Compute -> {
            drawRoundRect(
                color = color,
                topLeft = center - Offset(radius * 0.85f, radius * 0.7f),
                size = Size(radius * 1.7f, radius * 1.4f),
                cornerRadius = CornerRadius(radius * 0.18f),
                style = Stroke(width = strokeWidth),
            )
            repeat(2) { index ->
                val y = center.y - radius * 0.25f + index * radius * 0.5f
                drawLine(
                    color = color,
                    start = Offset(center.x - radius * 0.55f, y),
                    end = Offset(center.x + radius * 0.55f, y),
                    strokeWidth = strokeWidth,
                )
            }
        }
        TopologyNodeIconKind.Network -> {
            drawCircle(color = color, radius = radius * 0.35f, center = center)
            val top = center + Offset(0f, -radius)
            val right = center + Offset(radius, 0f)
            val bottom = center + Offset(0f, radius)
            val left = center + Offset(-radius, 0f)
            drawLine(color = color, start = center, end = top, strokeWidth = strokeWidth)
            drawCircle(color = color, radius = radius * 0.24f, center = top)
            drawLine(color = color, start = center, end = right, strokeWidth = strokeWidth)
            drawCircle(color = color, radius = radius * 0.24f, center = right)
            drawLine(color = color, start = center, end = bottom, strokeWidth = strokeWidth)
            drawCircle(color = color, radius = radius * 0.24f, center = bottom)
            drawLine(color = color, start = center, end = left, strokeWidth = strokeWidth)
            drawCircle(color = color, radius = radius * 0.24f, center = left)
        }
        TopologyNodeIconKind.Power -> {
            drawLine(
                color = color,
                start = center + Offset(0f, -radius),
                end = center + Offset(0f, radius * 0.25f),
                strokeWidth = strokeWidth,
            )
            drawArc(
                color = color,
                startAngle = 35f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = center - Offset(radius * 0.8f, radius * 0.8f),
                size = Size(radius * 1.6f, radius * 1.6f),
                style = Stroke(width = strokeWidth),
            )
        }
        TopologyNodeIconKind.Wireless -> {
            repeat(3) { index ->
                val scale =
                    when (index) {
                        0 -> 0.35f
                        1 -> 0.65f
                        else -> 0.95f
                    }
                drawArc(
                    color = color,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = center - Offset(radius * scale, radius * scale),
                    size = Size(radius * scale * 2f, radius * scale * 2f),
                    style = Stroke(width = strokeWidth),
                )
            }
            drawCircle(
                color = color,
                radius = strokeWidth * 0.8f,
                center = center + Offset(0f, radius * 0.55f),
            )
        }
    }
}

internal fun initialTopologyZoom(nodeCount: Int, viewportWidth: Float): Float =
    when {
        viewportWidth < 720f -> if (nodeCount > 40) 0.85f else 1f
        viewportWidth < 1200f -> if (nodeCount > 40) 0.95f else 1f
        else -> 1f
    }

internal fun topologyFitScale(bounds: Rect, availableWidth: Float, availableHeight: Float): Float =
    min(
            availableWidth / bounds.width.coerceAtLeast(1f),
            availableHeight / bounds.height.coerceAtLeast(1f),
        )
        // A fit scale already makes the whole graph visible. Capping it prevents a one-node or
        // malformed export from becoming a giant square before the user has interacted with it.
        .coerceIn(0.15f, 2f)

internal fun topologyLabelLines(label: String, totalScale: Float): List<String> {
    if (totalScale < TOPOLOGY_LABEL_SCALE) return emptyList()

    val lines = topologyLabelParts(label)
    return lines.take(if (totalScale < TOPOLOGY_DETAIL_SCALE) 1 else 3)
}

private fun topologyLabelParts(label: String): List<String> =
    label.lines().map { it.take(32) }.filter(String::isNotBlank).take(3)

private fun TopologyGraph.bounds(): Rect {
    if (nodes.isEmpty()) return Rect(0f, 0f, 1f, 1f)
    val minX = nodes.minOf(TopologyNode::x)
    val minY = nodes.minOf(TopologyNode::y)
    val maxX = nodes.maxOf { it.x + it.width }
    val maxY = nodes.maxOf { it.y + it.height }
    return Rect(minX - 40f, minY - 40f, maxX + 40f, maxY + 80f)
}

private fun TopologyGraph.contentCenter(): Offset {
    if (nodes.isEmpty()) return Offset.Zero
    return Offset(
        nodes.map { it.x + it.width / 2f }.average().toFloat(),
        nodes.map { it.y + it.height / 2f }.average().toFloat(),
    )
}

private fun parseColor(value: String, fallback: Color): Color =
    runCatching {
            Color(value.toColorInt())
        }
        .getOrDefault(fallback)

@Composable
private fun ZoomPercentLabel(zoomProvider: () -> Float) {
    Text(
        "${(zoomProvider() * 100).toInt()}%",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(horizontal = 2.dp),
    )
}

/**
 * Sizes and positions a node thumbnail from [layoutProvider] in the layout phase: the provider
 * reads zoom/pan, and layout-phase reads re-place the box on every frame without recomposing it.
 */
private fun Modifier.topologyNodePlacement(layoutProvider: () -> TopologyNodeLayout): Modifier =
    this.offset {
            val layout = layoutProvider()
            IntOffset(layout.topLeft.x.roundToInt(), layout.topLeft.y.roundToInt())
        }
        .layout { measurable, _ ->
            val size = layoutProvider().size
            val width = size.width.roundToInt().coerceAtLeast(0)
            val height = size.height.roundToInt().coerceAtLeast(0)
            val placeable = measurable.measure(Constraints.fixed(width, height))
            layout(width, height) { placeable.place(0, 0) }
        }

private fun topologyNodeLayout(
    renderNode: TopologyRenderNode,
    renderData: TopologyRenderData,
    viewportSize: IntSize,
    zoom: Float,
    pan: Offset,
    dragOffsets: Map<String, Offset>,
): TopologyNodeLayout {
    val bounds = renderData.bounds
    val totalScale = topologyTotalScale(bounds, viewportSize, zoom)
    val screenCenter = Offset(viewportSize.width / 2f, viewportSize.height / 2f) + pan
    val node = renderNode.node
    val offset = dragOffsets[node.id] ?: Offset.Zero
    return TopologyNodeLayout(
        node = node,
        topLeft =
            screenCenter +
                (Offset(node.x + offset.x, node.y + offset.y) - bounds.center) * totalScale,
        size = Size(node.width * totalScale, node.height * totalScale),
        totalScale = totalScale,
    )
}

/** Whether a node rect intersects the viewport (plus [margin] px), for culling overlay nodes. */
/**
 * Whether the re-recorded edge/box layer is stale enough, at [liveZoom], to be recorded again while
 * a pinch is in progress (NBC-494).
 */
internal fun topologyNeedsRerecord(recordedZoom: Float, liveZoom: Float): Boolean =
    recordedZoom <= 0f || abs(liveZoom / recordedZoom - 1f) > TOPOLOGY_RERECORD_TOLERANCE

/**
 * Cheap viewport cull for the per-frame icon and label overlay. The margin keeps wide, below-node
 * labels of nodes just outside the viewport.
 */
private fun topologyOverlayIsVisible(topLeft: Offset, size: Size, viewport: Size): Boolean =
    topLeft.x + size.width >= -TOPOLOGY_OVERLAY_MARGIN &&
        topLeft.y + size.height >= -TOPOLOGY_OVERLAY_MARGIN &&
        topLeft.x <= viewport.width + TOPOLOGY_OVERLAY_MARGIN &&
        topLeft.y <= viewport.height + TOPOLOGY_OVERLAY_MARGIN

internal fun topologyNodeIsVisible(
    topLeft: Offset,
    size: Size,
    viewportSize: IntSize,
    margin: Float = 48f,
): Boolean =
    topLeft.x + size.width >= -margin &&
        topLeft.y + size.height >= -margin &&
        topLeft.x <= viewportSize.width + margin &&
        topLeft.y <= viewportSize.height + margin
