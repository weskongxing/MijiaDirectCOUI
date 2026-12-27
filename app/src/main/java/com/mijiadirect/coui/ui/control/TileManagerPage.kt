package com.mijiadirect.coui.ui.control

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
                    onSuccess = { msg(R.string.ui_synced_scenes, it.size) },
                    onFailure = { msg(R.string.ui_sync_failed, it.message) },
                ),
            )
        }
    }

    CouiPage(
        title = msg(R.string.ui_manage_quick_tiles),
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
                    Icon(COUIIcons.Refresh, contentDescription = msg(R.string.ui_sync_scenes), tint = COUITheme.colorScheme.labelPrimary)
                }
            }
        },
        overlays = {
            // Add Device Tile Picker
            PanelDialog(
                show = showAddDeviceDialog,
                title = msg(R.string.ui_add_device_tile),
                summary = msg(R.string.ui_choose_a_device_for_control_center),
                onDismissRequest = { showAddDeviceDialog = false },
            ) {
                val boundDids = boundDevices.map { it.second }.toSet()
                val available = devices.filter { it.did !in boundDids }
                if (available.isEmpty()) {
                    EmptyState(
                        title = msg(R.string.ui_no_more_devices),
                        subtitle = if (devices.isEmpty()) msg(R.string.ui_sync_devices_first_159) else msg(R.string.ui_all_devices_already_have_tiles),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).padding(horizontal = 16.dp),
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
                                            summary = "${dev.roomName.ifBlank { msg(R.string.ui_default_room) }} · ${if (dev.isOnline) msg(R.string.ui_online) else msg(R.string.ui_offline)}",
                                            onClick = {
                                                val slot = TileSlotManager.findNextFreeDeviceSlot(context)
                                                showAddDeviceDialog = false
                                                if (slot == null) {
                                                    scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_all_48_device_slots_are_full)) }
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
                    negative = DialogButtonBarAction(msg(R.string.ui_close)) { showAddDeviceDialog = false },
                    positive = null,
                )
            }

            // Add Scene Tile Picker
            PanelDialog(
                show = showAddSceneDialog,
                title = msg(R.string.ui_add_scene_tile),
                summary = msg(R.string.ui_choose_a_scene_for_control_center),
                onDismissRequest = { showAddSceneDialog = false },
            ) {
                val boundSceneIds = boundScenes.map { it.second.sceneId }.toSet()
                val available = scenes.filter { it.sceneId !in boundSceneIds }
                if (available.isEmpty()) {
                    EmptyState(
                        title = msg(R.string.ui_no_available_scenes),
                        subtitle = msg(R.string.ui_tap_refresh_to_fetch_scenes),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).padding(horizontal = 16.dp),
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
                                            summary = "${scn.homeName.ifBlank { msg(R.string.ui_xiaomi_home_169) }} · ID ${scn.sceneId}",
                                            onClick = {
                                                val slot = TileSlotManager.findNextFreeSceneSlot(context)
                                                showAddSceneDialog = false
                                                if (slot == null) {
                                                    scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_all_48_scene_slots_are_full)) }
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
                    negative = DialogButtonBarAction(msg(R.string.ui_refresh_scenes)) {
                        showAddSceneDialog = false
                        refreshScenes()
                    },
                    positive = DialogButtonBarAction(msg(R.string.ui_close), recommended = true) { showAddSceneDialog = false },
                )
            }

            // 26-category Custom Icon Picker
            PanelDialog(
                show = iconPickerTarget != null,
                title = msg(R.string.ui_tile_icon),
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
                            label = msg(R.string.ui_automatic_173),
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
                    negative = DialogButtonBarAction(msg(R.string.ui_close)) { iconPickerTarget = null },
                    positive = null,
                )
            }
        },
    ) {
        // 1. Panel Quick Tile
        item(key = "panel_tile_card") {
            PreferenceCategory(title = msg(R.string.ui_control_center))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        io.github.suqi8.coui.kmp.preference.ArrowPreference(
                            title = msg(R.string.ui_add_panel_tile),
                            summary = msg(R.string.ui_optional_1_1_shortcut_to_the_panel),
                            onClick = { TileSlotManager.requestAddPanelTile(context) },
                        )
                    }
                }
            }
        }

        // 2. Device Tile Slots (1..48)
        item(key = "device_tiles_section") {
            PreferenceCategory(title = msg(R.string.ui_device_tiles, boundDevices.size, MijiaStore.TILE_SLOT_COUNT))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        io.github.suqi8.coui.kmp.preference.ArrowPreference(
                            title = msg(R.string.ui_new_device_tile),
                            summary = msg(R.string.ui_tap_to_toggle_hold_for_controls),
                            onClick = { showAddDeviceDialog = true },
                        )
                    }
                    boundDevices.forEach { (slot, did) ->
                        val dev = MijiaStore.findDevice(context, did)
                        val title = dev?.name ?: msg(R.string.ui_unknown_device, did)
                        val iconKey = "dev:$did"
                        val customCat = customIcons[iconKey]
                        val catLabel = TileIconRenderer.ICON_CATALOG.firstOrNull { it.key == customCat }?.label ?: msg(R.string.ui_auto_icon)
                        item {
                            BasicComponent(
                                title = msg(R.string.ui_slot, slot, title),
                                summary = "${dev?.roomName?.ifBlank { msg(R.string.ui_default_room) } ?: msg(R.string.ui_offline)} · $catLabel",
                                endActions = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            text = msg(R.string.ui_icon),
                                            onClick = { iconPickerTarget = iconKey to title },
                                        )
                                        TextButton(
                                            text = msg(R.string.ui_unlink),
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
            PreferenceCategory(title = msg(R.string.ui_scene_tiles, boundScenes.size, MijiaStore.TILE_SLOT_COUNT))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        io.github.suqi8.coui.kmp.preference.ArrowPreference(
                            title = msg(R.string.ui_new_scene_tile),
                            summary = msg(R.string.ui_synced_scenes_186, scenes.size),
                            onClick = { showAddSceneDialog = true },
                        )
                    }
                    boundScenes.forEach { (slot, scn) ->
                        val iconKey = "scene:${scn.sceneId}"
                        val customCat = customIcons[iconKey]
                        val catLabel = TileIconRenderer.ICON_CATALOG.firstOrNull { it.key == customCat }?.label ?: msg(R.string.ui_auto_icon)
                        item {
                            BasicComponent(
                                title = msg(R.string.ui_scene, slot, scn.name),
                                summary = "${scn.homeName.ifBlank { msg(R.string.ui_manual_scene) }} · $catLabel",
                                endActions = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            text = msg(R.string.ui_run),
                                            onClick = {
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) { MijiaCloudClient.executeManualScene(context, scn) }
                                                    snackbarHostState.showSnackbar(
                                                        if (res.isSuccess) msg(R.string.ui_ran, scn.name) else msg(R.string.ui_failed, res.exceptionOrNull()?.message),
                                                    )
                                                }
                                            },
                                        )
                                        TextButton(
                                            text = msg(R.string.ui_icon),
                                            onClick = { iconPickerTarget = iconKey to scn.name },
                                        )
                                        TextButton(
                                            text = msg(R.string.ui_unlink),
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
