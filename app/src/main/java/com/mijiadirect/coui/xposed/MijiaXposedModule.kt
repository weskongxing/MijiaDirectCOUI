package com.mijiadirect.coui.xposed

import android.app.Application
import com.mijiadirect.coui.xposed.breeno.BreenoVoiceHook
import com.mijiadirect.coui.xposed.mydevices.MyDevicesHook
import com.mijiadirect.coui.xposed.smarthome.SmartHomeHook
import com.mijiadirect.coui.xposed.systemui.SystemUiHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

class MijiaXposedModule : XposedModule() {

    companion object {
        private val sysUiHooked = AtomicBoolean(false)
        private val breenoHooked = AtomicBoolean(false)
        private val smartHomeHooked = AtomicBoolean(false)
    }

    private var processName = ""

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        XposedHookHelper.module = this
        processName = param.processName
        XposedHookHelper.logInfo(
            "Init",
            "Loaded in process=${param.processName}, framework=$frameworkName($frameworkVersionCode) API=$apiVersion",
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        XposedHookHelper.module = this
        if (!param.isFirstPackage) return
        val pkg = param.packageName
        val cl = param.classLoader

        when (pkg) {
            "com.heytap.mydevices" -> {
                XposedHookHelper.logInfo("Init", "Installing MyDevicesHook directly for $pkg")
                MyDevicesHook.install(cl)
            }
            "com.android.systemui" -> {
                hookApplicationOnCreateOnce(sysUiHooked, "SystemUI") { app ->
                    SystemUiHook.install(app, cl)
                }
            }
            "com.heytap.speechassist", "com.coloros.speechassist", "com.oplus.ovoicemanager" -> {
                hookApplicationOnCreateOnce(breenoHooked, "Breeno-$pkg") { app ->
                    BreenoVoiceHook.install(app, cl)
                }
            }
            "com.xiaomi.smarthome" -> {
                if (processName != pkg && !processName.startsWith("$pkg:camera")) return
                hookApplicationOnCreateOnce(smartHomeHooked, "SmartHome") { app ->
                    SmartHomeHook.install(app, cl)
                }
            }
        }
    }

    private fun hookApplicationOnCreateOnce(
        guard: AtomicBoolean,
        label: String,
        onReady: (Application) -> Unit,
    ) {
        val onCreate = ReflectCache.findMethod(Application::class.java, "onCreate") ?: return
        XposedHookHelper.hookAfter(onCreate) { chain, result ->
            val app = chain.thisObject as? Application
            if (app != null && guard.compareAndSet(false, true)) {
                XposedHookHelper.logInfo("Init", "Application.onCreate triggered for $label")
                runCatching { onReady(app) }.onFailure {
                    XposedHookHelper.logError("Init", "$label hook install failed: ${it.message}", it)
                }
            }
            result
        }
    }
}
