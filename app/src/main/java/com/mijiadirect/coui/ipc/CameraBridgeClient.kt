package com.mijiadirect.coui.ipc

import com.mijiadirect.coui.core.model.baseDeviceId
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.view.Surface
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object CameraBridgeClient {
    data class PendingMijiaOpen(
        val reqId: Long,
        val did: String,
        val model: String,
        val name: String,
        val uid: String,
        val expiresAtElapsedMs: Long,
    )

    @Volatile
    private var mainBridgeBinder: IBinder? = null

    private val subProcBinders = ConcurrentHashMap<String, IBinder>()
    private val waiters = ConcurrentHashMap.newKeySet<CountDownLatch>()
    private val reqIdGen = AtomicLong(1L)

    @Volatile
    private var pendingOpen: PendingMijiaOpen? = null

    fun registerMainBinder(binder: IBinder?) {
        if (binder == null || !binder.isBinderAlive) return
        mainBridgeBinder = binder
        runCatching {
            binder.linkToDeath({
                if (mainBridgeBinder === binder) mainBridgeBinder = null
            }, 0)
        }
        waiters.forEach { it.countDown() }
        waiters.clear()
    }

    fun registerSubBinder(key: String, binder: IBinder?) {
        if (key.isBlank() || binder == null || !binder.isBinderAlive) return
        subProcBinders[key] = binder
        runCatching {
            binder.linkToDeath({ subProcBinders.remove(key, binder) }, 0)
        }
    }

    fun getAliveMainBinder(): IBinder? =
        mainBridgeBinder?.takeIf { it.isBinderAlive }

    fun getAliveSubBinders(): Map<String, IBinder> =
        subProcBinders.filterValues { it.isBinderAlive }

    fun ensureBridgeBlocking(context: Context, timeoutMs: Long = 3500L): IBinder? {
        getAliveMainBinder()?.let { return it }
        val latch = CountDownLatch(1)
        waiters.add(latch)
        try {
            getAliveMainBinder()?.let { return it }
            wakeSmartHomeForBridge(context)
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            waiters.remove(latch)
        }
        return getAliveMainBinder()
    }

    fun wakeSmartHomeForBridge(context: Context) {
        runCatching {
            context.sendBroadcast(
                Intent(ProviderContract.ACTION_WAKE_SMARTHOME)
                    .setPackage("com.android.systemui")
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
            context.sendBroadcast(
                Intent(ProviderContract.ACTION_PING_CAMERA_BRIDGE)
                    .setPackage("com.xiaomi.smarthome")
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        }
    }

    fun holdSmartHomeSession(context: Context, hold: Boolean) {
        runCatching {
            context.sendBroadcast(
                Intent(ProviderContract.ACTION_HOLD_SMARTHOME_SESSION)
                    .setPackage("com.android.systemui")
                    .putExtra("hold", hold)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            )
        }
    }

    fun extendSubProcKeepAlive(active: Boolean) {
        for ((_, b) in getAliveSubBinders()) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                b.transact(if (active) 1 else 2, data, reply, IBinder.FLAG_ONEWAY)
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun fetchSnapshotBytes(context: Context, did: String): ByteArray? {
        val b = getAliveMainBinder() ?: ensureBridgeBlocking(context, 1800L) ?: return null
        return transactBytes(b, ProviderContract.BRIDGE_CMD_GET_SNAPSHOT) { it.writeString(did) }
    }

    fun startStream(
        context: Context,
        dev: MijiaDevice,
        surface: Surface,
        quality: Int,
        mute: Boolean,
        callbackBinder: IBinder? = null,
    ): Boolean {
        val b = getAliveMainBinder() ?: ensureBridgeBlocking(context, 3200L) ?: return false
        holdSmartHomeSession(context, true)
        extendSubProcKeepAlive(true)
        val started = transactBool(b, ProviderContract.BRIDGE_CMD_START_STREAM) { p ->
            p.writeString(dev.baseDid)
            p.writeString(dev.model)
            p.writeString(dev.name)
            p.writeInt(quality)
            p.writeInt(if (mute) 1 else 0)
            surface.writeToParcel(p, 0)
            p.writeStrongBinder(callbackBinder)
        }
        if (!started) {
            extendSubProcKeepAlive(false)
            holdSmartHomeSession(context, false)
        }
        return started
    }

    fun updateSurface(did: String, surface: Surface): Boolean {
        val b = getAliveMainBinder() ?: return false
        return transactBool(b, ProviderContract.BRIDGE_CMD_UPDATE_SURFACE) { p ->
            p.writeString(baseDeviceId(did))
            surface.writeToParcel(p, 0)
        }
    }

    fun setMute(did: String, mute: Boolean): Boolean {
        val b = getAliveMainBinder() ?: return false
        return transactBool(b, ProviderContract.BRIDGE_CMD_SET_MUTE) { p ->
            p.writeString(baseDeviceId(did))
            p.writeInt(if (mute) 1 else 0)
        }
    }

    fun sendPtz(did: String, direction: Int): Boolean {
        val b = getAliveMainBinder() ?: return false
        return transactBool(b, ProviderContract.BRIDGE_CMD_PTZ) { p ->
            p.writeString(baseDeviceId(did))
            p.writeInt(direction)
        }
    }

    fun stopStream(context: Context, did: String) {
        getAliveMainBinder()?.let { b ->
            transactBool(b, ProviderContract.BRIDGE_CMD_STOP_STREAM) { p ->
                p.writeString(baseDeviceId(did))
            }
        }
        extendSubProcKeepAlive(false)
        holdSmartHomeSession(context, false)
    }

    fun callSmartHomeApi(
        path: String,
        jsonBody: String,
        context: Context? = null,
        model: String = "",
    ): String? {
        val b = getAliveMainBinder()
            ?: (context?.let { ensureBridgeBlocking(it, 1800L) })
            ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeString(path)
            data.writeString(jsonBody)
            data.writeString(model)
            if (b.transact(ProviderContract.BRIDGE_CMD_SMART_HOME_API, data, reply, 0)) {
                reply.readException()
                reply.readString()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun armPendingMijiaOpen(context: Context, dev: MijiaDevice): Long {
        val uid = MijiaStore.getAuthState(context).uid
        val id = reqIdGen.incrementAndGet()
        pendingOpen = PendingMijiaOpen(
            reqId = id,
            did = dev.baseDid,
            model = dev.model,
            name = dev.name,
            uid = uid,
            expiresAtElapsedMs = SystemClock.elapsedRealtime() + 12_000L,
        )
        return id
    }

    fun fillPendingOpenBundle(target: Bundle) {
        val p = pendingOpen
        if (p != null && SystemClock.elapsedRealtime() <= p.expiresAtElapsedMs) {
            target.putBoolean("has_pending_open", true)
            target.putString("pending_open_did", p.did)
            target.putString("pending_open_model", p.model)
            target.putString("pending_open_name", p.name)
            target.putString("pending_open_uid", p.uid)
            target.putLong("pending_open_req_id", p.reqId)
        } else {
            target.putBoolean("has_pending_open", false)
        }
    }

    fun ackPendingOpen(reqId: Long) {
        if (pendingOpen?.reqId == reqId) pendingOpen = null
    }

    fun launchMijiaNativeDeviceDetail(context: Context, dev: MijiaDevice): Boolean {
        val uid = MijiaStore.getAuthState(context).uid
        armPendingMijiaOpen(context, dev)
        getAliveMainBinder()?.let { b ->
            transactBool(b, ProviderContract.BRIDGE_CMD_PREPARE_FULLSCREEN) { p ->
                p.writeString(dev.baseDid)
                p.writeString(dev.model)
                p.writeString(dev.name)
            }
        }
        val uri = Uri.parse("mihome://device?uid=$uid&did=${dev.baseDid}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.xiaomi.smarthome")
            putExtra("user_id", uid)
            putExtra("device_id", dev.baseDid)
            putExtra("did", dev.baseDid)
            putExtra("mijia_direct_guard_blank", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure {
            TraceLogger.write("CameraBridge", "跳转米家设备页失败: ${it.message}", context)
        }.getOrDefault(false)
    }

    private fun transactBool(binder: IBinder, code: Int, write: (Parcel) -> Unit): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            write(data)
            if (binder.transact(code, data, reply, 0)) {
                reply.readException()
                reply.readInt() == 1
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun transactBytes(binder: IBinder, code: Int, write: (Parcel) -> Unit): ByteArray? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            write(data)
            if (binder.transact(code, data, reply, 0)) {
                reply.readException()
                reply.createByteArray()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
