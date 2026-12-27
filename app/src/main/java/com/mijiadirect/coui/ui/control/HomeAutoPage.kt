package com.mijiadirect.coui.ui.control

import androidx.compose.foundation.horizontalScroll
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
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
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
        title = "居家自动化",
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        snackbarHostState = snackbarHostState,
        overlays = {
            // Manual Wi-Fi SSID Dialog
            PanelDialog(
                show = showAddWifiDialog,
                title = "添加居家 Wi-Fi",
                summary = "连接该 Wi-Fi 时判定为在家",
                onDismissRequest = { showAddWifiDialog = false },
            ) {
                TextField(
                    value = wifiInput,
                    onValueChange = { wifiInput = it },
                    label = "Wi-Fi 名称",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                )
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showAddWifiDialog = false },
                    positive = DialogButtonBarAction("添加", recommended = true) {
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
                title = "新增时段规则",
                summary = "按时段与在离家状态自动开关设备",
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
                        .padding(horizontal = 16.dp).heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (devices.isEmpty()) {
                        Text(text = "请先同步设备", style = styles.bodyS, color = colors.labelSecondary)
                    } else {
                        OverlayDropdownPreference(
                            title = "目标设备",
                            items = devices.map { it.name + if (it.roomName.isBlank()) "" else " · ${it.roomName}" },
                            selectedIndex = devices.indexOfFirst { it.did == selectedDev?.did }.coerceAtLeast(0),
                            onSelectedIndexChange = { selectedDev = devices.getOrNull(it) },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(text = "快捷时段预设", style = styles.bodyS, color = colors.labelSecondary)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "晚间 18:00-23:30" to ("18:00" to "23:30"),
                            "全天 24小时" to ("00:00" to "00:00"),
                            "夜间 19:00-05:00" to ("19:00" to "05:00"),
                            "彻夜 20:00-07:00" to ("20:00" to "07:00"),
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
                        TextField(value = startText, onValueChange = { startText = it }, label = "开始 HH:MM", modifier = Modifier.weight(1f))
                        TextField(value = endText, onValueChange = { endText = it }, label = "结束 HH:MM", modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    if (parseTimeMin(startText) == null || parseTimeMin(endText) == null) {
                        Text(text = "请输入有效时间，例如 18:30", style = styles.bodyS, color = colors.labelSecondary)
                    }
                    Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                        CardListGroup {
                            item { SwitchPreference(title = "仅在家时触发（关闭为离家触发）", checked = requireAtHome, onCheckedChange = { requireAtHome = it }) }
                            item { SwitchPreference(title = "满足条件自动开启设备", checked = autoOn, onCheckedChange = { autoOn = it }) }
                            item { SwitchPreference(title = "离家状态变化时自动关闭", checked = offOnLeave, onCheckedChange = { offOnLeave = it }) }
                            item { SwitchPreference(title = "时段结束自动关闭设备", checked = offAtEnd, onCheckedChange = { offAtEnd = it }) }
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showAddRuleDialog = false },
                    positive = DialogButtonBarAction("保存规则", recommended = true,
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
                title = if (scenePickerMode == "arrive") "选择「到家」自动执行场景" else "选择「离家」自动执行场景",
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
                                    title = "不触发任何场景（清空）",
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
                                        summary = "${scn.homeName.ifBlank { "米家" }} · ID ${scn.sceneId}",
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
                    negative = DialogButtonBarAction("关闭") { scenePickerMode = null },
                    positive = null,
                )
            }

            // Arrive/Leave MiHome Automation Switch Picker
            PanelDialog(
                show = autoPickerMode != null,
                title = if (autoPickerMode == "arrive") "添加「到家」切换米家自动化" else "添加「离家」切换米家自动化",
                summary = "可在到家/离家时自动开启或停用指定的米家云端自动化规则",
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
                        Chip(label = "动作：启用该自动化", selected = targetEnable, onClick = { targetEnable = true })
                        Chip(label = "动作：停用该自动化", selected = !targetEnable, onClick = { targetEnable = false })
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
                    Text(text = "或手动填写米家自动化 Scene ID", style = styles.bodyS, color = colors.labelSecondary)
                    Spacer(Modifier.height(6.dp))
                    TextField(value = manualAutoNameInput, onValueChange = { manualAutoNameInput = it }, label = "备注名称", modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    TextField(value = manualAutoIdInput, onValueChange = { manualAutoIdInput = it }, label = "scene_id / us_id", modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("拉取云端列表") {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { MijiaCloudClient.fetchAutomations(context) }
                            rev++
                            snackbarHostState.showSnackbar(
                                r.fold(
                                    onSuccess = { "已拉取 ${it.size} 条米家自动化规则" },
                                    onFailure = { "拉取失败：${it.message}" },
                                ),
                            )
                        }
                    },
                    positive = DialogButtonBarAction("手动添加", recommended = true) {
                        val sid = manualAutoIdInput.trim()
                        if (sid.isNotBlank()) {
                            val home = MijiaStore.getHomes(context).firstOrNull()
                            val target = AutoSwitchTarget(
                                sceneId = sid,
                                name = manualAutoNameInput.trim().ifBlank { "自动化 $sid" },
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
                            "wifi" -> "Wi-Fi 命中 (${rt.lastSsid.ifBlank { rt.lastBssid }})"
                            "geofence" -> "地理围栏命中 (${rt.lastHomeDistM}m)"
                            else -> if (rt.wifiConnected) "当前 Wi-Fi：${rt.lastSsid.ifBlank { "已连接" }}（未匹配居家列表）" else "当前未连接居家 Wi-Fi"
                        }
                        val debounceNote = if (rt.pendingLeaveSinceMs > 0L) " · 离家防抖计时中" else ""
                        BasicComponent(
                            title = if (rt.atHome) "当前判定：在家$debounceNote" else "当前判定：离家",
                            summary = srcDesc,
                            endActions = {
                                TextButton(
                                    text = "立即检测",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            HomeAutomationEngine.evaluate(context, "manual_user_eval", HomeAutomationEngine.EnvSnapshot())
                                            HomeAutomationEngine.requestSysUiEvaluation(context, "manual_user_eval")
                                            withContext(Dispatchers.Main) {
                                                rev++
                                                snackbarHostState.showSnackbar("已完成在/离家状态评估并同步 SystemUI")
                                            }
                                        }
                                    },
                                )
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "启用居家自动化",
                            summary = "根据在离家状态自动触发联动",
                            checked = cfg.enabled,
                            onCheckedChange = { saveConfig(cfg.copy(enabled = it)) },
                        )
                    }
                }
            }
        }

        // 2. Wi-Fi & Geofence Presence Sources
        item(key = "presence_sources") {
            PreferenceCategory(title = "在家判定条件")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(text = "居家 Wi-Fi（点按移除）", style = styles.bodyM, color = colors.labelPrimary)
                            Spacer(Modifier.height(8.dp))
                            if (cfg.homeSsids.isEmpty() && cfg.homeBssids.isEmpty()) {
                                Text(text = "尚未登记居家 Wi-Fi", style = styles.bodyS, color = colors.labelSecondary)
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
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "导入当前 Wi-Fi",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = {
                                        val s = rt.lastSsid.trim().trim('"')
                                        val b = rt.lastBssid.trim().lowercase(Locale.ROOT)
                                        if (s.isNotBlank() || b.isNotBlank()) {
                                            saveConfig(
                                                cfg.copy(
                                                    homeSsids = if (s.isNotBlank()) (cfg.homeSsids + s).distinct() else cfg.homeSsids,
                                                    homeBssids = if (b.isNotBlank()) (cfg.homeBssids + b).distinct() else cfg.homeBssids,
                                                ),
                                            )
                                            scope.launch { snackbarHostState.showSnackbar("已导入居家 Wi-Fi：${s.ifBlank { b }}") }
                                        } else {
                                            HomeAutomationEngine.requestSysUiEvaluation(context, "fetch_wifi")
                                            scope.launch { snackbarHostState.showSnackbar("尚未收到 SystemUI Wi-Fi 快照，请稍后再试或手动添加") }
                                        }
                                    },
                                )
                                TextButton(
                                    text = "手动添加",
                                    onClick = { showAddWifiDialog = true },
                                )
                            }
                        }
                    }
                    item {
                        SwitchPreference(
                            title = "地理围栏",
                            summary = if (cfg.homeLat != 0.0 || cfg.homeLon != 0.0) {
                                "半径 ${cfg.homeRadiusM}m"
                            } else {
                                "按位置辅助判断在家状态"
                            },
                            checked = cfg.geofenceEnabled,
                            onCheckedChange = { saveConfig(cfg.copy(geofenceEnabled = it)) },
                        )
                    }
                    if (cfg.geofenceEnabled) {
                        item {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(text = "围栏判定半径：${cfg.homeRadiusM} 米", style = styles.bodyS, color = colors.labelSecondary)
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
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        text = "锚定当前位置为家",
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        onClick = {
                                            if (rt.hasLocation && (rt.lastLat != 0.0 || rt.lastLon != 0.0)) {
                                                saveConfig(cfg.copy(homeLat = rt.lastLat, homeLon = rt.lastLon))
                                                scope.launch { snackbarHostState.showSnackbar("已锚定家的地理坐标") }
                                            } else {
                                                HomeAutomationEngine.requestSysUiEvaluation(context, "anchor_loc")
                                                scope.launch { snackbarHostState.showSnackbar("未获取到 SystemUI 被动定位缓存，请先打开地图触发一次系统定位") }
                                            }
                                        },
                                    )
                                    if (cfg.homeLat != 0.0 || cfg.homeLon != 0.0) {
                                        TextButton(
                                            text = "清除锚点",
                                            onClick = { saveConfig(cfg.copy(homeLat = 0.0, homeLon = 0.0)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(text = "离家防抖延迟", style = styles.bodyM, color = colors.labelPrimary)
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(0, 1, 3, 5, 10).forEach { mins ->
                                    Chip(
                                        label = if (mins == 0) "立即" else "${mins}分钟",
                                        selected = cfg.leaveDelayMin == mins,
                                        onClick = { saveConfig(cfg.copy(leaveDelayMin = mins)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Time-Window Device Rules
        item(key = "time_rules") {
            PreferenceCategory(title = "时段设备规则 (${cfg.rules.size})")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "新增时段规则",
                            summary = "按时段与在离家条件开关设备",
                            endActions = {
                                TextButton(
                                    text = "新增",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { showAddRuleDialog = true },
                                )
                            },
                            onClick = { showAddRuleDialog = true },
                        )
                    }
                    cfg.rules.forEach { rule ->
                        val windowText = if (rule.startMin == rule.endMin) {
                            "全天 24小时"
                        } else {
                            "${HomeAutomationEngine.formatMinutes(rule.startMin)} - ${HomeAutomationEngine.formatMinutes(rule.endMin)}"
                        }
                        val condDesc = buildList {
                            add(if (rule.requireAtHome) "在家生效" else "离家生效")
                            if (rule.autoOn) add("满足开")
                            if (rule.offOnLeave) add("离开关")
                            if (rule.offAtEnd) add("到期关")
                        }.joinToString(" · ")
                        item {
                            SwitchPreference(
                                title = "${rule.deviceName} ($windowText)",
                                summary = condDesc,
                                checked = rule.enabled,
                                endActions = {
                                    TextButton(
                                        text = "删除",
                                        onClick = { saveConfig(cfg.copy(rules = cfg.rules.filterNot { it.id == rule.id })) },
                                    )
                                },
                                onCheckedChange = { en ->
                                    saveConfig(cfg.copy(rules = cfg.rules.map { if (it.id == rule.id) it.copy(enabled = en) else it }))
                                },
                            )
                        }
                    }
                }
            }
        }

        // 4. Arrive / Leave Scenes & Automation Switches
        item(key = "arrive_leave_actions") {
            PreferenceCategory(title = "到家与离家联动")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "到家执行场景",
                            summary = cfg.arriveScene?.name ?: "未配置",
                            endActions = { TextButton(text = "选择", onClick = { scenePickerMode = "arrive" }) },
                            onClick = { scenePickerMode = "arrive" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = "离家执行场景",
                            summary = cfg.leaveScene?.name ?: "未配置",
                            endActions = { TextButton(text = "选择", onClick = { scenePickerMode = "leave" }) },
                            onClick = { scenePickerMode = "leave" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = "到家切换自动化 (${cfg.arriveAutoSwitches.size})",
                            summary = cfg.arriveAutoSwitches.joinToString("、") { "${it.name}->${if (it.targetEnable) "开" else "关"}" }.ifBlank { "未配置" },
                            endActions = { TextButton(text = "添加", onClick = { autoPickerMode = "arrive" }) },
                            onClick = { autoPickerMode = "arrive" },
                        )
                    }
                    item {
                        BasicComponent(
                            title = "离家切换自动化 (${cfg.leaveAutoSwitches.size})",
                            summary = cfg.leaveAutoSwitches.joinToString("、") { "${it.name}->${if (it.targetEnable) "开" else "关"}" }.ifBlank { "未配置" },
                            endActions = { TextButton(text = "添加", onClick = { autoPickerMode = "leave" }) },
                            onClick = { autoPickerMode = "leave" },
                        )
                    }
                }
            }
        }

        // 5. Recent 12-entry Rolling Log
        item(key = "homeauto_logs") {
            PreferenceCategory(title = "执行记录")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    if (rt.logs.isEmpty()) {
                        Text(text = "暂无自动化触发日志", style = styles.bodyS, color = colors.labelSecondary)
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
