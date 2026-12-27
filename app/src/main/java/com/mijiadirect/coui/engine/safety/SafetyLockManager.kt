package com.mijiadirect.coui.engine.safety

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.ui.overlay.OverlayPanelActivity
import java.util.Locale

object SafetyLockManager {
    const val EXTRA_SAFETY_CONFIRM_DID = "safety_confirm_did"
    const val EXTRA_SAFETY_CONFIRM_HAS_TARGET = "safety_confirm_has_target"
    const val EXTRA_SAFETY_CONFIRM_TARGET_ON = "safety_confirm_target_on"

    private const val PENDING_SLOT_TTL_MS = 8_000L
    private const val LAUNCH_DEBOUNCE_MS = 650L

    val CRITICAL_OUTLET_KEYWORDS = listOf(
        "路由", "软路由", "光猫", "网关", "nas", "服务器", "工控",
        "电脑", "台式机", "主机", "工作站", "鱼缸", "水泵", "增氧",
        "过滤桶", "冰柜", "冰箱",
    )

    private val PURE_LIGHT_KEYWORDS = listOf("灯", "灯带", "吸顶", "筒灯", "射灯", "台灯", "夜灯", "浴霸")

    data class PendingConfirmSlot(
        val did: String,
        val hasTarget: Boolean,
        val targetOn: Boolean,
        val expiresAtElapsedMs: Long,
    )

    @Volatile
    private var pendingSlot: PendingConfirmSlot? = null

    @Volatile
    private var lastLaunchConfirmMs: Long = 0L

    fun isEnabled(context: Context): Boolean =
        MijiaStore.prefs(context).getBoolean(MijiaStore.KEY_SAFETY_LOCK_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        MijiaStore.prefs(context).edit().putBoolean(MijiaStore.KEY_SAFETY_LOCK_ENABLED, enabled).apply()
    }

    fun isAutoKeywordsEnabled(context: Context): Boolean =
        MijiaStore.prefs(context).getBoolean(MijiaStore.KEY_SAFETY_LOCK_AUTO_KEYWORDS, true)

    fun setAutoKeywordsEnabled(context: Context, enabled: Boolean) {
        MijiaStore.prefs(context).edit().putBoolean(MijiaStore.KEY_SAFETY_LOCK_AUTO_KEYWORDS, enabled).apply()
    }

    fun getManualLockedDids(context: Context): Set<String> =
        MijiaStore.readStringSet(context, MijiaStore.KEY_SAFETY_LOCK_DIDS)

    fun getExemptDids(context: Context): Set<String> =
        MijiaStore.readStringSet(context, MijiaStore.KEY_SAFETY_LOCK_EXEMPT_DIDS)

    fun setDeviceManualLockState(context: Context, dev: MijiaDevice, locked: Boolean) {
        val manual = getManualLockedDids(context).toMutableSet()
        val exempt = getExemptDids(context).toMutableSet()
        val autoHit = isAutoKeywordsEnabled(context) && isAutoProtectedDevice(context, dev)
        if (locked) {
            exempt.remove(dev.did)
            exempt.remove(dev.baseDid)
            if (!autoHit) manual.add(dev.did)
        } else {
            manual.remove(dev.did)
            manual.remove(dev.baseDid)
            if (autoHit) exempt.add(dev.did)
        }
        MijiaStore.writeStringSet(context, MijiaStore.KEY_SAFETY_LOCK_DIDS, manual)
        MijiaStore.writeStringSet(context, MijiaStore.KEY_SAFETY_LOCK_EXEMPT_DIDS, exempt)
    }

    fun isSmartLockDevice(dev: MijiaDevice): Boolean {
        val meta = "${dev.specType} ${dev.model} ${dev.category}".lowercase(Locale.ROOT)
        return dev.name.contains("门锁") || dev.name.contains("智能锁") || dev.name.contains("指纹锁") ||
            meta.contains(":lock:") || meta.contains(".lock.") || dev.category.equals("lock", true)
    }

    fun keywords(context: Context) = MijiaStore.readStringSet(context, MijiaStore.KEY_SAFETY_CUSTOM_KEYWORDS).filter { it.isNotBlank() }

    fun saveKeywords(context: Context, words: List<String>) =
        MijiaStore.writeStringSet(context, MijiaStore.KEY_SAFETY_CUSTOM_KEYWORDS, words)

    fun isAutoProtectedDevice(context: Context, dev: MijiaDevice) =
        isAutoProtectedDevice(dev, keywords(context))

    fun isAutoProtectedDevice(dev: MijiaDevice, custom: Collection<String> = emptyList()): Boolean {
        if (isSmartLockDevice(dev)) return true
        if (RichTunerBuilder.isSensorOnlyDevice(dev)) return false
        val nameLower = dev.name.lowercase(Locale.ROOT)
        val isPureLight = (dev.category.equals("light", true) || PURE_LIGHT_KEYWORDS.any { nameLower.contains(it) }) &&
            !nameLower.contains("插座") && !nameLower.contains("排插")
        if (isPureLight) return false
        return CRITICAL_OUTLET_KEYWORDS.any { nameLower.contains(it) } ||
            custom.any { it.isNotBlank() && nameLower.contains(it, ignoreCase = true) }
    }

    fun isDeviceProtected(context: Context, dev: MijiaDevice): Boolean {
        if (!isEnabled(context)) return false
        val manual = getManualLockedDids(context)
        if (dev.did in manual || dev.baseDid in manual) return true
        val exempt = getExemptDids(context)
        if (dev.did in exempt || dev.baseDid in exempt) return false
        return isAutoKeywordsEnabled(context) && isAutoProtectedDevice(context, dev)
    }

    /**
     * Pure logic helper for unit tests & voice engine:
     * - Smart locks block ALL voice power actions (ON, OFF, toggle).
     * - Critical outlets / manually locked devices block OFF and toggle (null), allowing explicit ON.
     */
    fun shouldBlockVoicePowerAction(
        protected: Boolean,
        isSmartLock: Boolean,
        targetOn: Boolean?,
    ): Boolean {
        if (!protected) return false
        if (isSmartLock) return true
        return targetOn != true
    }

    fun shouldBlockVoicePowerAction(context: Context, dev: MijiaDevice, targetOn: Boolean?): Boolean =
        shouldBlockVoicePowerAction(isDeviceProtected(context, dev), isSmartLockDevice(dev), targetOn)

    fun filterBatchVoiceTargets(
        context: Context,
        targets: List<MijiaDevice>,
        targetOn: Boolean?,
    ): Pair<List<MijiaDevice>, Int> {
        val allowed = mutableListOf<MijiaDevice>()
        var skipped = 0
        for (dev in targets) {
            if (shouldBlockVoicePowerAction(context, dev, targetOn)) skipped++ else allowed.add(dev)
        }
        return allowed to skipped
    }

    fun buildVoiceBlockedReply(dev: MijiaDevice, targetOn: Boolean?): String {
        val act = when (targetOn) {
            true -> "开启"
            false -> "关闭"
            null -> "切换"
        }
        return "「${dev.name}」已开启高危误触防护锁，禁止通过语音直接${act}，请在悬浮面板或应用中确认操作。"
    }

    fun recordPendingConfirm(did: String, targetOn: Boolean?) {
        pendingSlot = PendingConfirmSlot(
            did = did,
            hasTarget = targetOn != null,
            targetOn = targetOn ?: false,
            expiresAtElapsedMs = SystemClock.elapsedRealtime() + PENDING_SLOT_TTL_MS,
        )
    }

    fun consumePendingConfirm(intent: Intent?): PendingConfirmSlot? {
        val now = SystemClock.elapsedRealtime()
        val fromIntentDid = intent?.getStringExtra(EXTRA_SAFETY_CONFIRM_DID)
        if (!fromIntentDid.isNullOrBlank()) {
            val hasTarget = intent.getBooleanExtra(EXTRA_SAFETY_CONFIRM_HAS_TARGET, false)
            val targetOn = intent.getBooleanExtra(EXTRA_SAFETY_CONFIRM_TARGET_ON, false)
            intent.removeExtra(EXTRA_SAFETY_CONFIRM_DID)
            intent.removeExtra(EXTRA_SAFETY_CONFIRM_HAS_TARGET)
            intent.removeExtra(EXTRA_SAFETY_CONFIRM_TARGET_ON)
            pendingSlot = null
            return PendingConfirmSlot(fromIntentDid, hasTarget, targetOn, now + PENDING_SLOT_TTL_MS)
        }
        val slot = pendingSlot ?: return null
        pendingSlot = null
        return if (now <= slot.expiresAtElapsedMs) slot else null
    }

    fun triggerShortcutConfirmUi(context: Context, did: String, targetOn: Boolean?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchConfirmMs < LAUNCH_DEBOUNCE_MS) return
        lastLaunchConfirmMs = now
        recordPendingConfirm(did, targetOn)

        val sysUiIntent = Intent(ProviderContract.ACTION_LAUNCH_SAFETY_CONFIRM).apply {
            setPackage("com.android.systemui")
            putExtra(EXTRA_SAFETY_CONFIRM_DID, did)
            if (targetOn != null) {
                putExtra(EXTRA_SAFETY_CONFIRM_HAS_TARGET, true)
                putExtra(EXTRA_SAFETY_CONFIRM_TARGET_ON, targetOn)
            }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching {
            context.sendOrderedBroadcast(
                sysUiIntent,
                null,
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        if (resultCode != android.app.Activity.RESULT_OK) {
                            launchOverlayConfirmDirectly(context, did, targetOn)
                        }
                    }
                },
                null,
                0,
                null,
                null,
            )
        }.onFailure {
            launchOverlayConfirmDirectly(context, did, targetOn)
        }
    }

    fun launchOverlayConfirmDirectly(context: Context, did: String, targetOn: Boolean?) {
        val intent = Intent(context, OverlayPanelActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(EXTRA_SAFETY_CONFIRM_DID, did)
            if (targetOn != null) {
                putExtra(EXTRA_SAFETY_CONFIRM_HAS_TARGET, true)
                putExtra(EXTRA_SAFETY_CONFIRM_TARGET_ON, targetOn)
            }
        }
        runCatching { context.startActivity(intent) }
    }
}
