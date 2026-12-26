package com.mijiadirect.coui.ipc

import com.mijiadirect.coui.core.spec.DeviceControls
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.DeviceIconRepository
import com.mijiadirect.coui.core.spec.MiotSpecRepository
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.countdown.CountdownManager
import com.mijiadirect.coui.engine.diag.DiagExporter
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.engine.homeauto.HomeAutomationEngine
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.engine.voice.VoiceCommandEngine
import com.mijiadirect.coui.tile.TileSlotManager
import kotlinx.serialization.encodeToString
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MijiaDirectProvider : ContentProvider() {

    companion object {
        private val threadGen = AtomicInteger(1)
        val bgExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
            1,
            2,
            20L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "MijiaProviderPool-${threadGen.getAndIncrement()}").apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }

        @Volatile
        private var pendingOverlayToken: String = ""

        @Volatile
        private var pendingOverlayTokenUntilMs: Long = 0L

        @Volatile
        private var pendingDeviceSpaceToken: String = ""

        @Volatile
        private var pendingDeviceSpaceTokenUntilMs: Long = 0L

        fun issueOpenOverlayToken(): String {
            val tok = UUID.randomUUID().toString()
            pendingOverlayToken = tok
            pendingOverlayTokenUntilMs = SystemClock.elapsedRealtime() + 6_000L
            return tok
        }

        fun consumeOpenOverlayToken(token: String?): Boolean {
            if (token.isNullOrBlank()) return false
            val ok = token == pendingOverlayToken && SystemClock.elapsedRealtime() <= pendingOverlayTokenUntilMs
            if (ok) pendingOverlayToken = ""
            return ok
        }

        fun issueOpenDeviceSpaceToken(): String {
            val tok = UUID.randomUUID().toString()
            pendingDeviceSpaceToken = tok
            pendingDeviceSpaceTokenUntilMs = SystemClock.elapsedRealtime() + 8_000L
            return tok
        }

        fun consumeOpenDeviceSpaceToken(token: String?): Boolean {
            if (token.isNullOrBlank()) return false
            val ok = token == pendingDeviceSpaceToken && SystemClock.elapsedRealtime() <= pendingDeviceSpaceTokenUntilMs
            if (ok) pendingDeviceSpaceToken = ""
            return ok
        }
    }

    override fun onCreate(): Boolean {
        val ctx = context?.applicationContext ?: context
        TraceLogger.setContext(ctx)
        CountdownManager.restorePersistedCountdowns(ctx)
        return true
    }

    private fun isCallerAuthorized(ctx: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == 0 || uid == Process.SYSTEM_UID) return true
        val pkg = callingPackage
        if (pkg != null && pkg in ProviderContract.TRUSTED_PACKAGES) return true
        val uidPkgs = runCatching { ctx.packageManager.getPackagesForUid(uid) }.getOrNull()
        return uidPkgs?.any { it in ProviderContract.TRUSTED_PACKAGES } == true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context?.applicationContext ?: return Bundle().apply {
            putBoolean("ok", false)
            putString("message", "Provider context unavailable")
        }
        if (!isCallerAuthorized(ctx)) {
            TraceLogger.write("Security", "Blocked unauthorized provider call: method=$method uid=${Binder.getCallingUid()} pkg=$callingPackage", ctx)
            return Bundle().apply {
                putBoolean("ok", false)
                putString("error", "PERMISSION_DENIED")
                putString("message", "未授权的调用方")
            }
        }

        return when (method) {
            ProviderContract.METHOD_TOGGLE_DEVICE -> handleToggleDevice(ctx, arg, extras)
            ProviderContract.METHOD_TOGGLE_POLARITY_INVERT -> handleTogglePolarity(ctx, arg, extras)
            ProviderContract.METHOD_MANAGE_HIDDEN_TUNER_SWITCHES -> handleManageHiddenSwitches(ctx, arg, extras)
            ProviderContract.METHOD_CONSUME_OPEN_OVERLAY_TOKEN -> Bundle().apply {
                putBoolean("ok", consumeOpenOverlayToken(arg ?: extras?.getString("token")))
            }
            ProviderContract.METHOD_CONSUME_OPEN_DEVICESPACE_TOKEN -> Bundle().apply {
                putBoolean("ok", consumeOpenDeviceSpaceToken(arg ?: extras?.getString("token")))
            }
            ProviderContract.METHOD_CONSUME_PENDING_MIJIA_OPEN -> handleConsumePendingMijiaOpen(arg)
            ProviderContract.METHOD_REGISTER_CAMERA_BRIDGE -> handleRegisterCameraBridge(extras)
            ProviderContract.METHOD_REGISTER_CAMERA_SUB_BINDER -> handleRegisterCameraSubBinder(arg, extras)
            ProviderContract.METHOD_GET_CAMERA_BRIDGE -> handleGetCameraBridge()
            ProviderContract.METHOD_ENSURE_CAMERA_BRIDGE -> handleEnsureCameraBridge(ctx, arg)
            ProviderContract.METHOD_IS_CAMERA_DID -> handleIsCameraDid(ctx, arg ?: extras?.getString("did"))
            ProviderContract.METHOD_SYNC_MANUAL_SCENES -> handleSyncManualScenes(ctx)
            ProviderContract.METHOD_GET_UNBOUND_TILE_CLASSES -> Bundle().apply {
                putBoolean("ok", true)
                putStringArrayList("classes", ArrayList(TileSlotManager.collectUnboundTileClassNames(ctx)))
            }
            ProviderContract.METHOD_SAVE_DEVICESPACE_ORDER -> handleSaveDeviceSpaceOrder(ctx, arg, extras)
            ProviderContract.METHOD_SYSUI_EVAL_HOME_AUTOMATION -> handleEvalHomeAuto(ctx, arg, extras)
            ProviderContract.METHOD_GET_SYSUI_HOME_ENV -> handleGetHomeEnv(ctx)
            ProviderContract.METHOD_SYSUI_EVAL_PERSISTED_COUNTDOWNS -> Bundle().apply {
                putBoolean("ok", true)
                putLong("nextDeadlineMs", CountdownManager.evalDuePersistedCountdowns(ctx))
            }
            ProviderContract.METHOD_GET_FAVORITE_DEVICES -> handleGetFavoriteDevices(ctx)
            ProviderContract.METHOD_MIJIA_VOICE -> handleVoice(ctx, arg, extras)
            ProviderContract.METHOD_SYNC_DEVICES -> handleSyncDevices(ctx)
            ProviderContract.METHOD_SET_DEVICE_PROP -> handleSetDeviceProp(ctx, extras)
            ProviderContract.METHOD_GET_DEVICE_TUNER -> handleGetDeviceTuner(ctx, arg, extras, includeMeta = false)
            ProviderContract.METHOD_GET_DEVICESPACE_TUNER -> handleGetDeviceTuner(ctx, arg, extras, includeMeta = true)
            ProviderContract.METHOD_GET_DEVICE_HISTORY -> handleGetDeviceHistory(ctx, arg, extras)
            ProviderContract.METHOD_SET_DEVICESPACE_PROP -> handleSetDeviceSpaceProp(ctx, extras)
            ProviderContract.METHOD_CALL_DEVICESPACE_ACTION -> handleCallDeviceSpaceAction(ctx, extras)
            ProviderContract.METHOD_SYSUI_CHECK_FUSE -> handleSysUiCheckFuse(ctx)
            ProviderContract.METHOD_GET_DEVICESPACE_SNAPSHOT -> handleGetDeviceSpaceSnapshot(ctx, extras)
            ProviderContract.METHOD_GET_DEVICE_ICON -> handleGetDeviceIcon(ctx, arg, extras)
            ProviderContract.METHOD_REFRESH_POWER_STATES -> handleRefreshPowerStates(ctx, extras)
            ProviderContract.METHOD_LOG, ProviderContract.METHOD_APPEND_HOOK_LOG -> handleAppendLog(ctx, arg, extras)
            else -> Bundle().apply {
                putBoolean("ok", false)
                putString("error", "UNKNOWN_METHOD")
                putString("message", "未知方法: $method")
            }
        }
    }

    private fun handleToggleDevice(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val did = extras?.getString("did")?.ifBlank { null } ?: arg.orEmpty()
        val dev = MijiaStore.findDevice(ctx, did)
            ?: return Bundle().apply {
                putBoolean("ok", false)
                putString("did", did)
                putString("message", "未找到设备")
            }
        val hasTarget = extras != null && extras.containsKey("targetOn")
        val targetOn: Boolean? = if (hasTarget) extras.getBoolean("targetOn") else null
        if (SafetyLockManager.isDeviceProtected(ctx, dev)) {
            SafetyLockManager.triggerShortcutConfirmUi(ctx, dev.did, targetOn)
            return Bundle().apply {
                putBoolean("ok", false)
                putBoolean("safetyLocked", true)
                putString("did", dev.did)
                putString("deviceName", dev.name)
                putString("message", "「${dev.name}」已开启安全锁保护，请在确认弹窗中操作")
            }
        }

        val res = MijiaCloudClient.controlDevicePower(ctx, dev, targetOn)
        notifyDataChanged(ctx)
        return Bundle().apply {
            putString("did", dev.did)
            putString("deviceName", dev.name)
            if (res.isSuccess) {
                val newOn = res.getOrDefault(targetOn ?: true)
                putBoolean("ok", true)
                putBoolean("newOn", newOn)
                putString("message", "${dev.name} ${if (newOn) "已开启" else "已关闭"}")
            } else {
                putBoolean("ok", false)
                putString("message", res.exceptionOrNull()?.message ?: "控制失败")
            }
        }
    }

    private fun handleTogglePolarity(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val did = extras?.getString("did")?.ifBlank { null } ?: arg.orEmpty()
        val dev = MijiaStore.findDevice(ctx, did)
        if (dev == null || !RichTunerBuilder.hasCachedPower(ctx, dev)) return invalidControl()
        val inverted = MijiaStore.togglePolarityInverted(ctx, did)
        val cur = MijiaStore.getDevicePowerState(ctx, did)
        notifyDataChanged(ctx)
        return Bundle().apply {
            putBoolean("ok", true)
            putString("did", did)
            putBoolean("inverted", inverted)
            if (cur != null) putBoolean("powerOn", cur)
        }
    }

    private fun handleManageHiddenSwitches(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val did = extras?.getString("did")?.ifBlank { null } ?: arg.orEmpty()
        val op = extras?.getString("op").orEmpty().ifBlank { "get" }
        val key = extras?.getString("switchKey").orEmpty()
        val label = extras?.getString("label").orEmpty()
        val map = if (op == "get") {
            MijiaStore.getHiddenTunerSwitches(ctx, did)
        } else {
            MijiaStore.updateHiddenTunerSwitch(ctx, did, op, key, label)
        }
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return Bundle().apply {
            putBoolean("ok", true)
            putString("hiddenSwitchesJson", obj.toString())
        }
    }

    private fun handleConsumePendingMijiaOpen(arg: String?): Bundle {
        if (arg != null && arg.startsWith("ack:")) {
            arg.removePrefix("ack:").toLongOrNull()?.let { CameraBridgeClient.ackPendingOpen(it) }
            return Bundle().apply { putBoolean("ok", true) }
        }
        return Bundle().apply {
            putBoolean("ok", true)
            CameraBridgeClient.fillPendingOpenBundle(this)
        }
    }

    private fun handleRegisterCameraBridge(extras: Bundle?): Bundle {
        val binder = extras?.getBinder("bridge_binder")
        CameraBridgeClient.registerMainBinder(binder)
        return Bundle().apply {
            putBoolean("ok", binder != null)
            CameraBridgeClient.fillPendingOpenBundle(this)
        }
    }

    private fun handleRegisterCameraSubBinder(arg: String?, extras: Bundle?): Bundle {
        val binder = extras?.getBinder("sub_binder")
        val key = arg.orEmpty().ifBlank { "sub" }
        CameraBridgeClient.registerSubBinder(key, binder)
        return Bundle().apply { putBoolean("ok", binder != null) }
    }

    private fun handleGetCameraBridge(): Bundle {
        val main = CameraBridgeClient.getAliveMainBinder()
        val subs = CameraBridgeClient.getAliveSubBinders()
        return Bundle().apply {
            putBoolean("ok", main != null)
            if (main != null) putBinder("bridge_binder", main)
            if (subs.isNotEmpty()) {
                val subBundle = Bundle()
                for ((k, v) in subs) subBundle.putBinder(k, v)
                putBundle("sub_binders", subBundle)
            }
        }
    }

    private fun handleEnsureCameraBridge(ctx: Context, arg: String?): Bundle {
        val b = CameraBridgeClient.ensureBridgeBlocking(ctx, 3500L)
        return Bundle().apply {
            putBoolean("ok", b != null)
            if (b != null && !arg.isNullOrBlank() && !arg.startsWith("test_stream:")) {
                val snap = CameraBridgeClient.fetchSnapshotBytes(ctx, arg)
                putInt("snapshot_bytes", snap?.size ?: 0)
            }
        }
    }

    private fun handleIsCameraDid(ctx: Context, did: String?): Bundle {
        val dev = did?.let { MijiaStore.findDevice(ctx, it) }
        return Bundle().apply {
            putBoolean("is_camera", dev != null && RichTunerBuilder.isCameraDevice(dev))
        }
    }

    private fun handleSyncManualScenes(ctx: Context): Bundle {
        val res = MijiaCloudClient.fetchManualScenes(ctx, force = true)
        return Bundle().apply {
            putBoolean("ok", res.isSuccess)
            putInt("count", res.getOrNull()?.size ?: 0)
        }
    }

    private fun handleSaveDeviceSpaceOrder(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val orderJson = extras?.getString("orderJson")?.ifBlank { null } ?: arg.orEmpty()
        return runCatching {
            val arr = JSONArray(orderJson)
            val list = List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
            MijiaStore.setDeviceSpaceOrder(ctx, list)
            val mijiaDids = list.filter { it.startsWith(ProviderContract.VIRTUAL_ID_PREFIX) }
                .map { it.removePrefix(ProviderContract.VIRTUAL_ID_PREFIX) }
            if (mijiaDids.isNotEmpty()) MijiaStore.setQuickGridOrder(ctx, mijiaDids)
            notifyDataChanged(ctx)
            Bundle().apply {
                putBoolean("ok", true)
                putInt("count", list.size)
            }
        }.getOrElse {
            Bundle().apply {
                putBoolean("ok", false)
                putString("message", it.message)
            }
        }
    }

    private fun handleEvalHomeAuto(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val env = HomeAutomationEngine.EnvSnapshot(
            wifiConnected = extras?.getBoolean("wifiConnected", false) == true,
            ssid = extras?.getString("ssid").orEmpty(),
            bssid = extras?.getString("bssid").orEmpty(),
            hasLocation = extras?.getBoolean("hasLocation", false) == true,
            lat = extras?.getDouble("lat", 0.0) ?: 0.0,
            lon = extras?.getDouble("lon", 0.0) ?: 0.0,
            fromSysUi = extras?.getBoolean("fromSysUi", false) == true,
        )
        val summary = HomeAutomationEngine.evaluate(ctx, arg.orEmpty().ifBlank { "provider" }, env)
        return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("atHome", summary.atHome)
            putBoolean("masterEnabled", summary.masterEnabled)
            putBoolean("geofenceEnabled", summary.geofenceEnabled)
            putBoolean("hasTimeRules", summary.hasTimeRules)
            putBoolean("pendingLeaveActive", summary.pendingLeaveActive)
            putLong("nextWakeDelayMs", summary.nextWakeDelayMs)
        }
    }

    private fun handleGetHomeEnv(ctx: Context): Bundle {
        val rt = MijiaStore.getHomeAutoRuntime(ctx)
        return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("wifiConnected", rt.wifiConnected)
            putString("ssid", rt.lastSsid)
            putString("bssid", rt.lastBssid)
            putBoolean("hasLocation", rt.hasLocation)
            putDouble("lat", rt.lastLat)
            putDouble("lon", rt.lastLon)
            putBoolean("atHome", rt.atHome)
        }
    }

    private fun handleGetFavoriteDevices(ctx: Context): Bundle {
        val auth = MijiaStore.getAuthState(ctx)
        val visible = MijiaStore.getVisibleDevices(ctx)
        val favs = MijiaStore.getFavoriteDids(ctx)
        val favSet = favs.toHashSet()
        val powerMap = MijiaStore.getKnownPowerStates(ctx)
        val summaries = MijiaStore.getSensorSummaries(ctx)

        val ordered = buildList {
            val byDid = visible.associateBy { it.did }
            favs.forEach { d -> byDid[d]?.let { add(it) } }
            visible.filter { it.did !in favSet && it.isOnline }.forEach { add(it) }
            visible.filter { it.did !in favSet && !it.isOnline }.forEach { add(it) }
        }.take(256)

        val arr = JSONArray()
        ordered.forEach { d ->
            arr.put(deviceToJson(ctx, d, powerMap[d.did], summaries[d.did].orEmpty()))
        }
        return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("pluginEnabled", MijiaStore.isMasterEnabled(ctx) && MijiaStore.isSysUiPluginEnabled(ctx))
            putBoolean("supporterUnlocked", true)
            putBoolean("unlockOfficialMijia", MijiaStore.isUnlockOfficialMijia(ctx))
            putString("qsMode", MijiaStore.getQsMode(ctx))
            putString("cardStyle", MijiaStore.getCardStyle(ctx))
            putBoolean("frostedBg", MijiaStore.isQsCardFrosted(ctx))
            putBoolean("authorized", auth.isAuthorized)
            putString("devicesJson", arr.toString())
            putInt("count", ordered.size)
        }
    }

    private fun handleVoice(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val query = extras?.getString("query")?.ifBlank { null } ?: arg.orEmpty()
        val matchOnly = extras?.getBoolean("matchOnly", false) == true
        val res = VoiceCommandEngine.handleVoiceCommand(ctx, query, matchOnly)
        TraceLogger.write("ProviderVoice", "query='$query' matchOnly=$matchOnly -> matched=${res.matched} ok=${res.ok}", ctx)
        return Bundle().apply {
            putBoolean("matched", res.matched)
            putBoolean("ok", res.ok)
            putString("replyText", res.replyText)
            putString("deviceName", res.deviceName)
        }
    }

    private fun handleSyncDevices(ctx: Context): Bundle {
        val res = MijiaCloudClient.syncHomesAndDevices(ctx)
        notifyDataChanged(ctx)
        return Bundle().apply {
            if (res.isSuccess) {
                val s = res.getOrThrow()
                putBoolean("ok", true)
                putInt("homeCount", s.homeCount)
                putInt("deviceCount", s.deviceCount)
                putInt("onlineCount", s.onlineCount)
            } else {
                putBoolean("ok", false)
                putString("message", res.exceptionOrNull()?.message ?: "同步失败")
            }
        }
    }

    private fun handleGetDeviceTuner(ctx: Context, arg: String?, extras: Bundle?, includeMeta: Boolean): Bundle {
        val did = extras?.getString("did")?.ifBlank { null } ?: arg.orEmpty()
        val dev = MijiaStore.findDevice(ctx, did)
            ?: return Bundle().apply {
                putBoolean("ok", false)
                putBoolean("deviceMissing", true)
                putString("message", "未找到设备")
            }
        val spec = MiotSpecRepository.getLocalizedSpec(ctx, dev.specType)?.let { DeviceControls.scoped(dev, it) }
        if (extras?.getBoolean("poll") == true && dev.isOnline && spec != null) {
            val enumsOnly = extras.getBoolean("enumsOnly")
            val queries = spec.readableProps().filter {
                it.isWritable && (if (enumsOnly) it.valueList.isNotEmpty() else it.format.equals("bool", true))
            }
                .map { MijiaCloudClient.PropQuery(dev.did, it.siid, it.piid) }
            val live = MijiaCloudClient.getProperties(ctx, queries, liveOnly = true)
                .mapKeys { it.key.removePrefix("${dev.did}.") }
            val fresh = RichTunerBuilder.buildSnapshot(ctx, dev, spec, live)
            return Bundle().apply {
                putBoolean("ok", true)
                if (enumsOnly) putString("enumsJson", MijiaStore.json.encodeToString(fresh.primaryEnums + fresh.secondaryEnums))
                else putString("switchesJson", MijiaStore.json.encodeToString(fresh.switches))
            }
        }
        val cached = MijiaStore.getCachedDeviceProps(dev.did)
        val age = MijiaStore.getCachedDevicePropsAgeMs(dev.did)
        val readableQueries = spec?.readableProps()?.filter { !RichTunerBuilder.isNoiseProperty(it) }.orEmpty()
        val missingAny = readableQueries.any { "${it.siid}.${it.piid}" !in cached }
        val props = if (spec != null && dev.isOnline && (extras?.getBoolean("force") == true || cached.isEmpty() || age > 20_000L || missingAny)) {
            val fetched = MijiaCloudClient.readPanel(ctx, dev, spec)
            val mapped = LinkedHashMap<String, Any>()
            for ((k, v) in fetched) {
                val suffix = k.removePrefix("${dev.did}.")
                mapped[suffix] = v
            }
            val power = spec.findPowerProp(dev.subSwitchSiid)
            if (power != null) {
                DeviceControls.boolValue(fetched["${dev.did}.${power.propKey}"])?.let { raw ->
                    MijiaStore.mergeSyncedPowerStates(ctx, mapOf(dev.did to (raw xor MijiaStore.isPolarityInverted(ctx, dev.did))))
                }
            }
            // Record live temperature/humidity samples for 24h trend chart
            val nowSec = System.currentTimeMillis() / 1000L
            for (p in readableQueries) {
                val st = com.mijiadirect.coui.core.spec.MiotI18nCatalog.extractShortType(p.propType)
                if (st == "temperature" || st == "relative-humidity") {
                    val num = fetched["${dev.did}.${p.propKey}"]?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() }
                    if (num != null) {
                        MijiaStore.recordSensorHistorySample(
                            ctx,
                            dev.did,
                            st,
                            if (st == "temperature") "温度" else "湿度",
                            if (st == "temperature") "°C" else "%",
                            nowSec,
                            num,
                        )
                    }
                }
            }
            mapped
        } else {
            cached
        }
        val snapshot = RichTunerBuilder.buildSnapshot(ctx, dev, spec, props)
        if (extras?.getBoolean("poll") == true) return Bundle().apply {
            putBoolean("ok", true)
            putString("switchesJson", MijiaStore.json.encodeToString(snapshot.switches))
        }
        if (snapshot.sensorSummary.isNotBlank()) {
            val summaries = MijiaStore.getSensorSummaries(ctx)
            summaries[dev.did] = snapshot.sensorSummary
            MijiaStore.saveSensorSummaries(ctx, summaries)
        }
        val hasHistorySupport = spec?.readableProps()?.any {
            val st = com.mijiadirect.coui.core.spec.MiotI18nCatalog.extractShortType(it.propType)
            st == "temperature" || st == "relative-humidity"
        } == true
        val cachedHistory = if (hasHistorySupport) MijiaStore.getSensorHistorySeries(ctx, dev.did) else emptyList()
        return Bundle().apply {
            putBoolean("ok", true)
            putString("did", dev.did)
            putString("name", dev.name)
            putBoolean("online", dev.isOnline)
            putBoolean("powerOn", snapshot.powerOn == true)
            putBoolean("powerKnown", snapshot.powerOn != null)
            putBoolean("hasPowerSwitch", snapshot.hasPowerSwitch)
            putBoolean("isSensorOnly", snapshot.isSensorOnly)
            putBoolean("isCamera", snapshot.isCamera)
            putBoolean("hasHistorySupport", hasHistorySupport)
            putBoolean("hasTemperature", snapshot.hasTemperature)
            putBoolean("hasHumidity", snapshot.hasHumidity)
            putBoolean("canSchedule", snapshot.hasPowerSwitch && !SafetyLockManager.isDeviceProtected(ctx, dev))
            putString("historyJson", MijiaStore.json.encodeToString(cachedHistory))
            putBoolean("polarityInverted", snapshot.polarityInverted)
            putString("snapshotJson", MijiaStore.json.encodeToString(snapshot))
            putString("primaryEnumsJson", MijiaStore.json.encodeToString(snapshot.primaryEnums))
            putString("secondaryEnumsJson", MijiaStore.json.encodeToString(snapshot.secondaryEnums))
            putString("primarySlidersJson", MijiaStore.json.encodeToString(snapshot.primarySliders))
            putString("secondarySlidersJson", MijiaStore.json.encodeToString(snapshot.secondarySliders))
            putString("switchesJson", MijiaStore.json.encodeToString(snapshot.switches))
            putString("actionsJson", MijiaStore.json.encodeToString(snapshot.actions))
            putString("telemetryJson", MijiaStore.json.encodeToString(snapshot.telemetry))
            putString("subChannelsJson", MijiaStore.json.encodeToString(snapshot.subChannels))
            putString("countdownSpecJson", MijiaStore.json.encodeToString(snapshot.countdownSpec))
            putBoolean("hardwareCountdown", snapshot.countdownSpec.siid > 0)
            putInt("providerCountdownMin", snapshot.countdownSpec.remainingMinutes)
            val hiddenObj = JSONObject()
            snapshot.hiddenSwitches.forEach { (k, v) -> hiddenObj.put(k, v) }
            putString("hiddenSwitchesJson", hiddenObj.toString())
            if (includeMeta) {
                putString("model", dev.model)
                putString("urn", dev.specType)
                putString("category", dev.category)
                putString("roomName", dev.roomName)
                putString("sensorSummary", snapshot.sensorSummary)
                putString("iconUrl", DeviceIconRepository.resolveIconUrl(ctx, dev))
                putString("miUid", MijiaStore.getAuthState(ctx).uid)
            }
        }
    }

    private fun handleGetDeviceHistory(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val did = extras?.getString("did")?.ifBlank { null } ?: arg.orEmpty()
        val force = extras?.getBoolean("force", false) == true
        val dev = MijiaStore.findDevice(ctx, did)
            ?: return Bundle().apply { putBoolean("ok", false); putString("message", "未找到设备") }
        val spec = MiotSpecRepository.getLocalizedSpec(ctx, dev.specType)?.let { DeviceControls.scoped(dev, it) }
        val series = MijiaCloudClient.fetchDeviceHistorySeries(ctx, dev, spec, forceRefresh = force)
        return Bundle().apply {
            putBoolean("ok", true)
            putString("did", dev.did)
            putString("historyJson", MijiaStore.json.encodeToString(series))
            putInt("seriesCount", series.size)
        }
    }

    private fun invalidControl() = Bundle().apply {
        putBoolean("ok", false)
        putString("message", "不支持该控制项或参数无效")
    }

    private fun handleSetDeviceProp(ctx: Context, extras: Bundle?): Bundle {
        val did = extras?.getString("did").orEmpty()
        val siid = extras?.getInt("siid", 0) ?: 0
        val piid = extras?.getInt("piid", 0) ?: 0
        val isFloat = extras?.getBoolean("isFloat", false) == true
        if (extras?.containsKey(if (isFloat) "doubleValue" else "intValue") != true) return invalidControl()
        val value: Any = if (isFloat) extras.getDouble("doubleValue") else extras.getInt("intValue")
        val res = MijiaCloudClient.setProperty(ctx, did, siid, piid, value)
        notifyDataChanged(ctx)
        return Bundle().apply {
            putBoolean("ok", res.isSuccess)
            putString("message", if (res.isSuccess) "已更新参数" else (res.exceptionOrNull()?.message ?: "写入失败"))
        }
    }

    private fun handleSetDeviceSpaceProp(ctx: Context, extras: Bundle?): Bundle {
        val did = extras?.getString("did").orEmpty()
        val propType = extras?.getString("propType").orEmpty()
        val field = when (propType) {
            "bool" -> "boolValue"
            "float" -> "doubleValue"
            "int", "countdown_minutes" -> "intValue"
            else -> return invalidControl()
        }
        if (extras?.containsKey(field) != true) return invalidControl()
        if (propType == "countdown_minutes") {
            val mins = extras.getInt("intValue", -1)
            val dev = MijiaStore.findDevice(ctx, did) ?: return invalidControl()
            val spec = MiotSpecRepository.getSpec(ctx, dev.specType) ?: return invalidControl()
            val snapshot = RichTunerBuilder.buildSnapshot(ctx, dev, spec, emptyMap())
            if (mins !in 0..1440 || !snapshot.hasPowerSwitch ||
                (mins > 0 && (!dev.isOnline || SafetyLockManager.isDeviceProtected(ctx, dev)))) return invalidControl()
            val cd = snapshot.countdownSpec
            val applied = CountdownManager.schedulePowerOff(ctx, did, mins, cd.siid, cd.piid, cd.hwMaxMinutes, cd.hwUnitSeconds)
            return Bundle().apply {
                putBoolean("ok", true)
                putInt("providerCountdownMin", applied)
                putString("message", if (applied > 0) "已设 ${applied} 分钟后定时关机" else "已取消定时关机")
            }
        }
        val siid = extras.getInt("siid", 0)
        val piid = extras.getInt("piid", 0)
        val value: Any = when (propType) {
            "bool" -> extras.getBoolean(field)
            "float" -> extras.getDouble(field)
            else -> extras.getInt(field)
        }
        val res = MijiaCloudClient.setProperty(ctx, did, siid, piid, value)
        notifyDataChanged(ctx)
        return Bundle().apply {
            putBoolean("ok", res.isSuccess)
            putString("message", if (res.isSuccess) "已更新参数" else (res.exceptionOrNull()?.message ?: "设置失败"))
        }
    }

    private fun handleCallDeviceSpaceAction(ctx: Context, extras: Bundle?): Bundle {
        val did = extras?.getString("did").orEmpty()
        val siid = extras?.getInt("siid", 0) ?: 0
        val aiid = extras?.getInt("aiid", 0) ?: 0
        val res = MijiaCloudClient.callAction(ctx, did, siid, aiid)
        return Bundle().apply {
            putBoolean("ok", res.isSuccess)
            putString("message", if (res.isSuccess) "指令已执行" else (res.exceptionOrNull()?.message ?: "执行失败"))
        }
    }

    private fun handleSysUiCheckFuse(ctx: Context): Bundle {
        val outcome = MijiaStore.recordSystemUiStartAndCheckFuse(ctx)
        if (outcome.shouldClearData) {
            bgExecutor.execute {
                runCatching {
                    ProcessBuilder(
                        "su",
                        "-c",
                        "rm -rf /data/user_de/0/com.android.systemui/databases/* /data/user_de/0/com.android.systemui/shared_prefs/* /data/user_de/0/com.android.systemui/code_cache/* /data/data/com.android.systemui/databases/* /data/data/com.android.systemui/shared_prefs/* 2>/dev/null; pm clear com.android.systemui >/dev/null 2>&1 || true",
                    ).start().waitFor()
                }
            }
        }
        TraceLogger.write(
            "SysUiFuse",
            "tripped=${outcome.tripped} reload=${outcome.reloadCountInWindow}/${outcome.threshold} clear=${outcome.shouldClearData}",
            ctx,
        )
        return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("tripped", outcome.tripped)
            putBoolean("shouldClearData", outcome.shouldClearData)
            putBoolean("pluginEnabled", !outcome.tripped && MijiaStore.isMasterEnabled(ctx) && MijiaStore.isSysUiPluginEnabled(ctx))
            putString("qsMode", MijiaStore.getQsMode(ctx))
            putString("cardStyle", MijiaStore.getCardStyle(ctx))
            putBoolean("frostedBg", MijiaStore.isQsCardFrosted(ctx))
            putInt("reloadCountInWindow", outcome.reloadCountInWindow)
            putInt("threshold", outcome.threshold)
        }
    }

    private fun handleGetDeviceSpaceSnapshot(ctx: Context, extras: Bundle?): Bundle {
        if (extras?.getBoolean("sync", false) == true) {
            bgExecutor.execute {
                if (!MijiaStore.isMasterEnabled(ctx) || !MijiaStore.getAuthState(ctx).isAuthorized) return@execute
                MijiaCloudClient.syncHomesAndDevices(ctx, force = false).onFailure {
                    TraceLogger.write("CloudSync", "自动同步失败，保留列表 (${it.javaClass.simpleName})", ctx)
                }
                val devs = MijiaStore.getVisibleDevices(ctx)
                MijiaCloudClient.syncPowerStates(ctx, devs)
                notifyDataChanged(ctx)
            }
        }
        val master = MijiaStore.isMasterEnabled(ctx)
        val hidden = MijiaStore.getHiddenQuickGridDids(ctx)
        val favs = MijiaStore.getFavoriteDids(ctx).toHashSet()
        val showAll = MijiaStore.isDeviceSpaceShowAll(ctx)
        val visible = MijiaStore.getVisibleDevices(ctx).filter { d ->
            d.did !in hidden && (showAll || favs.isEmpty() || d.did in favs)
        }.take(512)
        val powerMap = MijiaStore.getKnownPowerStates(ctx)
        val summaries = MijiaStore.getSensorSummaries(ctx)

        val arr = JSONArray()
        visible.forEach { d ->
            arr.put(deviceToJson(ctx, d, powerMap[d.did], summaries[d.did].orEmpty()))
        }
        val orderArr = JSONArray(MijiaStore.getDeviceSpaceOrder(ctx))
        return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("unlocked", true)
            putBoolean("myDevicesEnabled", master && MijiaStore.isDeviceSpaceHomeEnabled(ctx))
            putBoolean("sysUiSpaceEnabled", master && MijiaStore.isDeviceSpaceQsEnabled(ctx))
            putBoolean("prepend", MijiaStore.isDeviceSpacePrepend(ctx))
            putString("customOrderJson", orderArr.toString())
            putString("devicesJson", arr.toString())
        }
    }

    private fun handleGetDeviceIcon(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val url = extras?.getString("url")?.ifBlank { null } ?: arg.orEmpty()
        val bytes = DeviceIconRepository.getOrDownloadPngBytes(ctx, url)
        return Bundle().apply {
            putBoolean("ok", bytes != null)
            if (bytes != null) putByteArray("png", bytes)
        }
    }

    private fun handleRefreshPowerStates(ctx: Context, extras: Bundle?): Bundle {
        val requestedDids = extras?.getStringArrayList("dids")
        val all = MijiaStore.getVisibleDevices(ctx)
        val targets = if (!requestedDids.isNullOrEmpty()) {
            val set = requestedDids.toHashSet()
            all.filter { it.did in set }
        } else {
            val favs = MijiaStore.getFavoriteDids(ctx).toHashSet()
            if (favs.isNotEmpty()) all.filter { it.did in favs } else all.filter { it.isOnline }.take(24)
        }
        val synced = MijiaCloudClient.syncPowerStates(ctx, targets)
        val obj = JSONObject()
        synced.forEach { (k, v) -> obj.put(k, v) }
        return Bundle().apply {
            putBoolean("ok", true)
            putString("statesJson", obj.toString())
        }
    }

    private fun handleAppendLog(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val line = extras?.getString("line")
        if (!line.isNullOrBlank()) {
            TraceLogger.writeRawLineToCache(ctx, if (line.endsWith("\n")) line else "$line\n")
        } else {
            val tag = extras?.getString("tag")?.ifBlank { null } ?: arg.orEmpty().ifBlank { "Hook" }
            val msg = extras?.getString("msg").orEmpty()
            TraceLogger.writeRawLineToCache(ctx, TraceLogger.formatLine(tag, msg))
        }
        return Bundle().apply { putBoolean("ok", true) }
    }

    private fun deviceToJson(ctx: Context, d: MijiaDevice, powerOn: Boolean?, sensorSummary: String): JSONObject {
        val iconUrl = DeviceIconRepository.resolveIconUrl(ctx, d)
        val cachedSpec = MiotSpecRepository.getSpec(ctx, d.specType, allowNetwork = false)
        val isSensor = RichTunerBuilder.isSensorOnlyDevice(d, cachedSpec)
        val hasPower = cachedSpec?.let { DeviceControls.scoped(d, it).hasPower(d.subSwitchSiid) } == true
        return JSONObject()
            .put("did", d.did)
            .put("name", d.name)
            .put("model", d.model)
            .put("urn", d.specType)
            .put("online", d.isOnline)
            .put("homeId", d.homeId)
            .put("homeName", d.homeName)
            .put("roomId", d.roomId)
            .put("roomName", d.roomName)
            .put("icon", iconUrl)
            .put("category", d.category)
            .put("knownPowerState", hasPower && powerOn != null)
            .put("powerOn", hasPower && powerOn == true)
            .put("hasPowerSwitch", hasPower)
            .put("sensorOnly", isSensor)
            .put("isCamera", RichTunerBuilder.isCameraDevice(d))
            .put("sensorSummary", sensorSummary)
    }

    private fun notifyDataChanged(ctx: Context) {
        runCatching {
            ctx.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null)
            ctx.contentResolver.notifyChange(Uri.parse(ProviderContract.DEVICES_URI_STR), null)
        }
    }

    // --- Diagnostic ZIP File Serving ---
    private fun checkDiagReadAuthorized(ctx: Context, uri: Uri, fileName: String) {
        if (isCallerAuthorized(ctx)) return
        if (ctx.checkUriPermission(uri, Binder.getCallingPid(), Binder.getCallingUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) return
        if (DiagExporter.isActiveSharedDiagFile(fileName)) return
        TraceLogger.write("Security", "Blocked unauthorized diag_logs access: $fileName uid=${Binder.getCallingUid()}", ctx)
        throw SecurityException("Unauthorized diag_logs access")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context?.applicationContext ?: throw FileNotFoundException("No context")
        val path = uri.path.orEmpty()
        if (!path.startsWith("/diag_logs/")) throw FileNotFoundException("Invalid path")
        val name = path.removePrefix("/diag_logs/")
        checkDiagReadAuthorized(ctx, uri, name)
        val file = DiagExporter.resolveDiagZipFile(ctx, name) ?: throw FileNotFoundException("Missing $name")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val ctx = context?.applicationContext ?: return null
        val path = uri.path.orEmpty()
        if (!path.startsWith("/diag_logs/")) return null
        val name = path.removePrefix("/diag_logs/")
        checkDiagReadAuthorized(ctx, uri, name)
        val file = DiagExporter.resolveDiagZipFile(ctx, name) ?: return null
        val cols = projection?.takeIf { it.isNotEmpty() } ?: arrayOf("_display_name", "_size", "mime_type")
        val cursor = MatrixCursor(cols)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                "_display_name", "title" -> file.name
                "_size" -> file.length()
                "mime_type", "_mime_type" -> "application/zip"
                "_data" -> if (Binder.getCallingUid() == Process.myUid()) file.absolutePath else null
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String? =
        if (uri.path?.endsWith(".zip") == true) "application/zip" else null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
