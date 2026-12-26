package com.mijiadirect.coui.ui.components

import com.mijiadirect.coui.core.spec.DeviceControls
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.RichTunerSnapshot
import com.mijiadirect.coui.core.model.SensorHistorySeries
import com.mijiadirect.coui.core.model.TunerEnumItem
import com.mijiadirect.coui.core.model.TunerSliderItem
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.MiotI18nCatalog
import com.mijiadirect.coui.core.spec.MiotSpecRepository
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.countdown.CountdownManager
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ipc.CameraBridgeClient
import com.mijiadirect.coui.xposed.mydevices.CouiSheetPalette
import com.mijiadirect.coui.xposed.mydevices.SensorTrendChartView
import androidx.compose.foundation.isSystemInDarkTheme
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.SmallTitle
import io.github.suqi8.coui.kmp.basic.Switch
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceTunerContent(
    device: MijiaDevice,
    modifier: Modifier = Modifier,
    manageMode: Boolean = false,
    onRequestSafetyConfirm: (MijiaDevice, Boolean?) -> Unit = { _, _ -> },
    onStatusMessage: (String) -> Unit = {},
    onStateMutated: () -> Unit = {},
    onRemoveCardFromOverlay: (() -> Unit)? = null,
) {
    key(device.did, device.specType, device.isOnline) {
        DeviceTunerBody(device, modifier, manageMode, onRequestSafetyConfirm, onStatusMessage, onStateMutated, onRemoveCardFromOverlay)
    }
}

@Composable
private fun DeviceTunerBody(
    device: MijiaDevice,
    modifier: Modifier,
    manageMode: Boolean,
    onRequestSafetyConfirm: (MijiaDevice, Boolean?) -> Unit,
    onStatusMessage: (String) -> Unit,
    onStateMutated: () -> Unit,
    onRemoveCardFromOverlay: (() -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberCouiHaptic()
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    val writes = remember(device.did) { Dispatchers.IO.limitedParallelism(1) }
    var snapshot by remember(device.did) {
        mutableStateOf(
            RichTunerBuilder.buildSnapshot(
                context,
                device,
                MiotSpecRepository.getLocalizedSpec(context, device.specType, allowNetwork = false),
                MijiaStore.getCachedDeviceProps(device.did),
            ),
        )
    }
    var loading by remember(device.did) { mutableStateOf(false) }
    val hasPowerSwitch = snapshot.hasPowerSwitch
    val hasHistorySupport = snapshot.hasTemperature || snapshot.hasHumidity
    var refreshId by remember { mutableIntStateOf(0) }
    var historySeries by remember(device.did) { mutableStateOf(MijiaStore.getSensorHistorySeries(context, device.did)) }
    var historyLoading by remember(device.did) { mutableStateOf(false) }

    fun refreshSpecAndProps(forceNetwork: Boolean = true) {
        scope.launch {
            val request = ++refreshId
            loading = true
            historyLoading = false
            val fresh = withContext(Dispatchers.IO) {
                val spec = MiotSpecRepository.getLocalizedSpec(context, device.specType, allowNetwork = forceNetwork)?.let { DeviceControls.scoped(device, it) }
                val props = if (spec != null && device.isOnline) {
                    val res = MijiaCloudClient.readPanel(context, device, spec)
                    val merged = LinkedHashMap<String, Any>()
                    res.forEach { (k, v) -> merged[k.removePrefix("${device.did}.")] = v }
                    merged
                } else {
                    MijiaStore.getCachedDeviceProps(device.did)
                }
                spec?.findPowerProp(device.subSwitchSiid)?.let { power ->
                    DeviceControls.boolValue(props[power.propKey])?.let { state ->
                        MijiaStore.mergeSyncedPowerStates(context, mapOf(device.did to (state xor MijiaStore.isPolarityInverted(context, device.did))))
                    }
                }
                RichTunerBuilder.buildSnapshot(context, device, spec, props)
            }
            if (request != refreshId) return@launch
            snapshot = fresh
            loading = false
            onStateMutated()
            if (forceNetwork && (fresh.hasTemperature || fresh.hasHumidity) && device.isOnline) {
                historyLoading = true
                val freshHist = withContext(Dispatchers.IO) {
                    val spec = MiotSpecRepository.getLocalizedSpec(context, device.specType, allowNetwork = false)?.let { DeviceControls.scoped(device, it) }
                    MijiaCloudClient.fetchDeviceHistorySeries(context, device, spec, forceRefresh = forceNetwork)
                }
                if (request != refreshId) return@launch
                if (freshHist.isNotEmpty()) historySeries = freshHist
                historyLoading = false
            }
        }
    }

    LaunchedEffect(device.did) { refreshSpecAndProps(forceNetwork = true) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        // 1. Hero Card
        Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.name,
                        style = styles.headlineXS,
                        color = colors.labelPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    val statusDesc = when {
                        !snapshot.online -> "设备离线"
                        snapshot.isSensorOnly -> snapshot.sensorSummary.ifBlank { "实时监测" }
                        snapshot.subChannels.isNotEmpty() -> {
                            val onCnt = snapshot.subChannels.count { it.powerOn }
                            "已开启 $onCnt/${snapshot.subChannels.size} 路"
                        }
                        snapshot.powerOn == true -> "当前已开启"
                        snapshot.powerOn == false -> "当前已关闭"
                        else -> "在线就绪"
                    }
                    Text(
                        text = "${snapshot.roomName.ifBlank { "默认房间" }} · $statusDesc",
                        style = styles.bodyS,
                        color = if (snapshot.online && snapshot.powerOn == true) colors.primary else colors.labelSecondary,
                    )
                }
                IconButton(onClick = { refreshSpecAndProps(true) }) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(COUIIcons.Refresh, contentDescription = "刷新", tint = colors.labelSecondary)
                    }
                }
                if (!snapshot.isSensorOnly && hasPowerSwitch && snapshot.subChannels.isEmpty() && snapshot.online && snapshot.powerOn != null) {
                    Spacer(Modifier.width(6.dp))
                    Switch(
                        checked = snapshot.powerOn == true,
                        onCheckedChange = { target ->
                            haptic(CouiHapticEffect.Switch)
                            if (SafetyLockManager.isDeviceProtected(context, device)) {
                                onRequestSafetyConfirm(device, target)
                            } else {
                                snapshot = snapshot.copy(powerOn = target)
                                scope.launch(writes) {
                                    val r = MijiaCloudClient.controlDevicePower(context, device, target)
                                    withContext(Dispatchers.Main) {
                                        if (r.isFailure) {
                                            snapshot = snapshot.copy(powerOn = !target)
                                            onStatusMessage("切换失败：${r.exceptionOrNull()?.message}")
                                        } else {
                                            onStateMutated()
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        // 2. Camera Live Stage (for cameras / doorbells)
        if (snapshot.isCamera && snapshot.online) {
            CameraLiveStageCard(
                device = device,
                onStatusMessage = onStatusMessage,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
            )
        }

        // 3. Sensor / Electrical Telemetry Chips + 24h Trend Curves
        if (snapshot.telemetry.isNotEmpty()) {
            SmallTitle(text = "实时监测与遥测")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    snapshot.telemetry.forEach { t ->
                        Chip(
                            label = "${t.name}: ${t.value}",
                            selected = false,
                            onClick = {},
                        )
                    }
                }
            }
        }
        if (hasHistorySupport && snapshot.online) {
            val dark = isSystemInDarkTheme()
            val chartPalette = remember(dark) { CouiSheetPalette.of(dark) }
            val tempPts = remember(historySeries) {
                historySeries.firstOrNull { it.key == "temperature" }?.points?.map {
                    SensorTrendChartView.Point(it.timeSec, it.value)
                }.orEmpty()
            }
            val humPts = remember(historySeries) {
                historySeries.firstOrNull { it.key == "relative-humidity" }?.points?.map {
                    SensorTrendChartView.Point(it.timeSec, it.value)
                }.orEmpty()
            }
            SmallTitle(text = "近 24 小时变化")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (snapshot.hasTemperature) AndroidView(
                        factory = { ctx -> SensorTrendChartView(ctx, chartPalette, "温度", "°C", isIntMetric = false) },
                        update = { view -> view.setData(tempPts, isLoading = historyLoading && tempPts.size < 2) },
                        modifier = Modifier.fillMaxWidth().height(192.dp),
                    )
                    if (snapshot.hasTemperature && snapshot.hasHumidity) Spacer(Modifier.height(12.dp))
                    if (snapshot.hasHumidity) AndroidView(
                        factory = { ctx -> SensorTrendChartView(ctx, chartPalette, "湿度", "%", isIntMetric = true) },
                        update = { view -> view.setData(humPts, isLoading = historyLoading && humPts.size < 2) },
                        modifier = Modifier.fillMaxWidth().height(192.dp),
                    )
                }
            }
        }

        // 4. Multi-Gang Sub-Channels
        if (snapshot.online && snapshot.subChannels.isNotEmpty()) {
            SmallTitle(text = "多路按键控制")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    if ("sub:__master__" !in snapshot.hiddenSwitches || manageMode) {
                        item {
                            val targets = snapshot.subChannels.filter { it.online && "sub:${it.did}" !in snapshot.hiddenSwitches }
                            val anyOn = targets.any { it.powerOn }
                            SwitchPreference(
                                title = "一键总控（全开 / 全关）",
                                summary = if (manageMode && "sub:__master__" in snapshot.hiddenSwitches) "已隐藏（点按恢复）" else null,
                                checked = anyOn,
                                enabled = targets.isNotEmpty(),
                                onCheckedChange = { target ->
                                    scope.launch(Dispatchers.IO) {
                                        val failed = targets.count { sub ->
                                            val child = MijiaStore.findDevice(context, sub.did)
                                            child == null || SafetyLockManager.isDeviceProtected(context, child) ||
                                                MijiaCloudClient.controlDevicePower(context, child, target).isFailure
                                        }
                                        if (failed > 0) withContext(Dispatchers.Main) {
                                            onStatusMessage("$failed 路受保护或未执行成功，请单独操作")
                                        }
                                        refreshSpecAndProps(false)
                                    }
                                },
                            )
                        }
                    }
                    snapshot.subChannels.forEach { sub ->
                        val swKey = "sub:${sub.did}"
                        val hidden = swKey in snapshot.hiddenSwitches
                        if (!hidden || manageMode) {
                            item {
                                SwitchPreference(
                                    title = sub.name,
                                    summary = if (manageMode) (if (hidden) "已隐藏" else "点按开关或隐藏") else if (sub.online) null else "离线",
                                    checked = sub.powerOn,
                                    enabled = sub.online,
                                    endActions = {
                                        if (manageMode) {
                                            TextButton(
                                                text = if (hidden) "恢复" else "隐藏",
                                                onClick = {
                                                    MijiaStore.updateHiddenTunerSwitch(context, device.did, if (hidden) "restore" else "hide", swKey, sub.name)
                                                    refreshSpecAndProps(false)
                                                },
                                            )
                                        }
                                    },
                                    onCheckedChange = { target ->
                                        val subDev = MijiaStore.findDevice(context, sub.did) ?: return@SwitchPreference
                                        if (SafetyLockManager.isDeviceProtected(context, subDev)) {
                                            onRequestSafetyConfirm(subDev, target)
                                        } else {
                                            scope.launch(Dispatchers.IO) {
                                                val result = MijiaCloudClient.controlDevicePower(context, subDev, target)
                                                if (result.isFailure) withContext(Dispatchers.Main) { onStatusMessage("设置失败：${result.exceptionOrNull()?.message}") }
                                                refreshSpecAndProps(false)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Primary Enums
        snapshot.primaryEnums.forEach { enumItem ->
            TunerEnumCard(
                item = enumItem,
                onSelect = { valInt ->
                    haptic(CouiHapticEffect.Switch)
                    scope.launch(writes) {
                        val r = MijiaCloudClient.setProperty(context, device.did, enumItem.siid, enumItem.piid, valInt)
                        withContext(Dispatchers.Main) {
                            if (r.isSuccess) {
                                snapshot = snapshot.copy(
                                    primaryEnums = snapshot.primaryEnums.map {
                                        if (it.siid == enumItem.siid && it.piid == enumItem.piid) it.copy(currentValue = valInt) else it
                                    },
                                )
                                if (snapshot.primaryEnums.size + snapshot.secondaryEnums.size > 1) refreshSpecAndProps(false)
                            } else {
                                onStatusMessage("设置失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    }
                },
            )
        }

        // 6. Primary Sliders
        snapshot.primarySliders.forEach { sl ->
            TunerSliderCard(
                item = sl,
                onCommit = { newVal ->
                    val wireVal: Any = if (sl.isFloat) newVal else newVal.roundToInt()
                    scope.launch(writes) {
                        val r = MijiaCloudClient.setProperty(context, device.did, sl.siid, sl.piid, wireVal)
                        if (r.isSuccess && sl.propType == "target-position") {
                            val pct = newVal.roundToInt()
                            MijiaStore.setCurtainOpenPct(device.did, pct)
                            MijiaStore.setDevicePowerState(context, device.did, (pct > 15) xor snapshot.polarityInverted, 8000L)
                        }
                        withContext(Dispatchers.Main) {
                            if (r.isSuccess) {
                                snapshot = snapshot.copy(
                                    primarySliders = snapshot.primarySliders.map {
                                        if (it.siid == sl.siid && it.piid == sl.piid) it.copy(value = newVal) else it
                                    },
                                )
                                onStateMutated()
                            } else {
                                onStatusMessage("调整失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    }
                },
            )
        }

        // 7. Primary Auxiliary Switches
        val primarySwitches = snapshot.switches.filter { it.isPrimary && (manageMode || it.key !in snapshot.hiddenSwitches) }
        if (primarySwitches.isNotEmpty()) {
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    primarySwitches.forEach { sw ->
                        val hidden = sw.key in snapshot.hiddenSwitches
                        item {
                            SwitchPreference(
                                title = if (sw.known) sw.name else "${sw.name} · 未同步",
                                enabled = sw.known,
                                checked = sw.checked,
                                endActions = {
                                    if (manageMode) {
                                        TextButton(
                                            text = if (hidden) "恢复" else "隐藏",
                                            onClick = {
                                                MijiaStore.updateHiddenTunerSwitch(context, device.did, if (hidden) "restore" else "hide", sw.key, sw.name)
                                                refreshSpecAndProps(false)
                                            },
                                        )
                                    }
                                },
                                onCheckedChange = { checked ->
                                    scope.launch(writes) {
                                        val r = MijiaCloudClient.setProperty(context, device.did, sw.siid, sw.piid, checked)
                                        withContext(Dispatchers.Main) {
                                            if (r.isSuccess) {
                                                refreshSpecAndProps(false)
                                            } else onStatusMessage("设置失败：${r.exceptionOrNull()?.message}")
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // 8. Countdown Power-Off Card (for controllable non-sensor devices)
        if (hasPowerSwitch && snapshot.online && !SafetyLockManager.isDeviceProtected(context, device)) {
            SmallTitle(text = if (snapshot.countdownSpec.siid > 0) "定时关机" else "模块定时关机")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    val rem = snapshot.countdownSpec.remainingMinutes
                    Text(
                        text = if (rem > 0) "约 $rem 分钟后自动关闭" else "未设置定时关机",
                        style = styles.bodyS,
                        color = if (rem > 0) colors.primary else colors.labelSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("关闭" to 0, "15分钟" to 15, "30分钟" to 30, "1小时" to 60, "2小时" to 120).forEach { (lbl, mins) ->
                            Chip(
                                label = lbl,
                                selected = (mins == 0 && rem == 0) || (mins > 0 && rem == mins),
                                onClick = {
                                    haptic(CouiHapticEffect.Switch)
                                    val cd = snapshot.countdownSpec
                                    val applied = CountdownManager.schedulePowerOff(
                                        context, device.did, mins, cd.siid, cd.piid, cd.hwMaxMinutes, cd.hwUnitSeconds,
                                    )
                                    snapshot = snapshot.copy(countdownSpec = cd.copy(remainingMinutes = applied))
                                    onStatusMessage(if (applied > 0) "已设 ${applied} 分钟后定时关机" else "已取消定时关机")
                                },
                            )
                        }
                    }
                }
            }
        }

        // 9. Quick Actions
        if (snapshot.actions.isNotEmpty()) {
            SmallTitle(text = "快捷指令")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    snapshot.actions.forEach { act ->
                        Chip(
                            label = "▶ ${act.name}",
                            selected = false,
                            onClick = {
                                haptic(CouiHapticEffect.Switch)
                                scope.launch(Dispatchers.IO) {
                                    val r = MijiaCloudClient.callAction(context, device.did, act.siid, act.aiid)
                                    withContext(Dispatchers.Main) {
                                        onStatusMessage(if (r.isSuccess) "已执行「${act.name}」" else "执行失败：${r.exceptionOrNull()?.message}")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // 10. Secondary Controls
        val secondarySwitches = snapshot.switches.filter { !it.isPrimary && (manageMode || it.key !in snapshot.hiddenSwitches) }
        if (snapshot.secondarySliders.isNotEmpty() || snapshot.secondaryEnums.isNotEmpty() || secondarySwitches.isNotEmpty()) {
            SmallTitle(text = "更多设置与扩展功能")
            snapshot.secondarySliders.forEach { sl ->
                TunerSliderCard(
                    item = sl,
                    onCommit = { newVal ->
                        val wireVal: Any = if (sl.isFloat) newVal else newVal.roundToInt()
                        scope.launch(writes) {
                            val result = MijiaCloudClient.setProperty(context, device.did, sl.siid, sl.piid, wireVal)
                            if (result.isFailure) withContext(Dispatchers.Main) { onStatusMessage("设置失败：${result.exceptionOrNull()?.message}") }
                            refreshSpecAndProps(false)
                        }
                    },
                )
            }
            snapshot.secondaryEnums.forEach { ev ->
                TunerEnumCard(
                    item = ev,
                    onSelect = { valInt ->
                        scope.launch(writes) {
                            val result = MijiaCloudClient.setProperty(context, device.did, ev.siid, ev.piid, valInt)
                            if (result.isFailure) withContext(Dispatchers.Main) { onStatusMessage("设置失败：${result.exceptionOrNull()?.message}") }
                            refreshSpecAndProps(false)
                        }
                    },
                )
            }
            if (secondarySwitches.isNotEmpty()) {
                Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    CardListGroup {
                        secondarySwitches.forEach { sw ->
                            item {
                                SwitchPreference(
                                    title = if (sw.known) sw.name else "${sw.name} · 未同步",
                                    enabled = sw.known,
                                    checked = sw.checked,
                                    endActions = {
                                        if (manageMode) {
                                            val hidden = sw.key in snapshot.hiddenSwitches
                                            TextButton(
                                                text = if (hidden) "恢复" else "隐藏",
                                                onClick = {
                                                    MijiaStore.updateHiddenTunerSwitch(context, device.did, if (hidden) "restore" else "hide", sw.key, sw.name)
                                                    refreshSpecAndProps(false)
                                                },
                                            )
                                        }
                                    },
                                    onCheckedChange = { checked ->
                                        scope.launch(writes) {
                                            val result = MijiaCloudClient.setProperty(context, device.did, sw.siid, sw.piid, checked)
                                            if (result.isFailure) withContext(Dispatchers.Main) { onStatusMessage("设置失败：${result.exceptionOrNull()?.message}") }
                                            refreshSpecAndProps(false)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 11. Polarity Inversion & Manage Restore Footer
        val canInvert = snapshot.online && hasPowerSwitch && (manageMode || "sys:polarity" !in snapshot.hiddenSwitches)
        if (canInvert || snapshot.hiddenSwitches.isNotEmpty() || (manageMode && onRemoveCardFromOverlay != null)) {
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    if (canInvert) item {
                        SwitchPreference(
                            title = "反转开关方向",
                            summary = "开关状态相反时开启",
                            checked = snapshot.polarityInverted,
                            onCheckedChange = {
                                val inv = MijiaStore.togglePolarityInverted(context, device.did)
                                snapshot = snapshot.copy(polarityInverted = inv, powerOn = snapshot.powerOn?.not())
                                onStateMutated()
                            },
                        )
                    }
                    if (snapshot.hiddenSwitches.isNotEmpty()) {
                        item {
                            BasicComponent(
                                title = "恢复已隐藏的开关 (${snapshot.hiddenSwitches.size})",
                                summary = "点击全部恢复显示",
                                onClick = {
                                    MijiaStore.updateHiddenTunerSwitch(context, device.did, "clear")
                                    refreshSpecAndProps(false)
                                },
                            )
                        }
                    }
                    if (manageMode && onRemoveCardFromOverlay != null) {
                        item {
                            BasicComponent(
                                title = "从悬浮面板隐藏「${snapshot.name}」卡片",
                                summary = "后续可在悬浮面板顶栏恢复",
                                onClick = onRemoveCardFromOverlay,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TunerEnumCard(
    item: TunerEnumItem,
    onSelect: (Int) -> Unit,
) {
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(text = item.name, style = styles.bodyM, color = colors.labelPrimary)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.options.forEach { opt ->
                    Chip(
                        label = opt.description.ifBlank { opt.value.toString() },
                        selected = item.currentValue == opt.value,
                        onClick = { onSelect(opt.value) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TunerSliderCard(
    item: TunerSliderItem,
    onCommit: (Double) -> Unit,
) {
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    var localVal by remember(item.siid, item.piid, item.value) { mutableFloatStateOf(item.value.toFloat()) }
    val previewItem = remember(item, localVal) { item.copy(value = localVal.toDouble(), known = item.known || localVal != item.value.toFloat()) }

    Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = item.name, style = styles.bodyM, color = colors.labelPrimary)
                Text(
                    text = RichTunerBuilder.formatHumanSliderValue(previewItem),
                    style = styles.bodyS,
                    color = colors.primary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Slider(
                value = localVal.coerceIn(item.min.toFloat(), item.max.toFloat()),
                onValueChange = { localVal = DeviceControls.snap(it.toDouble(), item.min, item.max, item.step).toFloat() },
                valueRange = item.min.toFloat()..item.max.toFloat(),
                onValueChangeFinished = {
                    onCommit(DeviceControls.snap(localVal.toDouble(), item.min, item.max, item.step))
                    localVal = item.value.toFloat()
                },
            )
            if (item.presets.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item.presets.forEach { preset ->
                        Chip(
                            label = preset.label,
                            selected = previewItem.known && kotlin.math.abs(localVal - preset.value) < item.step * 0.5,
                            onClick = {
                                onCommit(preset.value)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraLiveStageCard(
    device: MijiaDevice,
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var zoomed by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(true) }
    var quality by remember(device.did) { mutableIntStateOf(MijiaStore.getCameraQuality(context, device.did)) }
    var showPtz by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf("连接实况中…") }
    var coverBitmap by remember(device.did) { mutableStateOf<Bitmap?>(null) }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    LaunchedEffect(device.did) {
        withContext(Dispatchers.IO) {
            CameraBridgeClient.fetchSnapshotBytes(context, device.baseDid)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                    withContext(Dispatchers.Main) { coverBitmap = bmp }
                }
            }
        }
    }

    DisposableEffect(device.did) {
        onDispose {
            scope.launch(Dispatchers.IO) { CameraBridgeClient.stopStream(context, device.baseDid) }
            activeSurface?.release()
            activeSurface = null
        }
    }

    Card(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoomed = !zoomed }) },
            ) {
                coverBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "摄像机封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    val s = Surface(st)
                                    activeSurface = s
                                    scope.launch(Dispatchers.IO) {
                                        val ok = CameraBridgeClient.startStream(context, device, s, quality, muted)
                                        withContext(Dispatchers.Main) {
                                            statusLabel = if (ok) "LIVE" else "未连接实况"
                                        }
                                    }
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    activeSurface?.release()
                                    activeSurface = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                    if (statusLabel != "LIVE") statusLabel = "LIVE"
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val sc = if (zoomed) 1.85f else 1f
                            scaleX = sc
                            scaleY = sc
                        },
                )
                // Top HUD overlay
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusLabel,
                        style = styles.bodyS,
                        color = Color.White,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                    TextButton(
                        text = "米家全屏 ↗",
                        onClick = {
                            if (!CameraBridgeClient.launchMijiaNativeDeviceDetail(context, device)) {
                                onStatusMessage("未安装官方米家应用")
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip(
                    label = if (muted) "静音" else "有声",
                    selected = !muted,
                    onClick = {
                        muted = !muted
                        scope.launch(Dispatchers.IO) { CameraBridgeClient.setMute(device.baseDid, muted) }
                    },
                )
                val qualityText = when (quality) {
                    3 -> "画质: 超清"
                    1 -> "画质: 流畅"
                    else -> "画质: 自动"
                }
                Chip(
                    label = qualityText,
                    selected = false,
                    onClick = {
                        quality = when (quality) {
                            0 -> 3
                            3 -> 1
                            else -> 0
                        }
                        MijiaStore.setCameraQuality(context, device.did, quality)
                        activeSurface?.let { s ->
                            scope.launch(Dispatchers.IO) { CameraBridgeClient.startStream(context, device, s, quality, muted) }
                        }
                    },
                )
                Chip(
                    label = "云台",
                    selected = showPtz,
                    onClick = { showPtz = !showPtz },
                )
                Chip(
                    label = "重连",
                    selected = false,
                    onClick = {
                        statusLabel = "正在重连…"
                        activeSurface?.let { s ->
                            scope.launch(Dispatchers.IO) {
                                CameraBridgeClient.stopStream(context, device.baseDid)
                                val ok = CameraBridgeClient.startStream(context, device, s, quality, muted)
                                withContext(Dispatchers.Main) {
                                    statusLabel = if (ok) "LIVE · 已重连" else "重连失败"
                                }
                            }
                        }
                    },
                )
            }

            if (showPtz) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("← 左转" to 1, "↑ 上仰" to 3, "↓ 下俯" to 4, "→ 右转" to 2).forEach { (lbl, dir) ->
                        TextButton(
                            text = lbl,
                            onClick = {
                                scope.launch(Dispatchers.IO) { CameraBridgeClient.sendPtz(device.baseDid, dir) }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(),
                        )
                    }
                }
            }
        }
    }
}
