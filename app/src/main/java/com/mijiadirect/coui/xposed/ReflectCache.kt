package com.mijiadirect.coui.xposed

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

object ReflectCache {
    private val fieldCache: MutableMap<Class<*>, ConcurrentHashMap<String, Field>> =
        Collections.synchronizedMap(WeakHashMap())
    private val methodCache: MutableMap<Class<*>, ConcurrentHashMap<String, Method>> =
        Collections.synchronizedMap(WeakHashMap())

    fun findClassOrNull(name: String, classLoader: ClassLoader?): Class<*>? =
        runCatching { Class.forName(name, false, classLoader) }.getOrNull()

    fun findField(clazz: Class<*>, name: String): Field? {
        val map = fieldCache.getOrPut(clazz) { ConcurrentHashMap() }
        map[name]?.let { return it }
        var cur: Class<*>? = clazz
        var depth = 0
        while (cur != null && depth < 6) {
            runCatching {
                val f = cur.getDeclaredField(name)
                f.isAccessible = true
                if (map.size < 64) map[name] = f
                return f
            }
            cur = cur.superclass
            depth++
        }
        return null
    }

    fun getFieldQuiet(target: Any?, name: String): Any? {
        if (target == null) return null
        val f = findField(target.javaClass, name) ?: return null
        return runCatching { f.get(target) }.getOrNull()
    }

    fun getStaticFieldQuiet(clazz: Class<*>, name: String): Any? {
        val f = findField(clazz, name) ?: return null
        return runCatching { f.get(null) }.getOrNull()
    }

    fun setFieldQuiet(target: Any?, name: String, value: Any?): Boolean {
        if (target == null) return false
        val f = findField(target.javaClass, name) ?: return false
        return runCatching {
            f.set(target, value)
            true
        }.getOrDefault(false)
    }

    fun setStaticFieldQuiet(clazz: Class<*>, name: String, value: Any?): Boolean {
        val f = findField(clazz, name) ?: return false
        return runCatching {
            f.set(null, value)
            true
        }.getOrDefault(false)
    }

    fun findMethod(clazz: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        val key = "$name(${paramTypes.joinToString(",") { it.name }})"
        val map = methodCache.getOrPut(clazz) { ConcurrentHashMap() }
        map[key]?.let { return it }
        var cur: Class<*>? = clazz
        var depth = 0
        while (cur != null && depth < 6) {
            runCatching {
                val m = cur.getDeclaredMethod(name, *paramTypes)
                m.isAccessible = true
                if (map.size < 64) map[key] = m
                return m
            }
            cur = cur.superclass
            depth++
        }
        return null
    }

    fun invokeQuiet(target: Any?, name: String, vararg args: Any?): Any? {
        if (target == null) return null
        return invokeOnClass(target.javaClass, target, name, args)
    }

    fun invokeStaticQuiet(clazz: Class<*>, name: String, vararg args: Any?): Any? =
        invokeOnClass(clazz, null, name, args)

    private fun invokeOnClass(clazz: Class<*>, target: Any?, name: String, args: Array<out Any?>): Any? {
        var cur: Class<*>? = clazz
        var depth = 0
        while (cur != null && depth < 6) {
            val candidates = cur.declaredMethods.filter { it.name == name && it.parameterCount == args.size }
            for (m in candidates) {
                if (paramsMatch(m.parameterTypes, args)) {
                    m.isAccessible = true
                    return runCatching { m.invoke(target, *args) }.getOrNull()
                }
            }
            cur = cur.superclass
            depth++
        }
        return null
    }

    fun resolveSingleton(clazz: Class<*>): Any? {
        for (name in listOf("INSTANCE", "sInstance", "instance", "a")) {
            val v = getStaticFieldQuiet(clazz, name)
            if (v != null && clazz.isInstance(v)) return v
        }
        for (m in clazz.declaredMethods) {
            if (Modifier.isStatic(m.modifiers) && m.parameterCount == 0 && clazz.isAssignableFrom(m.returnType)) {
                m.isAccessible = true
                val v = runCatching { m.invoke(null) }.getOrNull()
                if (v != null) return v
            }
        }
        return null
    }

    fun findEnumConstant(enumClass: Class<*>?, vararg names: String): Any? {
        val constants = enumClass?.enumConstants ?: return null
        for (n in names) {
            constants.firstOrNull { (it as? Enum<*>)?.name.equals(n, ignoreCase = true) }?.let { return it }
        }
        return constants.firstOrNull()
    }

    /**
     * Flexibly instantiates classes whose constructor signatures evolve across ColorOS versions
     * (e.g. QuickCardDeviceData, PanelDevice) by trying 0-arg first, then default-filling all params.
     */
    fun instantiateWithDefaults(clazz: Class<*>): Any? {
        runCatching {
            val ctor = clazz.getDeclaredConstructor()
            ctor.isAccessible = true
            return ctor.newInstance()
        }
        val ctors = clazz.declaredConstructors.sortedBy { it.parameterCount }
        for (ctor in ctors) {
            val args = ctor.parameterTypes.map { defaultValueForType(it) }.toTypedArray()
            val inst = runCatching {
                ctor.isAccessible = true
                ctor.newInstance(*args)
            }.getOrNull()
            if (inst != null) return inst
        }
        return null
    }

    fun defaultValueForType(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> false
        Int::class.javaPrimitiveType, Int::class.javaObjectType -> 0
        Long::class.javaPrimitiveType, Long::class.javaObjectType -> 0L
        Float::class.javaPrimitiveType, Float::class.javaObjectType -> 0f
        Double::class.javaPrimitiveType, Double::class.javaObjectType -> 0.0
        Short::class.javaPrimitiveType, Short::class.javaObjectType -> 0.toShort()
        Byte::class.javaPrimitiveType, Byte::class.javaObjectType -> 0.toByte()
        Char::class.javaPrimitiveType, Char::class.javaObjectType -> '\u0000'
        String::class.java, CharSequence::class.java -> ""
        List::class.java, Collection::class.java -> emptyList<Any>()
        Set::class.java -> emptySet<Any>()
        Map::class.java -> emptyMap<Any, Any>()
        else -> null
    }

    fun paramsMatch(paramTypes: Array<Class<*>>, args: Array<out Any?>): Boolean {
        if (paramTypes.size != args.size) return false
        for (i in paramTypes.indices) {
            val a = args[i]
            val pt = paramTypes[i]
            if (a == null) {
                if (pt.isPrimitive) return false
            } else {
                val boxed = boxPrimitive(pt)
                if (!boxed.isInstance(a)) return false
            }
        }
        return true
    }

    private fun boxPrimitive(c: Class<*>): Class<*> = when (c) {
        Boolean::class.javaPrimitiveType -> Boolean::class.javaObjectType
        Int::class.javaPrimitiveType -> Int::class.javaObjectType
        Long::class.javaPrimitiveType -> Long::class.javaObjectType
        Float::class.javaPrimitiveType -> Float::class.javaObjectType
        Double::class.javaPrimitiveType -> Double::class.javaObjectType
        Byte::class.javaPrimitiveType -> Byte::class.javaObjectType
        Short::class.javaPrimitiveType -> Short::class.javaObjectType
        Char::class.javaPrimitiveType -> Char::class.javaObjectType
        else -> c
    }

    fun findDeclaringClass(start: Class<*>, name: String, vararg paramTypes: Class<*>): Class<*>? {
        var cur: Class<*>? = start
        while (cur != null && cur != Any::class.java) {
            val hit = runCatching { cur.getDeclaredMethod(name, *paramTypes) }.getOrNull()
            if (hit != null) return cur
            cur = cur.superclass
        }
        return null
    }

    fun findBestConstructor(clazz: Class<*>, paramCount: Int): Constructor<*>? =
        clazz.declaredConstructors.firstOrNull { it.parameterCount == paramCount }?.apply { isAccessible = true }
}
