package com.mijiadirect.coui.engine.countdown

import com.mijiadirect.coui.engine.safety.SafetyLockManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.ipc.ProviderContract
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object CountdownManager {
    private const val STALE_OVERDUE_MS = 6 * 3600_000L
    private const val DUE_TOLERANCE_MS = 1500L

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "MijiaCountdownTimer").apply { isDaemon = true }
    }
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MijiaCountdownWorker").apply { isDaemon = true }
    }
    private val activeTasks = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val restored = AtomicBoolean(false)

    @Synchronized
    fun schedulePowerOff(
        context: Context,
        did: String,
        minutes: Int,
        hwSiid: Int = 0,
        hwPiid: Int = 0,
        hwMaxMinutes: Int = 0,
        hwUnitSeconds: Boolean = false,
    ): Int {
        val appCtx = context.applicationContext
        activeTasks.remove(did)?.cancel(false)
        val map = MijiaStore.getCountdownDeadlines(appCtx)
        if (minutes <= 0) {
            map.remove(did)
            MijiaStore.saveCountdownDeadlines(appCtx, map)
            notifySysUiNextDeadline(appCtx, map.values.minOrNull() ?: 0L)
            if (hwSiid > 0 && hwPiid > 0) {
                worker.execute { MijiaCloudClient.setProperty(appCtx, did, hwSiid, hwPiid, 0) }
            }
            TraceLogger.write("Countdown", "已取消倒计时关机 did=$did", appCtx)
            return 0
        }

        val deadline = System.currentTimeMillis() + minutes * 60_000L
        map[did] = deadline
        MijiaStore.saveCountdownDeadlines(appCtx, map)
        armInProcessTimer(appCtx, did, deadline)
        notifySysUiNextDeadline(appCtx, map.values.minOrNull() ?: deadline)

        if (hwSiid > 0 && hwPiid > 0 && (hwMaxMinutes <= 0 || minutes <= hwMaxMinutes)) {
            val hwVal = if (hwUnitSeconds) minutes * 60 else minutes
            worker.execute { MijiaCloudClient.setProperty(appCtx, did, hwSiid, hwPiid, hwVal) }
        }
        TraceLogger.write("Countdown", "已设置倒计时关机 did=$did, minutes=$minutes", appCtx)
        return minutes
    }

    fun restorePersistedCountdowns(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (!restored.compareAndSet(false, true)) return
        worker.execute { evalDuePersistedCountdowns(appCtx) }
    }

    fun evalDuePersistedCountdowns(context: Context): Long {
        val due = mutableListOf<String>()
        val next = synchronized(this) { collectDue(context, due) }
        due.forEach { executePowerOffNow(context.applicationContext, it) }
        return next
    }

    private fun collectDue(context: Context, dueDids: MutableList<String>): Long {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val map = MijiaStore.getCountdownDeadlines(appCtx)
        if (map.isEmpty()) return 0L

        val remaining = LinkedHashMap<String, Long>()

        for ((did, deadline) in map) {
            when {
                deadline <= now + DUE_TOLERANCE_MS -> {
                    activeTasks.remove(did)?.cancel(false)
                    if (now - deadline <= STALE_OVERDUE_MS) {
                        dueDids.add(did)
                    }
                }
                else -> {
                    remaining[did] = deadline
                    armInProcessTimer(appCtx, did, deadline)
                }
            }
        }

        MijiaStore.saveCountdownDeadlines(appCtx, remaining)
        val nextDeadline = remaining.values.minOrNull() ?: 0L
        notifySysUiNextDeadline(appCtx, nextDeadline)

        return nextDeadline
    }

    private fun armInProcessTimer(appCtx: Context, did: String, deadline: Long) {
        activeTasks.remove(did)?.cancel(false)
        val delayMs = (deadline - System.currentTimeMillis()).coerceAtLeast(100L)
        activeTasks[did] = scheduler.schedule({
            worker.execute { evalDuePersistedCountdowns(appCtx) }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun executePowerOffNow(appCtx: Context, did: String) {
        val dev = MijiaStore.findDevice(appCtx, did) ?: return
        if (SafetyLockManager.isDeviceProtected(appCtx, dev) || did in MijiaStore.getCountdownDeadlines(appCtx)) return
        val res = MijiaCloudClient.controlDevicePower(appCtx, dev, targetOn = false)
        TraceLogger.write(
            "Countdown",
            "倒计时到期关机 did=$did (${dev.name}) result=${if (res.isSuccess) "OK" else res.exceptionOrNull()?.message}",
            appCtx,
        )
        runCatching {
            appCtx.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null)
        }
    }

    private fun notifySysUiNextDeadline(appCtx: Context, nextDeadlineMs: Long) {
        val intent = Intent(ProviderContract.ACTION_SCHEDULE_SYSUI_COUNTDOWN).apply {
            setPackage("com.android.systemui")
            putExtra("nextDeadlineMs", nextDeadlineMs)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching { appCtx.sendBroadcast(intent) }
    }
}
