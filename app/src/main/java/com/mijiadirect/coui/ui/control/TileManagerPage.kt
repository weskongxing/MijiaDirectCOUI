package com.mijiadirect.coui.ui.control

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.tile.TileIconRenderer
import com.mijiadirect.coui.tile.TileSlotManager
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PanelDialog
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TileManagerPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var rev by remember { mutableIntStateOf(0) }
    val devices = remember(rev) { MijiaStore.getVisibleDevices(context) }
    val scenes = remember(rev) { MijiaStore.getManualScenes(context) }
    val boundDevices = remember(rev) { TileSlotManager.getBoundDeviceSlots(context) }
    val boundScenes = remember(rev) { TileSlotManager.getBoundSceneSlots(context) }
    val customIcons = remember(rev) { MijiaStore.getCustomTileIcons(context) }

    var syncingScenes by remember { mutableStateOf(false) }
    var showAddDeviceDialog by remember { mutableStateOf(false) }
    var showAddSceneDialog by remember { mutableStateOf(false) }
    // Pair(customIconKey, displayTitle)
    var iconPickerTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun refreshScenes() {
        if (syncingScenes) return
        scope.launch {
            syncingScenes = true
            val res = withContext(Dispatchers.IO) { MijiaCloudClient.fetchManualScenes(context, force = true) }
            syncingScenes = false
            rev++
            snackbarHostState.showSnackbar(
                res.fold(
                    onSuccess = { "已同步 ${it.size} 个米家手动控制场景" },
                    onFailure = { "同步场景失败：${it.message}" },
                ),
            )
        }
    }

    CouiPage(
        title = "快捷磁贴管理",
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        snackbarHostState = snackbarHostState,
        actions = {
            IconButton(onClick = { refreshScenes() }) {
                if (syncingScenes) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Icon(COUIIcons.Refresh, contentDescription = "同步手动场景", tint = COUITheme.colorScheme.labelPrimary)
                }
            }
        },
        overlays = {
            // Add Device Tile Picker
            PanelDialog(
                show = showAddDeviceDialog,
                title = "添加设备磁贴",
                summary = "选择要添加到控制中心的设备",
                onDismissRequest = { showAddDeviceDialog = false },
            ) {
                val boundDids = boundDevices.map { it.second }.toSet()
                val available = devices.filter { it.did !in boundDids }
                if (available.isEmpty()) {
                    EmptyState(
                        title = "没有可新增的设备",
                        subtitle = if (devices.isEmpty()) "请先在设备页同步米家设备" else "所有可见设备均已绑定磁贴",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                            CardListGroup {
                                available.forEach { dev ->
                                    item {
                                        BasicComponent(
                                            title = dev.name,
                                            summary = "${dev.roomName.ifBlank { "默认房间" }} · ${if (dev.isOnline) "在线" else "离线"}",
                                            onClick = {
                                                val slot = TileSlotManager.findNextFreeDeviceSlot(context)
                                                showAddDeviceDialog = false
                                                if (slot == null) {
                                                    scope.launch { snackbarHostState.showSnackbar("48 个设备磁贴槽位已满") }
                                                } else {
                                                    TileSlotManager.bindDeviceSlot(context, slot, dev.did, requestAddToQs = true)
                                                    rev++
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("关闭") { showAddDeviceDialog = false },
                    positive = null,
                )
            }

            // Add Scene Tile Picker
            PanelDialog(
                show = showAddSceneDialog,
                title = "添加场景磁贴",
                summary = "选择要添加到控制中心的手动场景",
                onDismissRequest = { showAddSceneDialog = false },
            ) {
                val boundSceneIds = boundScenes.map { it.second.sceneId }.toSet()
                val available = scenes.filter { it.sceneId !in boundSceneIds }
                if (available.isEmpty()) {
                    EmptyState(
                        title = "暂无可绑定的手动场景",
                        subtitle = "可点击右上角刷新按钮从米家云端拉取手动控制场景",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                            CardListGroup {
                                available.forEach { scn ->
                                    item {
                                        BasicComponent(
                                            title = scn.name,
                                            summary = "${scn.homeName.ifBlank { "米家家庭" }} · ID ${scn.sceneId}",
                                            onClick = {
                                                val slot = TileSlotManager.findNextFreeSceneSlot(context)
                                                showAddSceneDialog = false
                                                if (slot == null) {
                                                    scope.launch { snackbarHostState.showSnackbar("48 个场景磁贴槽位已满") }
                                                } else {
                                                    TileSlotManager.bindSceneSlot(context, slot, scn, requestAddToQs = true)
                                                    rev++
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("刷新场景") {
                        showAddSceneDialog = false
                        refreshScenes()
                    },
                    positive = DialogButtonBarAction("关闭", recommended = true) { showAddSceneDialog = false },
                )
            }

            // 26-category Custom Icon Picker
            PanelDialog(
                show = iconPickerTarget != null,
                title = "选择磁贴图标",
                summary = iconPickerTarget?.second,
                onDismissRequest = { iconPickerTarget = null },
            ) {
                val targetKey = iconPickerTarget?.first.orEmpty()
                val currentCat = customIcons[targetKey] ?: "AUTO"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Chip(
                            label = "自动识别",
                            selected = currentCat == "AUTO",
                            onClick = {
                                MijiaStore.setCustomTileIcon(context, targetKey, null)
                                TileSlotManager.refreshMatchingBoundSlots(context, targetKey)
                                iconPickerTarget = null
                                rev++
                            },
                        )
                        TileIconRenderer.ICON_CATALOG.forEach { entry ->
                            Chip(
                                label = entry.label,
                                selected = currentCat == entry.key,
                                onClick = {
                                    MijiaStore.setCustomTileIcon(context, targetKey, entry.key)
                                    TileSlotManager.refreshMatchingBoundSlots(context, targetKey)
                                    iconPickerTarget = null
                                    rev++
                                },
                            )
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("关闭") { iconPickerTarget = null },
                    positive = null,
                )
            }
        },
    ) {
        // 1. Panel Quick Tile
        item(key = "panel_tile_card") {
            PreferenceCategory(title = "悬浮面板")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "悬浮面板磁贴",
                            summary = "点击快速打开设备控制面板",
                            endActions = {
                                TextButton(
                                    text = "添加",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { TileSlotManager.requestAddPanelTile(context) },
                                )
                            },
                            onClick = { TileSlotManager.requestAddPanelTile(context) },
                        )
                    }
                }
            }
        }

        // 2. Device Tile Slots (1..48)
        item(key = "device_tiles_section") {
            PreferenceCategory(title = "设备磁贴 (${boundDevices.size}/${MijiaStore.TILE_SLOT_COUNT})")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "新增设备磁贴",
                            summary = "单击开关，长按调节参数",
                            endActions = {
                                TextButton(
                                    text = "添加",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { showAddDeviceDialog = true },
                                )
                            },
                            onClick = { showAddDeviceDialog = true },
                        )
                    }
                    boundDevices.forEach { (slot, did) ->
                        val dev = MijiaStore.findDevice(context, did)
                        val title = dev?.name ?: "未知设备 ($did)"
                        val iconKey = "dev:$did"
                        val customCat = customIcons[iconKey]
                        val catLabel = TileIconRenderer.ICON_CATALOG.firstOrNull { it.key == customCat }?.label ?: "自动图标"
                        item {
                            BasicComponent(
                                title = "槽位 #$slot · $title",
                                summary = "${dev?.roomName?.ifBlank { "默认房间" } ?: "离线"} · $catLabel",
                                endActions = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            text = "图标",
                                            onClick = { iconPickerTarget = iconKey to title },
                                        )
                                        TextButton(
                                            text = "解绑",
                                            onClick = {
                                                TileSlotManager.bindDeviceSlot(context, slot, "", requestAddToQs = false)
                                                rev++
                                            },
                                        )
                                    }
                                },
                                onClick = {
                                    TileSlotManager.bindDeviceSlot(context, slot, did, requestAddToQs = true)
                                },
                            )
                        }
                    }
                }
            }
        }

        // 3. Manual Scene Tile Slots (1..48)
        item(key = "scene_tiles_section") {
            PreferenceCategory(title = "场景磁贴 (${boundScenes.size}/${MijiaStore.TILE_SLOT_COUNT})")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "新增场景磁贴",
                            summary = "已同步 ${scenes.size} 个手动场景",
                            endActions = {
                                TextButton(
                                    text = "添加",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { showAddSceneDialog = true },
                                )
                            },
                            onClick = { showAddSceneDialog = true },
                        )
                    }
                    boundScenes.forEach { (slot, scn) ->
                        val iconKey = "scene:${scn.sceneId}"
                        val customCat = customIcons[iconKey]
                        val catLabel = TileIconRenderer.ICON_CATALOG.firstOrNull { it.key == customCat }?.label ?: "自动图标"
                        item {
                            BasicComponent(
                                title = "场景 #$slot · ${scn.name}",
                                summary = "${scn.homeName.ifBlank { "手动场景" }} · $catLabel",
                                endActions = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            text = "执行",
                                            onClick = {
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) { MijiaCloudClient.executeManualScene(context, scn) }
                                                    snackbarHostState.showSnackbar(
                                                        if (res.isSuccess) "⚡ 已执行「${scn.name}」" else "执行失败：${res.exceptionOrNull()?.message}",
                                                    )
                                                }
                                            },
                                        )
                                        TextButton(
                                            text = "图标",
                                            onClick = { iconPickerTarget = iconKey to scn.name },
                                        )
                                        TextButton(
                                            text = "解绑",
                                            onClick = {
                                                TileSlotManager.bindSceneSlot(context, slot, null, requestAddToQs = false)
                                                rev++
                                            },
                                        )
                                    }
                                },
                                onClick = {
                                    TileSlotManager.bindSceneSlot(context, slot, scn, requestAddToQs = true)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
