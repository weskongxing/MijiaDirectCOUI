package com.mijiadirect.coui.engine.voice

import com.mijiadirect.coui.core.spec.DeviceControls
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.spec.MiotI18nCatalog
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object VoiceParamParser {

    enum class ParamKind {
        COLOR_TEMP,
        BRIGHTNESS,
        TEMPERATURE,
        HUMIDITY,
        CURTAIN_POS,
        FAN_SPEED,
        VOLUME,
    }

    data class ParsedParamIntent(
        val kind: ParamKind,
        val explicitValue: Double? = null,
        val isPercentage: Boolean = false,
        val relativeDirection: Int = 0, // +1 up/brighter/cooler, -1 down/darker/warmer
        val relativeDelta: Double? = null,
        val presetName: String? = null,
        val turnOffInstead: Boolean = false,
    )

    val PHONE_HARDWARE_EXCLUSIONS = listOf(
        "屏幕亮度", "手机亮度", "自动亮度", "护眼模式", "屏幕色温",
        "手机音量", "媒体音量", "铃声音量", "闹钟音量", "通话音量",
        "通知音量", "蓝牙音量", "耳机音量", "闪光灯", "手电筒",
    )

    val STATUS_QUERY_MARKERS = listOf(
        "多少", "几度", "几%", "状态", "怎么样", "开了吗", "关了吗", "在线吗", "什么模式", "多大",
        "查询", "查一下", "查看", "读数",
    )

    private val SET_VERBS = listOf("调到", "设为", "设置到", "设置为", "改到", "改为", "定到", "开到", "拉到", "调至", "设至", "调成", "变成", "换成")
    private val UP_MARKERS = listOf("调亮", "变亮", "亮一点", "更亮", "调高", "升高", "升温", "加大", "调大", "大声", "响一点", "高一点", "加1档", "高1档", "调冷", "变冷", "冷一点", "更冷", "调白", "变白")
    private val DOWN_MARKERS = listOf("调暗", "变暗", "暗一点", "更暗", "调低", "降低", "降温", "减小", "调小", "小声", "轻一点", "低一点", "减1档", "低1档", "调暖", "变暖", "暖一点", "更暖", "调黄", "变黄")
    private val MODEL_DIGIT_REGEX = Regex("(加湿器|摄像机|温湿度计|温度计|湿度计|空调|台灯|风扇|净化器|扫地机|扫地机器人|网关|音箱|电视|窗帘|插座|开关|浴霸|热水器|传感器)\\s*\\d+(?:\\s*(?:代|pro|plus|max|mini|ultra|s|se))?")
    private val ORDINAL_DIGIT_REGEX = Regex("\\d+\\s*(?:号|代|楼|层|路|键|开)")
    private val NUM_UNIT_REGEX = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(%|k|度|档|℃|°c)?")

    fun isPhoneHardwareExcluded(normQuery: String, explicitPrefix: Boolean): Boolean {
        if (explicitPrefix) return false
        return PHONE_HARDWARE_EXCLUSIONS.any { normQuery.contains(it) }
    }

    fun isStatusQuery(normQuery: String): Boolean = STATUS_QUERY_MARKERS.any { normQuery.contains(it) }

    private fun extractNumberAndUnit(normQuery: String, deviceHint: MijiaDevice?): Pair<Double?, String> {
        var scope = normQuery
        if (deviceHint != null) {
            val fullName = VoicePhonetics.normalizeVoiceQuery(deviceHint.name)
            if (fullName.isNotBlank() && scope.contains(fullName)) {
                scope = scope.replace(fullName, " ")
            }
            val room = VoicePhonetics.normalizeVoiceQuery(deviceHint.roomName)
            val stripped = if (room.isNotBlank() && fullName.startsWith(room)) fullName.removePrefix(room) else ""
            if (stripped.length >= 2 && scope.contains(stripped)) {
                scope = scope.replace(stripped, " ")
            }
        }
        scope = MODEL_DIGIT_REGEX.replace(scope, "$1 ")
        scope = ORDINAL_DIGIT_REGEX.replace(scope, " ")

        // If a set verb exists, prefer numbers after the last set verb (avoids picking model digits before the verb)
        var lastVerbEnd = -1
        for (v in SET_VERBS) {
            val idx = scope.lastIndexOf(v)
            if (idx >= 0) lastVerbEnd = maxOf(lastVerbEnd, idx + v.length)
        }
        val searchZone = if (lastVerbEnd in 1..scope.length) {
            val tail = scope.substring(lastVerbEnd)
            val tailMatches = NUM_UNIT_REGEX.findAll(tail).toList()
            if (tailMatches.isNotEmpty()) {
                val chosen = tailMatches.lastOrNull { it.groupValues[2].isNotEmpty() } ?: tailMatches.last()
                return chosen.groupValues[1].toDoubleOrNull() to chosen.groupValues[2]
            }
            // No number after set verb: only accept an explicit unit-attached number earlier (e.g. "50%亮度调到...")
            val earlierUnit = NUM_UNIT_REGEX.findAll(scope.substring(0, lastVerbEnd))
                .lastOrNull { it.groupValues[2].isNotEmpty() }
            return if (earlierUnit != null) {
                earlierUnit.groupValues[1].toDoubleOrNull() to earlierUnit.groupValues[2]
            } else {
                null to ""
            }
        } else {
            scope
        }

        val matches = NUM_UNIT_REGEX.findAll(searchZone).toList()
        if (matches.isEmpty()) return null to ""
        val chosen = matches.lastOrNull { it.groupValues[2].isNotEmpty() } ?: matches.last()
        return chosen.groupValues[1].toDoubleOrNull() to chosen.groupValues[2]
    }

    fun parseParamIntent(normQuery: String, deviceHint: MijiaDevice? = null): ParsedParamIntent? {
        if (isStatusQuery(normQuery)) return null

        val (numVal, unitToken) = extractNumberAndUnit(normQuery, deviceHint)
        val hasSetVerb = SET_VERBS.any { normQuery.contains(it) }
        val isUpHint = UP_MARKERS.any { normQuery.contains(it) } || normQuery.contains("太暗") || normQuery.contains("太冷")
        val isDownHint = DOWN_MARKERS.any { normQuery.contains(it) } || normQuery.contains("太亮") || normQuery.contains("太热")

        val devMeta = deviceHint?.let { "${it.name} ${it.category} ${it.model} ${it.specType}".lowercase(Locale.ROOT) }.orEmpty()
        val looksLight = devMeta.contains("light") || devMeta.contains("lamp") || devMeta.contains("灯")
        val looksAcOrHeater = devMeta.contains("air-condition") || devMeta.contains("空调") || devMeta.contains("heater") || devMeta.contains("热水器") || devMeta.contains("取暖") || devMeta.contains("浴霸")
        val looksCurtain = devMeta.contains("curtain") || devMeta.contains("窗帘") || devMeta.contains("纱帘")
        val looksHumidifier = devMeta.contains("humidifier") || devMeta.contains("加湿") || devMeta.contains("除湿")
        val looksFan = devMeta.contains("fan") || devMeta.contains("风扇") || devMeta.contains("净化") || devMeta.contains("新风")
        val looksSpeakerTv = devMeta.contains("speaker") || devMeta.contains("tv") || devMeta.contains("音箱") || devMeta.contains("电视")

        val kind: ParamKind = when {
            // 1. Explicit parameter keywords & units ALWAYS win over generic device category guesses
            normQuery.contains("色温") || normQuery.contains("开尔文") || unitToken == "k" ||
                listOf("调暖", "调冷", "变暖", "变冷", "暖一点", "冷一点", "更暖", "更冷", "最暖", "最冷", "暖光", "冷光", "自然光", "中性光", "黄光", "白光", "暖白", "冷白").any { normQuery.contains(it) } ||
                (looksLight && numVal != null && numVal >= 1500.0 && unitToken != "%") -> ParamKind.COLOR_TEMP

            normQuery.contains("亮度") || normQuery.contains("明暗") ||
                listOf("调亮", "调暗", "变亮", "变暗", "亮一点", "暗一点", "更亮", "更暗", "最亮", "最暗", "太亮", "太暗").any { normQuery.contains(it) } -> ParamKind.BRIGHTNESS

            normQuery.contains("风速") || normQuery.contains("风量") || normQuery.contains("风力") ||
                normQuery.contains("档位") || normQuery.contains("最大风") || normQuery.contains("最小风") ||
                unitToken == "档" -> ParamKind.FAN_SPEED

            normQuery.contains("湿度") || normQuery.contains("加湿到") || normQuery.contains("除湿到") -> ParamKind.HUMIDITY
            normQuery.contains("温度") || normQuery.contains("室温") || normQuery.contains("水温") ||
                normQuery.contains("摄氏度") || unitToken in listOf("度", "℃", "°c") ||
                normQuery.contains("太热") || normQuery.contains("太冷") -> ParamKind.TEMPERATURE



            normQuery.contains("开合度") || normQuery.contains("开合") -> ParamKind.CURTAIN_POS

            normQuery.contains("音量") || normQuery.contains("声音") ||
                listOf("大声", "小声", "响一点", "轻一点").any { normQuery.contains(it) } -> ParamKind.VOLUME

            // 2. Device-category defaults ONLY when numeric value / relative shift / named preset is present
            looksAcOrHeater && (numVal != null || isUpHint || isDownHint) -> ParamKind.TEMPERATURE
            looksHumidifier && (numVal != null || isUpHint || isDownHint) -> ParamKind.HUMIDITY
            looksCurtain && (numVal != null || normQuery.contains("一半") || normQuery.contains("半开")) -> ParamKind.CURTAIN_POS
            looksFan && (numVal != null || isUpHint || isDownHint) -> ParamKind.FAN_SPEED
            looksSpeakerTv && (numVal != null || isUpHint || isDownHint) -> ParamKind.VOLUME
            looksLight && numVal != null -> ParamKind.BRIGHTNESS
            else -> return null
        }

        // Special rule: brightness set to 0 turns device off
        if (kind == ParamKind.BRIGHTNESS && numVal != null && numVal <= 0.0 && hasSetVerb) {
            return ParsedParamIntent(kind = kind, explicitValue = 0.0, turnOffInstead = true)
        }

        // Check named presets / extrema
        val preset = detectNamedPreset(kind, normQuery)
        if (preset != null) {
            return ParsedParamIntent(kind = kind, presetName = preset)
        }

        // Relative up/down vs explicit set
        val isUp = UP_MARKERS.any { normQuery.contains(it) } || normQuery.contains("太暗") || normQuery.contains("太冷")
        val isDown = DOWN_MARKERS.any { normQuery.contains(it) } || normQuery.contains("太亮") || normQuery.contains("太热")
        if ((isUp || isDown) && !hasSetVerb) {
            if (isUp && isDown) return null
            val dir = if (isUp) 1 else -1
            // In AC/heater: 太热 -> lower temp (-1), 太冷 -> raise temp (+1)
            val adjustedDir = when {
                kind == ParamKind.TEMPERATURE && normQuery.contains("太热") -> -1
                kind == ParamKind.TEMPERATURE && normQuery.contains("太冷") -> 1
                kind == ParamKind.BRIGHTNESS && normQuery.contains("太亮") -> -1
                kind == ParamKind.BRIGHTNESS && normQuery.contains("太暗") -> 1
                else -> dir
            }
            val plausibleDelta = numVal?.takeIf {
                when (kind) {
                    ParamKind.TEMPERATURE -> it in 0.5..10.0
                    ParamKind.COLOR_TEMP -> it in 100.0..3000.0
                    else -> it in 1.0..100.0
                }
            }
            return ParsedParamIntent(
                kind = kind,
                relativeDirection = adjustedDir,
                relativeDelta = plausibleDelta,
                isPercentage = unitToken == "%",
            )
        }

        if (numVal != null) {
            return ParsedParamIntent(
                kind = kind,
                explicitValue = numVal,
                isPercentage = unitToken == "%",
            )
        }

        return null
    }

    private fun detectNamedPreset(kind: ParamKind, normQuery: String): String? {
        if (kind == ParamKind.COLOR_TEMP) {
            return when {
                normQuery.contains("最暖") -> "min"
                normQuery.contains("最冷") || normQuery.contains("最白") -> "max"
                normQuery.contains("暖白") -> "warm_white"
                normQuery.contains("暖光") || normQuery.contains("黄光") -> "warm"
                normQuery.contains("自然光") || normQuery.contains("中性光") -> "neutral"
                normQuery.contains("冷白") || normQuery.contains("冷光") || normQuery.contains("白光") -> "cool"
                else -> null
            }
        }
        return when {
            listOf("最亮", "最大", "最高", "拉满", "最大风").any { normQuery.contains(it) } -> "max"
            listOf("最暗", "最小", "最低", "最小风").any { normQuery.contains(it) } -> "min"
            listOf("一半", "半开", "中等", "适中").any { normQuery.contains(it) } -> "half"
            else -> null
        }
    }

    fun findMatchingProp(spec: MijiaDeviceSpec, kind: ParamKind, preferPercent: Boolean): MijiaPropSpec? {
        val writable = spec.writableProps().filter {
            (it.valueRange != null || it.valueList.isNotEmpty()) &&
                MiotI18nCatalog.extractShortType(it.serviceType) !in setOf("indicator-light", "backlight", "screen")
        }
        fun firstMatch(vararg keys: String): MijiaPropSpec? =
            keys.firstNotNullOfOrNull { key ->
                writable.singleOrNull { MiotI18nCatalog.extractShortType(it.propType) == key }
            }

        return when (kind) {
            ParamKind.COLOR_TEMP -> firstMatch("color-temperature")
            ParamKind.BRIGHTNESS -> firstMatch("brightness")
            ParamKind.TEMPERATURE -> firstMatch("target-temperature")
            ParamKind.HUMIDITY -> firstMatch("target-humidity")
            ParamKind.CURTAIN_POS -> firstMatch("target-position")
            ParamKind.FAN_SPEED -> if (preferPercent) {
                firstMatch("stepless-fan-level", "speed-level", "fan-level")
            } else {
                firstMatch("fan-level", "speed-level", "stepless-fan-level")
            }
            ParamKind.VOLUME -> firstMatch("volume")
        }
    }

    fun computeTargetValue(
        intent: ParsedParamIntent,
        prop: MijiaPropSpec,
        currentValue: Double?,
    ): Any {
        if (intent.explicitValue?.isFinite() == false || intent.relativeDelta?.isFinite() == false ||
            (intent.relativeDirection != 0 && currentValue?.isFinite() != true)) return Double.NaN
        // When the target property is an enum (e.g. humidifier fan-level: 0=1档, 1=2档, 2=3档, 4=恒湿)
        if (prop.valueList.isNotEmpty() && prop.valueRange == null) {
            val gears = prop.valueList.filter { it.description.contains("档") || it.description.contains("挡") || Regex("""(?i)level\s*\d+""").matches(it.description.trim()) }
            val opts = if (intent.kind == ParamKind.FAN_SPEED && gears.isNotEmpty()) gears else prop.valueList
            if (intent.presetName == "min") return opts.first().value
            if (intent.presetName == "max") return opts.last().value
            if (intent.presetName == "half") return opts[opts.lastIndex / 2].value
            if (intent.relativeDirection != 0) {
                val curIdx = opts.indexOfFirst { it.value.toDouble() == currentValue }
                if (curIdx < 0) return Double.NaN
                val delta = (intent.relativeDelta ?: 1.0).roundToInt().coerceIn(1, opts.size)
                return opts[(curIdx + intent.relativeDirection * delta).coerceIn(0, opts.lastIndex)].value
            }
            if (intent.isPercentage && intent.explicitValue != null) {
                val index = (intent.explicitValue.coerceIn(0.0, 100.0) * opts.lastIndex / 100).roundToInt()
                return opts[index].value
            }
            if (intent.explicitValue != null) {
                val n = intent.explicitValue.roundToInt()
                // Match label like "2档" / "2挡" / "Level2" first!
                opts.firstOrNull { ev ->
                    val d = ev.description.replace("挡", "档").lowercase(Locale.ROOT)
                    d == "${n}档" || d == "level$n" || d == "level $n"
                }?.let { return it.value }
                if (intent.kind == ParamKind.FAN_SPEED) return opts.getOrNull(n - 1)?.value ?: Double.NaN
                // Fallback: exact enum value or 1-based index into options
                opts.firstOrNull { it.value == n }?.let { return it.value }
                if (n in 1..opts.size) return opts[n - 1].value
            }
            return Double.NaN
        }

        val min = prop.valueRange?.min ?: defaultRange(intent.kind).first
        val max = prop.valueRange?.max ?: defaultRange(intent.kind).second
        val step = (prop.valueRange?.step ?: defaultStep(intent.kind)).takeIf { it > 0.0 } ?: 1.0
        val span = (max - min).coerceAtLeast(1.0)

        val rawTarget: Double = when {
            intent.presetName != null -> when (intent.presetName) {
                "min" -> min
                "max" -> max
                "warm" -> 3000.0
                "warm_white" -> 3500.0
                "neutral" -> 4000.0.coerceIn(min, max)
                "cool" -> 5200.0
                "half" -> if (min <= 1.0 && abs(max - 100.0) < 0.01) 50.0 else (min + max) / 2.0
                else -> (min + max) / 2.0
            }
            intent.relativeDirection != 0 -> {
                val base = currentValue?.takeIf { it in min..max } ?: return Double.NaN
                val delta = intent.relativeDelta ?: defaultDelta(intent.kind, span)
                base + intent.relativeDirection * delta
            }
            intent.explicitValue != null -> {
                if (intent.kind == ParamKind.COLOR_TEMP && intent.isPercentage) {
                    min + (intent.explicitValue.coerceIn(0.0, 100.0) / 100.0) * span
                } else {
                    intent.explicitValue
                }
            }
            else -> currentValue ?: min
        }

        val clamped = rawTarget.coerceIn(min, max)
        val snapped = DeviceControls.snap(clamped, min, max, step)
        val isFloat = prop.format.equals("float", true) || step < 1.0
        return if (isFloat) {
            snapped
        } else {
            snapped.roundToInt()
        }
    }

    private fun defaultRange(kind: ParamKind): Pair<Double, Double> = when (kind) {
        ParamKind.COLOR_TEMP -> 2700.0 to 6500.0
        ParamKind.TEMPERATURE -> 16.0 to 31.0
        else -> 1.0 to 100.0
    }

    private fun defaultStep(kind: ParamKind): Double =
        if (kind == ParamKind.TEMPERATURE) 0.5 else 1.0

    private fun defaultDelta(kind: ParamKind, span: Double): Double = when (kind) {
        ParamKind.COLOR_TEMP -> minOf(800.0, span * 0.25).coerceAtLeast(200.0)
        ParamKind.TEMPERATURE -> 1.0
        ParamKind.HUMIDITY -> 10.0
        ParamKind.FAN_SPEED -> if (span <= 12.0) 1.0 else 20.0
        ParamKind.VOLUME -> 15.0
        else -> (span * 0.20).coerceAtLeast(1.0)
    }

    fun formatValueWithUnit(kind: ParamKind, prop: MijiaPropSpec, value: Any): String {
        if (prop.valueList.isNotEmpty()) {
            val iv = (value as? Number)?.toInt()
            prop.valueList.firstOrNull { it.value == iv }?.description?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val span = prop.valueRange?.let { it.max - it.min } ?: 100.0
        return when (kind) {
            ParamKind.COLOR_TEMP -> "${value}K"
            ParamKind.TEMPERATURE -> "${value}°C"
            ParamKind.FAN_SPEED -> if (span <= 12.0) "${value}档" else "${value}%"
            else -> "${value}%"
        }
    }
}
