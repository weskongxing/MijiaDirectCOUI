package com.mijiadirect.coui.core.spec

import android.content.Context
import com.mijiadirect.coui.core.model.CountdownSpec
import com.mijiadirect.coui.core.model.MijiaActionSpec
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.model.RichTunerSnapshot
import com.mijiadirect.coui.core.model.TunerActionItem
import com.mijiadirect.coui.core.model.TunerEnumItem
import com.mijiadirect.coui.core.model.TunerPreset
import com.mijiadirect.coui.core.model.TunerSliderItem
import com.mijiadirect.coui.core.model.TunerSubChannelItem
import com.mijiadirect.coui.core.model.TunerSwitchItem
import com.mijiadirect.coui.core.model.TunerTelemetryItem
import com.mijiadirect.coui.core.store.MijiaStore
import java.util.Locale
import kotlin.math.roundToInt

object RichTunerBuilder {

    private fun deviceKind(dev: MijiaDevice): String = dev.specType.split(':').getOrNull(3)
        ?.takeIf { it.isNotBlank() }?.lowercase() ?: dev.category.lowercase()

    fun isCameraDevice(dev: MijiaDevice): Boolean {
        val kind = deviceKind(dev)
        val meta = kind.ifBlank { "${dev.model} ${dev.name}".lowercase(Locale.ROOT) }
        return meta.contains("camera") || meta.contains("videodoorbell") ||
            meta.contains("cateye") || meta.contains("摄像") || meta.contains("猫眼") || meta.contains("门铃")
    }

    fun isGatewayDevice(dev: MijiaDevice): Boolean {
        val kind = deviceKind(dev)
        val meta = kind.ifBlank { "${dev.model} ${dev.name}".lowercase(Locale.ROOT) }
        return meta.contains("gateway") || meta.contains(".hub") || meta.contains("中枢网关") || meta.contains("网关")
    }

    fun isSensorOnlyDevice(dev: MijiaDevice, spec: MijiaDeviceSpec? = null): Boolean {
        if (dev.isSubSwitch) return false
        val kind = deviceKind(dev)
        val meta = kind.ifBlank { dev.model.lowercase(Locale.ROOT) }
        val looksSensor = meta.contains("sensor") || meta.contains("thermometer") ||
            meta.contains("hygrometer") || meta.contains("motion") ||
            meta.contains("occupancy") || meta.contains("magnet") ||
            meta.contains("submersion") || meta.contains("water-leak") ||
            meta.contains("smoke") || meta.contains("natgas") ||
            (kind.isBlank() && (dev.name.contains("传感器") || dev.name.contains("温度计") || dev.name.contains("温湿度") || dev.name.contains("门磁") || dev.name.contains("水浸")))
        if (spec != null) {
            if (spec.hasPower(dev.subSwitchSiid)) {
                return false
            }
            if (looksSensor) return true
            return spec.writableProps().isEmpty() && spec.actions.isEmpty()
        }
        return looksSensor
    }

    fun isNoiseProperty(p: MijiaPropSpec): Boolean {
        val st = p.propType.lowercase(Locale.ROOT)
        if (st.contains("firmware") || st.contains("serial-number")) return true
        val range = p.valueRange
        if (range != null) {
            // Exclude 24-bit RGB integer sliders and arbitrary huge numeric ranges
            if (range.max > Int.MAX_VALUE || range.min < Int.MIN_VALUE) return true
            if (range.max > 100_000.0 && !p.unit.equals("seconds", true)) return true
            if (!range.min.isFinite() || !range.max.isFinite() || !range.step.isFinite() || range.step <= 0 || range.max <= range.min) return true
        }
        return false
    }

    fun buildSnapshot(
        context: Context,
        dev: MijiaDevice,
        spec: MijiaDeviceSpec?,
        cachedProps: Map<String, Any>,
    ): RichTunerSnapshot {
        // Multi-gang sub-channels if base device has .sN children
        val allRaw = MijiaStore.getAllRawDevices(context)
        val subChannels = if (!dev.isSubSwitch) {
            allRaw.filter { it.isSubSwitch && it.baseDid == dev.did &&
                spec?.findPowerProp(it.subSwitchSiid) != null }.map { sub ->
                TunerSubChannelItem(
                    did = sub.did,
                    name = sub.name,
                    powerOn = MijiaStore.getDevicePowerState(context, sub.did) == true,
                    online = sub.isOnline,
                )
            }
        } else {
            emptyList()
        }

        return composeSnapshot(dev, spec, cachedProps, MijiaStore.getDevicePowerState(context, dev.did),
            MijiaStore.isPolarityInverted(context, dev.did), MijiaStore.getHiddenTunerSwitches(context, dev.did),
            computeRemainingCountdownMin(context, dev.did), subChannels, MijiaStore.getSensorSummaries(context)[dev.did].orEmpty())
    }

    fun composeSnapshot(
        dev: MijiaDevice,
        rawSpec: MijiaDeviceSpec?,
        cachedProps: Map<String, Any>,
        storedPower: Boolean? = null,
        inverted: Boolean = false,
        hiddenMap: Map<String, String> = emptyMap(),
        remaining: Int = 0,
        subChannels: List<TunerSubChannelItem> = emptyList(),
        previousSummary: String = "",
    ): RichTunerSnapshot {
        val spec = rawSpec?.let { DeviceControls.scoped(dev, it) }
        val powerProp = spec?.findPowerProp(dev.subSwitchSiid)
        val hasPower = subChannels.isEmpty() && spec?.hasPower(dev.subSwitchSiid) == true
        val rawPower = powerProp?.let { DeviceControls.boolValue(cachedProps[it.propKey]) }
        val powerOn = when {
            !hasPower -> null
            powerProp?.isReadable == true -> rawPower?.xor(inverted)
            else -> storedPower
        }
        val isCam = isCameraDevice(dev)
        val isSensor = isSensorOnlyDevice(dev, spec)
        val childServices = subChannels.mapNotNull { com.mijiadirect.coui.core.model.channelId(it.did) }.toSet()
        val metrics = spec?.readableProps().orEmpty().map { MiotI18nCatalog.extractShortType(it.propType) }

        val primaryEnums = mutableListOf<Pair<Int, TunerEnumItem>>()
        val secondaryEnums = mutableListOf<Pair<Int, TunerEnumItem>>()
        val primarySliders = mutableListOf<Pair<Int, TunerSliderItem>>()
        val secondarySliders = mutableListOf<Pair<Int, TunerSliderItem>>()
        val switches = mutableListOf<Pair<Int, TunerSwitchItem>>()
        val actions = mutableListOf<TunerActionItem>()
        val telemetry = mutableListOf<TunerTelemetryItem>()

        var countdownSpec = CountdownSpec(remainingMinutes = if (hasPower) remaining else 0)

        if (spec != null) {
            for (p in spec.properties) {
                if (isNoiseProperty(p)) continue
                val rawVal = cachedProps[p.propKey]
                val shortType = MiotI18nCatalog.extractShortType(p.propType)

                // Telemetry (read-only sensors / electrical metrics / status)
                if (!p.isWritable && p.isReadable && rawVal != null) {
                    if (!dev.isOnline && shortType == "status") continue
                    formatTelemetryItem(p, shortType, rawVal)?.let { telemetry.add(it) }
                    continue
                }

                if (!dev.isOnline || !p.isWritable || p.siid in childServices) continue
                // Detect hardware countdown prop
                if (hasPower && powerProp?.siid == p.siid && p.valueRange != null &&
                    p.unit.lowercase() in setOf("seconds", "minutes") && p.valueRange.min == 0.0 &&
                    isCountdownProp(shortType)) {
                    val isSec = p.unit.equals("seconds", true)
                    val maxMin = if (isSec) (p.valueRange.max / 60.0).toInt() else p.valueRange.max.toInt()
                    if (countdownSpec.siid == 0 && maxMin > 0) {
                        countdownSpec = countdownSpec.copy(
                            siid = p.siid,
                            piid = p.piid,
                            hwMaxMinutes = maxMin,
                            hwUnitSeconds = isSec,
                        )
                        continue
                    }
                }

                // Skip main power prop from aux switches
                if (powerProp != null && p.siid == powerProp.siid && p.piid == powerProp.piid) continue

                // Writable Bool -> Aux Switch
                if (p.isWritable && p.format.equals("bool", ignoreCase = true) && p.valueList.isEmpty()) {
                    val checked = DeviceControls.boolValue(rawVal)
                    val score = scoreSwitchPriority(shortType, p.serviceType)
                    val rawDesc = p.description.trim()
                    val svcDesc = p.serviceDescription.trim()
                    val displayName = when {
                        (rawDesc.isBlank() || rawDesc == "开关" || rawDesc.equals("Switch Status", true) || rawDesc.equals("on", true)) &&
                            svcDesc.isNotBlank() && !svcDesc.equals("custom", true) -> svcDesc
                        else -> rawDesc.ifBlank { shortType }
                    }
                    switches.add(
                        score to TunerSwitchItem(
                            key = "sw:${p.siid}.${p.piid}",
                            siid = p.siid,
                            piid = p.piid,
                            name = displayName,
                            checked = checked ?: false,
                            known = checked != null,
                            isPrimary = score <= 50,
                        ),
                    )
                    continue
                }

                // Writable Enum
                if (p.isWritable && p.valueList.isNotEmpty()) {
                    val curVal = rawVal?.toString()?.toDoubleOrNull()?.let { n -> p.valueList.singleOrNull { it.value.toDouble() == n }?.value }
                    val score = scoreEnumPriority(shortType, p.serviceType)
                    val item = TunerEnumItem(
                        siid = p.siid,
                        piid = p.piid,
                        name = p.description.ifBlank { shortType },
                        propType = shortType,
                        currentValue = curVal,
                        options = p.valueList,
                        isPrimary = score <= 50,
                    )
                    if (item.isPrimary) primaryEnums.add(score to item) else secondaryEnums.add(score to item)
                    continue
                }

                // Writable Range -> Slider
                if (p.isWritable && p.valueRange != null) {
                    val r = p.valueRange
                    val isFloat = p.format.equals("float", true) || r.step < 1.0
                    val reading = rawVal?.toString()?.toDoubleOrNull()?.takeIf { DeviceControls.validWrite(p, it) }
                    val score = scoreSliderPriority(shortType)
                    val item = TunerSliderItem(
                        siid = p.siid,
                        piid = p.piid,
                        name = p.description.ifBlank { shortType },
                        propType = shortType,
                        unit = p.unit,
                        min = r.min,
                        max = r.max,
                        step = r.step,
                        value = reading ?: r.min,
                        known = reading != null,
                        isFloat = isFloat,
                        isPrimary = score <= 50,
                        presets = buildSliderPresets(shortType, r.min, r.max, p.unit)
                            .map { it.copy(value = DeviceControls.snap(it.value, r.min, r.max, r.step)) }
                            .distinctBy { it.value },
                    )
                    if (item.isPrimary) primarySliders.add(score to item) else secondarySliders.add(score to item)
                }
            }

            // Quick Actions (0-input non-dangerous actions)
            for (a in spec.actions) {
                if (!dev.isOnline || a.siid in childServices) continue
                val st = MiotI18nCatalog.extractShortType(a.actionType)
                actions.add(TunerActionItem(a.siid, a.aiid, a.description.ifBlank { st }))
            }
        }

        val summary = formatCompactSensorSummary(telemetry)
            .ifBlank { previousSummary }

        return RichTunerSnapshot(
            did = dev.did,
            name = dev.name,
            model = dev.model,
            roomName = dev.roomName,
            online = dev.isOnline,
            powerOn = powerOn,
            hasPowerSwitch = hasPower,
            hasTemperature = "temperature" in metrics,
            hasHumidity = "relative-humidity" in metrics,
            isSensorOnly = isSensor,
            isCamera = isCam,
            polarityInverted = inverted,
            sensorSummary = summary,
            primaryEnums = primaryEnums.sortedBy { it.first }.map { it.second },
            secondaryEnums = secondaryEnums.sortedBy { it.first }.map { it.second },
            primarySliders = primarySliders.sortedBy { it.first }.map { it.second },
            secondarySliders = secondarySliders.sortedBy { it.first }.map { it.second },
            switches = switches.sortedBy { it.first }.map { it.second },
            actions = actions,
            telemetry = telemetry,
            subChannels = subChannels,
            hiddenSwitches = hiddenMap,
            countdownSpec = countdownSpec,
        )
    }

    private fun computeRemainingCountdownMin(context: Context, did: String): Int {
        val deadline = MijiaStore.getCountdownDeadlines(context)[did] ?: return 0
        val remMs = deadline - System.currentTimeMillis()
        if (remMs <= 0L) return 0
        return ((remMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    private fun isCountdownProp(shortType: String): Boolean =
        shortType in setOf("countdown", "countdown-time", "off-delay-time", "power-off-countdown")

    private fun scoreEnumPriority(shortType: String, serviceType: String): Int {
        val st = serviceType.lowercase(Locale.ROOT)
        return when {
            shortType == "motor-control" -> 5
            shortType == "mode" && !st.contains("indicator") -> 10
            shortType.contains("fan-level") || shortType.contains("speed-level") -> 15
            shortType == "color-mode" || shortType == "sweep-type" || shortType == "suction-level" -> 20
            shortType == "input-control" || shortType == "sweep-water-output" -> 30
            shortType.contains("default-power") || shortType.contains("decouple") || shortType.contains("anti-flicker") -> 80
            shortType.contains("night-shot") || shortType.contains("recording") -> 75
            else -> 60
        }
    }

    private fun scoreSliderPriority(shortType: String): Int = when {
        shortType == "brightness" -> 10
        shortType == "color-temperature" -> 15
        shortType == "target-temperature" -> 10
        shortType == "target-position" -> 10
        shortType == "fan-level" || shortType == "speed-level" || shortType == "stepless-fan-level" -> 20
        shortType == "target-humidity" -> 25
        shortType == "volume" -> 25
        shortType == "saturability" -> 35
        isCountdownProp(shortType) -> 70
        else -> 65
    }

    private fun scoreSwitchPriority(shortType: String, serviceType: String): Int {
        val st = serviceType.lowercase(Locale.ROOT)
        if (st.contains("indicator") || st.contains("alarm") || st.contains("physical-controls-locked")) return 85
        return when (shortType) {
            "horizontal-swing", "vertical-swing", "sleep-mode", "eco", "heater", "dryer",
            "anion", "uv", "carpet-press", "mute", "motion-tracking",
            -> 30
            else -> 75
        }
    }

    fun buildSliderPresets(shortType: String, min: Double, max: Double, unit: String): List<TunerPreset> {
        fun valid(list: List<Pair<String, Double>>) = list
            .filter { it.second in min..max }
            .map { TunerPreset(it.first, it.second) }

        return when {
            shortType == "brightness" -> valid(listOf("微光" to 5.0, "柔和" to 35.0, "明亮" to 70.0, "全亮" to 100.0))
            shortType == "color-temperature" -> {
                val span = max - min
                valid(
                    listOf(
                        "暖黄" to min,
                        "柔和" to (min + span * 0.3).roundToInt().toDouble(),
                        "自然" to (min + span * 0.6).roundToInt().toDouble(),
                        "冷白" to max,
                    ),
                )
            }
            shortType == "target-temperature" -> valid(listOf("20°C" to 20.0, "24°C" to 24.0, "26°C" to 26.0, "28°C" to 28.0))
            shortType == "target-humidity" -> valid(listOf("45%" to 45.0, "55%" to 55.0, "65%" to 65.0))
            shortType == "target-position" -> valid(listOf("全关" to 0.0, "半开" to 50.0, "全开" to 100.0))
            shortType.contains("fan-level") || shortType.contains("speed-level") -> {
                if (max - min <= 12.0) emptyList()
                else valid(listOf("微风" to 20.0, "柔风" to 50.0, "强风" to 80.0, "满速" to 100.0))
            }
            shortType == "volume" -> valid(listOf("轻音" to 15.0, "适中" to 35.0, "洪亮" to 60.0))
            isCountdownProp(shortType) -> {
                val scale = if (unit.equals("seconds", true)) 60.0 else 1.0
                valid(listOf("关闭" to 0.0, "15分" to 15.0 * scale, "30分" to 30.0 * scale, "1小时" to 60.0 * scale, "2小时" to 120.0 * scale))
            }
            else -> emptyList()
        }
    }

    fun formatHumanSliderValue(item: TunerSliderItem): String {
        if (!item.known) return "未同步"
        val v = item.value
        return when {
            item.propType == "color-temperature" -> {
                val k = v.roundToInt()
                val tone = when {
                    k <= 3300 -> "暖光"
                    k <= 4500 -> "自然光"
                    else -> "冷白光"
                }
                "${k}K · $tone"
            }
            item.unit.equals("celsius", true) || item.propType.contains("temperature") -> {
                if (item.isFloat) String.format(Locale.US, "%.1f°C", v) else "${v.roundToInt()}°C"
            }
            item.unit.equals("percentage", true) || item.propType == "brightness" || item.propType == "target-position" -> "${v.roundToInt()}%"
            item.unit.equals("minutes", true) -> formatDurationMinutes(v.roundToInt())
            item.unit.equals("seconds", true) -> formatDurationMinutes((v / 60.0).roundToInt())
            item.unit.equals("watt", true) -> String.format(Locale.US, "%.1fW", v)
            item.isFloat -> String.format(Locale.US, "%.1f", v)
            else -> v.roundToInt().toString()
        }
    }

    private fun formatDurationMinutes(mins: Int): String = when {
        mins <= 0 -> "关闭"
        mins < 60 -> "${mins}分钟"
        mins % 60 == 0 -> "${mins / 60}小时"
        else -> "${mins / 60}小时${mins % 60}分"
    }

    private fun formatTelemetryItem(p: MijiaPropSpec, shortType: String, raw: Any): TunerTelemetryItem? {
        val label = if (shortType == "status" && p.serviceType.contains(":memory-card-management:")) "存储卡状态"
            else p.description.ifBlank { shortType }
        val num = (raw as? Number)?.toDouble() ?: raw.toString().toDoubleOrNull()
        if (num != null && !num.isFinite()) return null
        val formatted = when {
            shortType == "fault" && num == 0.0 -> return null
            p.valueList.isNotEmpty() && num != null -> {
                val desc = p.valueList.firstOrNull { it.value == num.roundToInt() }?.description ?: raw.toString()
                localizeTelemetryStatus(desc)
            }
            shortType == "temperature" && num != null -> String.format(Locale.US, "%.1f°C", num)
            shortType == "relative-humidity" && num != null -> "${num.roundToInt()}%"
            shortType == "illumination" && num != null -> "${num.roundToInt()} lx"
            shortType == "contact-state" -> if (raw == true || raw.toString() == "1") "门窗开启" else "门窗已关"
            shortType == "submersion-state" -> if (raw == true || raw.toString() == "1") "浸水告警" else "干燥正常"
            shortType == "occupancy-status" && num != null -> when (num.roundToInt()) {
                0 -> "无人"
                1 -> "有人"
                else -> "有人活动"
            }
            shortType == "pm2.5-density" && num != null -> "${num.roundToInt()} μg/m³"
            shortType == "co2-density" && num != null -> "${num.roundToInt()} ppm"
            shortType == "electric-power" && num != null -> String.format(Locale.US, "%.1fW", num)
            shortType == "voltage" && num != null -> String.format(Locale.US, "%.1fV", num)
            shortType == "electric-current" && num != null -> String.format(Locale.US, "%.2fA", num)
            shortType == "power-consumption" && num != null -> String.format(Locale.US, "%.2fkWh", num)
            shortType == "battery-level" && num != null -> "${num.roundToInt()}%"
            raw is Boolean -> {
                // Hide normal/inactive diagnostic fault & protection booleans so UI stays clean!
                val meta = "$shortType $label".lowercase(Locale.ROOT)
                val isDiagnosticFlag = listOf("fault", "falut", "tank", "shortage", "protect", "alarm", "abnormal", "故障", "缺水", "水箱", "保护", "异常").any { meta.contains(it) }
                if (isDiagnosticFlag && !raw) return null
                if (raw) "已触发" else "正常"
            }
            else -> return null
        }
        return TunerTelemetryItem(label, formatted)
    }

    private fun localizeTelemetryStatus(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "busy" -> "运行中"
        "idle" -> "待机"
        "sleep" -> "休眠"
        "paused", "pause" -> "已暂停"
        "charging" -> "充电中"
        "upgrading" -> "升级中"
        else -> raw
    }

    fun formatCompactSensorSummary(telemetry: List<TunerTelemetryItem>): String {
        val envFirst = telemetry.filter { item ->
            val v = item.value
            v.contains("°C") || v.endsWith("%") || v.endsWith("W") || v.contains("μg") || v.contains("ppm") || v.contains("lx")
        }.filterNot { it.name.contains("电池") || it.name.contains("电量") }
        val chosen = if (envFirst.isNotEmpty()) envFirst else telemetry.filterNot { it.name.contains("状态") }
        return chosen.take(2).joinToString(" · ") { it.value }
    }

    fun hasCachedPower(context: Context, dev: MijiaDevice): Boolean =
        MiotSpecRepository.getSpec(context, dev.specType, allowNetwork = false)
            ?.let { DeviceControls.scoped(dev, it).hasPower(dev.subSwitchSiid) } == true

    fun formatMainAppDeviceSubtitle(context: Context, dev: MijiaDevice, powerOn: Boolean?): String {
        val room = dev.roomName.ifBlank { "默认房间" }
        if (!dev.isOnline) return "$room · 离线"
        val summary = MijiaStore.getSensorSummaries(context)[dev.did].orEmpty()
        if (isSensorOnlyDevice(dev)) {
            return if (summary.isNotBlank()) "$room · $summary" else "$room · 在线监测"
        }
        if (isCameraDevice(dev)) {
            val stateText = when (powerOn) { false -> "已休眠"; true -> "监控中"; null -> "在线" }
            return "$room · $stateText · 点按实况"
        }
        val stateText = when (powerOn) {
            true -> "已开启"
            false -> "已关闭"
            null -> "在线"
        }
        return if (summary.isNotBlank()) "$room · $stateText · $summary" else "$room · $stateText · 点按调参"
    }
}
