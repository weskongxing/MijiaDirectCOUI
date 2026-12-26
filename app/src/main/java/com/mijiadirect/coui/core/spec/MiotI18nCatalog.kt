package com.mijiadirect.coui.core.spec

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object MiotI18nCatalog {
    private val zhDictCache = ConcurrentHashMap<String, Map<String, String>>()

    val SERVICE_ZH: Map<String, String> = mapOf(
        "light" to "照明",
        "switch" to "开关",
        "air-conditioner" to "空调",
        "air-condition-outlet" to "空调",
        "fan" to "风扇",
        "curtain" to "窗帘",
        "window-opener" to "开窗器",
        "air-purifier" to "空气净化器",
        "humidifier" to "加湿器",
        "dehumidifier" to "除湿机",
        "heater" to "取暖器",
        "bath-heater" to "浴霸",
        "water-heater" to "热水器",
        "vacuum" to "扫地机",
        "television" to "电视",
        "speaker" to "音箱",
        "camera-control" to "摄像机控制",
        "indicator-light" to "指示灯",
        "physical-controls-locked" to "童锁",
        "alarm" to "提示音",
        "environment" to "环境监测",
        "temperature-humidity-sensor" to "温湿度传感器",
        "occupancy-sensor" to "人在传感器",
        "motion-sensor" to "人体传感器",
        "magnet-sensor" to "门窗传感器",
        "submersion-sensor" to "水浸传感器",
        "power-consumption" to "用电统计",
        "battery" to "电池",
        "lock" to "门锁",
        "night-light" to "夜灯",
        "ptc-bath-heater" to "风暖浴霸",
        "air-fresh" to "新风机",
    )

    val PROP_ZH: Map<String, String> = mapOf(
        "on" to "开关",
        "brightness" to "亮度",
        "color-temperature" to "色温",
        "color" to "颜色",
        "color-mode" to "色彩模式",
        "saturability" to "饱和度",
        "mode" to "模式",
        "target-temperature" to "目标温度",
        "temperature" to "温度",
        "relative-humidity" to "相对湿度",
        "target-humidity" to "目标湿度",
        "fan-level" to "风速档位",
        "speed-level" to "风速",
        "stepless-fan-level" to "无级风速",
        "horizontal-swing" to "左右扫风",
        "vertical-swing" to "上下扫风",
        "horizontal-angle" to "左右摆头角度",
        "vertical-angle" to "上下摆头角度",
        "sleep-mode" to "睡眠模式",
        "eco" to "节能模式",
        "heater" to "辅热",
        "dryer" to "烘干/自清洁",
        "anion" to "负离子",
        "uv" to "紫外杀菌",
        "motor-control" to "窗帘控制",
        "target-position" to "目标位置",
        "current-position" to "当前位置",
        "motor-reverse" to "电机反转",
        "volume" to "音量",
        "mute" to "静音",
        "status" to "工作状态",
        "fault" to "故障码",
        "physical-controls-locked" to "童锁",
        "alarm" to "提示音",
        "indicator-light" to "指示灯",
        "default-power-on-state" to "通电默认状态",
        "anti-flicker" to "防闪烁",
        "illumination" to "光照度",
        "occupancy-status" to "人在状态",
        "no-one-determine-time" to "无人判定时间",
        "has-someone-duration" to "有人持续时间",
        "no-one-duration" to "无人持续时间",
        "contact-state" to "门窗状态",
        "submersion-state" to "浸水状态",
        "pm2.5-density" to "PM2.5",
        "co2-density" to "CO₂ 浓度",
        "tvoc-density" to "TVOC",
        "electric-power" to "当前功率",
        "voltage" to "电压",
        "electric-current" to "电流",
        "power-consumption" to "累计电量",
        "battery-level" to "电池电量",
        "working-time" to "运行时长",
        "countdown-time" to "定时关机",
        "off-delay-time" to "延时关闭",
        "delay-time" to "延时时间",
        "night-shot" to "夜视模式",
        "recording-mode" to "录像模式",
        "motion-tracking" to "移动追踪",
        "wdr-mode" to "宽动态 WDR",
        "glimmer-full-color" to "微光全彩",
        "input-control" to "信号源",
        "sweep-type" to "清扫模式",
        "suction-level" to "吸力档位",
        "sweep-water-output" to "拖地水量",
        "carpet-press" to "地毯增压",
        "flex-switch" to "灵动开关",
        "decouple-mode" to "转无线开关",
    )

    val ENUM_ZH: Map<String, String> = mapOf(
        "auto" to "自动",
        "cool" to "制冷",
        "heat" to "制热",
        "dry" to "除湿",
        "fan" to "送风",
        "sleep" to "睡眠",
        "silent" to "静音",
        "quiet" to "安静",
        "low" to "低档",
        "medium" to "中档",
        "mid" to "中档",
        "high" to "高档",
        "strong" to "强力",
        "turbo" to "强劲",
        "favorite" to "最爱",
        "day" to "日光",
        "night" to "夜灯",
        "warmth" to "温馨",
        "reading" to "阅读",
        "tv" to "影院",
        "movie" to "观影",
        "computer" to "电脑",
        "hospitality" to "会客",
        "entertainment" to "娱乐",
        "open" to "打开",
        "close" to "关闭",
        "pause" to "暂停",
        "stop" to "停止",
        "idle" to "待机",
        "busy" to "运行中",
        "charging" to "充电中",
        "sweeping" to "清扫中",
        "go charging" to "回充中",
        "default" to "默认",
        "off" to "关闭",
        "on" to "开启",
        "memory" to "断电记忆",
        "keep" to "断电记忆",
        "wired" to "有线模式",
        "wireless" to "转无线开关",
        "straight wind" to "直吹风",
        "natural wind" to "自然风",
        "sweep" to "单扫",
        "mop" to "单拖",
        "sweep and mop" to "扫拖一体",
        "no one" to "无人",
        "has one" to "有人",
    )

    val ACTION_ZH: Map<String, String> = mapOf(
        "start-sweep" to "开始清扫",
        "stop-sweeping" to "停止清扫",
        "start-charge" to "开始回充",
        "start-mop" to "开始拖地",
        "start-sweep-mop" to "开始扫拖",
        "play" to "播放",
        "pause" to "暂停",
        "next" to "下一首",
        "previous" to "上一首",
        "play-text" to "播报文字",
        "execute-text-directive" to "执行指令",
        "turn-on" to "开启",
        "turn-off" to "关闭",
        "identify" to "定位设备",
        "pet-food-out" to "出粮",
    )

    fun loadOrFetchZhDict(context: Context, urn: String, allowNetwork: Boolean = true): Map<String, String> {
        if (urn.isBlank()) return emptyMap()
        zhDictCache[urn]?.let { return it }

        val dir = File(context.filesDir, "mijia_specs_i18n").apply { mkdirs() }
        val safeName = urn.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".json"
        val cacheFile = File(dir, safeName)
        if (cacheFile.exists() && cacheFile.length() > 2) {
            runCatching { parseMultiLangJson(cacheFile.readText()) }
                .getOrNull()?.takeIf { it.isNotEmpty() }
                ?.let {
                    zhDictCache[urn] = it
                    return it
                }
        }

        if (!allowNetwork) return emptyMap()
        val fetched = runCatching {
            val url = URL("https://miot-spec.org/instance/v2/multiLanguage?urn=${URLEncoder.encode(urn, "UTF-8")}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3800
                readTimeout = 4500
                setRequestProperty("User-Agent", "ha_xiaomi_home/0.4.5 Android")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching emptyMap()
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseMultiLangJson(raw)
                if (parsed.isNotEmpty()) runCatching { cacheFile.writeText(raw) }
                parsed
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyMap())

        if (fetched.isNotEmpty()) zhDictCache[urn] = fetched
        return fetched
    }

    private fun parseMultiLangJson(raw: String): Map<String, String> {
        val root = JSONObject(raw)
        val data = root.optJSONObject("data") ?: root
        val zh = data.optJSONObject("zh_cn")
            ?: data.optJSONObject("zh-CN")
            ?: data.optJSONObject("zh_CN")
            ?: return emptyMap()
        return buildMap {
            val keys = zh.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = zh.optString(k).trim()
                if (v.isNotBlank()) put(k, v)
            }
        }
    }

    fun localizeService(siid: Int, serviceType: String, rawDesc: String, dict: Map<String, String>): String {
        dict["service:${formatId(siid)}"]?.let { return it }
        if (containsChinese(rawDesc)) return rawDesc
        val shortType = extractShortType(serviceType)
        return SERVICE_ZH[shortType] ?: rawDesc.ifBlank { shortType }
    }

    fun localizeProp(
        siid: Int,
        piid: Int,
        propType: String,
        rawDesc: String,
        dict: Map<String, String>,
    ): String {
        dict["service:${formatId(siid)}:property:${formatId(piid)}"]?.let { return it }
        if (containsChinese(rawDesc)) return rawDesc
        val shortType = extractShortType(propType)
        return PROP_ZH[shortType] ?: rawDesc.ifBlank { shortType }
    }

    fun localizeEnum(
        siid: Int,
        piid: Int,
        listIndex: Int,
        rawDesc: String,
        dict: Map<String, String>,
    ): String {
        dict["service:${formatId(siid)}:property:${formatId(piid)}:valuelist:${formatId(listIndex)}"]?.let { return it }
        if (containsChinese(rawDesc)) return rawDesc
        return ENUM_ZH[rawDesc.trim().lowercase()] ?: rawDesc
    }

    fun localizeAction(
        siid: Int,
        aiid: Int,
        actionType: String,
        rawDesc: String,
        dict: Map<String, String>,
    ): String {
        dict["service:${formatId(siid)}:action:${formatId(aiid)}"]?.let { return it }
        if (containsChinese(rawDesc)) return rawDesc
        val shortType = extractShortType(actionType)
        return ACTION_ZH[shortType] ?: rawDesc.ifBlank { shortType }
    }

    private fun formatId(id: Int): String = id.toString().padStart(3, '0')

    fun extractShortType(urn: String): String {
        val parts = urn.split(':')
        return if (parts.size >= 4) parts[3].lowercase() else urn.lowercase()
    }

    fun containsChinese(text: String): Boolean = text.any { it in '\u4E00'..'\u9FFF' }
}
