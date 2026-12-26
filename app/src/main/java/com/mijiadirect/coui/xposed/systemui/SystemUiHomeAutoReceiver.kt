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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SystemUiHomeAutoReceiver {
    private const val REQ_CODE_HOME_BOUNDARY = 19786
    private const val REQ_CODE_COUNTDOWN = 5063492
    private const val PASSIVE_DEBOUNCE_MS = 3500L

    private val registered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MijiaSysUiHomeAuto").apply { isDaemon = true }
    }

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

    @Volatile
    private var hasTimeRules = false

    @Volatile
    private var pendingLeaveActive = false

    @SuppressLint("MissingPermission")
    fun register(context: Context) {
        val appCtx = context.applicationContext
        if (!registered.compareAndSet(false, true)) return

        // 1. Wi-Fi NetworkCallback
        runCatching {
            val cm = appCtx.getSystemService(ConnectivityManager::class.java)
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm?.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wifiConnected = true
                    refreshWifiMeta(appCtx)
                    triggerEval(appCtx, "wifi_available", immediate = true)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val info = caps.transportInfo as? WifiInfo
                    val ssid = info?.ssid?.trim('"').orEmpty()
                    val bssid = info?.bssid.orEmpty()
                    val changed = !wifiConnected || (ssid.isNotBlank() && ssid != currentSsid) || (bssid.isNotBlank() && bssid != currentBssid)
                    wifiConnected = true
                    if (ssid.isNotBlank() && ssid != "<unknown ssid>") currentSsid = ssid
                    if (bssid.isNotBlank()) currentBssid = bssid
                    if (changed) triggerEval(appCtx, "wifi_caps", immediate = false)
                }

                override fun onLost(network: Network) {
                    wifiConnected = false
                    currentSsid = ""
                    currentBssid = ""
                    mainHandler.postDelayed({
                        triggerEval(appCtx, "wifi_lost", immediate = true)
                    }, 600L)
                }
            })
        }

        // 2. Passive LocationListener (zero active GPS drain)
        runCatching {
            val lm = appCtx.getSystemService(LocationManager::class.java)
            lastLocation = pickBestLastKnownLocation(lm)
            lm?.requestLocationUpdates(
                LocationManager.PASSIVE_PROVIDER,
                60_000L,
                40f,
                LocationListener { loc ->
                    lastLocation = loc
                    triggerEval(appCtx, "passive_loc", immediate = false)
                },
                Looper.getMainLooper(),
            )
        }

        // 3. System + Internal BroadcastReceiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
            @Suppress("DEPRECATION")
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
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
                        Intent.ACTION_TIME_TICK -> {
                            if (masterEnabled && (hasTimeRules || pendingLeaveActive)) {
                                triggerEval(appCtx, "time_tick", immediate = false)
                            }
                        }
                        else -> {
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
            val ssid = info?.ssid?.trim('"').orEmpty()
            val bssid = info?.bssid.orEmpty()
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

    private fun triggerEval(appCtx: Context, reason: String, immediate: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!immediate && now - lastEvalTriggerMs < PASSIVE_DEBOUNCE_MS) return
        lastEvalTriggerMs = now
        worker.execute {
            val loc = lastLocation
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
            ) ?: return@execute
            masterEnabled = resp.getBoolean("masterEnabled", false)
            hasTimeRules = resp.getBoolean("hasTimeRules", false)
            pendingLeaveActive = resp.getBoolean("pendingLeaveActive", false)
            val nextWakeDelayMs = resp.getLong("nextWakeDelayMs", 0L)
            scheduleBoundaryAlarm(appCtx, nextWakeDelayMs)
        }
    }

    private fun scheduleBoundaryAlarm(appCtx: Context, delayMs: Long) {
        val am = appCtx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            appCtx,
            REQ_CODE_HOME_BOUNDARY,
            Intent(ProviderContract.ACTION_SYSUI_HOME_BOUNDARY_ALARM).setPackage("com.android.systemui"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (delayMs <= 0L) {
            runCatching { am.cancel(pi) }
            return
        }
        val triggerAt = System.currentTimeMillis() + delayMs.coerceIn(5_000L, 12 * 3600_000L)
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

    fun scheduleCountdownExactAlarm(appCtx: Context, nextDeadlineMs: Long) {
        val am = appCtx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            appCtx,
            REQ_CODE_COUNTDOWN,
            Intent(ProviderContract.ACTION_SYSUI_COUNTDOWN_ALARM).setPackage("com.android.systemui"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (nextDeadlineMs <= 0L) {
            runCatching { am.cancel(pi) }
            return
        }
        val triggerAt = maxOf(nextDeadlineMs, System.currentTimeMillis() + 500L)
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
