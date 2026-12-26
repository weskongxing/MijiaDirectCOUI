package com.mijiadirect.coui.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.lang.reflect.Modifier

object XposedHookHelper {
    private const val TAG = "MijiaDirectXposed"

    @Volatile
    lateinit var module: XposedModule

    fun logInfo(tag: String, msg: String) {
        if (::module.isInitialized) {
            runCatching { module.log(Log.INFO, "$TAG-$tag", msg) }
        }
        runCatching { Log.i("$TAG-$tag", msg) }
    }

    fun logError(tag: String, msg: String, tr: Throwable? = null) {
        if (::module.isInitialized) {
            runCatching {
                if (tr != null) module.log(Log.ERROR, "$TAG-$tag", msg, tr)
                else module.log(Log.ERROR, "$TAG-$tag", msg)
            }
        }
        runCatching { Log.e("$TAG-$tag", msg, tr) }
    }

    fun hook(
        executable: Executable,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        hooker: XposedInterface.Hooker,
    ): XposedInterface.HookHandle? {
        if (!::module.isInitialized) return null
        return runCatching {
            module.hook(executable)
                .setPriority(priority)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
        }.onFailure {
            logError("Hook", "Failed to hook ${executable.declaringClass.name}.${executable.name}: ${it.message}")
        }.getOrNull()
    }

    fun hookBefore(
        executable: Executable,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        block: (XposedInterface.Chain) -> BeforeAction,
    ): XposedInterface.HookHandle? = hook(executable, priority) { chain ->
        when (val action = block(chain)) {
            is BeforeAction.Proceed -> chain.proceed()
            is BeforeAction.ProceedWithArgs -> chain.proceed(action.args)
            is BeforeAction.ReturnNow -> action.result
        }
    }

    fun hookAfter(
        executable: Executable,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        block: (XposedInterface.Chain, Any?) -> Any?,
    ): XposedInterface.HookHandle? = hook(executable, priority) { chain ->
        val result = chain.proceed()
        block(chain, result)
    }

    fun hookAllMethods(
        clazz: Class<*>,
        methodName: String,
        hooker: XposedInterface.Hooker,
    ): Int {
        var count = 0
        for (m in clazz.declaredMethods) {
            if (m.name == methodName && !Modifier.isAbstract(m.modifiers)) {
                if (hook(m, hooker = hooker) != null) count++
            }
        }
        return count
    }

    fun hookAllConstructors(
        clazz: Class<*>,
        hooker: XposedInterface.Hooker,
    ): Int {
        var count = 0
        for (c: Constructor<*> in clazz.declaredConstructors) {
            if (hook(c, hooker = hooker) != null) count++
        }
        return count
    }

    fun hookMatchingMethods(
        clazz: Class<*>,
        predicate: (Method) -> Boolean,
        hooker: XposedInterface.Hooker,
    ): Int {
        var count = 0
        for (m in clazz.declaredMethods) {
            if (!Modifier.isAbstract(m.modifiers) && predicate(m)) {
                if (hook(m, hooker = hooker) != null) count++
            }
        }
        return count
    }

    sealed interface BeforeAction {
        data object Proceed : BeforeAction
        class ProceedWithArgs(val args: Array<Any?>) : BeforeAction
        class ReturnNow(val result: Any?) : BeforeAction
    }
}
