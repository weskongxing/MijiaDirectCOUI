package com.mijiadirect.coui.xposed.systemui

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.XposedHookHelper
import com.mijiadirect.coui.core.idleWorkers
import java.util.concurrent.atomic.AtomicBoolean

object SystemUiHomeAutoReceiver {
    private const val REQ_CODE_HOME_BOUNDARY = 19786
    private const val REQ_CODE_COUNTDOWN = 5063492
    private const val PASSIVE_DEBOUNCE_MS = 3500L

    private val registered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = idleWorkers("MijiaSysUiHomeAuto")

    @Volatile
    private var wifiConnected = false

    @Volatile
    private var currentSsid = ""

    @Volatile
    private var currentBssid = ""

    @Volatile
    private var lastLocation: Location? = null

    @Volatile
    private var lastEvalTriggerMs = 0L

    @Volatile
    private var masterEnabled = false

    private var wifiCallback: ConnectivityManager.NetworkCallback? = null
    private var locationListener: LocationListener? = null

    // Configuration changes are broadcast explicitly. Keep no passive subscriptions
    // while automation is off, and never request an active GPS fix.
    @SuppressLint("MissingPermission")
    private fun updateSubscriptions(ctx: Context, geofence: Boolean) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        if (!masterEnabled) {
            wifiCallback?.let { runCatching { cm?.unregisterNetworkCallback(it) } }
            wifiCallback = null
        } else if (wifiCallback == null && cm != null) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (wifiCallback !== this) return
                    wifiConnected = true
                    refreshWifiMeta(ctx)
                    triggerEval(ctx, "wifi_available", immediate = true)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (wifiCallback !== this) return
                    val info = caps.transportInfo as? WifiInfo ?: return
                    val ssid = info.ssid?.trim('"').orEmpty()
                    val bssid = info.bssid.orEmpty()
                    val oldSsid = currentSsid
                    val oldBssid = currentBssid
                    if (ssid.isNotBlank() && ssid != "<unknown ssid>") currentSsid = ssid
                    if (bssid.isNotBlank() && bssid != "02:00:00:00:00:00") currentBssid = bssid
                    if (oldSsid != currentSsid || oldBssid != currentBssid)
                        triggerEval(ctx, "wifi_caps", immediate = true)
                }

                override fun onLost(network: Network) {
                    if (wifiCallback !== this) return
                    wifiConnected = false
                    currentSsid = ""
                    currentBssid = ""
                    mainHandler.postDelayed({
                        if (wifiCallback === this && !wifiConnected) triggerEval(ctx, "wifi_lost", true)
                    }, 600L)
                }
            }
            runCatching {
                val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                cm.registerNetworkCallback(req, callback, mainHandler)
                wifiCallback = callback
            }
        }

        val lm = ctx.getSystemService(LocationManager::class.java)
        if (!masterEnabled || !geofence) {
            locationListener?.let { runCatching { lm?.removeUpdates(it) } }
            locationListener = null
            lastLocation = null
        } else if (locationListener == null && lm != null) {
            val listener = LocationListener { loc ->
                if (locationListener != null) {
                    lastLocation = loc
                    triggerEval(ctx, "passive_loc", false)
                }
            }
            runCatching {
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 60_000L, 40f, listener, Looper.getMainLooper())
                locationListener = listener
            }
        }
    }

    fun register(context: Context) {
        val appCtx = context.applicationContext
        if (!registered.compareAndSet(false, true)) return

        // Time rules and delayed departures already have a dedicated boundary alarm.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(ProviderContract.ACTION_EVAL_HOME_AUTOMATION)
            addAction(ProviderContract.ACTION_SYSUI_HOME_BOUNDARY_ALARM)
            addAction(ProviderContract.ACTION_SCHEDULE_SYSUI_COUNTDOWN)
            addAction(ProviderContract.ACTION_SYSUI_COUNTDOWN_ALARM)
        }
        runCatching {
            appCtx.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    when (action) {
                        ProviderContract.ACTION_SCHEDULE_SYSUI_COUNTDOWN -> {
                            if (HostProviderBridge.isTrustedBroadcastSender(appCtx, this)) {
                                val next = intent.getLongExtra("nextDeadlineMs", 0L)
                                scheduleCountdownExactAlarm(appCtx, next)
                            }
                        }
                        ProviderContract.ACTION_SYSUI_COUNTDOWN_ALARM -> {
                            worker.execute {
                                val res = HostProviderBridge.callFromSysUiWithTileWake(
                                    appCtx,
                                    ProviderContract.METHOD_SYSUI_EVAL_PERSISTED_COUNTDOWNS,
                                    null,
                                    null,
                                )
                                val next = res?.getLong("nextDeadlineMs", 0L) ?: 0L
                                scheduleCountdownExactAlarm(appCtx, next)
                            }
                        }
                        ProviderContract.ACTION_EVAL_HOME_AUTOMATION,
                        ProviderContract.ACTION_SYSUI_HOME_BOUNDARY_ALARM,
                        -> {
                            refreshWifiMeta(appCtx)
                            triggerEval(appCtx, intent.getStringExtra("reason") ?: action, immediate = true)
                        }
                        else -> {
                            if (!masterEnabled) return
                            refreshWifiMeta(appCtx)
                            triggerEval(appCtx, action, immediate = false)
                        }
                    }
                }
            }, filter, Context.RECEIVER_EXPORTED)
        }

        // Boot evaluation after 2500ms
        mainHandler.postDelayed({
            refreshWifiMeta(appCtx)
            triggerEval(appCtx, "sysui_boot", immediate = true)
        }, 2500L)
        XposedHookHelper.logInfo("SysUiHomeAuto", "Registered 24/7 HomeAutomation & Countdown alarm engine")
    }

    @Suppress("DEPRECATION")
    private fun refreshWifiMeta(ctx: Context) {
        runCatching {
            val wm = ctx.getSystemService(WifiManager::class.java)
            val info = wm?.connectionInfo
            if (info == null || info.networkId < 0) {
                wifiConnected = false
                currentSsid = ""
                currentBssid = ""
                return@runCatching
            }
            val ssid = info.ssid?.trim('"').orEmpty()
            val bssid = info.bssid.orEmpty()
            if (ssid.isNotBlank() && ssid != "<unknown ssid>") {
                wifiConnected = true
                currentSsid = ssid
            }
            if (bssid.isNotBlank() && bssid != "02:00:00:00:00:00") {
                currentBssid = bssid
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pickBestLastKnownLocation(lm: LocationManager?): Location? {
        if (lm == null) return null
        val providers = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) best = loc
        }
        return best
    }

    private fun triggerEval(appCtx: Context, reason: String, immediate: Boolean, retry: Boolean = true) {
        val now = SystemClock.elapsedRealtime()
        if (!immediate && now - lastEvalTriggerMs < PASSIVE_DEBOUNCE_MS) return
        lastEvalTriggerMs = now
        worker.execute {
            val loc = lastLocation ?: if (reason == "anchor_loc" || reason == "manual_user_eval" ||
                reason == "app_config_update" || reason == "sysui_boot" || reason == "backup_restored")
                pickBestLastKnownLocation(appCtx.getSystemService(LocationManager::class.java)) else null
            val extras = Bundle().apply {
                putBoolean("fromSysUi", true)
                putBoolean("wifiConnected", wifiConnected)
                putString("ssid", currentSsid)
                putString("bssid", currentBssid)
                if (loc != null) {
                    putBoolean("hasLocation", true)
                    putDouble("lat", loc.latitude)
                    putDouble("lon", loc.longitude)
                }
            }
            val resp = HostProviderBridge.callFromSysUiWithTileWake(
                appCtx,
                ProviderContract.METHOD_SYSUI_EVAL_HOME_AUTOMATION,
                reason,
                extras,
            )
            // Recover a missed alarm after a transient provider failure without minute polling.
            if (resp?.getBoolean("ok") != true) {
                if (retry) mainHandler.postDelayed({ triggerEval(appCtx, reason, true, false) }, 10_000L)
                return@execute
            }
            mainHandler.post {
                masterEnabled = resp.getBoolean("masterEnabled")
                updateSubscriptions(appCtx, resp.getBoolean("geofenceEnabled"))
            }
            val nextWakeDelayMs = resp.getLong("nextWakeDelayMs", 0L)
            scheduleBoundaryAlarm(appCtx, nextWakeDelayMs)
        }
    }

    private fun scheduleBoundaryAlarm(ctx: Context, delayMs: Long) =
        scheduleAlarm(ctx, REQ_CODE_HOME_BOUNDARY, ProviderContract.ACTION_SYSUI_HOME_BOUNDARY_ALARM,
            if (delayMs <= 0) 0 else System.currentTimeMillis() + delayMs)

    fun scheduleCountdownExactAlarm(ctx: Context, nextDeadlineMs: Long) =
        scheduleAlarm(ctx, REQ_CODE_COUNTDOWN, ProviderContract.ACTION_SYSUI_COUNTDOWN_ALARM, nextDeadlineMs)

    private fun scheduleAlarm(ctx: Context, code: Int, action: String, deadline: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(ctx, code, Intent(action).setPackage("com.android.systemui"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (deadline <= 0L) {
            runCatching { am.cancel(pi) }
            return
        }
        val triggerAt = maxOf(deadline, System.currentTimeMillis() + 500L)
        runCatching {
            if (am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }.onFailure {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
        }
    }
}
