package com.mijiadirect.coui.engine.homeauto

import android.content.Context
import android.content.Intent
import com.mijiadirect.coui.core.model.HomeAutoConfig
import com.mijiadirect.coui.core.model.HomeAutoRuntime
import com.mijiadirect.coui.core.model.HomeRuleEvalState
import com.mijiadirect.coui.core.model.HomeTimeRule
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.ipc.ProviderContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object HomeAutomationEngine {
    private const val MAX_LOGS = 12
    private const val MIN_WAKE_MS = 5_000L
    private const val MAX_WAKE_MS = 12 * 3600_000L

    data class EnvSnapshot(
        val wifiConnected: Boolean = false,
        val ssid: String = "",
        val bssid: String = "",
        val hasLocation: Boolean = false,
        val lat: Double = 0.0,
        val lon: Double = 0.0,
        val fromSysUi: Boolean = false,
    )

    data class EvalSummary(
        val atHome: Boolean,
        val masterEnabled: Boolean,
        val geofenceEnabled: Boolean,
        val hasTimeRules: Boolean,
        val pendingLeaveActive: Boolean,
        val nextWakeDelayMs: Long,
    )

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    fun isMinuteInWindow(nowMin: Int, startMin: Int, endMin: Int): Boolean {
        if (startMin == endMin) return true // 24-hour window
        return if (startMin < endMin) {
            nowMin in startMin until endMin
        } else {
            // Cross-midnight window (e.g. 19:00..05:00)
            nowMin >= startMin || nowMin < endMin
        }
    }

    fun evaluate(
        context: Context,
        reason: String,
        env: EnvSnapshot,
        nowMs: Long = System.currentTimeMillis(),
    ): EvalSummary {
        val cfg = MijiaStore.getHomeAutoConfig(context)
        var rt = MijiaStore.getHomeAutoRuntime(context)
        val logs = rt.logs.toMutableList()
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

        fun appendLog(entry: String) {
            logs.add(0, "${fmt.format(Date(nowMs))} $entry")
            while (logs.size > MAX_LOGS) logs.removeAt(logs.lastIndex)
            TraceLogger.write("HomeAuto", entry, context)
        }

        // Update observed environment
        val effectiveWifi = if (env.fromSysUi) env.wifiConnected else rt.wifiConnected
        val effectiveSsid = if (env.fromSysUi) env.ssid.trim('"') else rt.lastSsid
        val effectiveBssid = if (env.fromSysUi) env.bssid.lowercase(Locale.ROOT) else rt.lastBssid
        val effectiveHasLoc = if (env.hasLocation) true else rt.hasLocation
        val effectiveLat = if (env.hasLocation) env.lat else rt.lastLat
        val effectiveLon = if (env.hasLocation) env.lon else rt.lastLon

        var distM = rt.lastHomeDistM
        val wifiMatched = effectiveWifi && (
            cfg.homeSsids.any { it.isNotBlank() && it.equals(effectiveSsid, ignoreCase = true) } ||
                cfg.homeBssids.any { it.isNotBlank() && it.equals(effectiveBssid, ignoreCase = true) }
            )
        var geoMatched = false
        if (cfg.geofenceEnabled && effectiveHasLoc && (cfg.homeLat != 0.0 || cfg.homeLon != 0.0)) {
            val d = haversineMeters(effectiveLat, effectiveLon, cfg.homeLat, cfg.homeLon)
            distM = d.roundToInt()
            geoMatched = d <= cfg.homeRadiusM.coerceAtLeast(80)
        }

        val rawAtHome = wifiMatched || geoMatched
        val matchSource = when {
            wifiMatched -> "wifi"
            geoMatched -> "geofence"
            else -> "none"
        }

        val prevAtHome = rt.atHome
        var newAtHome = prevAtHome
        var pendingLeaveSince = rt.pendingLeaveSinceMs
        val leaveDelayMs = cfg.leaveDelayMin.coerceAtLeast(0) * 60_000L

        if (rawAtHome) {
            newAtHome = true
            pendingLeaveSince = 0L
        } else if (prevAtHome) {
            if (leaveDelayMs <= 0L) {
                newAtHome = false
                pendingLeaveSince = 0L
            } else if (pendingLeaveSince <= 0L) {
                pendingLeaveSince = nowMs
                appendLog("检测到离开居家环境，启动 ${cfg.leaveDelayMin} 分钟离家防抖")
            } else if (nowMs - pendingLeaveSince >= leaveDelayMs) {
                newAtHome = false
                pendingLeaveSince = 0L
            }
        } else {
            newAtHome = false
            pendingLeaveSince = 0L
        }

        val ruleStates = rt.ruleStates.toMutableMap()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        if (cfg.enabled) {
            val transitionedToHome = !prevAtHome && newAtHome
            val transitionedToAway = prevAtHome && !newAtHome

            if (transitionedToHome) {
                appendLog("状态切换：已到家（来源：$matchSource）")
                cfg.arriveScene?.let { scene ->
                    val r = MijiaCloudClient.executeManualScene(context, scene)
                    appendLog("到家场景「${scene.name}」${if (r.isSuccess) "已执行" else "失败:${r.exceptionOrNull()?.message}"}")
                }
                cfg.arriveAutoSwitches.filter { it.enabled }.forEach { sw ->
                    val r = MijiaCloudClient.setAutomationEnabled(
                        context, sw.sceneId, sw.usId, sw.apiKind, sw.homeId, sw.ownerUid, sw.targetEnable,
                    )
                    appendLog("到家自动化「${sw.name}」->${if (sw.targetEnable) "开" else "关"} ${if (r.isSuccess) "成功" else "失败"}")
                }
            } else if (transitionedToAway) {
                appendLog("状态切换：已离家")
                cfg.leaveScene?.let { scene ->
                    val r = MijiaCloudClient.executeManualScene(context, scene)
                    appendLog("离家场景「${scene.name}」${if (r.isSuccess) "已执行" else "失败:${r.exceptionOrNull()?.message}"}")
                }
                cfg.leaveAutoSwitches.filter { it.enabled }.forEach { sw ->
                    val r = MijiaCloudClient.setAutomationEnabled(
                        context, sw.sceneId, sw.usId, sw.apiKind, sw.homeId, sw.ownerUid, sw.targetEnable,
                    )
                    appendLog("离家自动化「${sw.name}」->${if (sw.targetEnable) "开" else "关"} ${if (r.isSuccess) "成功" else "失败"}")
                }
            }

            // Evaluate time-window device rules
            for (rule in cfg.rules.filter { it.enabled }) {
                val prev = ruleStates[rule.id] ?: HomeRuleEvalState()
                val inWindow = isMinuteInWindow(nowMin, rule.startMin, rule.endMin)
                val presenceOk = if (rule.requireAtHome) newAtHome else !newAtHome
                val satisfied = inWindow && presenceOk

                val dev = MijiaStore.findDevice(context, rule.did)
                if (dev != null) {
                    if (satisfied && !prev.satisfied && rule.autoOn) {
                        val r = MijiaCloudClient.controlDevicePower(context, dev, true)
                        appendLog("时段规则开启「${dev.name}」${if (r.isSuccess) "成功" else "失败"}")
                    } else if (!inWindow && prev.inWindow && rule.offAtEnd) {
                        val r = MijiaCloudClient.controlDevicePower(context, dev, false)
                        appendLog("时段结束关闭「${dev.name}」${if (r.isSuccess) "成功" else "失败"}")
                    } else if (inWindow && prev.satisfied && !satisfied && rule.offOnLeave) {
                        val r = MijiaCloudClient.controlDevicePower(context, dev, false)
                        appendLog("位置变更关闭「${dev.name}」${if (r.isSuccess) "成功" else "失败"}")
                    }
                }
                ruleStates[rule.id] = HomeRuleEvalState(satisfied = satisfied, inWindow = inWindow, updatedAtMs = nowMs)
            }
        } else if (reason == "manual_user_eval") {
            appendLog("手动检测完成（联动总开关未开启，当前=${if (newAtHome) "在家" else "离家"}）")
        }

        rt = rt.copy(
            wifiConnected = effectiveWifi,
            lastSsid = effectiveSsid,
            lastBssid = effectiveBssid,
            lastSysUiEnvTsMs = if (env.fromSysUi) nowMs else rt.lastSysUiEnvTsMs,
            hasLocation = effectiveHasLoc,
            lastLat = effectiveLat,
            lastLon = effectiveLon,
            lastLocTsMs = if (env.hasLocation) nowMs else rt.lastLocTsMs,
            lastHomeDistM = distM,
            rawAtHome = rawAtHome,
            matchSource = matchSource,
            atHome = newAtHome,
            pendingLeaveSinceMs = pendingLeaveSince,
            ruleStates = ruleStates,
            logs = logs,
        )
        MijiaStore.saveHomeAutoRuntime(context, rt)

        val nextWake = computeNextWakeDelayMs(cfg, rt, nowMs)
        return EvalSummary(
            atHome = newAtHome,
            masterEnabled = cfg.enabled,
            geofenceEnabled = cfg.geofenceEnabled,
            hasTimeRules = cfg.rules.any { it.enabled },
            pendingLeaveActive = pendingLeaveSince > 0L,
            nextWakeDelayMs = nextWake,
        )
    }

    fun computeNextWakeDelayMs(cfg: HomeAutoConfig, rt: HomeAutoRuntime, nowMs: Long): Long {
        if (!cfg.enabled) return 0L
        var best = Long.MAX_VALUE
        if (rt.pendingLeaveSinceMs > 0L) {
            val rem = rt.pendingLeaveSinceMs + cfg.leaveDelayMin * 60_000L - nowMs
            best = minOf(best, rem.coerceAtLeast(MIN_WAKE_MS))
        }
        val activeRules = cfg.rules.filter { it.enabled }
        if (activeRules.isNotEmpty()) {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val nowSec = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
            for (r in activeRules) {
                if (r.startMin == r.endMin) continue // Always active, no time boundary.
                for (boundaryMin in listOf(r.startMin, r.endMin)) {
                    var deltaSec = boundaryMin * 60 - nowSec
                    if (deltaSec <= 0) deltaSec += 86_400
                    best = minOf(best, deltaSec * 1000L)
                }
            }
        }
        return if (best == Long.MAX_VALUE) 0L else best.coerceIn(MIN_WAKE_MS, MAX_WAKE_MS)
    }

    fun requestSysUiEvaluation(context: Context, reason: String = "app_config_update") {
        val intent = Intent(ProviderContract.ACTION_EVAL_HOME_AUTOMATION).apply {
            setPackage("com.android.systemui")
            putExtra("reason", reason)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching { context.sendBroadcast(intent) }
    }

    fun formatMinutes(min: Int): String = "%02d:%02d".format((min / 60) % 24, min % 60)
}
