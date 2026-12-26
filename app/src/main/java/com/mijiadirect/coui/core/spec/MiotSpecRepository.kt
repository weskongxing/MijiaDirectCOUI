package com.mijiadirect.coui.core.spec

import android.content.Context
import com.mijiadirect.coui.core.model.MijiaActionSpec
import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaEnumValue
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.model.MijiaValueRange
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object MiotSpecRepository {
    private val specCache = ConcurrentHashMap<String, MijiaDeviceSpec>()
    private val localizedCache = ConcurrentHashMap<String, MijiaDeviceSpec>()

    fun getSpec(context: Context, urn: String, allowNetwork: Boolean = true): MijiaDeviceSpec? {
        if (urn.isBlank()) return null
        specCache[urn]?.let { return it }

        val dir = File(context.filesDir, "mijia_specs").apply { mkdirs() }
        val file = File(dir, urn.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".json")
        if (file.exists() && file.length() > 10) {
            runCatching { parseSpecJson(urn, file.readText()) }.getOrNull()?.let {
                specCache[urn] = it
                return it
            }
        }
        if (!allowNetwork) return null

        val raw = runCatching {
            val url = URL("https://miot-spec.org/miot-spec-v2/instance?type=${URLEncoder.encode(urn, "UTF-8")}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "ha_xiaomi_home/0.4.5 Android")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

        val parsed = runCatching { parseSpecJson(urn, raw) }.getOrNull() ?: return null
        runCatching { file.writeText(raw) }
        specCache[urn] = parsed
        return parsed
    }

    fun getLocalizedSpec(context: Context, urn: String, allowNetwork: Boolean = true): MijiaDeviceSpec? {
        if (urn.isBlank()) return null
        localizedCache[urn]?.let { return it }
        val base = getSpec(context, urn, allowNetwork) ?: return null
        val dict = MiotI18nCatalog.loadOrFetchZhDict(context, urn, allowNetwork)
        val localized = base.copy(
            properties = base.properties.map { p ->
                p.copy(
                    serviceDescription = MiotI18nCatalog.localizeService(p.siid, p.serviceType, p.serviceDescription, dict),
                    description = MiotI18nCatalog.localizeProp(p.siid, p.piid, p.propType, p.description, dict),
                    valueList = p.valueList.mapIndexed { idx, ev ->
                        ev.copy(description = MiotI18nCatalog.localizeEnum(p.siid, p.piid, idx, ev.description, dict))
                    },
                )
            },
            actions = base.actions.map { a ->
                a.copy(
                    serviceDescription = MiotI18nCatalog.localizeService(a.siid, a.serviceType, a.serviceDescription, dict),
                    description = MiotI18nCatalog.localizeAction(a.siid, a.aiid, a.actionType, a.description, dict),
                )
            },
        )
        if (dict.isNotEmpty()) localizedCache[urn] = localized
        return localized
    }

    fun parseSpecJson(urn: String, raw: String): MijiaDeviceSpec {
        val root = JSONObject(raw)
        val deviceType = root.optString("type", urn)
        require(!urn.startsWith("urn:") || root.optString("type") == urn) { "设备规格型号不匹配" }
        require(root.optJSONArray("services") != null) { "缺少服务列表" }
        val desc = root.optString("description")
        val props = mutableListOf<MijiaPropSpec>()
        val actions = mutableListOf<MijiaActionSpec>()

        val services = root.optJSONArray("services")
        if (services != null) {
            for (i in 0 until services.length()) {
                val svc = services.optJSONObject(i) ?: continue
                val siid = svc.optInt("iid", -1)
                if (siid <= 0) continue
                val svcType = svc.optString("type")
                // Skip device-information service (siid 1 typically) for cleaner controls, keep battery/sensor
                val svcDesc = svc.optString("description")
                if (svcType.contains(":device-information:", ignoreCase = true)) continue

                val propArr = svc.optJSONArray("properties")
                if (propArr != null) {
                    for (j in 0 until propArr.length()) {
                        val p = propArr.optJSONObject(j) ?: continue
                        val piid = p.optInt("iid", -1)
                        if (piid <= 0) continue
                        val accessArr = p.optJSONArray("access")
                        val access = if (accessArr != null) {
                            List(accessArr.length()) { accessArr.optString(it) }
                        } else {
                            emptyList()
                        }
                        val rangeArr = p.optJSONArray("value-range")
                        val range = rangeArr?.let {
                            val min = it.optDouble(0, Double.NaN)
                            val max = it.optDouble(1, Double.NaN)
                            val step = if (it.length() > 2) it.optDouble(2, Double.NaN) else 1.0
                            if (!min.isFinite() || !max.isFinite() || !step.isFinite() ||
                                min >= max || step <= 0 || !(max - min).isFinite() ||
                                min.toFloat() >= max.toFloat() || !min.toFloat().isFinite() || !max.toFloat().isFinite()
                            ) continue
                            MijiaValueRange(min, max, step)
                        }
                        val listArr = p.optJSONArray("value-list")
                        val enumList = if (listArr != null) {
                            (0 until listArr.length()).mapNotNull { idx ->
                                val item = listArr.optJSONObject(idx) ?: return@mapNotNull null
                                val value = item.opt("value")?.toString()?.toIntOrNull() ?: return@mapNotNull null
                                val rawDesc = item.optString("description").orEmpty().trim()
                                val rawComment = item.optString("comment").orEmpty().trim()
                                val bestEnumLabel = when {
                                    rawComment.any { it.code in 0x4E00..0x9FFF } -> rawComment
                                    rawDesc.isNotBlank() -> rawDesc
                                    else -> rawComment
                                }
                                MijiaEnumValue(
                                    value = value,
                                    description = bestEnumLabel,
                                )
                            }
                        } else {
                            emptyList()
                        }
                        if (listArr != null && (enumList.size != listArr.length() ||
                                enumList.distinctBy { it.value }.size != enumList.size)) continue
                        val rawPropDesc = p.optString("description").trim()
                        val rawPropComment = p.optString("comment").trim()
                        val bestPropDesc = when {
                            rawPropComment.any { it.code in 0x4E00..0x9FFF } -> rawPropComment
                            rawPropDesc.isNotBlank() -> rawPropDesc
                            else -> rawPropComment
                        }
                        val rawSvcComment = svc.optString("comment").trim()
                        val bestSvcDesc = if (rawSvcComment.any { it.code in 0x4E00..0x9FFF }) rawSvcComment else svcDesc
                        props.add(
                            MijiaPropSpec(
                                siid = siid,
                                piid = piid,
                                serviceType = svcType,
                                serviceDescription = bestSvcDesc,
                                propType = p.optString("type"),
                                description = bestPropDesc,
                                format = p.optString("format", "int"),
                                access = access,
                                unit = p.optString("unit"),
                                valueRange = range,
                                valueList = enumList,
                            ),
                        )
                    }
                }

                val actArr = svc.optJSONArray("actions")
                if (actArr != null) {
                    for (j in 0 until actArr.length()) {
                        val a = actArr.optJSONObject(j) ?: continue
                        val aiid = a.optInt("iid", -1)
                        if (aiid <= 0) continue
                        val inArr = a.optJSONArray("in")
                        val inPiids = if (inArr != null) List(inArr.length()) { inArr.optInt(it) } else emptyList()
                        actions.add(
                            MijiaActionSpec(
                                siid = siid,
                                aiid = aiid,
                                serviceType = svcType,
                                serviceDescription = svcDesc,
                                actionType = a.optString("type"),
                                description = a.optString("description"),
                                inPiids = inPiids,
                            ),
                        )
                    }
                }
            }
        }
        require(props.distinctBy { it.propKey }.size == props.size &&
            actions.distinctBy { it.siid to it.aiid }.size == actions.size) { "重复的属性或动作编号" }
        return MijiaDeviceSpec(urn = urn, deviceType = deviceType, description = desc, properties = props, actions = actions)
    }
}
