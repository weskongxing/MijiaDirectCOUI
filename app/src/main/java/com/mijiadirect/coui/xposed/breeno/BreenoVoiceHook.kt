package com.mijiadirect.coui.xposed.breeno

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import com.mijiadirect.coui.engine.voice.VoicePhonetics
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object BreenoVoiceHook {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool { r ->
        Thread(r, "MijiaBreenoExec").apply { isDaemon = true }
    }

    private val SUPPRESSED_NAMESPACES = setOf(
        "MyAI", "AIGC", "LLM", "Dialog", "Nlu", "Nlp", "Agent", "Skill", "Chat",
        "Iot", "IoT", "SmartHome", "Device", "System", "SystemMode", "SystemNetwork",
        "SystemScreen", "SystemSoundAndVibration", "SystemPower", "App", "AnalogClick",
        "SpeechSynthesizer", "Recommend", "Sms", "PhoneCall", "Ocr",
    )

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastMijiaVoiceAtMs = 0L

    private val claimedRecordIds = ConcurrentHashMap<String, Long>()
    private val nonMijiaRecordIds = ConcurrentHashMap<String, Long>()
    private val claimedRoomTimestamps = ConcurrentHashMap<String, Long>()
    private val claimedNormalizedQueries = ConcurrentHashMap<String, Pair<Long, String>>()
    private val turnTokenToRealRecordId = ConcurrentHashMap<String, String>()
    private val seenUserBeanHashes = ConcurrentHashMap<Int, Long>()
    private val seenUserUniqueIds = ConcurrentHashMap<String, Long>()
    private val ourInjectedBeanHashes = ConcurrentHashMap.newKeySet<Int>()
    private val ourInjectedUniqueIds = ConcurrentHashMap.newKeySet<String>()
    private val injectedReplyRecordIds = ConcurrentHashMap<String, Long>()

    @Volatile
    private var lastInjectedRoomReplyKey = ""

    @Volatile
    private var lastInjectedRoomReplyAtMs = 0L

    fun install(app: Application, cl: ClassLoader) {
        appContext = app.applicationContext
        HostProviderBridge.logToModule(app, "BreenoHook", "Installing BreenoVoiceHook in ${app.packageName}")

        // 1. Outbound MessageQueueManager + SendMessageHandler
        ReflectCache.findClassOrNull("com.heytap.speech.engine.connect.core.manager.MessageQueueManager", cl)?.let { mqm ->
            val hooked = XposedHookHelper.hookMatchingMethods(mqm, { m ->
                !Modifier.isStatic(m.modifiers) && m.returnType == Void.TYPE &&
                    (m.parameterCount == 4 || (m.parameterCount == 1 && List::class.java.isAssignableFrom(m.parameterTypes[0])))
            }) { chain ->
                val arg0 = chain.args.firstOrNull()
                if (interceptOutboundObject(cl, arg0)) return@hookMatchingMethods null
                chain.proceed()
            }
            XposedHookHelper.logInfo("BreenoHook", "Hooked MessageQueueManager methods: $hooked")
        }

        ReflectCache.findClassOrNull("com.heytap.speech.engine.connect.core.manager.MessageQueueManager\$SendMessageHandler", cl)?.let { handlerCls ->
            ReflectCache.findMethod(handlerCls, "handleMessage", Message::class.java)?.let { m ->
                XposedHookHelper.hookBefore(m) { chain ->
                    val msg = chain.args.firstOrNull() as? Message
                    if (msg != null && interceptOutboundObject(cl, msg.obj)) {
                        XposedHookHelper.BeforeAction.ReturnNow(null)
                    } else {
                        XposedHookHelper.BeforeAction.Proceed
                    }
                }
            }
        }

        // 2. Inbound MessageProcessor (manager.i / MessageProcessor / manager.[a-z])
        installInboundProcessorHooks(cl)

        // 3. AIChatDataCenter user bubble & answer bubble interception
        installAIChatDataCenterHooks(cl)
    }

    private fun installInboundProcessorHooks(cl: ClassLoader) {
        val candidates = mutableListOf(
            "com.heytap.speech.engine.connect.core.manager.i",
            "com.heytap.speech.engine.connect.core.manager.MessageProcessor",
        )
        for (c in 'a'..'z') {
            val name = "com.heytap.speech.engine.connect.core.manager.$c"
            if (name !in candidates) candidates.add(name)
        }
        var totalHooked = 0
        for (clsName in candidates) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            val count = XposedHookHelper.hookMatchingMethods(cls, { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.returnType == Void.TYPE &&
                    m.parameterCount == 2 &&
                    m.parameterTypes[0] == String::class.java &&
                    m.parameterTypes[1] == String::class.java
            }) { chain ->
                val rawJson = chain.args.getOrNull(1) as? String
                if (!rawJson.isNullOrBlank() && rawJson.contains("\"directives\"")) {
                    val outcome = filterInboundAndInterceptAsr(cl, rawJson)
                    when (outcome) {
                        is InboundFilterOutcome.Drop -> return@hookMatchingMethods null
                        is InboundFilterOutcome.Replace -> {
                            val newArgs = chain.args.toTypedArray()
                            newArgs[1] = outcome.filteredJson
                            return@hookMatchingMethods chain.proceed(newArgs)
                        }
                        is InboundFilterOutcome.Pass -> Unit
                    }
                }
                chain.proceed()
            }
            if (count > 0) {
                totalHooked += count
                XposedHookHelper.logInfo("BreenoHook", "Hooked inbound processor $clsName ($count methods)")
                if (clsName.endsWith(".i") || clsName.endsWith(".MessageProcessor")) break
            }
        }
        if (totalHooked == 0) {
            XposedHookHelper.logInfo("BreenoHook", "No inbound MessageProcessor matched in this version")
        }
    }

    private fun installAIChatDataCenterHooks(cl: ClassLoader) {
        val dcClass = ReflectCache.findClassOrNull("com.heytap.speechassist.aichat.AIChatDataCenter", cl) ?: return
        val beanClass = ReflectCache.findClassOrNull("com.heytap.speechassist.aichat.bean.AIChatViewBean", cl) ?: return
        val hooked = XposedHookHelper.hookMatchingMethods(dcClass, { m ->
            !Modifier.isStatic(m.modifiers) &&
                (m.returnType == Void.TYPE || m.returnType == Boolean::class.javaPrimitiveType) &&
                m.parameterTypes.any { pt ->
                    beanClass.isAssignableFrom(pt) ||
                        Collection::class.java.isAssignableFrom(pt) ||
                        Iterable::class.java.isAssignableFrom(pt)
                }
        }) { chain ->
            val args = chain.args
            for (arg in args) {
                if (arg == null) continue
                if (beanClass.isInstance(arg)) {
                    if (handleSingleChatBean(cl, arg)) {
                        val isBool = (chain.executable as? java.lang.reflect.Method)?.returnType == Boolean::class.javaPrimitiveType
                        return@hookMatchingMethods if (isBool) false else null
                    }
                } else if (arg is MutableCollection<*>) {
                    val it = arg.iterator()
                    var blockedAny = false
                    while (it.hasNext()) {
                        val item = it.next()
                        if (item != null && beanClass.isInstance(item) && handleSingleChatBean(cl, item)) {
                            runCatching { it.remove() }
                            blockedAny = true
                        }
                    }
                    if (blockedAny && arg.isEmpty()) {
                        val isBool = (chain.executable as? java.lang.reflect.Method)?.returnType == Boolean::class.javaPrimitiveType
                        return@hookMatchingMethods if (isBool) false else null
                    }
                }
            }
            chain.proceed()
        }
        XposedHookHelper.logInfo("BreenoHook", "Hooked AIChatDataCenter methods: $hooked")
    }

    private fun interceptOutboundObject(cl: ClassLoader, obj: Any?): Boolean {
        if (obj == null) return false
        if (obj is Iterable<*>) {
            var matchedAny = false
            for (item in obj) {
                if (inspectSingleOutboundMessage(cl, item)) matchedAny = true
            }
            return matchedAny
        }
        return inspectSingleOutboundMessage(cl, obj)
    }

    private fun inspectSingleOutboundMessage(cl: ClassLoader, msgObj: Any?): Boolean {
        if (msgObj == null) return false
        val events = ReflectCache.invokeQuiet(msgObj, "getEvents") as? Iterable<*> ?: return false
        val roomId = (ReflectCache.invokeQuiet(msgObj, "getRoomId") as? String).orEmpty()
        val recordId = (ReflectCache.invokeQuiet(msgObj, "getRecordId") as? String).orEmpty()
        for (ev in events) {
            if (ev == null) continue
            val header = ReflectCache.invokeQuiet(ev, "getHeader") ?: continue
            val ns = (ReflectCache.invokeQuiet(header, "getNamespace") as? String).orEmpty()
            val name = (ReflectCache.invokeQuiet(header, "getName") as? String).orEmpty()
            if (ns == "Nlp" && name == "Text") {
                val payload = ReflectCache.invokeQuiet(ev, "getPayload") ?: continue
                val text = (ReflectCache.invokeQuiet(payload, "getText") as? String)?.trim().orEmpty()
                if (text.isNotBlank() && tryClaimAndDispatchVoice(cl, text, roomId, recordId)) {
                    return true
                }
            }
        }
        return false
    }

    private sealed interface InboundFilterOutcome {
        data object Pass : InboundFilterOutcome
        data object Drop : InboundFilterOutcome
        data class Replace(val filteredJson: String) : InboundFilterOutcome
    }

    private fun filterInboundAndInterceptAsr(cl: ClassLoader, rawJson: String): InboundFilterOutcome {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return InboundFilterOutcome.Pass
        if (root.optJSONObject("extend")?.optString("mijiaDirect") == "true") {
            return InboundFilterOutcome.Pass
        }
        val directives = root.optJSONArray("directives") ?: return InboundFilterOutcome.Pass
        val roomId = root.optString("roomId")
        val recordId = root.optString("originalRecordId").ifBlank { root.optString("recordId") }

        // Check FINAL ASR result
        for (i in 0 until directives.length()) {
            val d = directives.optJSONObject(i) ?: continue
            val hdr = d.optJSONObject("header") ?: continue
            val ns = hdr.optString("namespace")
            val name = hdr.optString("name")
            if (ns == "SpeechRecognizer" && (name == "StreamRecognizeResult" || name == "RecognizeResult")) {
                val payload = d.optJSONObject("payload") ?: continue
                if (payload.optString("type").equals("FINAL", ignoreCase = true)) {
                    val content = payload.optString("content").trim()
                    if (content.isNotBlank()) {
                        val claimed = tryClaimAndDispatchVoice(cl, content, roomId, recordId)
                        if (!claimed) markNonMijiaTurn(roomId, recordId)
                    }
                }
            }
        }

        if (!isTurnRecentlyClaimed(roomId, recordId, 45_000L)) {
            return InboundFilterOutcome.Pass
        }

        val kept = JSONArray()
        var removedCount = 0
        for (i in 0 until directives.length()) {
            val d = directives.optJSONObject(i) ?: continue
            val hdr = d.optJSONObject("header")
            val ns = hdr?.optString("namespace").orEmpty()
            val name = hdr?.optString("name").orEmpty()
            if (shouldSuppressDirective(ns, name)) {
                removedCount++
            } else {
                kept.put(d)
            }
        }
        if (removedCount == 0) return InboundFilterOutcome.Pass
        if (kept.length() == 0) return InboundFilterOutcome.Drop
        root.put("directives", kept)
        return InboundFilterOutcome.Replace(root.toString())
    }

    private fun shouldSuppressDirective(namespace: String, name: String): Boolean {
        if (namespace in SUPPRESSED_NAMESPACES) return true
        if (namespace == "SpeechRecognizer" && name == "ExpectSpeech") return true
        if (namespace == "Tracking" && name == "BreenoFeedback") return true
        return false
    }

    /**
     * Returns true if this bean should be blocked from entering AIChatDataCenter.
     */
    private fun handleSingleChatBean(cl: ClassLoader, bean: Any): Boolean {
        val chatType = (ReflectCache.invokeQuiet(bean, "getChatType") as? Int) ?: return false
        val roomId = (ReflectCache.invokeQuiet(bean, "getRoomId") as? String).orEmpty()
        val recordId = (ReflectCache.invokeQuiet(bean, "getRecordId") as? String).orEmpty()
        val uniqueId = (ReflectCache.invokeQuiet(bean, "getUniqueId") as? String).orEmpty()

        if (chatType == 1) {
            // User bubble
            val isFinal = (ReflectCache.invokeQuiet(bean, "isFinal") as? Boolean) ?: true
            if (!isFinal) return false
            val hash = System.identityHashCode(bean)
            val now = System.currentTimeMillis()
            if (seenUserBeanHashes.putIfAbsent(hash, now) != null) return false
            if (uniqueId.isNotBlank() && seenUserUniqueIds.putIfAbsent(uniqueId, now) != null) return false
            if (recordId.isNotBlank() && (claimedRecordIds.containsKey(recordId) || nonMijiaRecordIds.containsKey(recordId))) return false
            val createTime = (ReflectCache.invokeQuiet(bean, "getCreateTime") as? Long) ?: 0L
            if (createTime > 1_700_000_000_000L && now - createTime > 10_000L) return false

            val content = (ReflectCache.invokeQuiet(bean, "getContent") as? String)?.trim().orEmpty()
            if (content.isNotBlank()) {
                val claimed = tryClaimAndDispatchVoice(cl, content, roomId, recordId)
                if (!claimed) markNonMijiaTurn(roomId, recordId)
            }
            return false
        }

        // Non-user (assistant answer) bubble
        if (isOurInjectedBean(bean, uniqueId)) return false
        return isTurnRecentlyClaimed(roomId, recordId, 18_000L)
    }

    private fun isOurInjectedBean(bean: Any, uniqueId: String): Boolean {
        if (System.identityHashCode(bean) in ourInjectedBeanHashes) return true
        if (uniqueId.isNotBlank() && uniqueId in ourInjectedUniqueIds) return true
        val localFlag = ReflectCache.invokeQuiet(bean, "getClientLocalData", "mijiaDirect")
        return localFlag == true || localFlag.toString() == "true"
    }

    private fun tryClaimAndDispatchVoice(
        cl: ClassLoader,
        rawText: String,
        rawRoomId: String,
        rawRecordId: String,
    ): Boolean {
        val ctx = appContext ?: return false
        val clean = VoicePhonetics.sanitizeIncomingQuery(rawText)
        if (clean.isBlank()) return false

        val checkBundle = Bundle().apply {
            putString("query", clean)
            putBoolean("matchOnly", true)
        }
        val checkResp = HostProviderBridge.callProvider(ctx, ProviderContract.METHOD_MIJIA_VOICE, clean, checkBundle)
        if (checkResp?.getBoolean("matched", false) != true) return false

        val roomId = rawRoomId.ifBlank { resolveActiveRoomId(cl) }
        val recordId = rawRecordId.ifBlank {
            resolveActiveRecordId(cl, roomId).ifBlank { "mijia_turn_${UUID.randomUUID()}" }
        }

        val norm = VoicePhonetics.normalizeVoiceQuery(clean)
        val now = SystemClock.elapsedRealtime()
        pruneCachesIfNeeded(now)

        // Upgrade synthetic turn token if real recordId just arrived
        val prevQuery = claimedNormalizedQueries[norm]
        if (prevQuery != null) {
            val (prevTs, prevRec) = prevQuery
            if (prevRec.startsWith("mijia_turn_") && !recordId.startsWith("mijia_turn_") && now - prevTs <= 6_000L) {
                turnTokenToRealRecordId[prevRec] = recordId
                claimedRecordIds[recordId] = now
                if (roomId.isNotBlank()) claimedRoomTimestamps[roomId] = now
                return true
            }
            val dedupWindow = if (!prevRec.startsWith("mijia_turn_") && !recordId.startsWith("mijia_turn_") && prevRec != recordId) 2_500L else 6_000L
            if (now - prevTs <= dedupWindow) return true
        }
        if (claimedRecordIds.containsKey(recordId)) return true
        if (now - lastMijiaVoiceAtMs < 350L) return true

        lastMijiaVoiceAtMs = now
        claimedRecordIds[recordId] = now
        if (roomId.isNotBlank()) claimedRoomTimestamps[roomId] = now
        claimedNormalizedQueries[norm] = now to recordId

        // 200ms delay lets Breeno finish rendering the user's bubble before injecting reply card
        mainHandler.postDelayed({
            worker.execute {
                val execResp = HostProviderBridge.callProvider(
                    ctx,
                    ProviderContract.METHOD_MIJIA_VOICE,
                    clean,
                    Bundle().apply {
                        putString("query", clean)
                        putBoolean("matchOnly", false)
                    },
                )
                val replyText = execResp?.getString("replyText")?.takeIf { it.isNotBlank() }
                    ?: "已执行米家指令：$clean"
                mainHandler.post {
                    injectBreenoReplyCard(cl, roomId, recordId, clean, replyText)
                }
            }
        }, 200L)

        return true
    }

    private fun injectBreenoReplyCard(
        cl: ClassLoader,
        roomId: String,
        rawRecordId: String,
        query: String,
        replyText: String,
    ) {
        val resolvedRoom = roomId.ifBlank { resolveActiveRoomId(cl) }
        val resolvedRec = turnTokenToRealRecordId[rawRecordId]
            ?: if (rawRecordId.startsWith("mijia_turn_")) resolveActiveRecordId(cl, resolvedRoom).ifBlank { rawRecordId } else rawRecordId

        val now = SystemClock.elapsedRealtime()
        if (injectedReplyRecordIds.putIfAbsent(resolvedRec, now) != null) return
        val roomReplyKey = "$resolvedRoom:$replyText"
        if (roomReplyKey == lastInjectedRoomReplyKey && now - lastInjectedRoomReplyAtMs < 800L) return
        lastInjectedRoomReplyKey = roomReplyKey
        lastInjectedRoomReplyAtMs = now

        val dcClass = ReflectCache.findClassOrNull("com.heytap.speechassist.aichat.AIChatDataCenter", cl) ?: return
        val dcInstance = ReflectCache.resolveSingleton(dcClass) ?: return
        val beanClass = ReflectCache.findClassOrNull("com.heytap.speechassist.aichat.bean.AIChatViewBean", cl) ?: return
        val bean = ReflectCache.instantiateWithDefaults(beanClass) ?: return

        val uniqueId = "mijia_${UUID.randomUUID()}"
        ourInjectedBeanHashes.add(System.identityHashCode(bean))
        ourInjectedUniqueIds.add(uniqueId)

        ReflectCache.invokeQuiet(bean, "setBasicContextView", true)
        ReflectCache.invokeQuiet(bean, "setChatType", 2)
        ReflectCache.invokeQuiet(bean, "setRoomId", resolvedRoom)
        ReflectCache.invokeQuiet(bean, "setRecordId", resolvedRec)
        ReflectCache.invokeQuiet(bean, "setCurrentRecordId", resolvedRec)
        ReflectCache.invokeQuiet(bean, "setUniqueId", uniqueId)
        ReflectCache.invokeQuiet(bean, "setContent", replyText)
        ReflectCache.invokeQuiet(bean, "setSkillType", "MyAI.StreamTextCard")
        ReflectCache.invokeQuiet(bean, "setFinal", true)
        ReflectCache.invokeQuiet(bean, "setFirstSlice", true)
        ReflectCache.invokeQuiet(bean, "setHasTextPrintAnimPlayed", true)
        ReflectCache.invokeQuiet(bean, "setHasReasoningAnimPlayed", true)
        ReflectCache.invokeQuiet(bean, "addClientLocalData", "mijiaDirect", true)
        ReflectCache.invokeQuiet(bean, "addClientLocalData", "resultStart", true)
        ReflectCache.invokeQuiet(bean, "addClientLocalData", "key_query_text", query)

        // Dispatch into AIChatDataCenter (priority: s(bean) -> t(bean, false) -> any 1-arg void(bean))
        val dispatched = ReflectCache.findMethod(dcClass, "s", beanClass)?.let {
            runCatching { it.invoke(dcInstance, bean); true }.getOrDefault(false)
        } ?: ReflectCache.findMethod(dcClass, "t", beanClass, Boolean::class.javaPrimitiveType!!)?.let {
            runCatching { it.invoke(dcInstance, bean, false); true }.getOrDefault(false)
        } ?: dcClass.declaredMethods.firstOrNull { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.returnType == Void.TYPE &&
                m.parameterCount == 1 &&
                m.parameterTypes[0].isAssignableFrom(beanClass)
        }?.let { m ->
            m.isAccessible = true
            runCatching { m.invoke(dcInstance, bean); true }.getOrDefault(false)
        } ?: false

        XposedHookHelper.logInfo("BreenoHook", "Injected reply card dispatched=$dispatched rec=$resolvedRec")
    }

    private fun resolveActiveRoomId(cl: ClassLoader): String {
        val mgrCls = ReflectCache.findClassOrNull("com.heytap.speechassist.aichat.AIChatRoomIdManager", cl) ?: return ""
        val inst = ReflectCache.resolveSingleton(mgrCls)
        for (mName in listOf("H", "getCurrentRoomId", "O", "U")) {
            val v = (if (inst != null) ReflectCache.invokeQuiet(inst, mName) else ReflectCache.invokeStaticQuiet(mgrCls, mName)) as? String
            if (!v.isNullOrBlank() && !v.equals("default", true) && !v.equals("breeno", true)) return v
        }
        for (fName in listOf("r", "o", "k")) {
            val v = ReflectCache.getStaticFieldQuiet(mgrCls, fName) as? String
            if (!v.isNullOrBlank() && !v.equals("default", true) && !v.equals("breeno", true)) return v
        }
        return ""
    }

    private fun resolveActiveRecordId(cl: ClassLoader, roomId: String): String {
        if (roomId.isBlank()) return ""
        val cls = ReflectCache.findClassOrNull("com.heytap.speech.engine.data.RoomConversationInfoRecorder", cl) ?: return ""
        val inst = ReflectCache.resolveSingleton(cls) ?: return ""
        return (ReflectCache.invokeQuiet(inst, "m", roomId) as? String).orEmpty()
    }

    private fun markNonMijiaTurn(roomId: String, recordId: String) {
        if (recordId.isNotBlank()) nonMijiaRecordIds[recordId] = SystemClock.elapsedRealtime()
        if (roomId.isNotBlank()) claimedRoomTimestamps.remove(roomId)
    }

    private fun isTurnRecentlyClaimed(roomId: String, recordId: String, windowMs: Long): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (recordId.isNotBlank()) {
            if (nonMijiaRecordIds.containsKey(recordId)) return false
            claimedRecordIds[recordId]?.let { if (now - it <= windowMs) return true }
        }
        if (roomId.isNotBlank()) {
            claimedRoomTimestamps[roomId]?.let { if (now - it <= windowMs) return true }
        }
        return false
    }

    private fun pruneCachesIfNeeded(now: Long) {
        if (claimedRecordIds.size > 1024) {
            claimedRecordIds.entries.removeIf { now - it.value > 1_800_000L }
            nonMijiaRecordIds.entries.removeIf { now - it.value > 1_800_000L }
            claimedNormalizedQueries.entries.removeIf { now - it.value.first > 1_800_000L }
            injectedReplyRecordIds.entries.removeIf { now - it.value > 1_800_000L }
            seenUserBeanHashes.clear()
            seenUserUniqueIds.clear()
        }
        if (turnTokenToRealRecordId.size > 256) turnTokenToRealRecordId.clear()
    }
}
