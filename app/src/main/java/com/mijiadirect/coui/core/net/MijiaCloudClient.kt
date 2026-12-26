package com.mijiadirect.coui.core.net

import com.mijiadirect.coui.core.spec.DeviceControls
import com.mijiadirect.coui.core.model.baseDeviceId
import android.content.Context
import kotlin.math.roundToInt
import com.mijiadirect.coui.core.model.AutomationRule
import com.mijiadirect.coui.core.model.HistoryPoint
import com.mijiadirect.coui.core.model.LanDeviceEntry
import com.mijiadirect.coui.core.model.ManualScene
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaHome
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.model.MijiaRoom
import com.mijiadirect.coui.core.model.SensorHistorySeries
import com.mijiadirect.coui.core.spec.DeviceIconRepository
import com.mijiadirect.coui.core.spec.MiotI18nCatalog
import com.mijiadirect.coui.core.spec.MiotSpecRepository
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.ipc.CameraBridgeClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

object MijiaCloudClient {
    private val BLACKLIST_MODELS = setOf(
        "chuangmi.ir.v2",
        "era.airp.cwb03",
        "hmpace.motion.v6nfc",
        "k0918.toothbrush.t700",
    )

    private val inFlightScenes = ConcurrentHashMap.newKeySet<String>()
    private val inFlightAutoSwitches = ConcurrentHashMap.newKeySet<String>()
    private val historyFetchAtMs = ConcurrentHashMap<String, Long>()

    data class SyncSummary(
        val homeCount: Int,
        val deviceCount: Int,
        val onlineCount: Int,
        val lanCount: Int,
    )

    data class PropQuery(val did: String, val siid: Int, val piid: Int)

    fun postCloudApi(
        context: Context,
        path: String,
        body: JSONObject,
        useSceneHost: Boolean = false,
        timeoutMs: Int = 15_000,
    ): Result<JSONObject> {
        val tokenResult = MijiaOAuthClient.ensureValidAccessToken(context, forceRefresh = false)
        var auth = tokenResult.getOrElse { return Result.failure(it) }
        val deviceId = MijiaOAuthClient.resolveStableDeviceId(context)

        for (attempt in 0..1) {
            val host = if (useSceneHost) {
                MijiaOAuthClient.resolveSceneHost(auth.cloudServer)
            } else {
                MijiaOAuthClient.resolveCloudHost(auth.cloudServer)
            }
            val cleanPath = if (path.startsWith("/")) path else "/$path"
            val res = executePost(host, cleanPath, auth.accessToken, deviceId, body, timeoutMs)
            if (res.httpCode == 401 && attempt == 0) {
                auth = MijiaOAuthClient.ensureValidAccessToken(context, forceRefresh = true)
                    .getOrElse { return Result.failure(it) }
                continue
            }
            if (res.error != null) return Result.failure(res.error)
            val jsonObj = res.json ?: return Result.failure(IllegalStateException("空响应"))
            return Result.success(jsonObj)
        }
        return Result.failure(IllegalStateException("鉴权失败 (401)"))
    }

    private data class RawHttpResult(val httpCode: Int, val json: JSONObject?, val error: Throwable?)

    private fun executePost(
        host: String,
        path: String,
        accessToken: String,
        deviceId: String,
        body: JSONObject,
        timeoutMs: Int,
    ): RawHttpResult {
        return try {
            val url = URL("https://$host$path")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Host", host)
                setRequestProperty("X-Client-BizId", "haapi")
                setRequestProperty("Content-Type", "application/json")
                // Exact wire format required by Xiaomi HA Cloud Gateway (no space after Bearer)
                setRequestProperty("Authorization", "Bearer$accessToken")
                setRequestProperty("X-Client-AppId", MijiaOAuthClient.CLIENT_ID)
                setRequestProperty("User-Agent", "${MijiaOAuthClient.UA_PREFIX}$deviceId")
            }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code == 401) return RawHttpResult(401, null, IllegalStateException("HTTP 401"))
                if (code !in 200..299) return RawHttpResult(code, null, IllegalStateException("HTTP $code: $text"))
                RawHttpResult(code, JSONObject(text), null)
            } finally {
                conn.disconnect()
            }
        } catch (t: Throwable) {
            RawHttpResult(-1, null, t)
        }
    }

    fun syncHomesAndDevices(context: Context): Result<SyncSummary> {
        val session = MijiaStore.getAuthState(context)
        val homeBody = JSONObject()
            .put("limit", 150)
            .put("fetch_share", true)
            .put("fetch_share_dev", true)
            .put("plat_form", 0)
            .put("app_ver", 9)

        val homeJson = postCloudApi(context, "/app/v2/homeroom/gethome", homeBody)
            .getOrElse { return Result.failure(it) }
        val homeResult = homeJson.optJSONObject("result")
            ?: return Result.failure(IllegalStateException(homeJson.optString("message").ifBlank { "获取家庭列表失败" }))

        val homes = mutableListOf<MijiaHome>()
        val didPlaceMap = HashMap<String, Quad>()
        val allHomeDids = LinkedHashSet<String>()
        var firstUid = ""

        fun parseHomeArray(arr: JSONArray?, shared: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val h = arr.optJSONObject(i) ?: continue
                val hid = h.optString("id")
                val hname = h.optString("name").ifBlank { if (shared) "共享家庭" else "我的家" }
                val huid = h.optString("uid")
                if (firstUid.isBlank() && !shared && huid.isNotBlank()) firstUid = huid
                val hDids = mutableListOf<String>()
                h.optJSONArray("dids")?.let { da ->
                    for (j in 0 until da.length()) {
                        val d = da.optString(j)
                        if (d.isNotBlank()) {
                            hDids.add(d)
                            allHomeDids.add(d)
                            didPlaceMap.putIfAbsent(d, Quad(hid, hname, "", "未分配房间"))
                        }
                    }
                }
                val rooms = mutableListOf<MijiaRoom>()
                h.optJSONArray("roomlist")?.let { ra ->
                    for (rIdx in 0 until ra.length()) {
                        val r = ra.optJSONObject(rIdx) ?: continue
                        val rid = r.optString("id")
                        val rname = r.optString("name").ifBlank { "未命名房间" }
                        val rDids = mutableListOf<String>()
                        r.optJSONArray("dids")?.let { rda ->
                            for (k in 0 until rda.length()) {
                                val d = rda.optString(k)
                                if (d.isNotBlank()) {
                                    rDids.add(d)
                                    allHomeDids.add(d)
                                    didPlaceMap[d] = Quad(hid, hname, rid, rname)
                                }
                            }
                        }
                        rooms.add(MijiaRoom(id = rid, name = rname, dids = rDids))
                    }
                }
                homes.add(MijiaHome(id = hid, name = hname, uid = huid, isShared = shared, rooms = rooms, dids = hDids))
            }
        }

        parseHomeArray(homeResult.optJSONArray("homelist"), shared = false)
        parseHomeArray(homeResult.optJSONArray("share_home_list"), shared = true)

        val deviceMap = LinkedHashMap<String, MijiaDevice>()
        val lanDir = LinkedHashMap<String, LanDeviceEntry>()

        fun fetchDevicePage(didsChunk: List<String>?): Boolean {
            var startDid = ""
            for (page in 0 until 20) {
                val req = JSONObject()
                    .put("limit", 200)
                    .put("get_split_device", true)
                    .put("get_third_device", true)
                if (!didsChunk.isNullOrEmpty()) req.put("dids", JSONArray(didsChunk))
                if (startDid.isNotBlank()) req.put("start_did", startDid)
                val resp = postCloudApi(context, "/app/v2/home/device_list_page", req).getOrNull() ?: return false
                val resObj = resp.optJSONObject("result") ?: return false
                val list = resObj.optJSONArray("list") ?: return false
                for (i in 0 until list.length()) {
                    val d = list.optJSONObject(i) ?: continue
                    val did = d.optString("did")
                    val model = d.optString("model")
                    if (did.isBlank() || model.startsWith("miwifi.") || model in BLACKLIST_MODELS) continue
                    val baseDid = baseDeviceId(did)
                    val place = didPlaceMap[did] ?: didPlaceMap[baseDid] ?: Quad("", "", "", "默认房间")
                    val specType = d.optString("spec_type")
                    val localIp = d.optString("localip")
                    val token = d.optString("token")
                    val ssid = d.optString("ssid")
                    if (LanMiotClient.isLanEligibleDid(baseDid) &&
                        LanMiotClient.isRfc1918Ipv4(localIp) &&
                        LanMiotClient.isValidHexToken(token)
                    ) {
                        lanDir[baseDid] = LanDeviceEntry(ip = localIp, token = token, ssid = ssid, model = model)
                    }
                    val category = extractUrnTypeShort(specType)
                    deviceMap[did] = MijiaDevice(
                        did = did,
                        name = d.optString("name").ifBlank { model.ifBlank { did } },
                        model = model,
                        specType = specType,
                        isOnline = d.optBoolean("isOnline", false),
                        homeId = place.homeId,
                        homeName = place.homeName,
                        roomId = place.roomId,
                        roomName = place.roomName,
                        iconUrl = d.optString("icon"),
                        category = category,
                        localIp = localIp,
                        token = token,
                    )
                }
                val hasMore = resObj.optBoolean("has_more", false)
                val next = resObj.optString("next_start_did")
                if (!hasMore) return true
                if (next.isBlank() || next == startDid) return false
                startDid = next
            }
            return false
        }

        if (!allHomeDids.toList().chunked(150).all { fetchDevicePage(it) } || !fetchDevicePage(null)) {
            return Result.failure(IllegalStateException("设备列表获取不完整，保留上次同步结果"))
        }
        val currentAuth = MijiaStore.getAuthState(context)
        if (!currentAuth.isAuthorized || currentAuth.cloudServer != session.cloudServer ||
            (session.uid.isNotBlank() && session.uid != currentAuth.uid)) {
            return Result.failure(IllegalStateException("登录状态已变更，已取消同步"))
        }
        if (firstUid.isNotBlank()) {
            val auth = MijiaStore.getAuthState(context)
            if (auth.uid != firstUid) {
                MijiaStore.saveAuthState(context, auth.copy(uid = firstUid))
            }
        }

        MijiaStore.saveHomes(context, homes)
        val previousOrder = MijiaStore.getAllRawDevices(context).mapIndexed { index, device -> device.did to index }.toMap()
        val finalDevices = deviceMap.values.sortedBy { previousOrder[it.did] ?: Int.MAX_VALUE }.map { dev ->
            val parent = if (dev.isSubSwitch) deviceMap[dev.baseDid] else null
            if (parent != null && dev.specType.isBlank()) dev.copy(specType = parent.specType, category = parent.category)
            else dev
        }
        MijiaStore.saveAllRawDevices(context, finalDevices)
        MijiaStore.saveLanDirectory(context, lanDir)

        val onlineCount = finalDevices.count { it.isOnline }
        TraceLogger.write(
            "CloudSync",
            "同步完成: ${homes.size} 家庭, ${finalDevices.size} 设备 ($onlineCount 在线), ${lanDir.size} 台支持局域网 MiIO",
            context,
        )
        return Result.success(SyncSummary(homes.size, finalDevices.size, onlineCount, lanDir.size))
    }

    private data class Quad(val homeId: String, val homeName: String, val roomId: String, val roomName: String)

    fun extractUrnTypeShort(specType: String): String {
        val parts = specType.split(':')
        return if (parts.size >= 4) parts[3] else ""
    }

    fun getProperties(
        context: Context,
        queries: List<PropQuery>,
        withSensorFallback: Boolean = false,
        liveOnly: Boolean = false,
    ): Map<String, Any> {
        if (queries.isEmpty()) return emptyMap()
        val results = LinkedHashMap<String, Any>()
        val remaining = queries.distinct().toMutableList()

        // Try LAN UDP fast path when <= 6 unique base DIDs
        val uniqueBaseDids = queries.map { baseDeviceId(it.did) }.distinct()
        if (uniqueBaseDids.size <= 6 && MijiaStore.isLanMiotEnabled(context)) {
            val grouped = remaining.groupBy { baseDeviceId(it.did) }
            for ((baseDid, qs) in grouped) {
                val lanRes = LanMiotClient.getProperties(context, baseDid, qs.map { it.siid to it.piid }.distinct())
                if (lanRes != null && lanRes.isNotEmpty()) {
                    for (q in qs) {
                        val v = lanRes["${q.siid}.${q.piid}"]
                        if (v != null) {
                            results["${q.did}.${q.siid}.${q.piid}"] = v
                            MijiaStore.putCachedDeviceProp(q.did, q.siid, q.piid, v)
                            remaining.remove(q)
                        }
                    }
                }
            }
        }

        if (remaining.isEmpty()) return results

        // Source 1 may return stale indicator/alarm values even with a recent timestamp.
        val dataSources = if (liveOnly) listOf(2) else if (withSensorFallback) listOf(1, 3, 2, 0) else listOf(1)
        var pending = remaining.toList()
        for (ds in dataSources) {
            if (pending.isEmpty()) break
            val nextPending = mutableListOf<PropQuery>()
            for (chunk in pending.chunked(if (liveOnly) 12 else 120)) {
                val arr = JSONArray()
                chunk.forEach { q ->
                    arr.put(
                        JSONObject()
                            .put("did", baseDeviceId(q.did))
                            .put("siid", q.siid)
                            .put("piid", q.piid),
                    )
                }
                val resp = postCloudApi(
                    context,
                    "/app/v2/miotspec/prop/get",
                    JSONObject().put("datasource", ds).put("params", arr),
                    timeoutMs = if (liveOnly) 9500 else 15000,
                ).getOrNull()
                val resArr = resp?.takeIf { it.optInt("code", 0) == 0 }?.optJSONArray("result")
                if (resArr == null) {
                    nextPending.addAll(chunk)
                    continue
                }
                val foundInChunk = HashSet<String>()
                for (i in 0 until resArr.length()) {
                    val item = resArr.optJSONObject(i) ?: continue
                    if (item.optInt("code", -1) == 0 && item.has("value") && !item.isNull("value")) {
                        val bDid = item.optString("did")
                        val siid = item.optInt("siid")
                        val piid = item.optInt("piid")
                        val v = item.get("value")
                        val ts = item.optLong("updateTime", item.optLong("update_time", 0L))
                        chunk.filter { baseDeviceId(it.did) == bDid && it.siid == siid && it.piid == piid }
                            .forEach { q ->
                                val key = "${q.did}.$siid.$piid"
                                results[key] = v
                                foundInChunk.add(key)
                                MijiaStore.putCachedDeviceProp(q.did, siid, piid, v)
                                if (ts > 0L) MijiaStore.putPropUpdateTimestamp(q.did, siid, piid, ts)
                            }
                    }
                }
                chunk.forEach { q ->
                    if ("${q.did}.${q.siid}.${q.piid}" !in foundInChunk) nextPending.add(q)
                }
            }
            pending = nextPending
        }
        return results
    }

    /** Only telemetry can fall back to reported data. A missing switch stays unknown. */
    fun readPanel(context: Context, dev: MijiaDevice, spec: MijiaDeviceSpec): Map<String, Any> {
        val props = spec.readableProps().filterNot(RichTunerBuilder::isNoiseProperty)
        fun query(p: com.mijiadirect.coui.core.model.MijiaPropSpec) = PropQuery(dev.did, p.siid, p.piid)
        if (props.none { it.isWritable }) return getProperties(context, props.map(::query), withSensorFallback = true)
        val useful = props.filter { it.isWritable || MiotI18nCatalog.extractShortType(it.propType) in
            setOf("temperature", "relative-humidity", "status", "battery-level") }
        val started = android.os.SystemClock.elapsedRealtime()
        val live = getProperties(context, useful.map(::query), liveOnly = true).toMutableMap()
        val unresolved = useful.filter { it.isWritable && "${dev.did}.${it.propKey}" !in live }
        if (unresolved.isNotEmpty() && android.os.SystemClock.elapsedRealtime() - started < 4500L) {
            // A mixed batch may time out even though a focused MIoT read succeeds.
            Thread.sleep(400L)
            live.putAll(getProperties(context, unresolved.map(::query), liveOnly = true))
        }
        val missing = props.filter { !it.isWritable && "${dev.did}.${it.propKey}" !in live }
        return live + getProperties(context, missing.map(::query))
    }

    private fun writableSpec(context: Context, did: String): MijiaDeviceSpec? {
        if (!MijiaStore.getAuthState(context).isAuthorized) return null
        val device = MijiaStore.findDevice(context, did)?.takeIf { it.isOnline } ?: return null
        val spec = MiotSpecRepository.getSpec(context, device.specType)?.let { DeviceControls.scoped(device, it) } ?: return null
        return spec
    }

    internal fun propertyAck(response: JSONObject, did: String, siid: Int, piid: Int): Int {
        fun JSONObject.exact(field: String) = opt(field)?.toString()?.toIntOrNull()
        if (response.has("code") && response.exact("code") != 0) return -1
        val rows = response.optJSONArray("result")?.takeIf { it.length() == 1 } ?: return -1
        val row = rows.optJSONObject(0) ?: return -1
        if ((row.has("did") && row.optString("did") != did) ||
            (row.has("siid") && row.exact("siid") != siid) ||
            (row.has("piid") && row.exact("piid") != piid)) return -1
        return row.exact("code") ?: -1
    }

    internal fun writeConfirmed(actual: Any?, target: Any): Boolean = when (target) {
        is Boolean -> DeviceControls.boolValue(actual) == target
        is Number -> actual?.toString()?.toDoubleOrNull()?.let { it.isFinite() && (kotlin.math.abs(it - target.toDouble()) < 1e-7 || (target is Double && kotlin.math.abs(it - target) <= 0.00001 && it.toFloat() == target.toFloat())) } == true
        else -> actual == target
    }

    internal fun confirmReadback(
        target: Any,
        retryMissing: () -> Boolean = { false },
        read: (Long) -> Any?,
    ): Any? {
        val first = read(500L)
        if (writeConfirmed(first, target) || (first == null && !retryMissing())) return first
        return read(900L)
    }

    private val pendingWrites = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun setProperty(context: Context, did: String, siid: Int, piid: Int, value: Any): Result<Unit> {
        val key = "${baseDeviceId(did)}.$siid.$piid"
        if (!pendingWrites.add(key)) return Result.failure(IllegalStateException("正在更新，请稍后再试"))
        return try {
            runCatching { writeProperty(context, did, siid, piid, value).getOrThrow() }.also {
                TraceLogger.write("Control", "property $siid.$piid success=${it.isSuccess} error=${it.exceptionOrNull()?.javaClass?.simpleName}", context)
            }
        } finally {
            pendingWrites.remove(key)
        }
    }

    private fun writeProperty(context: Context, did: String, siid: Int, piid: Int, value: Any): Result<Unit> {
        val baseDid = baseDeviceId(did)
        val prop = writableSpec(context, did)?.properties?.singleOrNull { it.siid == siid && it.piid == piid }
        if (prop == null || !DeviceControls.validWrite(prop, value)) {
            return Result.failure(IllegalArgumentException("设备离线、属性不匹配或参数超出规格"))
        }
        if (!LanMiotClient.setProperty(context, baseDid, siid, piid, value)) {
            val request = JSONObject().put("did", baseDid).put("siid", siid).put("piid", piid).put("value", value)
            val body = JSONObject().put("params", JSONArray().put(request))
            val resp = postCloudApi(context, "/app/v2/miotspec/prop/set", body).getOrThrow()
            val code = propertyAck(resp, baseDid, siid, piid)
            TraceLogger.write("Control", "cloud $siid.$piid code=$code", context)
            if (code !in 0..1 || (code == 1 && !prop.isReadable))
                return Result.failure(IllegalStateException("设备返回错误码 $code"))
        }
        // A queued acknowledgement is not a reason to send the command twice.
        if (prop.isReadable) {
            val start = android.os.SystemClock.elapsedRealtime()
            val actual = confirmReadback(value, retryMissing = {
                android.os.SystemClock.elapsedRealtime() - start < 4500L
            }) { delay ->
                Thread.sleep(delay)
                getProperties(context, listOf(PropQuery(did, siid, piid)), liveOnly = true)["$did.$siid.$piid"]
            }
            if (!writeConfirmed(actual, value)) {
                TraceLogger.write("Control", "readback $siid.$piid missing=${actual == null}", context)
                return Result.failure(IllegalStateException(
                    if (actual == null) "已发送，设备未返回实时状态" else "设备实际状态与设置不一致"))
            }
        }
        MijiaStore.putCachedDeviceProp(did, siid, piid, value)
        return Result.success(Unit)
    }

    fun callAction(context: Context, did: String, siid: Int, aiid: Int, inArgs: List<Any> = emptyList()): Result<Unit> {
        val baseDid = baseDeviceId(did)
        if (inArgs.isNotEmpty() || writableSpec(context, did)?.actions?.any { it.siid == siid && it.aiid == aiid } != true) {
            return Result.failure(IllegalArgumentException("当前设备不支持该快捷指令"))
        }
        // A lost LAN reply cannot distinguish failure from an executed action. Use one transport.
        val body = JSONObject().put(
            "params",
            JSONObject()
                .put("did", baseDid)
                .put("siid", siid)
                .put("aiid", aiid)
                .put("in", JSONArray(inArgs)),
        )
        // Actions can be non-idempotent. A pending response must not replay the action.
        val resp = postCloudApi(context, "/app/v2/miotspec/action", body)
            .getOrElse { return Result.failure(it) }
        val code = resp.takeIf { it.optInt("code", 0) == 0 }?.optJSONObject("result")?.optInt("code", -1) ?: -1
        return if (code == 0) Result.success(Unit)
            else Result.failure(IllegalStateException("动作未确认，返回码 $code"))
    }

    fun controlDevicePower(
        context: Context,
        device: MijiaDevice,
        targetOn: Boolean? = null,
    ): Result<Boolean> {
        val live = MijiaStore.findDevice(context, device.did)
        if (live == null || live.specType != device.specType || !live.isOnline) {
            return Result.failure(IllegalStateException("设备已变更或离线，请刷新"))
        }
        val inverted = MijiaStore.isPolarityInverted(context, device.did)
        val spec = MiotSpecRepository.getSpec(context, device.specType)?.let { DeviceControls.scoped(device, it) }
        val powerProp = spec?.findPowerProp(device.subSwitchSiid)
        val logicalTarget = targetOn ?: if (powerProp?.isReadable == true) {
            val q = PropQuery(device.did, powerProp.siid, powerProp.piid)
            val actual = getProperties(context, listOf(q), liveOnly = true)["${device.did}.${powerProp.propKey}"]
            val on = DeviceControls.boolValue(actual)
                ?: return Result.failure(IllegalStateException("无法确认当前电源状态，请指定开启或关闭"))
            !(on xor inverted)
        } else {
            !(MijiaStore.getDevicePowerState(context, device.did) ?: false)
        }
        val wireTarget = logicalTarget xor inverted
        if (powerProp != null) {
            val res = setProperty(context, device.did, powerProp.siid, powerProp.piid, wireTarget)
            return res.map {
                // Keep slow in-flight cloud snapshots from undoing a verified command.
                MijiaStore.setDevicePowerState(context, device.did, logicalTarget, 15000L)
                logicalTarget
            }
        }

        if (device.isSubSwitch) return Result.failure(IllegalStateException("未找到对应分路"))
        // Curtain fallback: target-position (0/100) or motor-control
        val posProp = spec?.findCurtainPositionProp()
        if (posProp != null) {
            val range = requireNotNull(posProp.valueRange)
            val targetPct = (if (wireTarget) range.max else range.min).roundToInt()
            val res = setProperty(context, device.did, posProp.siid, posProp.piid, targetPct)
            return res.map {
                MijiaStore.setCurtainOpenPct(device.did, targetPct)
                MijiaStore.setDevicePowerState(context, device.did, logicalTarget, 8000L)
                logicalTarget
            }
        }
        val motorProp = spec?.findCurtainMotorProp()
        if (motorProp != null) {
            val (openVal, closeVal) = requireNotNull(spec.motorValues(motorProp))
            val res = setProperty(context, device.did, motorProp.siid, motorProp.piid, if (wireTarget) openVal else closeVal)
            return res.map {
                MijiaStore.setDevicePowerState(context, device.did, logicalTarget, 8000L)
                logicalTarget
            }
        }

        return Result.failure(IllegalStateException("该设备不支持开关电源属性"))
    }

    fun syncPowerStates(context: Context, devices: List<MijiaDevice>): Map<String, Boolean> {
        val parents = devices.filterNot { it.isSubSwitch }.map { it.did }.toSet()
        val children = MijiaStore.getAllRawDevices(context).filter { it.isSubSwitch && it.baseDid in parents }
        val online = (devices + children).distinctBy { it.did }.filter { it.isOnline }
        if (online.isEmpty()) return emptyMap()
        val queries = mutableListOf<PropQuery>()
        val propToDid = HashMap<String, Pair<MijiaDevice, Boolean>>() // key -> (device, isCurtainPos)
        val telemetryKeys = setOf(
            "temperature", "relative-humidity", "battery-level",
            "occupancy-status", "contact-state", "submersion-state",
            "pm2.5-density", "electric-power",
        )
        val telemetryDevs = HashSet<String>()

        for (dev in online) {
            // Prefetch Baike product icons in background
            DeviceIconRepository.resolveIconUrl(context, dev)
            val spec = MiotSpecRepository.getLocalizedSpec(context, dev.specType)?.let { DeviceControls.scoped(dev, it) } ?: continue
            val p = spec.findPowerProp(dev.subSwitchSiid)
            if (p != null && p.isReadable) {
                queries.add(PropQuery(dev.did, p.siid, p.piid))
                propToDid["${dev.did}.${p.siid}.${p.piid}"] = dev to false
            } else {
                val cur = spec.findCurtainPositionProp()
                if (cur != null && cur.isReadable) {
                    queries.add(PropQuery(dev.did, cur.siid, cur.piid))
                    propToDid["${dev.did}.${cur.siid}.${cur.piid}"] = dev to true
                }
            }
            // Also fetch key environmental/sensor telemetry for card subtitles
            for (tp in spec.readableProps()) {
                if (tp.isWritable) continue
                val st = MiotI18nCatalog.extractShortType(tp.propType)
                if (st in telemetryKeys) {
                    queries.add(PropQuery(dev.did, tp.siid, tp.piid))
                    telemetryDevs.add(dev.did)
                }
            }
        }
        if (queries.isEmpty()) return emptyMap()

        val raw = getProperties(context, queries.distinct(), withSensorFallback = true)
        val states = LinkedHashMap<String, Boolean>()
        for ((key, value) in raw) {
            val (dev, isCurtain) = propToDid[key] ?: continue
            val inverted = MijiaStore.isPolarityInverted(context, dev.did)
            val logicalOn = if (isCurtain) {
                val pct = value.toString().toDoubleOrNull()?.takeIf { it in 0.0..100.0 }?.roundToInt() ?: continue
                MijiaStore.setCurtainOpenPct(dev.did, pct)
                val rawOpen = pct > 15
                if (inverted) !rawOpen else rawOpen
            } else {
                val rawOn = DeviceControls.boolValue(value) ?: continue
                if (inverted) !rawOn else rawOn
            }
            states[dev.did] = logicalOn
        }
        if (states.isNotEmpty()) MijiaStore.mergeSyncedPowerStates(context, states)

        // Update compact sensor/telemetry summaries for tiles, overlay & DeviceSpace cards
        if (telemetryDevs.isNotEmpty()) {
            val summaries = MijiaStore.getSensorSummaries(context)
            for (dev in online) {
                if (dev.did !in telemetryDevs) continue
                val spec = MiotSpecRepository.getLocalizedSpec(context, dev.specType, allowNetwork = false) ?: continue
                val snap = RichTunerBuilder.buildSnapshot(context, dev, spec, MijiaStore.getCachedDeviceProps(dev.did))
                if (snap.sensorSummary.isNotBlank()) {
                    summaries[dev.did] = snap.sensorSummary
                }
            }
            MijiaStore.saveSensorSummaries(context, summaries)
        }
        return states
    }

    // --- Manual Scenes ---
    fun fetchManualScenes(context: Context, force: Boolean = false): Result<List<ManualScene>> {
        if (!force && System.currentTimeMillis() - MijiaStore.getManualScenesTs(context) < 180_000L) {
            val cached = MijiaStore.getManualScenes(context)
            if (cached.isNotEmpty()) return Result.success(cached)
        }
        val homes = MijiaStore.getHomes(context)
        val uidFallback = MijiaStore.getAuthState(context).uid
        if (homes.isEmpty()) return Result.success(emptyList())

        val out = mutableListOf<ManualScene>()
        for (home in homes) {
            val ownerUid = home.uid.ifBlank { uidFallback }.toLongOrNull() ?: continue
            val homeId = home.id.toLongOrNull() ?: continue
            val body = JSONObject()
                .put("owner_uid", ownerUid)
                .put("home_id", homeId)
                .put("source", "zkp")
                .put("get_type", 2)
            val resp = postCloudApi(
                context,
                "/app/appgateway/miot/appsceneservice/AppSceneService/GetManualSceneList",
                body,
                useSceneHost = true,
                timeoutMs = 12_000,
            ).getOrNull() ?: continue
            val list = resp.optJSONObject("result")?.optJSONArray("scene_info_list") ?: continue
            for (i in 0 until list.length()) {
                val s = list.optJSONObject(i) ?: continue
                val sid = s.optString("scene_id")
                val name = s.optString("scene_name").ifBlank { s.optString("name") }
                if (sid.isBlank() || name.isBlank()) continue
                out.add(
                    ManualScene(
                        sceneId = sid,
                        name = name,
                        homeId = home.id,
                        homeName = home.name,
                        ownerUid = ownerUid.toString(),
                        roomId = s.optString("room_id"),
                        sceneType = s.optInt("scene_type", 2),
                        enabled = s.optBoolean("enable", true),
                        didsCount = s.optJSONArray("dids")?.length() ?: 0,
                    ),
                )
            }
        }
        MijiaStore.saveManualScenes(context, out)
        return Result.success(out)
    }

    fun executeManualScene(context: Context, scene: ManualScene): Result<Unit> {
        if (!inFlightScenes.add(scene.sceneId)) {
            return Result.failure(IllegalStateException("场景正在执行，请稍后再试"))
        }
        return try {
            val ownerUid = scene.ownerUid.ifBlank { MijiaStore.getAuthState(context).uid }.toLongOrNull()
                ?: return Result.failure(IllegalArgumentException("缺少 owner_uid"))
            val homeId = scene.homeId.toLongOrNull()
                ?: return Result.failure(IllegalArgumentException("缺少 home_id"))
            val sceneId = scene.sceneId.toLongOrNull()
                ?: return Result.failure(IllegalArgumentException("无效 scene_id"))
            val body = JSONObject()
                .put("owner_uid", ownerUid)
                .put("home_id", homeId)
                .put("scene_id", sceneId)
                .put("scene_type", scene.sceneType.takeIf { it > 0 } ?: 2)
            scene.roomId.toLongOrNull()?.let { body.put("room_id", it) }

            val resp = postCloudApi(
                context,
                "/app/appgateway/miot/appsceneservice/AppSceneService/NewRunScene",
                body,
                useSceneHost = true,
                timeoutMs = 12_000,
            ).getOrElse { return Result.failure(it) }
            val code = resp.optInt("code", -1)
            if (code == 0) {
                TraceLogger.write("Scene", "执行手动控制成功: ${scene.name} (${scene.sceneId})", context)
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(resp.optString("message").ifBlank { "执行失败($code)" }))
            }
        } finally {
            inFlightScenes.remove(scene.sceneId)
        }
    }

    // --- MiHome Automations (Dual-channel: MiHome Bridge -> mico -> ha) ---
    fun fetchAutomations(context: Context): Result<List<AutomationRule>> {
        val homes = MijiaStore.getHomes(context)
        val uidFallback = MijiaStore.getAuthState(context).uid
        val rulesById = LinkedHashMap<String, AutomationRule>()

        val candidateV2Paths = buildList {
            add("/appgateway/miot/appsceneservice/AppSceneService/GetSceneList")
            add("/appgateway/miot/appsceneservice/AppSceneService/GetSimpleSceneList")
            add("/appgateway/miot/appsceneservice/AppSceneService/GetCommonUsedSceneList")
        }.distinct()

        for (home in homes) {
            val ownerUid = home.uid.ifBlank { uidFallback }.toLongOrNull() ?: continue
            val homeId = home.id.toLongOrNull() ?: continue
            for (relPath in candidateV2Paths) {
                val payload = if (relPath.contains("Simple")) {
                    JSONObject().put("owner_uid", ownerUid).put("home_id", homeId).put("source", "zkp").put("get_type", 1)
                } else {
                    JSONObject().put("home_id", homeId).put("owner_uid", ownerUid).put("need_recommended_template", false)
                }
                val resp = callDualChannelSmartHomeApi(context, relPath, payload) ?: continue
                val arr = resp.optJSONObject("result")?.optJSONArray("scene_info_list")
                    ?: resp.optJSONObject("result")?.optJSONArray("list")
                    ?: continue
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val sid = s.optString("scene_id").ifBlank { s.optString("us_id") }
                    val name = s.optString("scene_name").ifBlank { s.optString("name") }
                    if (sid.isBlank() || name.isBlank()) continue
                    if (s.optInt("scene_type", 0) == 2) continue // skip manual scenes
                    rulesById[sid] = AutomationRule(
                        sceneId = sid,
                        usId = s.optString("us_id"),
                        apiKind = "v2",
                        name = name,
                        homeId = home.id,
                        homeName = home.name,
                        ownerUid = ownerUid.toString(),
                        roomId = s.optString("room_id"),
                        sceneType = s.optInt("scene_type", 0),
                        enabled = s.optBoolean("enable", true),
                    )
                }
                if (rulesById.isNotEmpty()) break
            }
            // Legacy v1 fallback
            val v1Resp = callDualChannelSmartHomeApi(
                context,
                "/scene/list",
                JSONObject().put("home_id", home.id).put("st_id", "15"),
            )
            val v1Obj = v1Resp?.optJSONObject("result")
            if (v1Obj != null) {
                val keys = v1Obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val s = v1Obj.optJSONObject(k) ?: continue
                    val usId = s.optString("us_id").ifBlank { k }
                    val name = s.optString("name")
                    if (usId.isBlank() || name.isBlank() || usId in rulesById) continue
                    rulesById[usId] = AutomationRule(
                        sceneId = usId,
                        usId = usId,
                        apiKind = "legacy_v1",
                        name = name,
                        homeId = home.id,
                        homeName = home.name,
                        ownerUid = ownerUid.toString(),
                        stId = s.optString("st_id", "15"),
                        enabled = s.optInt("status", 0) == 0 || s.optBoolean("enable", true),
                    )
                }
            }
        }
        val list = rulesById.values.toList()
        if (list.isNotEmpty()) MijiaStore.saveAutomationRules(context, list)
        return Result.success(list)
    }

    fun setAutomationEnabled(
        context: Context,
        sceneId: String,
        usId: String,
        apiKind: String,
        homeId: String,
        ownerUid: String,
        enable: Boolean,
    ): Result<Unit> {
        val key = "$homeId:$sceneId:$usId"
        if (!inFlightAutoSwitches.add(key)) return Result.failure(IllegalStateException("自动化规则正在更新，请稍后再试"))
        return try {
            val uidLong = ownerUid.ifBlank { MijiaStore.getAuthState(context).uid }.toLongOrNull() ?: 0L
            val homeLong = homeId.toLongOrNull() ?: 0L
            val sidLong = sceneId.toLongOrNull()

            if (apiKind == "legacy_v1" || sidLong == null) {
                val payload = JSONObject().put("us_id", usId.ifBlank { sceneId }).put("enable", enable)
                val resp = callDualChannelSmartHomeApi(context, "/scene/switch", payload)
                if (resp != null && resp.optInt("code", -1) == 0) return Result.success(Unit)
            }

            if (sidLong != null) {
                val v2Paths = buildList {
                    add("/appgateway/miot/appsceneservice/AppSceneService/NewEnable")
                    add("/appgateway/miot/appsceneservice/AppSceneService/ChangeEnable")
                    add("/appgateway/miot/appsceneservice/AppSceneService/Enable")
                }.distinct()
                val payload = JSONObject()
                    .put("scene_id", sidLong)
                    .put("enable", enable)
                    .apply {
                        if (homeLong > 0L) put("home_id", homeLong)
                        if (uidLong > 0L) put("owner_uid", uidLong)
                    }
                for (path in v2Paths) {
                    val resp = callDualChannelSmartHomeApi(context, path, payload)
                    if (resp != null && resp.optInt("code", -1) == 0) return Result.success(Unit)
                }
            }
            // Final legacy v1 fallback
            val fallback = callDualChannelSmartHomeApi(
                context,
                "/scene/switch",
                JSONObject().put("us_id", usId.ifBlank { sceneId }).put("enable", enable),
            )
            if (fallback != null && fallback.optInt("code", -1) == 0) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("自动化开关切换失败（建议开启官方米家 LSPosed 作用域以启用双通道代理）"))
            }
        } finally {
            inFlightAutoSwitches.remove(key)
        }
    }

    // --- 24h Sensor History Curves (Temperature / Humidity) ---
    fun fetchDeviceHistorySeries(
        context: Context,
        dev: MijiaDevice,
        spec: MijiaDeviceSpec?,
        forceRefresh: Boolean = false,
    ): List<SensorHistorySeries> {
        if (spec == null) return MijiaStore.getSensorHistorySeries(context, dev.did)
        val tempProp = spec.readableProps().firstOrNull {
            MiotI18nCatalog.extractShortType(it.propType) == "temperature"
        }
        val humProp = spec.readableProps().firstOrNull {
            MiotI18nCatalog.extractShortType(it.propType) == "relative-humidity"
        }
        if (tempProp == null && humProp == null) return emptyList()

        val cachedSeries = MijiaStore.getSensorHistorySeries(context, dev.did)
        val lastAt = historyFetchAtMs[dev.did] ?: 0L
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastAt > 0 && now - lastAt < (if (forceRefresh) 60_000L else 300_000L)) {
            return cachedSeries
        }

        if (!historyInFlight.add(dev.did)) return cachedSeries
        try {
            historyFetchAtMs[dev.did] = now
            return loadHistory(context, dev, tempProp, humProp, cachedSeries)
        } finally {
            historyInFlight.remove(dev.did)
        }
    }

    private val historyInFlight = ConcurrentHashMap.newKeySet<String>()

    private fun loadHistory(context: Context, dev: MijiaDevice, tempProp: MijiaPropSpec?,
                            humProp: MijiaPropSpec?, cachedSeries: List<SensorHistorySeries>): List<SensorHistorySeries> {
        val nowSec = System.currentTimeMillis() / 1000L
        val startSec = nowSec - 86_400L
        val uid = MijiaStore.getAuthState(context).uid
        val cachedProps = MijiaStore.getCachedDeviceProps(dev.did)
        val result = mutableListOf<SensorHistorySeries>()

        fun buildOneSeries(prop: MijiaPropSpec, metricKey: String, label: String, unit: String, bleEventKey: String) {
            val cloudPts = queryCloudHistoryPoints(context, dev, uid, prop, metricKey, bleEventKey, startSec, nowSec)
            val localPts = cachedSeries.firstOrNull { it.key == metricKey }?.points.orEmpty()
            val merged = LinkedHashMap<Long, Double>()
            // Bucket into 5-minute slots to deduplicate cleanly
            for (p in (localPts + cloudPts).sortedBy { it.timeSec }) {
                if (p.timeSec in (startSec - 1800L)..(nowSec + 600L)) {
                    val bucket = (p.timeSec / 300L) * 300L
                    merged[bucket] = p.value
                }
            }
            // Append live readout as latest point
            val liveRaw = cachedProps[prop.propKey]
            val liveVal = (liveRaw as? Number)?.toDouble() ?: liveRaw?.toString()?.toDoubleOrNull()
            if (liveVal != null && isSaneMetric(metricKey, liveVal)) {
                merged[nowSec] = liveVal
            }
            val finalPts = merged.entries.sortedBy { it.key }.map { HistoryPoint(it.key, it.value) }.takeLast(290)
            if (finalPts.isNotEmpty()) {
                result.add(SensorHistorySeries(key = metricKey, label = label, unit = unit, points = finalPts))
            }
        }

        if (tempProp != null) buildOneSeries(tempProp, "temperature", "温度", "°C", "4100")
        if (humProp != null) buildOneSeries(humProp, "relative-humidity", "湿度", "%", "4102")

        if (result.isNotEmpty()) {
            MijiaStore.saveSensorHistorySeries(context, dev.did, result)
            val summary = result.joinToString(", ") { "${it.label}=${it.points.size}点" }
            TraceLogger.write("History", "24h历史曲线 ${dev.name}: $summary", context)
        }
        return result
    }

    private fun queryCloudHistoryPoints(
        context: Context,
        dev: MijiaDevice,
        uid: String,
        prop: MijiaPropSpec,
        metricKey: String,
        bleEventKey: String,
        startSec: Long,
        endSec: Long,
    ): List<HistoryPoint> {
        val baseDid = baseDeviceId(dev.did)
        val propKey = "${prop.siid}.${prop.piid}"
        val isBle = baseDid.startsWith("blt.")

        // 1. Official Mi Home /v2/user/statistics (stat_hour_v3 & raw)
        val statKeys = buildList {
            add("prop.$propKey")
            add(propKey)
            if (isBle) {
                add("event.$bleEventKey")
                add(bleEventKey)
            }
        }
        for (dataType in listOf("stat_hour_v3", "raw")) {
            for (k in statKeys) {
                val payload = JSONObject()
                    .put("did", baseDid)
                    .put("key", k)
                    .put("data_type", dataType)
                    .put("time_start", startSec)
                    .put("time_end", endSec)
                    .put("limit", if (dataType == "raw") 200 else 48)
                val resp = callDualChannelSmartHomeApi(context, "/v2/user/statistics", payload, dev.model) ?: return emptyList()
                val pts = parseHistoryResponse(resp, metricKey)
                if (pts.size >= 2) {
                    TraceLogger.write("History", "命中 /v2/user/statistics ($dataType, $k): ${pts.size}点", context)
                    return pts
                }
            }
        }

        // 2. Classic /user/get_user_device_data (prop & BLE event)
        val dataQueries = buildList {
            add(Triple("prop", propKey, "hour"))
            add(Triple("prop", propKey, "raw"))
            if (isBle) {
                add(Triple("event", bleEventKey, "raw"))
                add(Triple("store", if (metricKey == "temperature") "temperature" else "humidity", "raw"))
            }
        }
        for ((type, key, group) in dataQueries) {
            val payload = JSONObject()
                .put("did", baseDid)
                .put("type", type)
                .put("key", key)
                .put("time_start", startSec)
                .put("time_end", endSec)
                .put("limit", 200)
                .put("group", group)
            if (uid.isNotBlank()) payload.put("uid", uid)
            val resp = callDualChannelSmartHomeApi(context, "/user/get_user_device_data", payload, dev.model) ?: return emptyList()
            val pts = parseHistoryResponse(resp, metricKey)
            if (pts.size >= 2) {
                TraceLogger.write("History", "命中 /user/get_user_device_data ($type/$key/$group): ${pts.size}点", context)
                return pts
            }
        }
        val bridgeAlive = CameraBridgeClient.getAliveMainBinder() != null
        TraceLogger.write("History", "云端24h无返回 ${dev.model} ($metricKey) bridgeAlive=$bridgeAlive", context)
        return emptyList()
    }

    private fun parseHistoryResponse(resp: JSONObject?, metricKey: String): List<HistoryPoint> {
        if (resp == null || resp.optInt("code", -1) != 0) return emptyList()
        val arr = resp.optJSONArray("result")
            ?: resp.optJSONObject("result")?.optJSONArray("list")
            ?: resp.optJSONObject("result")?.optJSONArray("data")
            ?: return emptyList()
        val out = mutableListOf<HistoryPoint>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            var ts = item.optLong("time", 0L)
            if (ts <= 0L) ts = item.optLong("timestamp", 0L)
            if (ts > 10_000_000_000L) ts /= 1000L // ms -> sec
            if (ts <= 0L) continue
            val value = parseHistoryPointValue(item.opt("value"), metricKey) ?: continue
            out.add(HistoryPoint(ts, value))
        }
        return out.sortedBy { it.timeSec }
    }

    fun parseHistoryPointValue(raw: Any?, metricKey: String): Double? {
        if (raw == null || raw == JSONObject.NULL) return null
        val extracted: Double? = when (raw) {
            is Number -> raw.toDouble()
            is JSONArray -> if (raw.length() > 0) parseHistoryPointValue(raw.opt(0), metricKey) else null
            is JSONObject -> {
                raw.optDouble("avg").takeIf { !it.isNaN() }
                    ?: raw.optDouble("value").takeIf { !it.isNaN() }
                    ?: run {
                        val mn = raw.optDouble("min")
                        val mx = raw.optDouble("max")
                        if (!mn.isNaN() && !mx.isNaN()) (mn + mx) / 2.0 else null
                    }
            }
            is String -> {
                val t = raw.trim()
                when {
                    t.startsWith("[") -> runCatching { parseHistoryPointValue(JSONArray(t), metricKey) }.getOrNull()
                    t.startsWith("{") -> runCatching { parseHistoryPointValue(JSONObject(t), metricKey) }.getOrNull()
                    else -> t.toDoubleOrNull()
                }
            }
            else -> raw.toString().toDoubleOrNull()
        }
        var v = extracted ?: return null
        // Handle BLE 0.1-unit integer scaling (e.g. 253 -> 25.3°C, 570 -> 57.0%)
        if (metricKey == "temperature" && (v > 100.0 || v < -60.0)) v /= 10.0
        if (metricKey == "relative-humidity" && v > 100.0) v /= 10.0
        return if (isSaneMetric(metricKey, v)) Math.round(v * 10.0) / 10.0 else null
    }

    private fun isSaneMetric(metricKey: String, v: Double): Boolean = when (metricKey) {
        "temperature" -> v in -40.0..85.0
        "relative-humidity" -> v in 0.0..100.0
        else -> v.isFinite()
    }

    private fun callDualChannelSmartHomeApi(
        context: Context,
        relPath: String,
        payload: JSONObject,
        model: String = "",
    ): JSONObject? {
        // Only explicit scene operations may use the Mi Home session.
        val history = relPath == "/v2/user/statistics" || relPath == "/user/get_user_device_data"
        if (!history) CameraBridgeClient.callSmartHomeApi(relPath, payload.toString(), context, model)?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let { if (it.optInt("code", -1) == 0) return it }
        }
        val appPath = if (relPath.startsWith("/app/")) relPath else "/app${if (relPath.startsWith("/")) relPath else "/$relPath"}"
        if (history) return postCloudApi(context, appPath, payload, timeoutMs = 3500).getOrNull()
        // Channel 2: mico.api.mijia.tech
        postCloudApi(context, appPath, payload, useSceneHost = true, timeoutMs = 10_000).getOrNull()?.let {
            if (it.optInt("code", -1) == 0) return it
        }
        // Channel 3: ha.api.io.mi.com
        return postCloudApi(context, appPath, payload, useSceneHost = false, timeoutMs = 10_000).getOrNull()
    }
}
