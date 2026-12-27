package com.mijiadirect.coui.tile

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.store.MijiaStore
import java.util.Collections
import java.util.Locale

object TileIconRenderer {
    data class IconCatalogEntry(val key: String, private val labelId: Int) { val label get() = msg(labelId) }

    val ICON_CATALOG: List<IconCatalogEntry> = listOf(
        IconCatalogEntry("CEILING_LAMP", R.string.ui_ceiling_light),
        IconCatalogEntry("DOWNLIGHT", R.string.ui_spotlight),
        IconCatalogEntry("LIGHT_STRIP", R.string.ui_light_strip),
        IconCatalogEntry("DESK_LAMP", R.string.ui_desk_lamp),
        IconCatalogEntry("BATH_HEATER", R.string.ui_bathroom_heater),
        IconCatalogEntry("AC", R.string.ui_air_conditioner),
        IconCatalogEntry("FAN", R.string.ui_fan),
        IconCatalogEntry("CURTAIN", R.string.ui_curtains),
        IconCatalogEntry("HEATER", R.string.ui_heater),
        IconCatalogEntry("WATER_HEATER", R.string.ui_water_heater),
        IconCatalogEntry("ENV_APPLIANCE", R.string.ui_air_treatment),
        IconCatalogEntry("CAMERA", R.string.ui_camera_406),
        IconCatalogEntry("LOCK", R.string.ui_smart_lock),
        IconCatalogEntry("TEMP_SENSOR", R.string.ui_climate_sensor),
        IconCatalogEntry("PRESENCE_SENSOR", R.string.ui_motion_or_contact_sensor),
        IconCatalogEntry("TV_MEDIA", R.string.ui_tv_or_projector),
        IconCatalogEntry("SPEAKER", R.string.ui_smart_speaker),
        IconCatalogEntry("VACUUM", R.string.ui_robot_vacuum),
        IconCatalogEntry("OUTLET_PLUG", R.string.ui_outlet),
        IconCatalogEntry("WALL_SWITCH", R.string.ui_wall_switch),
        IconCatalogEntry("SCENE_HOME", R.string.ui_arrival),
        IconCatalogEntry("SCENE_LEAVE", R.string.ui_departure),
        IconCatalogEntry("SCENE_SLEEP", R.string.ui_sleep),
        IconCatalogEntry("SCENE_MOVIE", R.string.ui_cinema),
        IconCatalogEntry("SCENE_LIGHTS_ALL", R.string.ui_lights),
        IconCatalogEntry("SCENE_DEFAULT", R.string.ui_quick_action),
    )

    private val lruCache: MutableMap<String, Icon> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Icon>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Icon>?): Boolean = size > 64
        },
    )

    fun resolveDeviceCategory(dev: MijiaDevice): String {
        val name = dev.name
        val nameLower = name.lowercase(Locale.ROOT)
        val meta = "${dev.model} ${dev.category} ${dev.specType}".lowercase(Locale.ROOT)

        // 1. Sensors (non-sub-switches)
        if (!dev.isSubSwitch) {
            if (listOf("thermometer", "hygrometer", "sensor_ht", "temp_hum", "温湿", "温度计", "湿度计").any { meta.contains(it) || nameLower.contains(it) }) {
                return "TEMP_SENSOR"
            }
            if (listOf("motion", "occupy", "occupancy", "presence", "magnet", "submersion", "water-leak", "smoke", "natgas", "sensor", "传感器", "人在", "人体", "存在", "门磁", "门窗传感", "水浸", "烟雾").any { meta.contains(it) || nameLower.contains(it) }) {
                return if (name.contains("温")) "TEMP_SENSOR" else "PRESENCE_SENSOR"
            }
        }

        // 2. Metadata (skipped for generic switches/plugs/sub-switches so appliance name wins)
        val isGenericSwitchOrPlug = dev.isSubSwitch ||
            listOf("switch", "ctrl_", "relay", "plug", "outlet", "acpartner", "miir", "remote").any { meta.contains(it) }
        if (!isGenericSwitchOrPlug) {
            when {
                meta.contains("bath-heater") || meta.contains("bhf_light") -> return "BATH_HEATER"
                meta.contains("camera") || meta.contains("videodoorbell") || meta.contains("cateye") -> return "CAMERA"
                meta.contains("lock") -> return "LOCK"
                listOf("curtain", "airer", "roller-shade", "window-opener").any { meta.contains(it) } -> return "CURTAIN"
                meta.contains("air-condition") || meta.contains("aircondition") -> return "AC"
                meta.contains("fan") -> return "FAN"
                meta.contains("water-heater") -> return "WATER_HEATER"
                meta.contains("heater") || meta.contains("blanket") -> return "HEATER"
                listOf("humidifier", "dehumidifier", "derh", "purifier", "airp", "fresh").any { meta.contains(it) } -> return "ENV_APPLIANCE"
                meta.contains("vacuum") -> return "VACUUM"
                listOf("television", ".tv.", "projector", "stb").any { meta.contains(it) } -> return "TV_MEDIA"
                meta.contains("speaker") -> return "SPEAKER"
                meta.contains("light") || meta.contains("lamp") -> return classifyLampByName(name)
            }
        }

        // 3. Name keyword fallback
        return when {
            name.contains("浴霸") -> "BATH_HEATER"
            listOf("筒灯", "射灯", "轨道灯", "格栅灯", "斗胆").any { name.contains(it) } -> "DOWNLIGHT"
            listOf("线性", "线型", "线形", "灯带", "灯条", "洗墙", "氛围灯", "漫反射").any { name.contains(it) } -> "LIGHT_STRIP"
            listOf("台灯", "床头灯", "夜灯", "伴睡", "护眼灯", "屏幕挂灯", "落地灯").any { name.contains(it) } -> "DESK_LAMP"
            listOf("窗帘", "纱帘", "卷帘", "晾衣架").any { name.contains(it) } -> "CURTAIN"
            listOf("空调", "冷气", "暖气").any { name.contains(it) } -> "AC"
            listOf("风扇", "循环扇", "排气扇", "换气扇").any { name.contains(it) } -> "FAN"
            listOf("热水器", "小厨宝", "壁挂炉").any { name.contains(it) } -> "WATER_HEATER"
            listOf("取暖", "电暖", "电热毯", "暖风机", "地暖").any { name.contains(it) } -> "HEATER"
            listOf("净化", "新风", "加湿", "除湿").any { name.contains(it) } -> "ENV_APPLIANCE"
            listOf("摄像", "监控", "猫眼", "门铃").any { name.contains(it) } -> "CAMERA"
            listOf("门锁", "智能锁", "指纹锁").any { name.contains(it) } -> "LOCK"
            listOf("扫地", "扫拖", "拖地机").any { name.contains(it) } -> "VACUUM"
            listOf("电视", "投影", "机顶盒").any { name.contains(it) } -> "TV_MEDIA"
            listOf("音箱", "小爱").any { name.contains(it) } -> "SPEAKER"
            name.contains("灯") -> "CEILING_LAMP"
            listOf("蚊香", "插座", "排插", "outlet", "plug").any { nameLower.contains(it) } -> "OUTLET_PLUG"
            listOf("switch", "ctrl_", "开关").any { nameLower.contains(it) } -> "WALL_SWITCH"
            dev.isSubSwitch -> "CEILING_LAMP"
            else -> "PANEL_HUB"
        }
    }

    private fun classifyLampByName(name: String): String = when {
        name.contains("浴霸") -> "BATH_HEATER"
        listOf("筒灯", "射灯", "轨道灯", "格栅灯", "斗胆").any { name.contains(it) } -> "DOWNLIGHT"
        listOf("线性", "线型", "线形", "灯带", "灯条", "洗墙", "氛围灯", "漫反射").any { name.contains(it) } -> "LIGHT_STRIP"
        listOf("台灯", "床头灯", "夜灯", "伴睡", "护眼灯", "屏幕挂灯", "落地灯").any { name.contains(it) } -> "DESK_LAMP"
        else -> "CEILING_LAMP"
    }

    fun resolveSceneCategory(sceneName: String): String = when {
        listOf("回家", "到家", "归家").any { sceneName.contains(it) } -> "SCENE_HOME"
        listOf("离家", "出门", "外出").any { sceneName.contains(it) } -> "SCENE_LEAVE"
        listOf("睡眠", "晚安", "睡觉", "助眠", "就寝").any { sceneName.contains(it) } -> "SCENE_SLEEP"
        listOf("观影", "电影", "影院", "追剧").any { sceneName.contains(it) } -> "SCENE_MOVIE"
        listOf("空调", "制冷", "制热", "冷气").any { sceneName.contains(it) } -> "AC"
        listOf("窗帘", "纱帘", "卷帘").any { sceneName.contains(it) } -> "CURTAIN_HALF"
        listOf("扫地", "扫拖", "清扫", "打扫").any { sceneName.contains(it) } -> "VACUUM"
        listOf("新风", "净化", "除湿", "加湿").any { sceneName.contains(it) } -> "ENV_APPLIANCE"
        sceneName.contains("浴霸") -> "BATH_HEATER"
        listOf("风扇", "循环扇", "换气").any { sceneName.contains(it) } -> "FAN"
        listOf("取暖", "电暖", "地暖").any { sceneName.contains(it) } -> "HEATER"
        listOf("灯", "照明", "全开", "全关").any { sceneName.contains(it) } -> "SCENE_LIGHTS_ALL"
        else -> "SCENE_DEFAULT"
    }

    fun resolveCurtainVariant(openPct: Int, powerOn: Boolean?): String = when {
        openPct >= 85 -> "CURTAIN_OPEN"
        openPct in 0..15 -> "CURTAIN_CLOSED"
        openPct in 16..84 -> "CURTAIN_HALF"
        powerOn == true -> "CURTAIN_OPEN"
        powerOn == false -> "CURTAIN_CLOSED"
        else -> "CURTAIN_HALF"
    }

    fun createSafeFallbackIcon(context: Context, isScene: Boolean): Icon {
        return runCatching {
            Icon.createWithResource(context, if (isScene) R.drawable.ic_qs_mijia_scene else R.drawable.ic_qs_mijia)
        }.getOrElse {
            Icon.createWithBitmap(renderVectorBitmap(if (isScene) "SCENE_DEFAULT" else "PANEL_HUB", isActive = false))
        }
    }

    fun buildSmartTileIcon(context: Context, rawCategory: String, isActive: Boolean): Icon {
        val cacheKey = if (rawCategory.startsWith("CURTAIN_")) rawCategory else "$rawCategory:${if (isActive) 1 else 0}"
        lruCache[cacheKey]?.let { return it }
        val icon = runCatching {
            Icon.createWithBitmap(renderVectorBitmap(rawCategory, isActive))
        }.getOrElse {
            createSafeFallbackIcon(context, rawCategory.startsWith("SCENE"))
        }
        lruCache[cacheKey] = icon
        return icon
    }

    fun resolveEffectiveDeviceIcon(context: Context, dev: MijiaDevice, isActive: Boolean): Icon {
        val custom = MijiaStore.getCustomTileIcons(context)["dev:${dev.did}"]
        var cat = custom?.takeIf { it.isNotBlank() && it != "AUTO" } ?: resolveDeviceCategory(dev)
        if (cat == "CURTAIN") {
            val pct = MijiaStore.getCurtainOpenPct(dev.did)
            cat = resolveCurtainVariant(pct, MijiaStore.getDevicePowerState(context, dev.did))
        }
        return buildSmartTileIcon(context, cat, isActive)
    }

    fun resolveEffectiveSceneIcon(context: Context, sceneId: String, sceneName: String, isActive: Boolean): Icon {
        val custom = MijiaStore.getCustomTileIcons(context)["scene:$sceneId"]
        var cat = custom?.takeIf { it.isNotBlank() && it != "AUTO" } ?: resolveSceneCategory(sceneName)
        if (cat == "CURTAIN") cat = "CURTAIN_HALF"
        return buildSmartTileIcon(context, cat, isActive)
    }

    /**
     * Renders crisp 96x96 monochrome white vector glyphs with distinct active vs inactive states.
     * Fixes the original 1.5.5-coui NPE on PANEL_HUB & inactive SCENE_DEFAULT branches.
     */
    fun renderVectorBitmap(category: String, isActive: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 6.4f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val detail = Paint(stroke).apply { strokeWidth = 5.0f }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        when (category) {
            "CEILING_LAMP" -> {
                c.drawArc(RectF(18f, 24f, 78f, 64f), 180f, 180f, false, stroke)
                c.drawLine(14f, 44f, 82f, 44f, stroke)
                c.drawArc(RectF(36f, 44f, 60f, 60f), 0f, 180f, false, detail)
                if (isActive) {
                    c.drawLine(30f, 66f, 24f, 78f, detail)
                    c.drawLine(48f, 68f, 48f, 82f, detail)
                    c.drawLine(66f, 66f, 72f, 78f, detail)
                }
            }
            "DOWNLIGHT" -> {
                c.drawRoundRect(RectF(20f, 22f, 76f, 44f), 10f, 10f, stroke)
                c.drawLine(28f, 44f, 68f, 44f, stroke)
                if (isActive) {
                    c.drawLine(34f, 56f, 28f, 74f, detail)
                    c.drawLine(48f, 56f, 48f, 78f, detail)
                    c.drawLine(62f, 56f, 68f, 74f, detail)
                } else {
                    c.drawCircle(48f, 58f, 5f, fill)
                }
            }
            "LIGHT_STRIP" -> {
                c.drawRoundRect(RectF(14f, 40f, 82f, 56f), 8f, 8f, stroke)
                if (isActive) {
                    listOf(26f, 48f, 70f).forEach { x ->
                        c.drawLine(x, 22f, x, 31f, detail)
                        c.drawLine(x, 65f, x, 74f, detail)
                    }
                }
            }
            "DESK_LAMP" -> {
                c.drawPath(Path().apply {
                    moveTo(28f, 46f); lineTo(38f, 22f); lineTo(58f, 22f); lineTo(68f, 46f); close()
                }, stroke)
                c.drawLine(48f, 46f, 48f, 76f, stroke)
                c.drawLine(30f, 76f, 66f, 76f, stroke)
                if (isActive) {
                    c.drawLine(34f, 54f, 26f, 64f, detail)
                    c.drawLine(62f, 54f, 70f, 64f, detail)
                }
            }
            "BATH_HEATER" -> {
                c.drawRoundRect(RectF(16f, 20f, 80f, 46f), 10f, 10f, stroke)
                if (isActive) {
                    listOf(30f, 48f, 66f).forEach { x ->
                        c.drawPath(Path().apply {
                            moveTo(x, 56f); quadTo(x - 5f, 64f, x, 70f); quadTo(x + 5f, 76f, x, 82f)
                        }, detail)
                    }
                } else {
                    c.drawLine(28f, 60f, 68f, 60f, detail)
                }
            }
            "AC" -> {
                c.drawRoundRect(RectF(14f, 22f, 82f, 52f), 10f, 10f, stroke)
                c.drawLine(24f, 42f, 72f, 42f, detail)
                if (isActive) {
                    listOf(30f, 48f, 66f).forEach { x ->
                        c.drawPath(Path().apply {
                            moveTo(x, 60f); quadTo(x - 4f, 68f, x, 78f)
                        }, detail)
                    }
                }
            }
            "FAN" -> {
                c.save()
                if (isActive) c.rotate(18f, 48f, 48f)
                val p = if (isActive) fill else detail
                for (deg in listOf(0f, 120f, 240f)) {
                    c.save()
                    c.rotate(deg, 48f, 48f)
                    c.drawOval(RectF(40f, 14f, 56f, 42f), p)
                    c.restore()
                }
                c.drawCircle(48f, 48f, 8f, fill)
                c.restore()
            }
            "CURTAIN_OPEN" -> {
                c.drawLine(14f, 20f, 82f, 20f, stroke)
                c.drawRoundRect(RectF(16f, 24f, 32f, 78f), 6f, 6f, stroke)
                c.drawRoundRect(RectF(64f, 24f, 80f, 78f), 6f, 6f, stroke)
            }
            "CURTAIN_CLOSED" -> {
                c.drawLine(14f, 20f, 82f, 20f, stroke)
                c.drawRoundRect(RectF(18f, 24f, 78f, 78f), 6f, 6f, stroke)
                c.drawLine(38f, 24f, 38f, 78f, detail)
                c.drawLine(58f, 24f, 58f, 78f, detail)
            }
            "CURTAIN", "CURTAIN_HALF" -> {
                c.drawLine(14f, 20f, 82f, 20f, stroke)
                c.drawRoundRect(RectF(16f, 24f, 42f, 78f), 6f, 6f, stroke)
                c.drawRoundRect(RectF(54f, 24f, 80f, 78f), 6f, 6f, stroke)
            }
            "HEATER" -> {
                c.drawRoundRect(RectF(18f, 44f, 78f, 78f), 10f, 10f, stroke)
                c.drawLine(32f, 54f, 32f, 68f, detail)
                c.drawLine(48f, 54f, 48f, 68f, detail)
                c.drawLine(64f, 54f, 64f, 68f, detail)
                if (isActive) {
                    listOf(32f, 48f, 64f).forEach { x ->
                        c.drawLine(x, 20f, x, 34f, detail)
                    }
                }
            }
            "WATER_HEATER" -> {
                val drop = Path().apply {
                    moveTo(48f, 16f)
                    cubicTo(72f, 44f, 74f, 78f, 48f, 80f)
                    cubicTo(22f, 78f, 24f, 44f, 48f, 16f)
                    close()
                }
                c.drawPath(drop, if (isActive) fill else stroke)
            }
            "ENV_APPLIANCE" -> {
                c.drawRoundRect(RectF(24f, 28f, 72f, 80f), 12f, 12f, stroke)
                c.drawCircle(48f, 54f, 12f, detail)
                if (isActive) {
                    c.drawCircle(38f, 16f, 4f, fill)
                    c.drawCircle(58f, 16f, 4f, fill)
                }
            }
            "CAMERA" -> {
                c.drawRoundRect(RectF(18f, 24f, 78f, 68f), 16f, 16f, stroke)
                c.drawCircle(48f, 46f, 11f, if (isActive) fill else detail)
                c.drawLine(34f, 78f, 62f, 78f, stroke)
            }
            "LOCK" -> {
                c.drawArc(RectF(32f, 16f, 64f, 48f), 180f, 180f, false, stroke)
                c.drawRoundRect(RectF(22f, 38f, 74f, 80f), 12f, 12f, stroke)
                c.drawCircle(48f, 56f, 5f, fill)
                if (isActive) c.drawLine(48f, 60f, 48f, 70f, detail)
            }
            "TEMP_SENSOR" -> {
                c.drawRoundRect(RectF(38f, 16f, 58f, 58f), 10f, 10f, stroke)
                c.drawCircle(48f, 68f, 14f, stroke)
                if (isActive) c.drawCircle(48f, 68f, 7f, fill)
            }
            "PRESENCE_SENSOR" -> {
                c.drawCircle(48f, 48f, 9f, if (isActive) fill else detail)
                c.drawArc(RectF(28f, 28f, 68f, 68f), -45f, 90f, false, detail)
                c.drawArc(RectF(28f, 28f, 68f, 68f), 135f, 90f, false, detail)
                if (isActive) {
                    c.drawArc(RectF(16f, 16f, 80f, 80f), -45f, 90f, false, detail)
                    c.drawArc(RectF(16f, 16f, 80f, 80f), 135f, 90f, false, detail)
                }
            }
            "TV_MEDIA" -> {
                c.drawRoundRect(RectF(14f, 22f, 82f, 66f), 10f, 10f, stroke)
                c.drawLine(34f, 78f, 62f, 78f, stroke)
                if (isActive) {
                    c.drawPath(Path().apply { moveTo(42f, 35f); lineTo(58f, 44f); lineTo(42f, 53f); close() }, fill)
                }
            }
            "SPEAKER" -> {
                c.drawRoundRect(RectF(26f, 16f, 70f, 80f), 14f, 14f, stroke)
                c.drawCircle(48f, 56f, 12f, detail)
                if (isActive) c.drawCircle(48f, 30f, 4.5f, fill)
            }
            "VACUUM" -> {
                c.drawCircle(48f, 48f, 32f, stroke)
                c.drawCircle(48f, 40f, 9f, if (isActive) fill else detail)
                c.drawLine(36f, 64f, 60f, 64f, detail)
            }
            "OUTLET_PLUG" -> {
                c.drawRoundRect(RectF(18f, 18f, 78f, 78f), 16f, 16f, stroke)
                c.drawLine(38f, 38f, 38f, 50f, detail)
                c.drawLine(58f, 38f, 58f, 50f, detail)
                c.drawLine(48f, 56f, 48f, 64f, detail)
                if (isActive) c.drawCircle(66f, 30f, 4.5f, fill)
            }
            "WALL_SWITCH" -> {
                c.drawRoundRect(RectF(18f, 18f, 78f, 78f), 14f, 14f, stroke)
                c.drawLine(48f, 18f, 48f, 78f, detail)
                if (isActive) {
                    c.drawLine(28f, 64f, 38f, 64f, detail)
                    c.drawLine(58f, 64f, 68f, 64f, detail)
                }
            }
            "SCENE_HOME", "PANEL_HUB" -> {
                val house = Path().apply {
                    moveTo(48f, 16f); lineTo(16f, 44f); lineTo(16f, 80f)
                    lineTo(80f, 80f); lineTo(80f, 44f); close()
                }
                c.drawPath(house, stroke)
                c.drawRect(RectF(40f, 54f, 56f, 80f), detail)
            }
            "SCENE_LEAVE" -> {
                c.drawRoundRect(RectF(18f, 20f, 54f, 78f), 6f, 6f, stroke)
                c.drawLine(54f, 48f, 82f, 48f, stroke)
                c.drawLine(70f, 36f, 82f, 48f, stroke)
                c.drawLine(70f, 60f, 82f, 48f, stroke)
            }
            "SCENE_SLEEP" -> {
                c.drawArc(RectF(22f, 22f, 74f, 74f), 30f, 260f, false, stroke)
                c.drawCircle(66f, 30f, 5f, fill)
            }
            "SCENE_MOVIE" -> {
                c.drawRoundRect(RectF(14f, 22f, 82f, 74f), 12f, 12f, stroke)
                c.drawPath(Path().apply { moveTo(40f, 36f); lineTo(62f, 48f); lineTo(40f, 60f); close() }, fill)
            }
            "SCENE_LIGHTS_ALL" -> {
                c.drawCircle(48f, 46f, 16f, stroke)
                c.drawLine(40f, 72f, 56f, 72f, stroke)
                listOf(0f, 60f, 120f, 180f, 240f, 300f).forEach { deg ->
                    val rad = Math.toRadians(deg.toDouble())
                    c.drawLine(
                        (48 + 24 * kotlin.math.cos(rad)).toFloat(),
                        (46 + 24 * kotlin.math.sin(rad)).toFloat(),
                        (48 + 31 * kotlin.math.cos(rad)).toFloat(),
                        (46 + 31 * kotlin.math.sin(rad)).toFloat(),
                        detail,
                    )
                }
            }
            else -> { // SCENE_DEFAULT
                val bolt = Path().apply {
                    moveTo(54f, 12f); lineTo(24f, 52f); lineTo(46f, 52f)
                    lineTo(40f, 84f); lineTo(72f, 42f); lineTo(50f, 42f); close()
                }
                c.drawPath(bolt, if (isActive) fill else stroke)
            }
        }
        return bmp
    }
}
