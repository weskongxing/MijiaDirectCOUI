package com.mijiadirect.coui.ui.overlay

import android.content.Intent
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
import io.github.suqi8.coui.kmp.icon.extended.Back
import io.github.suqi8.coui.kmp.icon.extended.Close
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.icon.extended.Settings
import io.github.suqi8.coui.kmp.icon.extended.Tune
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PanelDialog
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberCouiHaptic()
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    val snackbarHostState = remember { SnackbarHostState() }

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
    BackHandler(enabled = focusedDid != null || manageMode) {
        if (focusedDid != null) focusedDid = null else manageMode = false
    }
    val allDevices = remember(rev) { MijiaStore.getVisibleDevices(context) }
    val favDids = remember(rev) { MijiaStore.getFavoriteDids(context).toSet() }
    val hiddenDids = remember(rev) { MijiaStore.getHiddenQuickGridDids(context) }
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

    val orderedDevices = remember(homeFiltered, effectivePill, favDids, hiddenDids, gridOrder, manageMode) {
        val roomList = when (effectivePill) {
            "全部" -> homeFiltered
            "常用" -> homeFiltered.filter { it.did in favDids }
            else -> homeFiltered.filter { it.roomName.ifBlank { "默认房间" } == effectivePill }
        }
        val visible = if (manageMode) roomList else roomList.filterNot { it.did in hiddenDids }
        if (gridOrder.isEmpty()) visible
        else {
            val rank = gridOrder.withIndex().associate { it.value to it.index }
            visible.sortedBy { rank[it.did] ?: Int.MAX_VALUE }
        }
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

    fun swapGridItem(index: Int, delta: Int) {
        val target = index + delta
        if (target !in orderedDevices.indices) return
        val ids = orderedDevices.map { it.did }.toMutableList()
        val tmp = ids[index]
        ids[index] = ids[target]
        ids[target] = tmp
        val merged = (ids + gridOrder).distinct()
        MijiaStore.setQuickGridOrder(context, merged)
        rev++
    }

    val focusedDevice = remember(focusedDid, allDevices) {
        focusedDid?.let { id -> allDevices.firstOrNull { it.did == id } ?: MijiaStore.findDevice(context, id) }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(state = snackbarHostState) },
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            OverlayBottomSheet(
                show = true,
                title = focusedDevice?.name ?: "米家直连",
                showInMaxHeight = true,
                onDismissRequest = onDismiss,
            ) {
                SheetColumn(Modifier.fillMaxSize()) {
                    // Panel Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(colors.cardBackground)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (focusedDevice != null) {
                            IconButton(onClick = { focusedDid = null }) {
                                Icon(COUIIcons.Back, contentDescription = "返回列表", tint = colors.labelPrimary)
                            }
                        }
                        Text(
                            text = focusedDevice?.roomName?.ifBlank { "默认房间" }
                                ?: "在线 ${orderedDevices.count { it.isOnline }} / ${orderedDevices.size} 台",
                            modifier = Modifier.weight(1f),
                            style = styles.bodyM,
                            color = colors.labelSecondary,
                        )

                        if (focusedDevice == null) {
                            IconButton(onClick = { manageMode = !manageMode }) {
                                Icon(
                                    COUIIcons.Tune,
                                    contentDescription = "管理排序",
                                    tint = if (manageMode) colors.primary else colors.labelSecondary,
                                )
                            }
                            IconButton(onClick = { refreshLiveStates() }) {
                                if (syncing) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                } else {
                                    Icon(COUIIcons.Refresh, contentDescription = "刷新", tint = colors.labelSecondary)
                                }
                            }
                            IconButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(context, MainActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                        )
                                    }
                                    onDismiss()
                                },
                            ) {
                                Icon(COUIIcons.Settings, contentDescription = "打开主应用", tint = colors.labelSecondary)
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(COUIIcons.Close, contentDescription = "关闭", tint = colors.labelSecondary)
                        }
                    }

                    if (focusedDevice != null) {
                        DeviceTunerContent(
                            device = focusedDevice,
                            manageMode = manageMode,
                            onRequestSafetyConfirm = { d, t -> safetyConfirmTarget = d to t },
                            onStatusMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                            onStateMutated = { rev++ },
                            onRemoveCardFromOverlay = {
                                MijiaStore.setHiddenQuickGridDids(context, hiddenDids + focusedDevice.did)
                                focusedDid = null
                                rev++
                            },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        if (homes.size > 1) {
                            OverlayDropdownPreference(
                                title = "家庭",
                                items = listOf("全部家庭") + homes.map { it.name },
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
                                    label = pill,
                                    selected = effectivePill == pill,
                                    onClick = { selectedPill = pill },
                                )
                            }
                            if (manageMode && hiddenDids.isNotEmpty()) {
                                TextButton(
                                    text = "恢复全部隐藏 (${hiddenDids.size})",
                                    onClick = {
                                        MijiaStore.setHiddenQuickGridDids(context, emptySet())
                                        rev++
                                    },
                                )
                            }
                        }

                        if (orderedDevices.isEmpty()) {
                            Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                EmptyState(
                                    title = if (allDevices.isEmpty()) "尚未同步米家设备" else "该房间下暂无可见设备",
                                    subtitle = "点击右上角设置图标进入米家直连主应用完成登录与同步",
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = if (manageMode) GridCells.Fixed(1) else GridCells.Adaptive(132.dp),
                                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                itemsIndexed(orderedDevices, key = { _, d -> d.did }) { index, dev ->
                                    val hasPower = RichTunerBuilder.hasCachedPower(context, dev)
                                    val isOn = hasPower && powerMap[dev.did] == true
                                    val isHidden = dev.did in hiddenDids
                                    val isSensor = RichTunerBuilder.isSensorOnlyDevice(dev)
                                    val summary = when {
                                        !dev.isOnline -> "离线"
                                        isSensor -> sensorSummaries[dev.did].orEmpty().ifBlank { "监测中" }
                                        !hasPower || powerMap[dev.did] == null -> "在线"
                                        isOn -> "已开启"
                                        else -> "已关闭"
                                    }
                                    OverlayDeviceCard(
                                        dev = dev,
                                        isOn = isOn && dev.isOnline,
                                        isHidden = isHidden,
                                        manageMode = manageMode,
                                        statusText = summary,
                                        onTap = {
                                            if (manageMode) {
                                                focusedDid = dev.did
                                                return@OverlayDeviceCard
                                            }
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
                                                        snackbarHostState.showSnackbar("控制失败：${r.exceptionOrNull()?.message}")
                                                    }
                                                }
                                            }
                                        },
                                        onLongPress = {
                                            haptic(CouiHapticEffect.LongVibrate)
                                            focusedDid = dev.did
                                        },
                                        onMoveLeft = { swapGridItem(index, -1) },
                                        onMoveRight = { swapGridItem(index, +1) },
                                        onToggleHide = {
                                            val next = if (isHidden) hiddenDids - dev.did else hiddenDids + dev.did
                                            MijiaStore.setHiddenQuickGridDids(context, next)
                                            rev++
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Single-instance Safety Lock confirmation dialog
            PanelDialog(
                show = safetyConfirmTarget != null,
                title = "安全锁确认",
                renderInRootScaffold = false,
                summary = safetyConfirmTarget?.let { (d, target) ->
                    val verb = when (target) {
                        true -> "开启"
                        false -> "关闭"
                        null -> "切换"
                    }
                    "确认${verb}「${d.name}」？"
                },
                onDismissRequest = { safetyConfirmTarget = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { safetyConfirmTarget = null },
                    positive = DialogButtonBarAction("确认执行", recommended = true) {
                        val (d, target) = safetyConfirmTarget ?: return@DialogButtonBarAction
                        safetyConfirmTarget = null
                        scope.launch(Dispatchers.IO) {
                            val r = MijiaCloudClient.controlDevicePower(context, d, target)
                            withContext(Dispatchers.Main) {
                                rev++
                                snackbarHostState.showSnackbar(
                                    if (r.isSuccess) "已执行「${d.name}」操作" else "执行失败：${r.exceptionOrNull()?.message}",
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OverlayDeviceCard(
    dev: MijiaDevice,
    isOn: Boolean,
    isHidden: Boolean,
    manageMode: Boolean,
    statusText: String,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onToggleHide: () -> Unit,
) {
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    val bgColor = when {
        isHidden -> colors.cardBackground.copy(alpha = 0.45f)
        isOn -> colors.primary.copy(alpha = if (colors.isDark) 0.24f else 0.14f)
        else -> colors.labelPrimary.copy(alpha = if (colors.isDark) 0.075f else 0.05f)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(bgColor)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            !dev.isOnline -> colors.labelTertiary
                            isOn -> colors.primary
                            else -> colors.primary.copy(alpha = 0.70f)
                        },
                    ),
            )
            Text(
                text = dev.roomName.ifBlank { "默认房间" },
                style = styles.bodyS,
                color = colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = dev.name,
            style = styles.bodyM,
            color = colors.labelPrimary,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (isHidden) "已隐藏 · $statusText" else statusText,
            style = styles.bodyS,
            color = if (isOn) colors.primary else colors.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (manageMode) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(modifier = Modifier.weight(1f), text = "前移", onClick = onMoveLeft)
                TextButton(modifier = Modifier.weight(1f), text = if (isHidden) "恢复" else "隐藏", onClick = onToggleHide)
                TextButton(modifier = Modifier.weight(1f), text = "后移", onClick = onMoveRight)
            }
        }
    }
}
