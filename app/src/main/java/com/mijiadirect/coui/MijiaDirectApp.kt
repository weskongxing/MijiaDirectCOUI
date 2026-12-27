package com.mijiadirect.coui

import android.app.Application
import com.mijiadirect.coui.engine.diag.TraceLogger
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class XposedRuntimeStatus(
    val bound: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val frameworkVersionCode: Long = 0L,
    val apiVersion: Int = 0,
    val scope: List<String> = emptyList(),
    val runningProcesses: List<String> = emptyList(),
)

class MijiaDirectApp : Application(), XposedServiceHelper.OnServiceListener {

    companion object {
        @Volatile
        var xposedService: XposedService? = null
            private set

        private val _xposedStatus = MutableStateFlow(XposedRuntimeStatus())
        val xposedStatus: StateFlow<XposedRuntimeStatus> = _xposedStatus.asStateFlow()

        val RECOMMENDED_SCOPE: List<String> = listOf(
            "com.android.systemui",
            "com.heytap.mydevices",
            "com.heytap.speechassist",
            "com.xiaomi.smarthome",
        )

        fun refreshXposedStatus() {
            val svc = xposedService
            if (svc == null) {
                _xposedStatus.value = XposedRuntimeStatus(bound = false)
                return
            }
            val api = runCatching { svc.apiVersion }.getOrDefault(0)
            val targets = runCatching {
                if (svc.apiVersion >= XposedService.API_102) {
                    svc.runningTargets.map { it.processName }.distinct().sorted()
                } else emptyList()
            }.getOrDefault(emptyList())
            _xposedStatus.value = XposedRuntimeStatus(
                bound = true,
                frameworkName = runCatching { svc.frameworkName }.getOrDefault("LSPosed"),
                frameworkVersion = runCatching { svc.frameworkVersion }.getOrDefault(""),
                frameworkVersionCode = runCatching { svc.frameworkVersionCode }.getOrDefault(0L),
                apiVersion = api,
                scope = runCatching { svc.scope }.getOrDefault(emptyList()),
                runningProcesses = targets,
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        appResources = resources
        TraceLogger.setContext(this)
        runCatching {
            XposedServiceHelper.registerListener(this)
        }.onFailure {
            TraceLogger.write("XposedService", "registerListener skipped: ${it.message}", this)
        }
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        refreshXposedStatus()
        TraceLogger.write(
            "XposedService",
            "Bound ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion}), scope=${runCatching { service.scope }.getOrDefault(emptyList())}",
            this,
        )
    }

    override fun onServiceDied(service: XposedService) {
        xposedService = null
        refreshXposedStatus()
        TraceLogger.write("XposedService", "XposedService died", this)
    }
}

// Android updates the application Resources when the app locale changes.
private lateinit var appResources: android.content.res.Resources
internal fun msg(id: Int): String = appResources.getString(id)
internal fun msg(id: Int, vararg args: Any?): String = appResources.getString(id, *args)
