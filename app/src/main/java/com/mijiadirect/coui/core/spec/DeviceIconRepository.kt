package com.mijiadirect.coui.core.spec

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.ipc.ProviderContract
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object DeviceIconRepository {
    private const val MAX_DISK_FILES = 160
    private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
    private const val MAX_ICON_PX = 256

    // Official Xiaomi MIoT product category CDN icons (instant fallback while Baike realIcon fetches)
    private const val ICON_AC = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_16790417637750tZSw2kT.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=MvCALHcRZiaYTWo6yLmPwgBAOt8="
    private const val ICON_BATH_HEATER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041762380RGUlzKxS.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=03LCFQqAwus14C8diIJ0Y6sWUUo="
    private const val ICON_BEDSIDE_LAMP = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679040586976pYlyFSJU.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=zzcFDe9Iwg3Zuw61GxHH46sGp/c="
    private const val ICON_CAMERA = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/developer_1702972839152210jPLHI.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=3tDPrXLJnw1ee2k5K/19/RaGHOE="
    private const val ICON_CEILING_LAMP = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041418900vD7qvyHX.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=K9eEUZyWxNcQ4lhXf7SXX4H7cVI="
    private const val ICON_COOKER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679040586815IOW4g9CU.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=41myz2AMbXTilJ8LCDaMY/KFQQA="
    private const val ICON_CURTAIN = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041418430J3eu6ToV.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=wce/w+cPjLz5rYU6iVvF6/Ak1Kg="
    private const val ICON_DEHUMIDIFIER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679043676266WA02N55U.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=HxzNbEMJ2r0i03T3kAfCeMX6x5A="
    private const val ICON_DESK_LAMP = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/5409d4663b0e1a3985c751e040135f4a_1662358259091.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=eGv+7T2DuXvPeJfEJkX380HRRGM="
    private const val ICON_DOOR_SENSOR = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679040910406x5CUdpow.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=Xp3kwD32qA1s39t2cLxaq4KYqVo="
    private const val ICON_DOWNLIGHT = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1678870695289K8kKpTIW.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=Rkups4Aw26LOaF8i3rITg6P8JiI="
    private const val ICON_ELECTRIC_BLANKET = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/d7aa1fd4902b45ffb753508532808362_1691651852891.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=uAh/mF2jMBb44J9bAh85EbmFpvs="
    private const val ICON_FAN = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/0c45833f7f0b4cc1ef05f707e9c4a77c_1767838888073.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=xi97cbiBAQbBzNnSAQOma5XOSZU="
    private const val ICON_FLOOD_SENSOR = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679042137156k58ybu9Y.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=IjGFR6mJWkTMyDXMuJ5KBVtN1mc="
    private const val ICON_FRIDGE = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679043227806WevCMDX1.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=gOG4Q4oRoU254T6lNDQgeY8droI="
    private const val ICON_HEATER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041419328Dh0EaCw0.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=pE0whgtwSB4/tZGJd0DqVPowipQ="
    private const val ICON_HUMIDIFIER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_16790414196373ui5aeJa.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=8Fi5TuVyhMg9nS2NRKQ7BJWUZPo="
    private const val ICON_KETTLE = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679040585232yFNjQft8.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=6hFwxUvcIa5q1siKnJsqEQzeYtU="
    private const val ICON_LIGHT_STRIP = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1678873962177esu1W3uJ.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=1p9celenIptk1jGBKbAZEom+4ho="
    private const val ICON_LOCK = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1706857313257GySAkLFP.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=4XWJzHUsTaAl65GJAjgJdC5ZUeU="
    private const val ICON_MOSQUITO = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041173507cSKT4Ren.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=YljA8XQJsaItcEMXGl7phm0UVe8="
    private const val ICON_MOTION_SENSOR = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679057777314YF5rlLKR.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=oCQqea6hdnRVkf0ZZ9n0c5SFdNo="
    private const val ICON_PURIFIER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041174980HEIZvQaM.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=JmoMxQXKfvq/tWYBaK0Z6nZMar4="
    private const val ICON_REPEATER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679040911026iugirfLb.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=sN/aRIyjj+CHQz8e9qHwCMLZaHY="
    private const val ICON_SMART_PLUG = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679042420996Wri5PDkA.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=+J50qz1Meuwwb6Up5q/D0Pb9kt8="
    private const val ICON_SPEAKER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1732154634446smzI3PJm.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=lYFN/9Za0aNFayGcz8ethObiG6c="
    private const val ICON_SPOTLIGHT = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041173104aaP8keeT.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=gEQlG3OZ7T4s9lLtfUgt7mLUL8w="
    private const val ICON_STB = "https://static.home.mi.com/app/image/get/file/developer_1531712135u0e4kvpe.png"
    private const val ICON_SWITCH_1 = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679042135587DUwnd5v3.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=/tEmPdRNSedr1hNwZJccIp8yiKQ="
    private const val ICON_SWITCH_2 = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679042135678cRQn5w6n.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=lLRzQwCUGW28J1mWQpWAvDyEjX8="
    private const val ICON_SWITCH_3_SCREEN = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_16802366073482jAmK8Iu.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=3zUlUadt5CJNcNTI0eSscluzSr4="
    private const val ICON_TEMP_SENSOR = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041419892OyITY7yH.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=/uq6oq1Sew7/zZjblzzGuOv9HPA="
    private const val ICON_TV = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/45cd6477367e05210563c80498497e39_1787310916920.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=LwK3xEAu5ew+7K3UgsFFFdDJfyw="
    private const val ICON_VACUUM = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679047107087DeYCZUTv.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=osfYL+mUoh+h1fCHwjmW8/Pr6+U="
    private const val ICON_WALL_OUTLET = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679042690038ymcFeqAk.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=JlV/eLDiNaSWkETex3pxkytdnXY="
    private const val ICON_WASHER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-user-center/developer_1679041173543rrhNsSI9.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=SBQGLAiXsAqGLsHkcmLVZRBzK0M="
    private const val ICON_WATER_HEATER = "https://cdn.cnbj1.fds.api.mi-img.com/iotweb-product-center/developer_1639119976230vo3pZhJV.png?GalaxyAccessKeyId=AKVGLQWBOVIRQ3XLEW&Expires=9223372036854775807&Signature=THiZY5jbKIaUJx6kvqn7By3z6Iw="

    private val memoryCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val inFlightBaike = ConcurrentHashMap.newKeySet<String>()
    private val mapLock = Any()
    private val bgPool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "MijiaIconBaike").apply { isDaemon = true }
    }

    fun sanitizeHttpUrl(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isBlank()) return ""
        val https = if (t.startsWith("http://", ignoreCase = true)) {
            "https://" + t.substring("http://".length)
        } else {
            t
        }
        return if (https.startsWith("https://", ignoreCase = true)) https.replace(" ", "%20") else ""
    }

    fun resolveIconUrl(context: Context, dev: MijiaDevice): String {
        val nameLower = dev.name.trim().lowercase(Locale.ROOT)
        val modelLower = dev.model.trim().lowercase(Locale.ROOT)
        val catLower = dev.category.trim().lowercase(Locale.ROOT)
        val urnLower = dev.specType.trim().lowercase(Locale.ROOT)

        // 1. Sub-switches or generic switches/plugs controlling named appliances
        val isGenericSwitchOrPlug = dev.isSubSwitch ||
            listOf("switch", "outlet", "plug", "ctrl_", "miir.").any { modelLower.contains(it) || catLower.contains(it) }
        if (isGenericSwitchOrPlug) {
            matchSemanticApplianceByName(nameLower, dev.isSubSwitch)?.let { return it }
        }

        // 2. Explicit iconUrl from cloud
        sanitizeHttpUrl(dev.iconUrl).takeIf { it.isNotBlank() }?.let { return it }

        // 3. Cached Baike exact product photo by model (enqueue async fetch if missing)
        if (modelLower.isNotBlank()) {
            val map = loadModelIconMap(context)
            val cached = map[modelLower]
            if (!cached.isNullOrBlank() && cached != "NONE") {
                sanitizeHttpUrl(cached).takeIf { it.isNotBlank() }?.let { return it }
            } else if (cached != "NONE") {
                enqueueBaikeIconFetch(context.applicationContext, modelLower)
            }
        }

        // 4. Instant category fallback CDN icon (never blank!)
        return matchCategoryFallbackIcon(nameLower, modelLower, catLower, urnLower)
    }

    fun enqueueBaikeIconFetch(context: Context, model: String) {
        val key = model.trim().lowercase(Locale.ROOT)
        if (key.isBlank() || !inFlightBaike.add(key)) return
        bgPool.execute {
            try {
                val url = URL("https://home.mi.com/cgi-op/api/v1/baike/v2/product?model=${URLEncoder.encode(key, "UTF-8")}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val iconUrl = try {
                    if (conn.responseCode in 200..299) {
                        val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        sanitizeHttpUrl(obj.optJSONObject("data")?.optString("realIcon"))
                    } else {
                        ""
                    }
                } finally {
                    conn.disconnect()
                }
                synchronized(mapLock) {
                    val updated = loadModelIconMap(context).toMutableMap()
                    updated[key] = iconUrl.ifBlank { "NONE" }
                    saveModelIconMap(context, updated)
                }
                if (iconUrl.isNotBlank()) {
                    // Warm disk cache immediately so DeviceSpace receives PNG instantly
                    getOrDownloadPngBytes(context, iconUrl)
                    runCatching {
                        context.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                inFlightBaike.remove(key)
            }
        }
    }

    private fun matchSemanticApplianceByName(name: String, isSubSwitch: Boolean): String? = when {
        name.contains("筒灯") || name.contains("斗胆") -> ICON_DOWNLIGHT
        name.contains("射灯") || name.contains("轨道灯") -> ICON_SPOTLIGHT
        name.contains("灯带") || name.contains("灯条") || name.contains("氛围灯") -> ICON_LIGHT_STRIP
        name.contains("台灯") || name.contains("护眼灯") || name.contains("屏幕挂灯") -> ICON_DESK_LAMP
        name.contains("床头灯") || name.contains("夜灯") -> ICON_BEDSIDE_LAMP
        name.contains("浴霸") -> ICON_BATH_HEATER
        name.contains("热水器") || name.contains("小厨宝") || name.contains("壁挂炉") -> ICON_WATER_HEATER
        name.contains("蚊香") || name.contains("驱蚊") -> ICON_MOSQUITO
        name.contains("电热毯") || name.contains("水暖毯") -> ICON_ELECTRIC_BLANKET
        name.contains("取暖") || name.contains("电暖") -> ICON_HEATER
        name.contains("空调") -> ICON_AC
        name.contains("风扇") || name.contains("循环扇") || name.contains("排气扇") -> ICON_FAN
        name.contains("加湿") -> ICON_HUMIDIFIER
        name.contains("除湿") -> ICON_DEHUMIDIFIER
        name.contains("净化") || name.contains("新风") -> ICON_PURIFIER
        name.contains("窗帘") || name.contains("纱帘") -> ICON_CURTAIN
        name.contains("电视") || name.contains("投影") -> ICON_TV
        name.contains("音箱") || name.contains("小爱") -> ICON_SPEAKER
        name.contains("摄像") || name.contains("监控") -> ICON_CAMERA
        name.contains("路由") || name.contains("网关") || name.contains("光猫") -> ICON_REPEATER
        name.contains("冰箱") || name.contains("冷柜") -> ICON_FRIDGE
        name.contains("洗衣") || name.contains("烘干") -> ICON_WASHER
        name.contains("水壶") || name.contains("烧水") || name.contains("饮水") -> ICON_KETTLE
        name.contains("饭煲") || name.contains("压力锅") -> ICON_COOKER
        name.contains("灯") -> ICON_CEILING_LAMP
        isSubSwitch && !name.contains("开关") && !name.contains("插座") -> ICON_CEILING_LAMP
        else -> null
    }

    private fun matchCategoryFallbackIcon(name: String, model: String, cat: String, urn: String): String {
        val all = "$name $model $cat $urn"
        return when {
            listOf("flood", "submersion", "水浸", "漏水").any { all.contains(it) } -> ICON_FLOOD_SENSOR
            listOf("motion", "occupancy", "occupy", "presence", "人在", "人体").any { all.contains(it) } -> ICON_MOTION_SENSOR
            listOf("magnet", "门窗", "门磁").any { all.contains(it) } -> ICON_DOOR_SENSOR
            listOf("thermometer", "hygrometer", "sensor_ht", "温湿度", "温度计").any { all.contains(it) } -> ICON_TEMP_SENSOR
            listOf("sensor", "传感器").any { all.contains(it) } -> ICON_MOTION_SENSOR
            listOf("camera", "摄像", "猫眼", "门铃").any { all.contains(it) } -> ICON_CAMERA
            listOf("lock", "门锁", "指纹锁").any { all.contains(it) } -> ICON_LOCK
            listOf("vacuum", "扫地", "扫拖").any { all.contains(it) } -> ICON_VACUUM
            listOf("washer", "洗衣").any { all.contains(it) } -> ICON_WASHER
            listOf("fridge", "refrigerator", "冰箱").any { all.contains(it) } -> ICON_FRIDGE
            listOf("air-condition", "aircondition", "空调").any { all.contains(it) } -> ICON_AC
            listOf("fan", "风扇", "循环扇").any { all.contains(it) } -> ICON_FAN
            listOf("curtain", "窗帘").any { all.contains(it) } -> ICON_CURTAIN
            listOf("humidifier", "加湿").any { all.contains(it) } -> ICON_HUMIDIFIER
            listOf("derh", "dehumidifier", "除湿").any { all.contains(it) } -> ICON_DEHUMIDIFIER
            listOf("purifier", "airp", "净化", "新风").any { all.contains(it) } -> ICON_PURIFIER
            listOf("heater", "电暖", "取暖").any { all.contains(it) } -> ICON_HEATER
            listOf("speaker", "wifispeaker", "小爱", "音箱").any { all.contains(it) } -> ICON_SPEAKER
            listOf("stb", "机顶盒").any { all.contains(it) } -> ICON_STB
            listOf("television", ".tv.", "电视", "投影").any { all.contains(it) } -> ICON_TV
            listOf("gateway", "hub", "repeater", "router", "网关", "路由", "放大器").any { all.contains(it) } -> ICON_REPEATER
            listOf("三开", "屏显开关").any { all.contains(it) } -> ICON_SWITCH_3_SCREEN
            listOf("双开", "二开").any { all.contains(it) } -> ICON_SWITCH_2
            all.contains("墙壁插座") -> ICON_WALL_OUTLET
            listOf("outlet", "plug", "插座").any { all.contains(it) } -> ICON_SMART_PLUG
            listOf("switch", "开关").any { all.contains(it) } -> ICON_SWITCH_1
            listOf("light", "lamp", "灯").any { all.contains(it) } -> ICON_CEILING_LAMP
            else -> ICON_SMART_PLUG
        }
    }

    fun getOrDownloadPngBytes(context: Context, iconUrl: String): ByteArray? {
        val cleanUrl = sanitizeHttpUrl(iconUrl)
        if (cleanUrl.isBlank()) return null
        val dir = File(context.cacheDir, "devicespace_icons_v2").apply { mkdirs() }
        val file = File(dir, sha256(cleanUrl) + ".png")
        if (file.exists() && file.length() > 64) {
            return runCatching { file.readBytes() }.getOrNull()
        }
        val rawBytes = runCatching {
            val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                conn.inputStream.use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > MAX_DOWNLOAD_BYTES) return@runCatching null
                        out.write(buf, 0, r)
                    }
                }
                out.toByteArray()
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val normalized = normalizeBitmap(bmp)
        val pngBytes = ByteArrayOutputStream().use { baos ->
            normalized.compress(Bitmap.CompressFormat.PNG, 92, baos)
            baos.toByteArray()
        }
        if (normalized !== bmp) bmp.recycle()
        memoryCache.put(cleanUrl, normalized)
        runCatching {
            file.writeBytes(pngBytes)
            pruneDiskCache(dir)
        }
        return pngBytes
    }

    fun getCachedBitmap(context: Context, iconUrl: String): Bitmap? {
        val clean = sanitizeHttpUrl(iconUrl)
        if (clean.isBlank()) return null
        memoryCache.get(clean)?.let { return it }
        val bytes = getOrDownloadPngBytes(context, clean) ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        memoryCache.put(clean, bmp)
        return bmp
    }

    private fun normalizeBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val maxSide = maxOf(w, h)
        if (maxSide <= MAX_ICON_PX) return src
        val scale = MAX_ICON_PX.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(src, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
    }

    private fun pruneDiskCache(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_DISK_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_FILES).forEach { it.delete() }
    }

    private fun loadModelIconMap(context: Context): Map<String, String> {
        val raw = MijiaStore.prefs(context).getString(MijiaStore.KEY_MODEL_ICON_MAP, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    put(k, obj.optString(k))
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveModelIconMap(context: Context, map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        MijiaStore.prefs(context).edit().putString(MijiaStore.KEY_MODEL_ICON_MAP, obj.toString()).apply()
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
