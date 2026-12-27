package com.mijiadirect.coui.tile

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.app.Activity
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.mijiadirect.coui.core.model.ManualScene
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ipc.CameraBridgeClient
import com.mijiadirect.coui.ipc.MijiaDirectProvider
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.ui.MainActivity
import com.mijiadirect.coui.ui.overlay.OverlayPanelActivity
import kotlinx.serialization.encodeToString
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

object TileSlotManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val exec = Executors.newCachedThreadPool { r ->
        Thread(r, "MijiaTileExec").apply { isDaemon = true }
    }
    private val seqGen = AtomicLong(1L)
    private val devSlotSeq = ConcurrentHashMap<Int, Long>()
    private val sceneSlotSeq = ConcurrentHashMap<Int, Long>()
    private val liveSyncLastMs = ConcurrentHashMap<String, Long>()
    private val liveSyncInFlight = ConcurrentHashMap.newKeySet<String>()
    private val sceneExecuting = ConcurrentHashMap<Int, Boolean>()
    private val sceneLastSuccessTs = ConcurrentHashMap<Int, Long>()

    private const val LIVE_SYNC_COOLDOWN_MS = 10_000L

    fun deviceTileClassName(slot: Int): String = "${ProviderContract.MODULE_PACKAGE}.tile.MijiaDeviceTileService$slot"
    fun sceneTileClassName(slot: Int): String = "${ProviderContract.MODULE_PACKAGE}.tile.MijiaSceneTileService$slot"
    fun panelTileClassName(): String = "${ProviderContract.MODULE_PACKAGE}.tile.MijiaPanelTileService"

    fun getDeviceSlotDid(context: Context, slot: Int): String =
        MijiaStore.prefs(context).getString(MijiaStore.deviceTileSlotKey(slot), "").orEmpty()

    fun getSceneSlot(context: Context, slot: Int): ManualScene? {
        val raw = MijiaStore.prefs(context).getString(MijiaStore.sceneTileSlotKey(slot), null) ?: return null
        return runCatching { MijiaStore.json.decodeFromString<ManualScene>(raw) }.getOrNull()
    }

    fun findNextFreeDeviceSlot(context: Context): Int? =
        (1..MijiaStore.TILE_SLOT_COUNT).firstOrNull { getDeviceSlotDid(context, it).isBlank() }

    fun findNextFreeSceneSlot(context: Context): Int? =
        (1..MijiaStore.TILE_SLOT_COUNT).firstOrNull { getSceneSlot(context, it) == null }

    fun getBoundDeviceSlots(context: Context): List<Pair<Int, String>> =
        (1..MijiaStore.TILE_SLOT_COUNT).mapNotNull { slot ->
            val did = getDeviceSlotDid(context, slot)
            if (did.isNotBlank()) slot to did else null
        }

    fun getBoundSceneSlots(context: Context): List<Pair<Int, ManualScene>> =
        (1..MijiaStore.TILE_SLOT_COUNT).mapNotNull { slot ->
            getSceneSlot(context, slot)?.let { slot to it }
        }

    fun bindDeviceSlot(context: Context, slot: Int, did: String, requestAddToQs: Boolean = true) {
        val seq = seqGen.incrementAndGet()
        devSlotSeq[slot] = seq
        MijiaStore.prefs(context).edit().putString(MijiaStore.deviceTileSlotKey(slot), did).apply()
        val cn = ComponentName(context, deviceTileClassName(slot))
        if (did.isNotBlank()) {
            setComponentEnabled(context, cn, true)
            refreshListeningWithRetry(context, cn)
            if (requestAddToQs) {
                val dev = MijiaStore.findDevice(context, did)
                val label = dev?.name ?: msg(R.string.ui_xiaomi_device, slot)
                val icon = if (dev != null) {
                    TileIconRenderer.resolveEffectiveDeviceIcon(context, dev, MijiaStore.getDevicePowerState(context, did) == true)
                } else {
                    TileIconRenderer.createSafeFallbackIcon(context, false)
                }
                requestAddTile(context, cn, label, icon)
            }
        } else {
            MijiaStore.prefs(context).edit().putBoolean(MijiaStore.deviceTileInQsKey(slot), false).apply()
            broadcastSysUiTileAction(context, ProviderContract.ACTION_REMOVE_QS_TILE, cn.className)
            mainHandler.postDelayed({
                if (devSlotSeq[slot] == seq && getDeviceSlotDid(context, slot).isBlank()) {
                    setComponentEnabled(context, cn, false)
                }
            }, 350L)
        }
        runCatching { context.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null) }
    }

    fun bindSceneSlot(context: Context, slot: Int, scene: ManualScene?, requestAddToQs: Boolean = true) {
        val seq = seqGen.incrementAndGet()
        sceneSlotSeq[slot] = seq
        val cn = ComponentName(context, sceneTileClassName(slot))
        if (scene != null) {
            MijiaStore.prefs(context).edit()
                .putString(MijiaStore.sceneTileSlotKey(slot), MijiaStore.json.encodeToString(scene))
                .apply()
            setComponentEnabled(context, cn, true)
            refreshListeningWithRetry(context, cn)
            if (requestAddToQs) {
                val icon = TileIconRenderer.resolveEffectiveSceneIcon(context, scene.sceneId, scene.name, false)
                requestAddTile(context, cn, scene.name, icon)
            }
        } else {
            MijiaStore.prefs(context).edit()
                .remove(MijiaStore.sceneTileSlotKey(slot))
                .putBoolean(MijiaStore.sceneTileInQsKey(slot), false)
                .apply()
            broadcastSysUiTileAction(context, ProviderContract.ACTION_REMOVE_QS_TILE, cn.className)
            mainHandler.postDelayed({
                if (sceneSlotSeq[slot] == seq && getSceneSlot(context, slot) == null) {
                    setComponentEnabled(context, cn, false)
                }
            }, 350L)
        }
        runCatching { context.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null) }
    }

    fun requestAddPanelTile(context: Context) {
        val cn = ComponentName(context, panelTileClassName())
        requestAddTile(context, cn, msg(R.string.ui_mijia_direct), TileIconRenderer.createSafeFallbackIcon(context, false))
    }

    fun requestAddTile(context: Context, cn: ComponentName, label: String, icon: Icon) {
        val sbm = context.getSystemService(StatusBarManager::class.java)
        if (sbm != null) {
            runCatching {
                sbm.requestAddTileService(cn, label, icon, context.mainExecutor) { resultCode ->
                    when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            Toast.makeText(context, msg(R.string.ui_added_to_control_center, label), Toast.LENGTH_SHORT).show()
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            Toast.makeText(context, msg(R.string.ui_already_added, label), Toast.LENGTH_SHORT).show()
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                        else -> broadcastSysUiTileAction(context, ProviderContract.ACTION_ADD_QS_TILE, cn.className)
                    }
                }
                return
            }
        }
        broadcastSysUiTileAction(context, ProviderContract.ACTION_ADD_QS_TILE, cn.className)
    }

    fun reconcileAllTileComponents(context: Context) {
        for (slot in 1..MijiaStore.TILE_SLOT_COUNT) {
            val devBound = getDeviceSlotDid(context, slot).isNotBlank()
            setComponentEnabled(context, ComponentName(context, deviceTileClassName(slot)), devBound)
            val scnBound = getSceneSlot(context, slot) != null
            setComponentEnabled(context, ComponentName(context, sceneTileClassName(slot)), scnBound)
        }
    }

    fun collectUnboundTileClassNames(context: Context): List<String> = buildList {
        for (slot in 1..MijiaStore.TILE_SLOT_COUNT) {
            if (getDeviceSlotDid(context, slot).isBlank()) add(deviceTileClassName(slot))
            if (getSceneSlot(context, slot) == null) add(sceneTileClassName(slot))
        }
    }

    fun refreshMatchingBoundSlots(context: Context, didOrSceneKey: String) {
        for (slot in 1..MijiaStore.TILE_SLOT_COUNT) {
            if (didOrSceneKey == "dev:${getDeviceSlotDid(context, slot)}") {
                refreshListeningWithRetry(context, ComponentName(context, deviceTileClassName(slot)))
            }
            if (didOrSceneKey == "scene:${getSceneSlot(context, slot)?.sceneId}") {
                refreshListeningWithRetry(context, ComponentName(context, sceneTileClassName(slot)))
            }
        }
    }

    private fun setComponentEnabled(context: Context, cn: ComponentName, enabled: Boolean) {
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                cn,
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }

    private fun refreshListeningWithRetry(context: Context, cn: ComponentName) {
        listOf(0L, 260L, 900L).forEach { delay ->
            mainHandler.postDelayed({
                runCatching { TileService.requestListeningState(context, cn) }
            }, delay)
        }
    }

    private fun broadcastSysUiTileAction(context: Context, action: String, className: String) {
        runCatching {
            context.sendBroadcast(
                Intent(action)
                    .setPackage("com.android.systemui")
                    .putExtra("class_name", className)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        }
    }

    // --- TileService Callbacks ---
    fun onDeviceTileAdded(service: TileService, slot: Int) {
        MijiaStore.prefs(service).edit().putBoolean(MijiaStore.deviceTileInQsKey(slot), true).apply()
        updateDeviceTileVisual(service, slot)
    }

    fun onDeviceTileRemoved(service: TileService, slot: Int) {
        MijiaStore.prefs(service).edit().putBoolean(MijiaStore.deviceTileInQsKey(slot), false).apply()
    }

    fun onDeviceTileStartListening(service: TileService, slot: Int) {
        updateDeviceTileVisual(service, slot)
        val did = getDeviceSlotDid(service, slot)
        if (did.isBlank()) return
        val dev = MijiaStore.findDevice(service, did) ?: return
        if (!dev.isOnline) return
        val now = System.currentTimeMillis()
        val last = liveSyncLastMs[did] ?: 0L
        if (now - last < LIVE_SYNC_COOLDOWN_MS || !liveSyncInFlight.add(did)) return
        liveSyncLastMs[did] = now
        val seq = devSlotSeq[slot]
        exec.execute {
            try {
                MijiaCloudClient.syncPowerStates(service.applicationContext, listOf(dev))
                if (devSlotSeq[slot] == seq) {
                    mainHandler.post { updateDeviceTileVisual(service, slot) }
                }
            } finally {
                liveSyncInFlight.remove(did)
            }
        }
    }

    fun updateDeviceTileVisual(service: TileService, slot: Int) {
        val tile = service.qsTile ?: return
        val did = getDeviceSlotDid(service, slot)
        if (did.isBlank()) {
            tile.label = msg(R.string.ui_xiaomi_device, slot)
            tile.subtitle = msg(R.string.ui_unlinked)
            tile.state = Tile.STATE_INACTIVE
            tile.icon = TileIconRenderer.createSafeFallbackIcon(service, false)
            tile.updateTile()
            return
        }
        val dev = MijiaStore.findDevice(service, did)
        if (dev == null) {
            tile.label = msg(R.string.ui_xiaomi_device, slot)
            tile.subtitle = msg(R.string.ui_device_removed)
            tile.state = Tile.STATE_INACTIVE
            tile.icon = TileIconRenderer.createSafeFallbackIcon(service, false)
            tile.updateTile()
            return
        }
        val room = dev.roomName.ifBlank { msg(R.string.ui_xiaomi_home) }
        val powerOn = MijiaStore.getDevicePowerState(service, did)?.takeIf { RichTunerBuilder.hasCachedPower(service, dev) }
        val sensorSummary = MijiaStore.getSensorSummaries(service)[did].orEmpty()
        val isSensor = RichTunerBuilder.isSensorOnlyDevice(dev)
        val cat = MijiaStore.getCustomTileIcons(service)["dev:$did"] ?: TileIconRenderer.resolveDeviceCategory(dev)
        val curtainPct = MijiaStore.getCurtainOpenPct(did)

        tile.label = dev.name.ifBlank { msg(R.string.ui_xiaomi_device_521) }
        val (subtitle, state) = when {
            !dev.isOnline -> msg(R.string.ui_offline_522, room) to Tile.STATE_INACTIVE
            isSensor -> {
                val sub = sensorSummary.ifBlank { msg(R.string.ui_monitoring_523, room) }
                val st = if (sensorSummary.startsWith("无人")) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                sub to st
            }
            cat == "CURTAIN" && curtainPct >= 0 -> when {
                curtainPct >= 85 -> msg(R.string.ui_open, room, curtainPct) to Tile.STATE_ACTIVE
                curtainPct <= 15 -> msg(R.string.ui_closed, room, curtainPct) to Tile.STATE_INACTIVE
                else -> msg(R.string.ui_partial, room, curtainPct) to Tile.STATE_ACTIVE
            }
            powerOn == true -> (if (sensorSummary.isNotBlank()) msg(R.string.ui_on_528, sensorSummary) else msg(R.string.ui_on_529, room)) to Tile.STATE_ACTIVE
            powerOn == false -> (if (sensorSummary.isNotBlank()) msg(R.string.ui_off_530, sensorSummary) else msg(R.string.ui_off_531, room)) to Tile.STATE_INACTIVE
            else -> sensorSummary.ifBlank { room } to Tile.STATE_INACTIVE
        }
        tile.subtitle = subtitle
        tile.state = state
        tile.icon = TileIconRenderer.resolveEffectiveDeviceIcon(service, dev, state == Tile.STATE_ACTIVE)
        tile.updateTile()
    }

    private val tilePending = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun onDeviceTileClick(service: TileService, slot: Int) {
        val did = getDeviceSlotDid(service, slot)
        if (did.isBlank()) {
            launchOverlayFromTileSmooth(service, null)
            return
        }
        val dev = MijiaStore.findDevice(service, did)
        if (dev == null) {
            launchOverlayFromTileSmooth(service, null)
            return
        }
        if (!RichTunerBuilder.hasCachedPower(service, dev) || RichTunerBuilder.isCameraDevice(dev) || RichTunerBuilder.isSensorOnlyDevice(dev)) {
            launchOverlayFromTileSmooth(service, did)
            return
        }
        if (!dev.isOnline) {
            Toast.makeText(service, msg(R.string.ui_is_offline, dev.name), Toast.LENGTH_SHORT).show()
            return
        }
        val nextOn = !(MijiaStore.getDevicePowerState(service, did) ?: false)
        if (SafetyLockManager.isDeviceProtected(service, dev)) {
            SafetyLockManager.recordPendingConfirm(did, nextOn)
            launchOverlayFromTileSmooth(service, did, safetyConfirm = true, safetyTargetOn = nextOn)
            return
        }
        liveSyncLastMs.remove(did)
        if (!tilePending.add(did)) return
        exec.execute {
            val res = try {
                MijiaCloudClient.controlDevicePower(service.applicationContext, dev, nextOn)
            } finally {
                tilePending.remove(did)
            }
            mainHandler.post {
                if (res.isSuccess) {
                    val finalOn = res.getOrDefault(nextOn)
                    updateDeviceTileVisual(service, slot)
                    Toast.makeText(service, "${dev.name} ${if (finalOn) msg(R.string.ui_on_288) else msg(R.string.ui_off_220)}", Toast.LENGTH_SHORT).show()
                } else {
                    updateDeviceTileVisual(service, slot)
                    launchOverlayFromTileSmooth(service, did)
                }
            }
        }
    }

    fun onSceneTileAdded(service: TileService, slot: Int) {
        MijiaStore.prefs(service).edit().putBoolean(MijiaStore.sceneTileInQsKey(slot), true).apply()
        updateSceneTileVisual(service, slot)
    }

    fun onSceneTileRemoved(service: TileService, slot: Int) {
        MijiaStore.prefs(service).edit().putBoolean(MijiaStore.sceneTileInQsKey(slot), false).apply()
    }

    fun onSceneTileStartListening(service: TileService, slot: Int) {
        updateSceneTileVisual(service, slot)
    }

    fun updateSceneTileVisual(service: TileService, slot: Int) {
        val tile = service.qsTile ?: return
        val scene = getSceneSlot(service, slot)
        if (scene == null) {
            tile.label = msg(R.string.ui_scene_533, slot)
            tile.subtitle = msg(R.string.ui_unlinked)
            tile.state = Tile.STATE_INACTIVE
            tile.icon = TileIconRenderer.createSafeFallbackIcon(service, true)
            tile.updateTile()
            return
        }
        val executing = sceneExecuting[slot] == true
        val recentOk = System.currentTimeMillis() - (sceneLastSuccessTs[slot] ?: 0L) < 2400L
        tile.label = scene.name
        tile.subtitle = when {
            executing -> msg(R.string.ui_running)
            recentOk -> msg(R.string.ui_done_535)
            else -> "${scene.homeName.ifBlank { msg(R.string.ui_manual_control) }} · ${msg(R.string.tap_to_run)}"
        }
        tile.state = if (executing || recentOk) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = TileIconRenderer.resolveEffectiveSceneIcon(service, scene.sceneId, scene.name, tile.state == Tile.STATE_ACTIVE)
        tile.updateTile()
    }

    fun onSceneTileClick(service: TileService, slot: Int) {
        val scene = getSceneSlot(service, slot)
        if (scene == null) {
            launchActivityFromTile(service, Intent(service, MainActivity::class.java))
            return
        }
        sceneExecuting[slot] = true
        updateSceneTileVisual(service, slot)
        exec.execute {
            val res = MijiaCloudClient.executeManualScene(service.applicationContext, scene)
            mainHandler.post {
                sceneExecuting[slot] = false
                if (res.isSuccess) {
                    sceneLastSuccessTs[slot] = System.currentTimeMillis()
                    updateSceneTileVisual(service, slot)
                    Toast.makeText(service, msg(R.string.ui_ran_537, scene.name), Toast.LENGTH_SHORT).show()
                    mainHandler.postDelayed({ updateSceneTileVisual(service, slot) }, 2450L)
                } else {
                    updateSceneTileVisual(service, slot)
                    Toast.makeText(service, msg(R.string.ui_failed_to_run, scene.name, res.exceptionOrNull()?.message), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun launchOverlayFromTileSmooth(
        service: TileService,
        targetDid: String?,
        safetyConfirm: Boolean = false,
        safetyTargetOn: Boolean = false,
    ) {
        val token = MijiaDirectProvider.issueOpenOverlayToken()
        val intent = Intent(ProviderContract.ACTION_COLLAPSE_AND_LAUNCH_OVERLAY).apply {
            setPackage("com.android.systemui")
            putExtra("token", token)
            if (!targetDid.isNullOrBlank()) putExtra("target_did", targetDid)
            if (safetyConfirm && !targetDid.isNullOrBlank()) {
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_DID, targetDid)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_HAS_TARGET, true)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_TARGET_ON, safetyTargetOn)
            }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching {
            service.sendOrderedBroadcast(
                intent,
                null,
                object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        if (resultCode != Activity.RESULT_OK) {
                            launchOverlayFallback(service, targetDid, safetyConfirm, safetyTargetOn)
                        }
                    }
                },
                mainHandler,
                0,
                null,
                null,
            )
        }.onFailure {
            launchOverlayFallback(service, targetDid, safetyConfirm, safetyTargetOn)
        }
    }

    private fun launchOverlayFallback(
        service: TileService,
        targetDid: String?,
        safetyConfirm: Boolean,
        safetyTargetOn: Boolean,
    ) {
        val overlayIntent = Intent(service, OverlayPanelActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra("launched_from_qs", true)
            if (!targetDid.isNullOrBlank()) putExtra("target_did", targetDid)
            if (safetyConfirm && !targetDid.isNullOrBlank()) {
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_DID, targetDid)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_HAS_TARGET, true)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_TARGET_ON, safetyTargetOn)
            }
        }
        launchActivityFromTile(service, overlayIntent)
    }

    // The PendingIntent overload was introduced in API 34. The legacy branch is API 33 only.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launchActivityFromTile(service: TileService, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    service,
                    (System.currentTimeMillis() and 0x7FFF).toInt(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                service.startActivityAndCollapse(pi)
            } else {
                service.startActivityAndCollapse(intent)
            }
        }
    }

    /**
     * Handles QS_TILE_PREFERENCES long-press forwarded into OverlayPanelActivity.
     * Returns true if redirected away from OverlayPanelActivity (e.g. into MiHome or MainActivity).
     */
    fun handleQsTilePreferencesIntent(activity: Activity, intent: Intent?): Boolean {
        if (intent == null) return false
        val isPrefs = intent.action == TileService.ACTION_QS_TILE_PREFERENCES ||
            intent.getBooleanExtra("mijia_from_qs_long_click", false)
        if (!isPrefs) return false
        val cn: ComponentName? = intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
            ?: intent.getStringExtra("component_name")?.let { ComponentName.unflattenFromString(it) }
        val cls = cn?.className.orEmpty()
        val match = Regex("MijiaDeviceTileService(\\d+)$").find(cls)
        if (match != null) {
            val slot = match.groupValues[1].toIntOrNull()
            val did = slot?.let { getDeviceSlotDid(activity, it) }.orEmpty()
            val dev = if (did.isNotBlank()) MijiaStore.findDevice(activity, did) else null
            if (dev != null) {
                val hasMiHome = runCatching {
                    activity.packageManager.getPackageInfo("com.xiaomi.smarthome", 0)
                    true
                }.getOrDefault(false)
                if (hasMiHome && CameraBridgeClient.launchMijiaNativeDeviceDetail(activity, dev)) {
                    activity.finish()
                    return true
                }
                // Fallback: open Overlay Panel focused directly on this device's tuner
                intent.putExtra("target_did", dev.did)
                return false
            }
        }
        // Unbound / Panel / Scene tile long-press -> open MainActivity
        activity.startActivity(
            Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        activity.finish()
        return true
    }
}
