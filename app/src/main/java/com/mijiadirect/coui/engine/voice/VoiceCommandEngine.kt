package com.mijiadirect.coui.engine.voice

import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.spec.MiotI18nCatalog
import com.mijiadirect.coui.core.spec.DeviceControls
import android.content.Context
import com.mijiadirect.coui.core.model.ManualScene
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.VoiceControlResult
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.MiotSpecRepository
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object VoiceCommandEngine {
    private val batchPool = Executors.newFixedThreadPool(6) { r ->
        Thread(r, "MijiaVoiceBatch").apply { isDaemon = true }
    }

    private val ON_MARKERS = listOf("打开", "开启", "启动", "开下", "亮起")
    private val OFF_MARKERS = listOf("关闭", "关掉", "关上", "关了", "关下", "熄灭")
    private val TOGGLE_MARKERS = listOf("切换", "反转")
    private val BATCH_MARKERS = listOf("所有", "全部", "全屋", "整屋", "全家")
    private val SCENE_VERBS = listOf("执行", "运行", "启动", "触发", "开启")

    private val SPECIFIC_CATEGORIES = listOf(
        "吸顶灯", "筒灯", "射灯", "轨道灯", "线型灯", "灯带", "台灯", "床头灯", "夜灯", "吊灯", "壁灯", "氛围灯", "格栅灯",
        "空调", "风扇", "循环扇", "排气扇", "浴霸", "窗帘", "纱帘", "晾衣架", "加湿器", "除湿机", "净化器", "新风机",
        "取暖器", "电热毯", "热水器", "扫地机", "扫地机器人", "电视", "投影仪", "音箱", "插座", "排插", "蚊香", "地暖", "门锁", "摄像机",
        "温湿度计", "温度计", "湿度计", "传感器", "中枢网关", "网关",
    )

    private val LIGHTING_KEYWORDS = listOf("灯", "照明", "吸顶", "筒灯", "射灯", "灯带", "台灯", "夜灯", "吊灯", "壁灯", "轨道", "格栅")
    private val MODEL_TOKENS = listOf("1plus", "2plus", "1s", "2s", "pro", "plus", "max", "ultra", "小米", "米家", "巨省电", "智米", "飞利浦", "yeelight")

    fun handleVoiceCommand(
        context: Context,
        rawQuery: String,
        matchOnly: Boolean = false,
    ): VoiceControlResult {
        val sanitized = VoicePhonetics.sanitizeIncomingQuery(rawQuery)
        if (sanitized.isBlank()) return VoiceControlResult(matched = false, ok = false)

        val (explicitPrefix, stripped) = VoicePhonetics.stripExplicitPrefix(sanitized)
        if (!MijiaStore.isMasterEnabled(context) || !MijiaStore.isBreenoDirectEnabled(context)) {
            return VoiceControlResult(matched = false, ok = false)
        }

        val devices = MijiaStore.getVisibleDevices(context)
        val scenes = MijiaStore.getManualScenes(context)
        val rawNorm = VoicePhonetics.normalizeVoiceQuery(stripped)
        if (rawNorm.isBlank() || isNegated(rawNorm)) return VoiceControlResult(matched = false, ok = false)

        if (rawNorm.contains("闪光灯") || rawNorm.contains("手电筒")) {
            return VoiceControlResult(matched = false, ok = false)
        }
        if (VoiceParamParser.isPhoneHardwareExcluded(rawNorm, explicitPrefix)) {
            return VoiceControlResult(matched = false, ok = false)
        }

        val roomNames = devices.map { it.roomName }.filter { it.isNotBlank() }.distinct()
        val (norm, _) = VoicePhonetics.canonicalizeQueryRoomsByPhonetics(rawNorm, roomNames, devices.map { it.name })

        // Resolve read-only environmental questions before scenes or writable target values.
        val environment = matchEnvironment(norm, devices)
        if (environment != DeviceMatchOutcome.None) {
            if (environment is DeviceMatchOutcome.Ambiguous) {
                val names = environment.candidates.take(4).joinToString("、") { it.roomName + it.name }
                return VoiceControlResult(true, false, "找到多个传感器：$names。请指定房间或设备名称。")
            }
            val dev = (environment as DeviceMatchOutcome.Single).device
            if (matchOnly) return VoiceControlResult(true, true, deviceName = dev.name, did = dev.did)
            return readEnvironment(context, dev, norm)
        }

        // 0. Check manual scene direct match (e.g. "执行回家场景" / "回家模式")
        matchManualScene(norm, scenes)?.let { scene ->
            if (matchOnly) {
                return VoiceControlResult(matched = true, ok = true, deviceName = scene.name)
            }
            val res = MijiaCloudClient.executeManualScene(context, scene)
            return if (res.isSuccess) {
                VoiceControlResult(matched = true, ok = true, replyText = "⚡ 已执行米家手动控制「${scene.name}」", deviceName = scene.name)
            } else {
                VoiceControlResult(matched = true, ok = false, replyText = "执行「${scene.name}」失败：${res.exceptionOrNull()?.message}", deviceName = scene.name)
            }
        }

        if (devices.isEmpty()) {
            return if (explicitPrefix) {
                VoiceControlResult(matched = true, ok = false, replyText = "米家设备列表为空，请先在米家直连应用中登录并同步设备。")
            } else {
                VoiceControlResult(matched = false, ok = false)
            }
        }

        // 1. Batch power control (e.g. "关闭全屋灯" / "打开客厅所有灯")
        val hasBatch = BATCH_MARKERS.any { norm.contains(it) }
        val actionTarget = resolveSwitchAction(norm)
        if (hasBatch && actionTarget != null && !VoiceParamParser.isStatusQuery(norm)) {
            return handleBatchPower(context, norm, devices, actionTarget, matchOnly)
        }

        // 2. Match best single device (or multi-room disambiguation)
        val isStatus = VoiceParamParser.isStatusQuery(norm)
        val paramIntentPreview = VoiceParamParser.parseParamIntent(norm, null)
        val hasAnyIntent = actionTarget != null || paramIntentPreview != null || isStatus ||
            norm.contains("模式") || norm.contains("切换") || norm.contains("反转") || explicitPrefix

        if (!hasAnyIntent) {
            return VoiceControlResult(matched = false, ok = false)
        }

        val matchResult = matchBestDevice(norm, devices, explicitPrefix, allowSensor = isStatus)
        when (matchResult) {
            is DeviceMatchOutcome.None -> {
                return if (explicitPrefix) {
                    VoiceControlResult(matched = true, ok = false, replyText = "未在米家设备列表中找到匹配的设备。")
                } else {
                    VoiceControlResult(matched = false, ok = false)
                }
            }
            is DeviceMatchOutcome.Ambiguous -> {
                val rooms = matchResult.candidates.map { it.roomName.ifBlank { "默认房间" } }.distinct().take(5).joinToString("、")
                val sampleName = matchResult.candidates.first().name
                return VoiceControlResult(
                    matched = true,
                    ok = false,
                    replyText = "匹配到多个类似设备「$sampleName」（$rooms），请指定房间和完整设备名称。",
                )
            }
            is DeviceMatchOutcome.Single -> {
                val dev = matchResult.device
                if (matchOnly) {
                    return VoiceControlResult(matched = true, ok = true, deviceName = dev.name, did = dev.did)
                }
                return executeSingleDeviceCommand(context, norm, dev, actionTarget, isStatus)
            }
        }
    }

    private fun executeSingleDeviceCommand(
        context: Context,
        norm: String,
        dev: MijiaDevice,
        switchAction: SwitchAction?,
        isStatus: Boolean,
    ): VoiceControlResult {
        if (!dev.isOnline) {
            return VoiceControlResult(true, false, "「${dev.name}」当前处于离线状态，无法响应指令。", dev.name, dev.did)
        }

        // A. Status query
        if (isStatus) {
            return executeStatusQuery(context, dev)
        }

        // Auxiliary switches must never fall through to main power, even if the device
        // does not support the requested feature.
        val spec = MiotSpecRepository.getLocalizedSpec(context, dev.specType)?.let { DeviceControls.scoped(dev, it) }
        if (switchAction?.targetOn != null && mentionsAuxiliary(norm)) {
            val aux = spec?.let { resolveAuxiliary(it, norm) }
                ?: return VoiceControlResult(true, false, "找不到唯一对应的功能开关，未执行。", dev.name, dev.did)
            if (SafetyLockManager.isDeviceProtected(context, dev)) {
                return VoiceControlResult(true, false, "该设备受安全锁保护，请在面板中操作。", dev.name, dev.did)
            }
            val result = MijiaCloudClient.setProperty(context, dev.did, aux.siid, aux.piid, switchAction.targetOn)
            return VoiceControlResult(true, result.isSuccess,
                if (result.isSuccess) "已更新「${dev.name}」的功能开关。" else "设置失败。", dev.name, dev.did)
        }

        // B. Rich parameter adjustment
        val paramIntent = VoiceParamParser.parseParamIntent(norm, dev)
        if (paramIntent != null) {
            val prop = spec?.let { VoiceParamParser.findMatchingProp(it, paramIntent.kind, paramIntent.isPercentage) }
            if (prop != null) {
                if (SafetyLockManager.isDeviceProtected(context, dev))
                    return VoiceControlResult(true, false, "该设备受安全锁保护，请在面板中操作。", dev.name, dev.did)
                if (paramIntent.turnOffInstead) return executeSinglePower(context, dev, false)
                val currentVal: Double? = if (paramIntent.relativeDirection != 0) {
                    val live = MijiaCloudClient.getProperties(
                        context,
                        listOf(MijiaCloudClient.PropQuery(dev.did, prop.siid, prop.piid)),
                        liveOnly = true,
                    )["${dev.did}.${prop.siid}.${prop.piid}"]
                    (live as? Number)?.toDouble() ?: live?.toString()?.toDoubleOrNull()
                } else {
                    null
                }
                if (paramIntent.relativeDirection != 0 && currentVal?.isFinite() != true) {
                    return VoiceControlResult(true, false, "无法读取当前参数，未执行相对调整。", dev.name, dev.did)
                }
                val targetVal = VoiceParamParser.computeTargetValue(paramIntent, prop, currentVal)
                if (!DeviceControls.validWrite(prop, targetVal)) {
                    return VoiceControlResult(true, false, "参数值无效，未执行。", dev.name, dev.did)
                }
                // Auto power-on for brightness/color-temp when currently off
                if ((paramIntent.kind == VoiceParamParser.ParamKind.BRIGHTNESS || paramIntent.kind == VoiceParamParser.ParamKind.COLOR_TEMP) &&
                    MijiaStore.getDevicePowerState(context, dev.did) == false
                ) {
                    val powered = executeSinglePower(context, dev, true)
                    if (!powered.ok) return powered
                }
                val res = MijiaCloudClient.setProperty(context, dev.did, prop.siid, prop.piid, targetVal)
                return if (res.isSuccess) {
                    val formatted = VoiceParamParser.formatValueWithUnit(paramIntent.kind, prop, targetVal)
                    TraceLogger.write("Voice", "参数调优成功: ${dev.name} ${prop.description} -> $formatted", context)
                    VoiceControlResult(true, true, "已将「${dev.name}」的${prop.description}调整为 $formatted。", dev.name, dev.did)
                } else {
                    VoiceControlResult(true, false, "调整「${dev.name}」失败：${res.exceptionOrNull()?.message}", dev.name, dev.did)
                }
            }
            return VoiceControlResult(true, false, "该设备不支持此参数。", dev.name, dev.did)
        }

        // C. Enum / Mode switching
        if (spec != null) {
            for (p in spec.writableProps()) {
                if (p.valueList.isEmpty()) continue
                val matchedEnum = p.valueList.firstOrNull { ev ->
                    val evNorm = ev.description.replace("挡", "档").lowercase(Locale.ROOT)
                    evNorm.length >= 2 && evNorm !in setOf("开启", "打开", "关闭", "关机", "开机") &&
                        norm.replace("挡", "档").contains(evNorm)
                }
                if (matchedEnum != null) {
                    if (SafetyLockManager.isDeviceProtected(context, dev))
                        return VoiceControlResult(true, false, "该设备受安全锁保护，请在面板中操作。", dev.name, dev.did)
                    val res = MijiaCloudClient.setProperty(context, dev.did, p.siid, p.piid, matchedEnum.value)
                    return if (res.isSuccess) {
                        VoiceControlResult(true, true, "已将「${dev.name}」切换为${matchedEnum.description}。", dev.name, dev.did)
                    } else {
                        VoiceControlResult(true, false, "切换「${dev.name}」模式失败：${res.exceptionOrNull()?.message}", dev.name, dev.did)
                    }
                }
            }
            // D. Zero-parameter action execution
            val matchedAction = spec.actions.firstOrNull { a ->
                a.inPiids.isEmpty() && a.description.length >= 2 && norm.contains(a.description.lowercase(Locale.ROOT))
            }
            if (matchedAction != null) {
                if (SafetyLockManager.isDeviceProtected(context, dev))
                    return VoiceControlResult(true, false, "该设备受安全锁保护，请在面板中操作。", dev.name, dev.did)
                val res = MijiaCloudClient.callAction(context, dev.did, matchedAction.siid, matchedAction.aiid)
                return if (res.isSuccess) {
                    VoiceControlResult(true, true, "已对「${dev.name}」执行「${matchedAction.description}」。", dev.name, dev.did)
                } else {
                    VoiceControlResult(true, false, "执行失败：${res.exceptionOrNull()?.message}", dev.name, dev.did)
                }
            }
        }

        // E. Standard Power ON / OFF / Toggle
        if (switchAction != null && !mentionsAuxiliary(norm)) {
            return executeSinglePower(context, dev, switchAction.targetOn)
        }

        return VoiceControlResult(true, false, "已识别设备「${dev.name}」，但未匹配到可执行的参数或动作。", dev.name, dev.did)
    }

    private val auxiliaryNames = mapOf(
        "指示灯" to "indicator-light", "提示音" to "alarm", "童锁" to "physical-controls-locked",
        "移动追踪" to "motion-tracking", "移动侦测" to "motion-detection", "静音" to "mute",
        "时间水印" to "time-watermark", "过湿保护" to "overwet-protect-on", "恒湿保护" to "constant-protect-on",
    )

    private fun mentionsAuxiliary(norm: String) = auxiliaryNames.keys.any { norm.contains(it) }

    internal fun resolveAuxiliary(spec: MijiaDeviceSpec, norm: String): MijiaPropSpec? {
        val kind = auxiliaryNames.filterKeys { norm.contains(it) }.values.singleOrNull() ?: return null
        return spec.writableProps().singleOrNull { p ->
            val type = MiotI18nCatalog.extractShortType(p.propType)
            p.format.equals("bool", true) && (type == kind ||
                (type == "on" && MiotI18nCatalog.extractShortType(p.serviceType) == kind))
        }
    }

    private fun executeSinglePower(context: Context, dev: MijiaDevice, targetOn: Boolean?): VoiceControlResult {
        if (SafetyLockManager.shouldBlockVoicePowerAction(context, dev, targetOn)) {
            return VoiceControlResult(true, false, SafetyLockManager.buildVoiceBlockedReply(dev, targetOn), dev.name, dev.did)
        }
        val res = MijiaCloudClient.controlDevicePower(context, dev, targetOn)
        return if (res.isSuccess) {
            val finalOn = res.getOrDefault(targetOn ?: true)
            val verb = if (finalOn) "开启" else "关闭"
            TraceLogger.write("Voice", "语音电源控制成功: ${dev.name} -> $verb", context)
            VoiceControlResult(true, true, "已为你${verb}「${dev.name}」。", dev.name, dev.did)
        } else {
            VoiceControlResult(true, false, "控制「${dev.name}」失败：${res.exceptionOrNull()?.message}", dev.name, dev.did)
        }
    }

    private val instruments = Regex("温湿度传感器|温度传感器|湿度传感器|温湿度计|温度计|湿度计|传感器")
    private val measure = Regex("温湿度|室温|温度|湿度|几度|电量|电池")
    private val questionWords = Regex("小布|米家|小米|智能|现在|当前|实时|此刻|目前|查询|查查|查下|查看|查|看看|看下|看|读取|获取|检测|测量|测得|测到|测出|测|读出|告诉|显示|播报|报告|问下|问|报下|报|最新|环境|一下|读数|数据|信息|情况|状态|怎么样|如何|多少|几度|摄氏度|百分之几|还有|剩余|剩下|以及|和|与|是|有|为|度|1下")
    private val indoor = Regex("家里面|房间里|屋子里|家里|屋里|室内|屋内|房间|家中|室温")
    private fun instrumentName(dev: MijiaDevice) = VoicePhonetics.normalizeVoiceQuery(dev.name)
        .removePrefix("米家").removePrefix("小米")

    internal fun matchEnvironment(q: String, devices: List<MijiaDevice>): DeviceMatchOutcome {
        if (!measure.containsMatchIn(q) && !instruments.containsMatchIn(q)) return DeviceMatchOutcome.None
        val room = devices.map { it.roomName.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && q.contains(it) }.maxByOrNull { it.length }
        if (room == null && !indoor.containsMatchIn(q) && q.contains("几度") &&
            !instruments.containsMatchIn(q) && !q.contains("温度") && !q.contains("米家")) return DeviceMatchOutcome.None
        val sensors = devices.filter { d ->
            val meta = "${d.model} ${d.specType} ${d.name}".lowercase(Locale.ROOT)
            !d.isSubSwitch && (room == null || d.roomName.trim().equals(room, true)) &&
                listOf("sensor_ht", "temperature-humidity", "thermometer", "hygrometer", "温湿度计", "温度计", "湿度计", "温湿度传感器").any(meta::contains)
        }
        val named = sensors.filter { instrumentName(it).let { n -> n.length >= 2 && q.contains(n) } }
        val explicit = named.isNotEmpty() || instruments.containsMatchIn(q)
        if (!explicit && (q.contains("电量") || q.contains("电池"))) return DeviceMatchOutcome.None
        // Leave unknown locations, weather, phone temperatures and appliance settings to Breeno.
        var rest = q
        named.forEach { rest = rest.replace(instrumentName(it), "") }
        if (room != null) rest = rest.replace(room + "里面", "").replace(room + "里", "").replace(room + "内", "").replace(room, "")
        rest = rest.replace(instruments, "").replace(indoor, "").replace(measure, "").replace(questionWords, "")
        if (rest.isNotEmpty()) return DeviceMatchOutcome.None
        val candidates = named.ifEmpty { sensors }
        return when (candidates.size) {
            0 -> DeviceMatchOutcome.None
            1 -> DeviceMatchOutcome.Single(candidates.single(), 250)
            else -> DeviceMatchOutcome.Ambiguous(candidates)
        }
    }

    internal fun requestedMetrics(q: String): Set<String> {
        val subject = q.replace(instruments, "")
        return buildSet {
            if (subject.contains("温度") || subject.contains("室温") || subject.contains("几度") || subject.contains("温湿度")) add("temperature")
            if (subject.contains("湿度")) add("relative-humidity")
            if (subject.contains("电量") || subject.contains("电池")) add("battery-level")
            if (isEmpty()) {
                if (q.contains("温湿度") || !(q.contains("湿度计") || q.contains("湿度传感器"))) add("temperature")
                if (!q.contains("温度计") && !q.contains("温度传感器")) add("relative-humidity")
            }
        }
    }

    private fun readEnvironment(ctx: Context, dev: MijiaDevice, q: String): VoiceControlResult {
        val labels = mapOf("temperature" to "温度", "relative-humidity" to "相对湿度", "battery-level" to "电量")
        val wanted = requestedMetrics(q)
        val props = MiotSpecRepository.getLocalizedSpec(ctx, dev.specType)?.let { DeviceControls.scoped(dev, it) }
            ?.readableProps().orEmpty().filter { MiotI18nCatalog.extractShortType(it.propType) in wanted }
        val values = MijiaCloudClient.getProperties(ctx, props.map {
            MijiaCloudClient.PropQuery(dev.did, it.siid, it.piid)
        }, withSensorFallback = true)
        var count = 0
        val result = wanted.joinToString("，") { metric ->
            val value = props.filter { MiotI18nCatalog.extractShortType(it.propType) == metric }
                .firstNotNullOfOrNull { p -> values["${dev.did}.${p.siid}.${p.piid}"]?.toString()?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && if (metric == "temperature") it in -100.0..100.0 else it in 0.0..100.0 } }
            val label = labels.getValue(metric)
            if (value == null) "${label}暂无读数" else {
                count++
                label + value.toString().removeSuffix(".0") + if (metric == "temperature") "摄氏度" else "%"
            }
        }
        val source = if (dev.isOnline) "上报" else "离线，最近上报"
        return VoiceControlResult(true, count > 0, "${dev.roomName}「${dev.name}」$source：$result。", dev.name, dev.did)
    }

    private fun executeStatusQuery(context: Context, dev: MijiaDevice): VoiceControlResult {
        MijiaCloudClient.syncPowerStates(context, listOf(dev))
        val spec = MiotSpecRepository.getLocalizedSpec(context, dev.specType)?.let { DeviceControls.scoped(dev, it) }
        val lines = mutableListOf<String>()
        MijiaStore.getDevicePowerState(context, dev.did)?.takeIf { spec?.hasPower(dev.subSwitchSiid) == true }?.let { on ->
            lines.add("电源：${if (on) "已开启" else "已关闭"}")
        }
        if (spec != null) {
            val powerProp = spec.findPowerProp(dev.subSwitchSiid)
            val priorityOrder = listOf("temperature", "relative-humidity", "target-humidity", "fan-level", "mode", "target-temperature", "brightness", "battery-level")
            val readable = spec.readableProps()
                .filter { p ->
                    !RichTunerBuilder.isNoiseProperty(p) &&
                        !(powerProp != null && p.siid == powerProp.siid && p.piid == powerProp.piid)
                }
                .sortedBy { p ->
                    val st = com.mijiadirect.coui.core.spec.MiotI18nCatalog.extractShortType(p.propType)
                    priorityOrder.indexOf(st).takeIf { it >= 0 } ?: 100
                }
                .take(12)
            val vals = MijiaCloudClient.readPanel(context, dev, spec)
            for (p in readable) {
                val v = vals["${dev.did}.${p.siid}.${p.piid}"] ?: continue
                val formatted = when {
                    p.valueList.isNotEmpty() -> {
                        val iv = (v as? Number)?.toInt()
                        p.valueList.firstOrNull { it.value == iv }?.description ?: v.toString()
                    }
                    v is Boolean -> if (v) "开启" else "关闭"
                    p.unit.equals("celsius", true) -> "${v}°C"
                    p.unit.equals("percentage", true) -> "${v}%"
                    else -> v.toString()
                }
                lines.add("${p.description}：$formatted")
                if (lines.size >= 5) break
            }
        }
        if (lines.isEmpty() && RichTunerBuilder.isSensorOnlyDevice(dev, spec))
            return VoiceControlResult(true, false, "「${dev.name}」暂无可用读数。", dev.name, dev.did)
        val body = if (lines.isEmpty()) "在线就绪" else lines.joinToString("，")
        return VoiceControlResult(true, true, "「${dev.name}」当前状态：$body。", dev.name, dev.did)
    }

    internal fun isUnqualifiedBatch(norm: String): Boolean {
        val tokens = ON_MARKERS + OFF_MARKERS + TOGGLE_MARKERS + BATCH_MARKERS +
            SPECIFIC_CATEGORIES + listOf("照明", "灯光", "灯", "设备", "电器", "开", "关")
        return tokens.sortedByDescending { it.length }.fold(norm) { text, token -> text.replace(token, "") }.isBlank()
    }

    private fun handleBatchPower(
        context: Context,
        norm: String,
        devices: List<MijiaDevice>,
        action: SwitchAction,
        matchOnly: Boolean,
    ): VoiceControlResult {
        val rooms = devices.map { it.roomName }.filter { it.isNotBlank() }.distinct()
        val matchedRoom = rooms.sortedByDescending { it.length }.firstOrNull { norm.contains(it.lowercase(Locale.ROOT)) }
        val isWholeHouse = matchedRoom == null
        if (isWholeHouse && !isUnqualifiedBatch(norm)) {
            return VoiceControlResult(true, false, "未确认批量控制范围，请指定房间或全屋。")
        }
        if (mentionsAuxiliary(norm)) return VoiceControlResult(true, false, "请逐台设置功能开关。")
        val wantLight = norm.contains("灯") || norm.contains("照明")
        val wantCat = SPECIFIC_CATEGORIES.firstOrNull { norm.contains(it) }

        if (wantCat == null && !wantLight && !norm.contains("设备") && !norm.contains("电器")) {
            return VoiceControlResult(false, false)
        }
        val candidates = devices.filter { dev ->
            if (RichTunerBuilder.isSensorOnlyDevice(dev)) return@filter false
            if (!isWholeHouse && !dev.roomName.equals(matchedRoom, ignoreCase = true)) return@filter false
            when {
                wantCat != null -> dev.name.contains(wantCat, true) || matchesCategoryMeta(dev, wantCat)
                wantLight -> isLightingDevice(dev)
                else -> true
            }
        }.distinctBy { it.did }

        if (candidates.isEmpty()) {
            return VoiceControlResult(matched = false, ok = false)
        }
        if (matchOnly) {
            return VoiceControlResult(matched = true, ok = true, deviceName = "${candidates.size}台设备")
        }

        val (allowed, skippedSafe) = SafetyLockManager.filterBatchVoiceTargets(context, candidates, action.targetOn)
        val onlineTargets = allowed.filter { it.isOnline }
        if (onlineTargets.isEmpty()) {
            val extra = if (skippedSafe > 0) "（已跳过 $skippedSafe 台安全锁保护设备）" else ""
            return VoiceControlResult(true, false, "没有可执行的在线目标设备$extra。")
        }

        val latch = CountDownLatch(onlineTargets.size)
        val successCount = AtomicInteger(0)
        val names = java.util.Collections.synchronizedList(mutableListOf<String>())
        for (dev in onlineTargets) {
            batchPool.execute {
                try {
                    if (MijiaCloudClient.controlDevicePower(context, dev, action.targetOn).isSuccess) {
                        successCount.incrementAndGet()
                        names.add(dev.name)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(7500L, TimeUnit.MILLISECONDS)

        val verb = when (action.targetOn) {
            true -> "开启"
            false -> "关闭"
            null -> "切换"
        }
        val preview = synchronized(names) { names.take(6).joinToString("、") + if (names.size > 6) " 等" else "" }
        val skipNote = if (skippedSafe > 0) "（已自动跳过 $skippedSafe 台安全锁保护设备）" else ""
        return VoiceControlResult(
            matched = true,
            ok = successCount.get() > 0,
            replyText = "已批量${verb} ${successCount.get()}/${onlineTargets.size} 台设备：$preview$skipNote。",
            deviceName = "${successCount.get()}台设备",
        )
    }

    data class SwitchAction(val targetOn: Boolean?)

    private fun isNegated(norm: String) = listOf("不要", "别开", "别关", "别打", "别调", "别设", "别把", "不想", "不调", "不准", "不用", "禁止", "不许", "取消").any { norm.contains(it) }

    fun resolveSwitchAction(norm: String): SwitchAction? {
        if (isNegated(norm) || norm.contains("模式") || norm.contains("切换到") || norm.contains("切换为")) return null
        if (TOGGLE_MARKERS.any { norm.contains(it) }) return SwitchAction(null)
        val clean = norm.replace("开关", "")
        var lastOn = -1
        for (m in ON_MARKERS) lastOn = maxOf(lastOn, clean.lastIndexOf(m))
        if (lastOn < 0 && (clean.startsWith("开") || clean.contains("开灯"))) lastOn = clean.indexOf('开')

        var lastOff = -1
        for (m in OFF_MARKERS) lastOff = maxOf(lastOff, clean.lastIndexOf(m))
        if (lastOff < 0 && (clean.startsWith("关") || clean.contains("关灯"))) lastOff = clean.indexOf('关')

        return when {
            lastOn < 0 && lastOff < 0 -> null
            lastOn >= lastOff -> SwitchAction(true)
            else -> SwitchAction(false)
        }
    }

    sealed interface DeviceMatchOutcome {
        data object None : DeviceMatchOutcome
        data class Single(val device: MijiaDevice, val score: Int) : DeviceMatchOutcome
        data class Ambiguous(val candidates: List<MijiaDevice>) : DeviceMatchOutcome
    }

    fun matchBestDevice(
        normQuery: String,
        devices: List<MijiaDevice>,
        explicitPrefix: Boolean,
        allowSensor: Boolean,
    ): DeviceMatchOutcome {
        val threshold = if (explicitPrefix) 60 else 100
        val rooms = devices.map { it.roomName.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
        val explicitRoom = rooms.sortedByDescending { it.length }.firstOrNull { normQuery.contains(it) }
        val categoryHint = SPECIFIC_CATEGORIES.firstOrNull { normQuery.contains(it) }
        val scored = devices.mapNotNull { dev ->
            if (categoryHint != null && !dev.name.contains(categoryHint) && !matchesCategoryMeta(dev, categoryHint) &&
                !normQuery.contains(dev.name)) return@mapNotNull null
            if (explicitRoom != null && !dev.roomName.trim().equals(explicitRoom, true)) return@mapNotNull null
            if (!allowSensor && RichTunerBuilder.isSensorOnlyDevice(dev)) return@mapNotNull null
            val sc = computeDeviceMatchScore(normQuery, dev, explicitRoom, explicitPrefix)
            if (sc >= threshold) dev to sc else null
        }.sortedByDescending { it.second }

        if (scored.isEmpty()) return DeviceMatchOutcome.None
        val topScore = scored.first().second
        val topTies = scored.takeWhile { it.second == topScore }.map { it.first }
        if (topTies.size > 1) return DeviceMatchOutcome.Ambiguous(topTies)
        return DeviceMatchOutcome.Single(topTies.first(), topScore)
    }

    fun computeDeviceMatchScore(
        normQuery: String,
        dev: MijiaDevice,
        explicitRoom: String?,
        explicitPrefix: Boolean,
    ): Int {
        val nameLower = VoicePhonetics.canonicalizeVoiceHomophones(dev.name.trim().lowercase(Locale.ROOT))
        val roomLower = dev.roomName.trim().lowercase(Locale.ROOT)
        val strippedName = if (roomLower.isNotBlank() && nameLower.startsWith(roomLower) && nameLower.length > roomLower.length) {
            nameLower.removePrefix(roomLower)
        } else {
            nameLower
        }

        var score = 0
        val exactFull = nameLower.length >= 2 && normQuery.contains(nameLower)
        val exactStripped = strippedName.length >= 2 && normQuery.contains(strippedName)

        when {
            exactFull -> score = 240 + minOf(nameLower.length, 10) * 6
            exactStripped -> score = 230 + minOf(strippedName.length, 10) * 6
            else -> {
                // Phonetic exact match on stripped name
                if (strippedName.length >= 2 && normQuery.length >= strippedName.length) {
                    for (i in 0..normQuery.length - strippedName.length) {
                        val sub = normQuery.substring(i, i + strippedName.length)
                        if (VoicePhonetics.phoneticDeviceNameEquals(sub, strippedName)) {
                            val roomMatched = explicitRoom != null && explicitRoom == roomLower
                            score = if (roomMatched) {
                                215 + minOf(strippedName.length, 8) * 4
                            } else if (strippedName.length >= 3 && sub.indices.any { sub[it] == strippedName[it] }) {
                                195 + minOf(strippedName.length, 8) * 4
                            } else {
                                score
                            }
                            break
                        }
                    }
                }
                // Category match
                if (score == 0) {
                    val catHit = SPECIFIC_CATEGORIES.firstOrNull { cat ->
                        normQuery.contains(cat) && (nameLower.contains(cat) || matchesCategoryMeta(dev, cat))
                    }
                    if (catHit != null) {
                        score = 105 + minOf(catHit.length, 5) * 4
                    } else if (normQuery.contains("灯") && isLightingDevice(dev)) {
                        score = 100
                    }
                }
                // Explicit-prefix char overlap fuzzy fallback
                if (explicitPrefix && nameLower.length >= 2) {
                    val matchedChars = nameLower.count { it in normQuery }
                    if (matchedChars >= 2 && matchedChars * 2 >= nameLower.length) {
                        score = maxOf(score, 65 + matchedChars * 5)
                    }
                }
            }
        }

        if (score <= 0) return 0

        // Room modifiers
        if (roomLower.isNotBlank()) {
            when {
                normQuery.contains(roomLower) -> {
                    score += 85
                    if (exactStripped) score += 35
                }
                explicitRoom != null && explicitRoom != roomLower -> score -= 95
                normQuery.contains("卧室") && roomLower.contains("卧") -> score += 18
                normQuery.contains("客厅") && roomLower.contains("厅") -> score += 18
                (normQuery.contains("卫生间") || normQuery.contains("洗手间") || normQuery.contains("厕所")) &&
                    (roomLower.contains("卫") || roomLower.contains("浴") || roomLower.contains("厕")) -> score += 22
            }
        }

        // Model / brand tokens
        val modelLower = dev.model.lowercase(Locale.ROOT)
        for (tok in MODEL_TOKENS) {
            if (normQuery.contains(tok) && (nameLower.contains(tok) || modelLower.contains(tok))) {
                score += if (tok.length >= 3) 28 else 18
            }
        }

        // Multi-gang directional guards
        val posTokens = listOf("左", "右", "中间", "中键")
        for (p in posTokens) {
            val qHas = normQuery.contains(p)
            val dHas = nameLower.contains(p)
            if (qHas && dHas) score += 35 else if (qHas && !dHas && dev.isSubSwitch) score -= 30
        }

        // Online preference
        score += if (dev.isOnline) 30 else -35
        return score
    }

    private fun matchManualScene(normQuery: String, scenes: List<ManualScene>): ManualScene? {
        if (scenes.isEmpty()) return null
        val hasSceneHint = normQuery.contains("场景") || normQuery.contains("手动") ||
            SCENE_VERBS.any { normQuery.startsWith(it) }
        return scenes.firstOrNull { scene ->
            val sn = VoicePhonetics.normalizeVoiceQuery(scene.name)
            sn.length >= 2 && (normQuery == sn || (hasSceneHint && normQuery.contains(sn)))
        }
    }

    private fun isLightingDevice(dev: MijiaDevice): Boolean {
        val meta = "${dev.name} ${dev.category} ${dev.model} ${dev.specType}".lowercase(Locale.ROOT)
        return meta.contains("light") || meta.contains("lamp") || LIGHTING_KEYWORDS.any { meta.contains(it) }
    }

    private fun matchesCategoryMeta(dev: MijiaDevice, cat: String): Boolean {
        val meta = "${dev.category} ${dev.model} ${dev.specType}".lowercase(Locale.ROOT)
        return when (cat) {
            "空调" -> meta.contains("air-condition") || meta.contains("aircondition")
            "窗帘", "纱帘" -> meta.contains("curtain")
            "浴霸" -> meta.contains("bath-heater") || meta.contains("bhf")
            "风扇", "循环扇", "排气扇" -> meta.contains("fan")
            "加湿器" -> meta.contains("humidifier") && !meta.contains("dehumidifier")
            "除湿机" -> meta.contains("dehumidifier")
            "净化器" -> meta.contains("purifier") || meta.contains("airp")
            "新风机" -> meta.contains("air-fresh")
            "扫地机", "扫地机器人" -> meta.contains("vacuum")
            "电视" -> meta.contains("television") || meta.contains(".tv.")
            "音箱" -> meta.contains("speaker")
            "插座", "排插" -> meta.contains("outlet") || meta.contains("plug")
            "门锁" -> meta.contains("lock")
            "摄像机" -> meta.contains("camera")
            "温湿度计", "温度计", "湿度计" -> meta.contains("sensor_ht") || meta.contains("temperature-humidity") || meta.contains("thermometer")
            "传感器" -> meta.contains("sensor")
            "中枢网关", "网关" -> meta.contains("gateway") || meta.contains("hub")
            else -> false
        }
    }
}
