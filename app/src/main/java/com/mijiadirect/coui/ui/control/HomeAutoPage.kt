package com.mijiadirect.coui.ui.control

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.DropdownDefaults
import io.github.suqi8.coui.kmp.popup.OverlayDropdownPopup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.model.AutoSwitchTarget
import com.mijiadirect.coui.core.model.AutomationRule
import com.mijiadirect.coui.core.model.HomeAutoConfig
import com.mijiadirect.coui.core.model.HomeTimeRule
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.homeauto.HomeAutomationEngine
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PanelDialog
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeAutoPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var rev by remember { mutableIntStateOf(0) }
    val cfg = remember(rev) { MijiaStore.getHomeAutoConfig(context) }
    val rt = remember(rev) { MijiaStore.getHomeAutoRuntime(context) }
    val devices = remember(rev) { MijiaStore.getVisibleDevices(context) }
    val scenes = remember(rev) { MijiaStore.getManualScenes(context) }
    val automations = remember(rev) { MijiaStore.getAutomationRules(context) }

    var showWifi by remember { mutableStateOf(false) }
    var selectedRuleId by remember { mutableStateOf<String?>(null) }
    var showAddWifiDialog by remember { mutableStateOf(false) }
    var wifiInput by remember { mutableStateOf("") }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var scenePickerMode by remember { mutableStateOf<String?>(null) } // "arrive" | "leave"
    var autoPickerMode by remember { mutableStateOf<String?>(null) } // "arrive" | "leave"
    var manualAutoIdInput by remember { mutableStateOf("") }
    var manualAutoNameInput by remember { mutableStateOf("") }

    fun saveConfig(updated: HomeAutoConfig, reason: String = "app_config_update") {
        MijiaStore.saveHomeAutoConfig(context, updated)
        HomeAutomationEngine.requestSysUiEvaluation(context, reason)
        rev++
    }

    fun parseTimeMin(text: String): Int? {
        val parts = text.trim().replace('：', ':').split(":")
        if (parts.size != 2 || parts.any { it.length !in 1..2 || !it.all(Char::isDigit) }) return null
        val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return h * 60 + m
    }

    CouiPage(
        title = msg(R.string.ui_home_automation),
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        snackbarHostState = snackbarHostState,
        overlays = {
            PanelDialog(
                show = showWifi,
                title = msg(R.string.ui_home_wi_fi),
                onDismissRequest = { showWifi = false },
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())) {
                    Text(msg(R.string.ui_connected_means_home_tap_a_tag_to_remove_it), style = styles.bodyS, color = colors.labelSecondary)
                    Spacer(Modifier.height(12.dp))
                    if (cfg.homeSsids.isEmpty() && cfg.homeBssids.isEmpty()) {
                        Text(text = msg(R.string.ui_no_home_networks), style = styles.bodyS, color = colors.labelSecondary)
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            cfg.homeSsids.forEach { ssid ->
                                Chip(
                                    label = "Wi-Fi: $ssid ×",
                                    selected = true,
                                    onClick = { saveConfig(cfg.copy(homeSsids = cfg.homeSsids - ssid)) },
                                )
                            }
                            cfg.homeBssids.forEach { bssid ->
                                Chip(
                                    label = "BSSID: $bssid ×",
                                    selected = true,
                                    onClick = { saveConfig(cfg.copy(homeBssids = cfg.homeBssids - bssid)) },
                                )
                            }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_add_manually)) {
                        showWifi = false
                        showAddWifiDialog = true
                    },
                    positive = DialogButtonBarAction(msg(R.string.ui_import_wi_fi), recommended = true) {
                        showWifi = false
                        val s = rt.lastSsid.trim().trim('"')
                        val b = rt.lastBssid.trim().lowercase(Locale.ROOT)
                        if (s.isNotBlank() || b.isNotBlank()) {
                            saveConfig(
                                cfg.copy(
                                    homeSsids = if (s.isNotBlank()) (cfg.homeSsids + s).distinct() else cfg.homeSsids,
                                    homeBssids = if (b.isNotBlank()) (cfg.homeBssids + b).distinct() else cfg.homeBssids,
                                ),
                            )
                            scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_imported, s.ifBlank { b })) }
                        } else {
                            HomeAutomationEngine.requestSysUiEvaluation(context, "fetch_wifi")
                            scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_no_wi_fi_data_yet_retry_or_add_manually)) }
                        }
                    },
                )
            }

            cfg.rules.firstOrNull { it.id == selectedRuleId }?.let { rule ->
                PanelDialog(
                    show = true,
                    title = rule.deviceName,
                    summary = msg(R.string.ui_schedule),
                    onDismissRequest = { selectedRuleId = null },
                ) {
                    SwitchPreference(
                        title = msg(R.string.ui_enable_rule),
                        checked = rule.enabled,
                        onCheckedChange = { enabled ->
                            saveConfig(cfg.copy(rules = cfg.rules.map {
                                if (it.id == rule.id) it.copy(enabled = enabled) else it
                            }))
                        },
                    )
                    DialogButtonBar(
                        negative = DialogButtonBarAction(msg(R.string.ui_close)) { selectedRuleId = null },
                        positive = DialogButtonBarAction(msg(R.string.ui_delete_rule)) {
                            selectedRuleId = null
                            saveConfig(cfg.copy(rules = cfg.rules.filterNot { it.id == rule.id }))
                        },
                    )
                }
            }
            // Manual Wi-Fi SSID Dialog
            PanelDialog(
                show = showAddWifiDialog,
                title = msg(R.string.ui_add_home_wi_fi),
                summary = msg(R.string.ui_this_network_indicates_you_are_home),
                onDismissRequest = { showAddWifiDialog = false },
            ) {
                TextField(
                    value = wifiInput,
                    onValueChange = { wifiInput = it },
                    label = msg(R.string.ui_network_name),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                )
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showAddWifiDialog = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_add), recommended = true) {
                        val s = wifiInput.trim().trim('"')
                        if (s.isNotBlank()) {
                            saveConfig(cfg.copy(homeSsids = (cfg.homeSsids + s).distinct()))
                        }
                        wifiInput = ""
                        showAddWifiDialog = false
                    },
                )
            }

            // Create Time-Window Rule Dialog
            PanelDialog(
                show = showAddRuleDialog,
                title = msg(R.string.ui_new_schedule),
                summary = msg(R.string.ui_control_devices_by_time_and_presence),
                onDismissRequest = { showAddRuleDialog = false },
            ) {
                var selectedDev by remember(showAddRuleDialog) { mutableStateOf<MijiaDevice?>(devices.firstOrNull()) }
                var startText by remember(showAddRuleDialog) { mutableStateOf("18:00") }
                var endText by remember(showAddRuleDialog) { mutableStateOf("23:30") }
                var requireAtHome by remember(showAddRuleDialog) { mutableStateOf(true) }
                var autoOn by remember(showAddRuleDialog) { mutableStateOf(true) }
                var offOnLeave by remember(showAddRuleDialog) { mutableStateOf(true) }
                var offAtEnd by remember(showAddRuleDialog) { mutableStateOf(true) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp).padding(bottom = 12.dp).heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (devices.isEmpty()) {
                        Text(text = msg(R.string.ui_sync_devices_first), style = styles.bodyS, color = colors.labelSecondary)
                    } else {
                        var open by remember { mutableStateOf(false) }
                        Box(Modifier.fillMaxWidth()) {
                            ArrowPreference(
                                title = msg(R.string.ui_device),
                                summary = selectedDev?.let { listOf(it.name, it.roomName).filter(String::isNotBlank).joinToString(" · ") },
                                onClick = { open = true },
                            )
                            OverlayDropdownPopup(
                                entry = DropdownEntry(devices.map { device ->
                                    DropdownItem(
                                        text = device.name,
                                        summary = device.roomName.takeIf { it.isNotBlank() },
                                        selected = selectedDev?.did == device.did,
                                        onClick = { selectedDev = device; open = false },
                                    )
                                }),
                                show = open, onDismiss = { open = false }, onDismissFinished = {},
                                maxHeight = 320.dp, dropdownColors = DropdownDefaults.dropdownColors(),
                                renderInRootScaffold = true,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(text = msg(R.string.ui_presets), style = styles.bodyS, color = colors.labelSecondary)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            msg(R.string.ui_evening_18_00_23_30) to ("18:00" to "23:30"),
                            msg(R.string.ui_all_day) to ("00:00" to "00:00"),
                            msg(R.string.ui_night_19_00_05_00) to ("19:00" to "05:00"),
                            msg(R.string.ui_overnight_20_00_07_00) to ("20:00" to "07:00"),
                        ).forEach { (lbl, pair) ->
                            Chip(
                                label = lbl,
                                selected = startText == pair.first && endText == pair.second,
                                onClick = {
                                    startText = pair.first
                                    endText = pair.second
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(value = startText, onValueChange = { startText = it }, label = msg(R.string.ui_start_hh_mm), modifier = Modifier.weight(1f))
                        TextField(value = endText, onValueChange = { endText = it }, label = msg(R.string.ui_end_hh_mm), modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    if (parseTimeMin(startText) == null || parseTimeMin(endText) == null) {
                        Text(text = msg(R.string.ui_enter_a_time_such_as_18_30), style = styles.bodyS, color = colors.labelSecondary)
                    }
                    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        CardListGroup {
                            item { SwitchPreference(title = msg(R.string.ui_only_when_home), checked = requireAtHome, onCheckedChange = { requireAtHome = it }) }
                            item { SwitchPreference(title = msg(R.string.ui_turn_on_when_conditions_match), checked = autoOn, onCheckedChange = { autoOn = it }) }
                            item { SwitchPreference(title = msg(R.string.ui_turn_off_on_departure), checked = offOnLeave, onCheckedChange = { offOnLeave = it }) }
                            item { SwitchPreference(title = msg(R.string.ui_turn_off_at_end), checked = offAtEnd, onCheckedChange = { offAtEnd = it }) }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showAddRuleDialog = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_save_rule), recommended = true,
                        enabled = selectedDev != null && parseTimeMin(startText) != null && parseTimeMin(endText) != null) {
                        val dev = selectedDev
                        if (dev != null) {
                            val rule = HomeTimeRule(
                                id = UUID.randomUUID().toString().take(8),
                                did = dev.did,
                                deviceName = dev.name,
                                roomName = dev.roomName,
                                enabled = true,
                                startMin = parseTimeMin(startText) ?: return@DialogButtonBarAction,
                                endMin = parseTimeMin(endText) ?: return@DialogButtonBarAction,
                                requireAtHome = requireAtHome,
                                autoOn = autoOn,
                                offOnLeave = offOnLeave,
                                offAtEnd = offAtEnd,
                            )
                            saveConfig(cfg.copy(rules = cfg.rules + rule))
                        }
                        showAddRuleDialog = false
                    },
                )
            }

            // Arrive/Leave Manual Scene Picker
            PanelDialog(
                show = scenePickerMode != null,
                title = if (scenePickerMode == "arrive") msg(R.string.ui_arrival_scene) else msg(R.string.ui_departure_scene),
                onDismissRequest = { scenePickerMode = null },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                        CardListGroup {
                            item {
                                BasicComponent(
                                    title = msg(R.string.ui_no_scene),
                                    onClick = {
                                        val next = if (scenePickerMode == "arrive") cfg.copy(arriveScene = null) else cfg.copy(leaveScene = null)
                                        saveConfig(next)
                                        scenePickerMode = null
                                    },
                                )
                            }
                            scenes.forEach { scn ->
                                item {
                                    BasicComponent(
                                        title = scn.name,
                                        summary = "${scn.homeName.ifBlank { msg(R.string.ui_xiaomi_home) }} · ID ${scn.sceneId}",
                                        onClick = {
                                            val next = if (scenePickerMode == "arrive") cfg.copy(arriveScene = scn) else cfg.copy(leaveScene = scn)
                                            saveConfig(next)
                                            scenePickerMode = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_close)) { scenePickerMode = null },
                    positive = null,
                )
            }

            // Arrive/Leave MiHome Automation Switch Picker
            PanelDialog(
                show = autoPickerMode != null,
                title = if (autoPickerMode == "arrive") msg(R.string.ui_arrival_automation) else msg(R.string.ui_departure_automation),
                summary = msg(R.string.ui_enable_or_disable_cloud_rules_when_you_arrive_or_l),
                onDismissRequest = { autoPickerMode = null },
            ) {
                var targetEnable by remember(autoPickerMode) { mutableStateOf(true) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp).heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Chip(label = msg(R.string.ui_enable_automation), selected = targetEnable, onClick = { targetEnable = true })
                        Chip(label = msg(R.string.ui_disable_automation), selected = !targetEnable, onClick = { targetEnable = false })
                    }
                    if (automations.isNotEmpty()) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
                            CardListGroup {
                                automations.forEach { rule: AutomationRule ->
                                    item {
                                        BasicComponent(
                                            title = rule.name,
                                            summary = "${rule.homeName} · ${rule.apiKind} · ID ${rule.sceneId}",
                                            onClick = {
                                                val target = AutoSwitchTarget(
                                                    sceneId = rule.sceneId,
                                                    usId = rule.usId,
                                                    apiKind = rule.apiKind,
                                                    name = rule.name,
                                                    homeId = rule.homeId,
                                                    homeName = rule.homeName,
                                                    ownerUid = rule.ownerUid,
                                                    roomId = rule.roomId,
                                                    sceneType = rule.sceneType,
                                                    stId = rule.stId,
                                                    enabled = true,
                                                    targetEnable = targetEnable,
                                                )
                                                val next = if (autoPickerMode == "arrive") {
                                                    cfg.copy(arriveAutoSwitches = (cfg.arriveAutoSwitches.filterNot { it.sceneId == target.sceneId } + target))
                                                } else {
                                                    cfg.copy(leaveAutoSwitches = (cfg.leaveAutoSwitches.filterNot { it.sceneId == target.sceneId } + target))
                                                }
                                                saveConfig(next)
                                                autoPickerMode = null
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text(text = msg(R.string.ui_or_enter_the_scene_id), style = styles.bodyS, color = colors.labelSecondary)
                    Spacer(Modifier.height(6.dp))
                    TextField(value = manualAutoNameInput, onValueChange = { manualAutoNameInput = it }, label = msg(R.string.ui_display_name), modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    TextField(value = manualAutoIdInput, onValueChange = { manualAutoIdInput = it }, label = "scene_id / us_id", modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_fetch_rules)) {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { MijiaCloudClient.fetchAutomations(context) }
                            rev++
                            snackbarHostState.showSnackbar(
                                r.fold(
                                    onSuccess = { msg(R.string.ui_fetched_rules, it.size) },
                                    onFailure = { msg(R.string.ui_fetch_failed, it.message) },
                                ),
                            )
                        }
                    },
                    positive = DialogButtonBarAction(msg(R.string.ui_add_manually), recommended = true) {
                        val sid = manualAutoIdInput.trim()
                        if (sid.isNotBlank()) {
                            val home = MijiaStore.getHomes(context).firstOrNull()
                            val target = AutoSwitchTarget(
                                sceneId = sid,
                                name = manualAutoNameInput.trim().ifBlank { msg(R.string.ui_automation, sid) },
                                homeId = home?.id.orEmpty(),
                                homeName = home?.name.orEmpty(),
                                ownerUid = home?.uid.orEmpty(),
                                targetEnable = targetEnable,
                            )
                            val next = if (autoPickerMode == "arrive") {
                                cfg.copy(arriveAutoSwitches = cfg.arriveAutoSwitches + target)
                            } else {
                                cfg.copy(leaveAutoSwitches = cfg.leaveAutoSwitches + target)
                            }
                            saveConfig(next)
                            manualAutoIdInput = ""
                            manualAutoNameInput = ""
                        }
                        autoPickerMode = null
                    },
                )
            }
        },
    ) {
        // 1. Live Presence Hero Card
        item(key = "presence_hero") {
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        val srcDesc = when (rt.matchSource) {
                            "wifi" -> msg(R.string.ui_wi_fi_matched, rt.lastSsid.ifBlank { rt.lastBssid })
                            "geofence" -> msg(R.string.ui_inside_geofence_m, rt.lastHomeDistM)
                            else -> if (rt.wifiConnected) msg(R.string.ui_wi_fi_not_home, rt.lastSsid.ifBlank { msg(R.string.ui_connected) }) else msg(R.string.ui_no_home_wi_fi_connection)
                        }
                        val debounceNote = if (rt.pendingLeaveSinceMs > 0L) msg(R.string.ui_departure_pending) else ""
                        ArrowPreference(
                            title = if (rt.atHome) msg(R.string.ui_home_115, debounceNote) else msg(R.string.ui_away_116),
                            summary = msg(R.string.ui_tap_to_check, srcDesc),
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    HomeAutomationEngine.evaluate(context, "manual_user_eval", HomeAutomationEngine.EnvSnapshot())
                                    HomeAutomationEngine.requestSysUiEvaluation(context, "manual_user_eval")
                                    withContext(Dispatchers.Main) {
                                        rev++
                                        snackbarHostState.showSnackbar(msg(R.string.ui_presence_synced_with_system_ui))
                                    }
                                }
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_enable_home_automation),
                            summary = msg(R.string.ui_run_actions_when_presence_changes),
                            checked = cfg.enabled,
                            onCheckedChange = { saveConfig(cfg.copy(enabled = it)) },
                        )
                    }
                }
            }
        }

        // 2. Wi-Fi & Geofence Presence Sources
        item(key = "presence_sources") {
            PreferenceCategory(title = msg(R.string.ui_presence_detection))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_home_wi_fi),
                            summary = (cfg.homeSsids + cfg.homeBssids).joinToString("、").ifBlank { msg(R.string.ui_import_wi_fi_or_add_manually) },
                            onClick = { showWifi = true },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_geofence),
                            summary = if (cfg.homeLat != 0.0 || cfg.homeLon != 0.0) {
                                msg(R.string.ui_radius_m, cfg.homeRadiusM)
                            } else {
                                msg(R.string.ui_use_location_to_detect_presence)
                            },
                            checked = cfg.geofenceEnabled,
                            onCheckedChange = { saveConfig(cfg.copy(geofenceEnabled = it)) },
                        )
                    }
                    if (cfg.geofenceEnabled) {
                        item {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(text = msg(R.string.ui_radius_m_126, cfg.homeRadiusM), style = styles.bodyS, color = colors.labelSecondary)
                                Slider(
                                    value = cfg.homeRadiusM.toFloat().coerceIn(100f, 1000f),
                                    onValueChange = {
                                        val r = (it / 50f).roundToInt() * 50
                                        MijiaStore.saveHomeAutoConfig(context, cfg.copy(homeRadiusM = r))
                                        rev++
                                    },
                                    valueRange = 100f..1000f,
                                    onValueChangeFinished = { HomeAutomationEngine.requestSysUiEvaluation(context, "radius_change") },
                                )
                            }
                        }
                        item {
                            ArrowPreference(
                                title = msg(R.string.ui_set_current_location_as_home),
                                onClick = {
                                    if (rt.hasLocation && (rt.lastLat != 0.0 || rt.lastLon != 0.0)) {
                                        saveConfig(cfg.copy(homeLat = rt.lastLat, homeLon = rt.lastLon))
                                        scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_home_location_saved)) }
                                    } else {
                                        HomeAutomationEngine.requestSysUiEvaluation(context, "anchor_loc")
                                        scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_no_location_yet_open_maps_to_update_it)) }
                                    }
                                },
                            )
                        }
                        if (cfg.homeLat != 0.0 || cfg.homeLon != 0.0) {
                            item {
                                ArrowPreference(
                                    title = msg(R.string.ui_clear_home_location),
                                    onClick = { saveConfig(cfg.copy(homeLat = 0.0, homeLon = 0.0)) },
                                )
                            }
                        }
                    }
                    item {
                        val delays = listOf(0, 1, 3, 5, 10)
                        OverlayDropdownPreference(
                            title = msg(R.string.ui_departure_delay),
                            items = delays.map { if (it == 0) msg(R.string.ui_immediately) else msg(R.string.ui_min, it) },
                            selectedIndex = delays.indexOf(cfg.leaveDelayMin).coerceAtLeast(0),
                            onSelectedIndexChange = { saveConfig(cfg.copy(leaveDelayMin = delays[it])) },
                        )
                    }
                }
            }
        }

        // 3. Time-Window Device Rules
        item(key = "time_rules") {
            PreferenceCategory(title = msg(R.string.ui_device_schedules, cfg.rules.size))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_new_schedule),
                            summary = msg(R.string.ui_control_devices_by_time_and_presence_135),
                            onClick = { showAddRuleDialog = true },
                        )
                    }
                    cfg.rules.forEach { rule ->
                        val windowText = if (rule.startMin == rule.endMin) {
                            msg(R.string.ui_all_day)
                        } else {
                            "${HomeAutomationEngine.formatMinutes(rule.startMin)} - ${HomeAutomationEngine.formatMinutes(rule.endMin)}"
                        }
                        val condDesc = buildList {
                            add(if (rule.requireAtHome) msg(R.string.ui_home_136) else msg(R.string.ui_away_137))
                            if (rule.autoOn) add(msg(R.string.ui_on_when_matched))
                            if (rule.offOnLeave) add(msg(R.string.ui_off_on_departure))
                            if (rule.offAtEnd) add(msg(R.string.ui_off_at_end))
                        }.joinToString(" · ")
                        item {
                            ArrowPreference(
                                title = "${rule.deviceName} ($windowText)",
                                summary = (if (rule.enabled) msg(R.string.ui_enabled) else msg(R.string.ui_disabled_142)) + " · $condDesc",
                                onClick = { selectedRuleId = rule.id },
                            )
                        }
                    }
                }
            }
        }

        // 4. Arrive / Leave Scenes & Automation Switches
        item(key = "arrive_leave_actions") {
            PreferenceCategory(title = msg(R.string.ui_arrival_and_departure))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_arrival_scene_144),
                            summary = cfg.arriveScene?.name ?: msg(R.string.ui_not_set),
                            onClick = { scenePickerMode = "arrive" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = msg(R.string.ui_departure_scene_146),
                            summary = cfg.leaveScene?.name ?: msg(R.string.ui_not_set),
                            onClick = { scenePickerMode = "leave" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = msg(R.string.ui_arrival_rules, cfg.arriveAutoSwitches.size),
                            summary = cfg.arriveAutoSwitches.joinToString("、") { "${it.name}->${if (it.targetEnable) msg(R.string.ui_on) else msg(R.string.ui_off)}" }.ifBlank { msg(R.string.ui_not_set) },
                            onClick = { autoPickerMode = "arrive" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = msg(R.string.ui_departure_rules, cfg.leaveAutoSwitches.size),
                            summary = cfg.leaveAutoSwitches.joinToString("、") { "${it.name}->${if (it.targetEnable) msg(R.string.ui_on) else msg(R.string.ui_off)}" }.ifBlank { msg(R.string.ui_not_set) },
                            onClick = { autoPickerMode = "leave" },
                        )
                    }
                }
            }
        }

        // 5. Recent 12-entry Rolling Log
        item(key = "homeauto_logs") {
            PreferenceCategory(title = msg(R.string.ui_activity))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    if (rt.logs.isEmpty()) {
                        Text(text = msg(R.string.ui_no_activity_yet), style = styles.bodyS, color = colors.labelSecondary)
                    } else {
                        rt.logs.forEach { line ->
                            Text(
                                text = line,
                                style = styles.bodyS,
                                color = colors.labelSecondary,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
