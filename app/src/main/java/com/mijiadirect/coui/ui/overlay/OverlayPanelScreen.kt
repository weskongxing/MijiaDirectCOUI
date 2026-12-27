package com.mijiadirect.coui.ui.overlay

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.content.Intent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.mijiadirect.coui.core.spec.DeviceIconRepository
import com.mijiadirect.coui.xposed.systemui.PanelTileLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ui.MainActivity
import com.mijiadirect.coui.ui.components.DeviceTunerContent
import com.mijiadirect.coui.ui.components.SheetColumn
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.SnackbarHost
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.icon.COUIIcons
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.icon.extended.Settings
import io.github.suqi8.coui.kmp.icon.extended.Tune
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PromptDialog
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OverlayPanelScreen(
    initialTargetDid: String?,
    initialSafetyConfirm: SafetyLockManager.PendingConfirmSlot?,
    onDismiss: () -> Unit,
    parentSnackbar: SnackbarHostState? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberCouiHaptic()
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    val snackbarHostState = parentSnackbar ?: remember { SnackbarHostState() }

    var rev by remember { mutableIntStateOf(0) }
    var syncing by remember { mutableStateOf(false) }
    var manageMode by remember { mutableStateOf(false) }
    var selectedHomeId by remember { mutableStateOf("ALL") }
    var selectedPill by remember { mutableStateOf("FAV_OR_ALL") }
    var focusedDid by remember(initialTargetDid) { mutableStateOf(initialTargetDid?.takeIf { it.isNotBlank() }) }
    var safetyConfirmTarget by remember(initialSafetyConfirm) {
        mutableStateOf<Pair<MijiaDevice, Boolean?>?>(
            initialSafetyConfirm?.let { slot ->
                MijiaStore.findDevice(context, slot.did)?.let { dev ->
                    dev to (if (slot.hasTarget) slot.targetOn else null)
                }
            },
        )
    }

    val homes = remember(rev) {
        val allowed = MijiaStore.getSelectedHomeIds(context)
        MijiaStore.getHomes(context).filter { allowed.isEmpty() || it.id in allowed }
    }
    LaunchedEffect(homes) {
        if (homes.none { it.id == selectedHomeId }) selectedHomeId = "ALL"
    }
    var showing by remember(initialTargetDid) { mutableStateOf(true) }
    val closePanel = { showing = false }
    com.mijiadirect.coui.ui.components.SheetBlur(showing && parentSnackbar != null)
    val goBack: () -> Unit = {
        when {
            focusedDid != null && initialTargetDid == null -> { focusedDid = null; rev++ }
            manageMode && focusedDid == null -> manageMode = false
            else -> showing = false
        }
    }
    val allDevices = remember(rev) { MijiaStore.getVisibleDevices(context) }
    val favDids = remember(rev) { MijiaStore.getFavoriteDids(context).toSet() }
    val gridOrder = remember(rev) { MijiaStore.getQuickGridOrder(context) }
    val pillOrder = remember(rev) { MijiaStore.getQuickPillOrder(context) }
    val powerMap = remember(rev) { MijiaStore.getKnownPowerStates(context) }
    val sensorSummaries = remember(rev) { MijiaStore.getSensorSummaries(context) }

    val homeFiltered = remember(allDevices, selectedHomeId) {
        if (selectedHomeId == "ALL") allDevices else allDevices.filter { it.homeId == selectedHomeId }
    }

    val pills = remember(homeFiltered, favDids, pillOrder) {
        val base = buildList {
            if (favDids.isNotEmpty()) add("常用")
            add("全部")
            addAll(homeFiltered.map { it.roomName.ifBlank { "默认房间" } }.distinct())
        }.distinct()
        if (pillOrder.isEmpty()) base
        else {
            val rank = pillOrder.withIndex().associate { it.value to it.index }
            base.sortedBy { rank[it] ?: Int.MAX_VALUE }
        }
    }

    val effectivePill = remember(selectedPill, pills) {
        when {
            selectedPill in pills -> selectedPill
            "常用" in pills -> "常用"
            else -> pills.firstOrNull() ?: "全部"
        }
    }

    val orderedDevices = remember(homeFiltered, effectivePill, favDids, gridOrder) {
        val visible = when (effectivePill) {
            "全部" -> homeFiltered
            "常用" -> homeFiltered.filter { it.did in favDids }
            else -> homeFiltered.filter { it.roomName.ifBlank { "默认房间" } == effectivePill }
        }
        MijiaStore.inPanelOrder(visible, gridOrder) { it.did }
    }

    fun refreshLiveStates() {
        if (syncing) return
        scope.launch {
            syncing = true
            withContext(Dispatchers.IO) {
                MijiaCloudClient.syncPowerStates(context, orderedDevices.take(24))
            }
            syncing = false
            rev++
        }
    }

    LaunchedEffect(Unit) {
        if (allDevices.isNotEmpty()) refreshLiveStates()
    }

    fun saveGridOrder(preview: List<MijiaDevice>) {
        if (preview == orderedDevices) return
        val ids = preview.map { it.did }
        // Keep devices outside the current room in their original slots.
        val members = ids.toSet()
        val reordered = ids.iterator()
        val merged = (gridOrder + allDevices.map { it.did }).distinct().map {
            if (it in members) reordered.next() else it
        }
        MijiaStore.setQuickGridOrder(context, merged)
        context.contentResolver.notifyChange(
            android.net.Uri.parse(com.mijiadirect.coui.ipc.ProviderContract.PROVIDER_URI_STR), null,
        )
        rev++
    }

    val focusedDevice = remember(focusedDid, allDevices) {
        focusedDid?.let { id -> allDevices.firstOrNull { it.did == id } ?: MijiaStore.findDevice(context, id) }
    }

    PanelHost(parentSnackbar == null, snackbarHostState) {
        Box(modifier = Modifier.fillMaxSize()) {
            OverlayBottomSheet(
                show = showing,
                backgroundColor = io.github.suqi8.coui.kmp.layout.BottomSheetDefaults.backgroundColor().let { base ->
                    val window = androidx.activity.compose.LocalActivity.current?.window
                    val blurBehind = (window?.attributes?.flags ?: 0) and
                        android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0
                    if (parentSnackbar == null && blurBehind) base.copy(alpha = .78f) else base
                },
                onDismissFinished = { if (!showing) onDismiss() },
                showInMaxHeight = true,
                onDismissRequest = closePanel,
            ) {
                BackHandler(enabled = showing && safetyConfirmTarget == null) { goBack() }
                androidx.compose.animation.AnimatedContent(
                    targetState = focusedDevice, contentKey = { it?.did }, label = "DevicePanel",
                    transitionSpec = {
                        val direction = if (targetState == null) -1 else 1
                        androidx.compose.animation.slideInHorizontally { direction * it } togetherWith
                            androidx.compose.animation.slideOutHorizontally { -direction * it }
                    },
                ) { focusedDevice ->
                    SheetColumn(Modifier.fillMaxSize()) {
                        if (focusedDevice == null) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TextButton(
                                    text = msg(R.string.ui_close), onClick = closePanel,
                                    minWidth = 60.dp, minHeight = 40.dp,
                                    insideMargin = PaddingValues(horizontal = 12.dp),
                                )
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { manageMode = !manageMode }) {
                                    Icon(
                                        COUIIcons.Tune,
                                        contentDescription = msg(R.string.ui_reorder),
                                        tint = if (manageMode) colors.primary else colors.labelSecondary,
                                    )
                                }
                                IconButton(onClick = { refreshLiveStates() }) {
                                    if (syncing) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                    } else {
                                        Icon(COUIIcons.Refresh, contentDescription = msg(R.string.ui_refresh), tint = colors.labelSecondary)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        if (parentSnackbar == null) runCatching {
                                            context.startActivity(
                                                Intent(context, MainActivity::class.java)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                            )
                                        }
                                        closePanel()
                                    },
                                ) {
                                    Icon(COUIIcons.Settings, contentDescription = msg(R.string.ui_open_app), tint = colors.labelSecondary)
                                }
                            }
                            val online = orderedDevices.count { it.isOnline }
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                Text(
                                    text = msg(R.string.ui_mijia_direct),
                                    style = styles.headlineXS.copy(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
                                    color = colors.labelPrimary,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(7.dp).clip(CircleShape)
                                        .background(if (online > 0) colors.primary else colors.labelTertiary))
                                    Text(
                                        text = msg(R.string.ui_online_280, online, orderedDevices.size),
                                        style = styles.bodyS.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                        color = colors.labelPrimary,
                                    )
                                }
                            }
                        }

                        if (focusedDevice != null) {
                            DeviceTunerContent(
                                onClose = goBack,
                                device = focusedDevice,
                                onRequestSafetyConfirm = { d, t -> safetyConfirmTarget = d to t },
                                onStatusMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            if (homes.size > 1) {
                                OverlayDropdownPreference(
                                    title = msg(R.string.ui_home_281),
                                    items = listOf(msg(R.string.ui_all_homes_245)) + homes.map { it.name },
                                    selectedIndex = homes.indexOfFirst { it.id == selectedHomeId } + 1,
                                    onSelectedIndexChange = { index ->
                                        selectedHomeId = homes.getOrNull(index - 1)?.id ?: "ALL"
                                        selectedPill = "全部"
                                    },
                                )
                            }

                            // Room filter pills
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                pills.forEach { pill ->
                                    Chip(
                                        label = when (pill) { "全部" -> msg(R.string.ui_all); "常用" -> msg(R.string.ui_favorites_276); "默认房间" -> msg(R.string.ui_default_room); else -> pill },
                                        selected = effectivePill == pill,
                                        onClick = { selectedPill = pill },
                                    )
                                }

                            }

                            if (orderedDevices.isEmpty()) {
                                Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    EmptyState(
                                        title = if (allDevices.isEmpty()) msg(R.string.ui_no_devices_synced) else msg(R.string.ui_no_devices_in_this_room),
                                        subtitle = msg(R.string.ui_open_settings_to_sign_in_and_sync_devices),
                                    )
                                }
                            } else {
                                val grid = rememberLazyGridState()
                                var dragged by remember { mutableStateOf<Int?>(null) }
                                var settling by remember { mutableStateOf<GridLanding?>(null) }
                                var position by remember { mutableStateOf(Offset.Zero) }
                                var destination by remember { mutableIntStateOf(0) }
                                // Reorder only the preview until release. Cancellation discards it.
                                fun previewOrder(): List<MijiaDevice> {
                                    val from = dragged
                                    return if (from == null || from !in orderedDevices.indices ||
                                        destination !in orderedDevices.indices || from == destination) orderedDevices
                                    else orderedDevices.toMutableList().apply { add(destination, removeAt(from)) }
                                }
                                var pointer by remember { mutableStateOf(Offset.Zero) }
                                var dragWidth by remember { mutableIntStateOf(0) }
                                var grab by remember { mutableStateOf(Offset.Zero) }
                                val tilt = if (manageMode) rememberInfiniteTransition(label = msg(R.string.ui_sort)).animateFloat(
                                    -1.25f, 1.25f, infiniteRepeatable(tween(135), RepeatMode.Reverse), label = "轻摇"
                                ) else null
                                fun androidx.compose.foundation.lazy.grid.LazyGridItemInfo.origin() =
                                    Offset(offset.x.toFloat(), (offset.y + grid.layoutInfo.beforeContentPadding).toFloat())
                                fun hit(point: Offset) = grid.layoutInfo.visibleItemsInfo.firstOrNull {
                                    val local = point - it.origin()
                                    local.x >= 0 && local.x < it.size.width && local.y >= 0 && local.y < it.size.height
                                }
                                fun updateDestination() {
                                    hit(pointer)?.let { destination = it.index }
                                }
                                fun finishDrag(cancel: Boolean) {
                                    val from = dragged ?: return
                                    val device = orderedDevices.getOrNull(from)
                                    if (device != null) {
                                        val target = if (cancel) from else destination
                                        position = pointer - grab
                                        settling = GridLanding(device, target, position)
                                        if (!cancel) saveGridOrder(previewOrder())
                                    }
                                    dragged = null
                                }
                                BackHandler(dragged != null) { finishDrag(cancel = true) }
                                LaunchedEffect(settling) {
                                    val landing = settling ?: return@LaunchedEffect
                                    try {
                                        // Edge scrolling may have recycled the original slot on cancel.
                                        fun slot() = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == landing.index }
                                        if (slot() == null) grid.animateScrollToItem(landing.index)
                                        val end = slot()?.origin() ?: return@LaunchedEffect
                                        Animatable(landing.start, Offset.VectorConverter).animateTo(
                                            end, tween(245, easing = CubicBezierEasing(.22f, .82f, .28f, 1f))
                                        ) { position = value }
                                    } finally {
                                        if (settling === landing) settling = null
                                    }
                                }
                                LaunchedEffect(dragged) {
                                    while (dragged != null) {
                                        androidx.compose.runtime.withFrameMillis { }
                                        if (dragged == null) break
                                        val y = pointer.y
                                        val height = grid.layoutInfo.viewportSize.height
                                        val band = height * .12f
                                        val speed = when {
                                            y < band -> -band / 6
                                            y > height - band -> band / 6
                                            else -> 0f
                                        }
                                        if (speed != 0f && grid.scrollBy(speed) != 0f) updateDestination()
                                    }
                                }
                                @Composable
                                fun DeviceItem(dev: MijiaDevice, itemModifier: Modifier) {
                                    val hasPower = RichTunerBuilder.hasCachedPower(context, dev)
                                    val isOn = hasPower && powerMap[dev.did] == true
                                    val isSensor = RichTunerBuilder.isSensorOnlyDevice(dev)
                                    val summary = when {
                                        !dev.isOnline -> msg(R.string.ui_offline)
                                        isSensor -> sensorSummaries[dev.did].orEmpty().ifBlank { msg(R.string.ui_monitoring) }
                                        !hasPower || powerMap[dev.did] == null -> msg(R.string.ui_online)
                                        isOn -> msg(R.string.ui_on_288)
                                        else -> msg(R.string.ui_off_220)
                                    }
                                    OverlayDeviceCard(
                                        dev = dev,
                                        isOn = isOn && dev.isOnline,
                                        modifier = itemModifier,
                                        statusText = summary,
                                        onTap = {
                                            if (manageMode) return@OverlayDeviceCard
                                            if (!hasPower || isSensor || RichTunerBuilder.isCameraDevice(dev) || !dev.isOnline) {
                                                focusedDid = dev.did
                                                return@OverlayDeviceCard
                                            }
                                            haptic(CouiHapticEffect.Switch)
                                            val nextOn = !isOn
                                            if (SafetyLockManager.isDeviceProtected(context, dev)) {
                                                safetyConfirmTarget = dev to nextOn
                                                return@OverlayDeviceCard
                                            }
                                            scope.launch(Dispatchers.IO) {
                                                val r = MijiaCloudClient.controlDevicePower(context, dev, nextOn)
                                                withContext(Dispatchers.Main) {
                                                    rev++
                                                    if (r.isFailure) {
                                                        snackbarHostState.showSnackbar(msg(R.string.ui_control_failed, r.exceptionOrNull()?.message))
                                                    }
                                                }
                                            }
                                        },
                                        onLongPress = if (manageMode) null else ({
                                            haptic(CouiHapticEffect.LongVibrate)
                                            focusedDid = dev.did
                                        }),
                                    )
                                }
                                val preview = remember(orderedDevices, dragged, destination) { previewOrder() }
                                val floating = settling?.device ?: dragged?.let { orderedDevices.getOrNull(it) }
                                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                                    LazyVerticalGrid(
                                        state = grid,
                                        userScrollEnabled = !manageMode,
                                        columns = GridCells.Adaptive(132.dp),
                                        modifier = Modifier.fillMaxWidth()
                                            .pointerInput(manageMode, orderedDevices, gridOrder) {
                                                if (!manageMode) return@pointerInput
                                                try {
                                                    detectDragGestures(
                                                        onDragStart = { pos ->
                                                            hit(pos)?.let {
                                                                settling = null
                                                                dragWidth = it.size.width
                                                                destination = it.index
                                                                dragged = it.index
                                                                pointer = pos
                                                                grab = pos - it.origin()
                                                            }
                                                        },
                                                        onDragCancel = { finishDrag(cancel = true) },
                                                        onDragEnd = {
                                                            finishDrag(cancel = pointer.x !in 0f..size.width.toFloat() ||
                                                                pointer.y !in 0f..size.height.toFloat())
                                                        },
                                                    ) { change, delta ->
                                                        if (dragged != null) {
                                                            change.consume()
                                                            pointer += delta
                                                            updateDestination()
                                                        }
                                                    }
                                                } finally { finishDrag(cancel = true) }
                                            },
                                        contentPadding = PaddingValues(16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        itemsIndexed(preview, key = { _, d -> d.did }) { index, dev ->
                                            val moving = floating?.did == dev.did
                                            val placement = if (moving) Modifier else Modifier.animateItem(
                                                fadeInSpec = null, fadeOutSpec = null,
                                                placementSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
                                            )
                                            DeviceItem(dev, placement.graphicsLayer {
                                                alpha = if (moving) 0f else 1f
                                                rotationZ = (tilt?.value ?: 0f) * (if (index % 2 == 0) 1 else -1)
                                            })
                                        }
                                    }
                                    // The source cell may be recycled during edge scrolling.
                                    floating?.let { dev ->
                                        DeviceItem(dev, Modifier.width(with(LocalDensity.current) { dragWidth.toDp() })
                                            .graphicsLayer {
                                                val origin = if (settling != null) position else pointer - grab
                                                translationX = origin.x
                                                translationY = origin.y
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Single-instance Safety Lock confirmation dialog
            PromptDialog(
                show = safetyConfirmTarget != null,
                title = msg(R.string.ui_safety_lock),
                renderInRootScaffold = parentSnackbar != null,
                summary = safetyConfirmTarget?.let { (d, target) ->
                    val verb = when (target) {
                        true -> msg(R.string.ui_turn_on)
                        false -> msg(R.string.ui_turn_off)
                        null -> msg(R.string.ui_toggle)
                    }
                    msg(R.string.ui_confirm_action, verb, d.name)
                },
                onDismissRequest = { safetyConfirmTarget = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { safetyConfirmTarget = null },
                    positive = DialogButtonBarAction(msg(R.string.ui_confirm), recommended = true) {
                        val (d, target) = safetyConfirmTarget ?: return@DialogButtonBarAction
                        safetyConfirmTarget = null
                        scope.launch(Dispatchers.IO) {
                            val r = MijiaCloudClient.controlDevicePower(context, d, target)
                            withContext(Dispatchers.Main) {
                                rev++
                                snackbarHostState.showSnackbar(
                                    if (r.isSuccess) msg(R.string.ui_controlled, d.name) else msg(R.string.ui_failed_292, r.exceptionOrNull()?.message),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

private class GridLanding(val device: MijiaDevice, val index: Int, val start: Offset)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OverlayDeviceCard(
    dev: MijiaDevice,
    isOn: Boolean,
    modifier: Modifier,
    statusText: String,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
) {
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    val context = LocalContext.current
    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, dev.did, dev.iconUrl) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val url = DeviceIconRepository.resolveIconUrl(context, dev)
                DeviceIconRepository.getCachedBitmap(context, url)
                    ?: DeviceIconRepository.getOrDownloadPngBytes(context, url)?.let {
                        android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
            }.getOrNull()
        }
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
        .background(colors.labelPrimary.copy(alpha = if (colors.isDark) .10f else .06f))
        .combinedClickable(onClick = onTap, onLongClick = onLongPress).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(
                if (isOn) colors.primary.copy(alpha = .35f) else colors.labelPrimary.copy(alpha = .12f)),
                contentAlignment = Alignment.Center) {
                val icon = bitmap
                if (icon == null) Text(PanelTileLayout.label(dev.name).take(1))
                else Image(icon.asImageBitmap(), null, Modifier.size(30.dp), alpha = if (dev.isOnline) 1f else .5f)
            }
            Column(Modifier.weight(1f)) {
                Text(PanelTileLayout.label(dev.name), style = styles.bodyM, color = colors.labelPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(PanelTileLayout.reading(statusText), style = styles.bodyS,
                    color = if (isOn) colors.primary else colors.labelSecondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }

    }
}

// In-app previews inherit the root Scaffold's live panel backdrop.
@Composable
private fun PanelHost(standalone: Boolean, snackbar: SnackbarHostState, content: @Composable () -> Unit) {
    if (standalone) {
        Scaffold(containerColor = Color.Transparent, snackbarHost = { SnackbarHost(state = snackbar) }) {
            content()
        }
    } else {
        content()
    }
}
