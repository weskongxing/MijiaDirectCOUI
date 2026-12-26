package com.mijiadirect.coui.core.model

import kotlinx.serialization.Serializable

@Serializable
data class MijiaAuthState(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMillis: Long = 0L,
    val uid: String = "",
    val nickname: String = "",
    val cloudServer: String = "cn",
    val lastError: String = "",
) {
    val isAuthorized: Boolean
        get() = accessToken.isNotBlank() && refreshToken.isNotBlank()
}

@Serializable
data class MijiaRoom(
    val id: String,
    val name: String,
    val dids: List<String> = emptyList(),
)

@Serializable
data class MijiaHome(
    val id: String,
    val name: String,
    val uid: String = "",
    val isShared: Boolean = false,
    val rooms: List<MijiaRoom> = emptyList(),
    val dids: List<String> = emptyList(),
)

private val channelSuffix = Regex("[.]s([1-9][0-9]*)$")
fun channelId(did: String): Int? = channelSuffix.find(did)?.takeIf { it.range.first > 0 }
    ?.groupValues?.get(1)?.toIntOrNull()
fun baseDeviceId(did: String): String = if (channelId(did) == null) did else did.substringBeforeLast(".s")

@Serializable
data class MijiaDevice(
    val did: String,
    val name: String,
    val model: String = "",
    val specType: String = "",
    val isOnline: Boolean = false,
    val homeId: String = "",
    val homeName: String = "",
    val roomId: String = "",
    val roomName: String = "",
    val iconUrl: String = "",
    val category: String = "",
    val localIp: String = "",
    val token: String = "",
) {
    val baseDid: String get() = baseDeviceId(did)
    val subSwitchSiid: Int? get() = channelId(did)

    val isSubSwitch: Boolean
        get() = subSwitchSiid != null
}

@Serializable
data class MijiaValueRange(
    val min: Double,
    val max: Double,
    val step: Double = 1.0,
)

@Serializable
data class MijiaEnumValue(
    val value: Int,
    val description: String,
)

@Serializable
data class MijiaPropSpec(
    val siid: Int,
    val piid: Int,
    val serviceType: String,
    val serviceDescription: String,
    val propType: String,
    val description: String,
    val format: String,
    val access: List<String>,
    val unit: String = "",
    val valueRange: MijiaValueRange? = null,
    val valueList: List<MijiaEnumValue> = emptyList(),
) {
    val isReadable: Boolean get() = access.any { it.equals("read", ignoreCase = true) }
    val isWritable: Boolean get() = access.any { it.equals("write", ignoreCase = true) }
    val propKey: String get() = "$siid.$piid"
}

@Serializable
data class MijiaActionSpec(
    val siid: Int,
    val aiid: Int,
    val serviceType: String,
    val serviceDescription: String,
    val actionType: String,
    val description: String,
    val inPiids: List<Int> = emptyList(),
)

@Serializable
data class MijiaDeviceSpec(
    val urn: String,
    val deviceType: String = "",
    val description: String = "",
    val properties: List<MijiaPropSpec> = emptyList(),
    val actions: List<MijiaActionSpec> = emptyList(),
) {
    fun findPowerProp(preferredSiid: Int? = null): MijiaPropSpec? {
        val category = deviceType.ifBlank { urn }.split(':').getOrNull(3)?.lowercase()
        val candidates = properties.filter { p ->
            val service = p.serviceType.split(':').getOrNull(3)?.lowercase() ?: p.serviceType.lowercase()
            val type = p.propType.split(':').getOrNull(3)?.lowercase() ?: p.propType.lowercase()
            p.isWritable && p.format.equals("bool", true) && type == "on" &&
                (preferredSiid == null || p.siid == preferredSiid) &&
                service !in auxiliaryServices && when {
                    preferredSiid != null -> service in channelServices || service == category
                    category == "gateway" || category?.contains("sensor") == true -> service == category
                    category == "camera" -> service == "camera-control" || service == category
                    else -> service == category || service in powerServices
                }
        }
        val main = candidates.filter { it.serviceType.split(':').getOrNull(3)?.lowercase() == category }
        // A multi-gang parent has no implicit channel. Never pick the first sibling.
        return (main.ifEmpty { candidates }).singleOrNull()
    }

    private companion object {
        val auxiliaryServices = setOf("indicator-light", "alarm", "screen", "backlight", "ambient-light",
            "physical-controls-locked", "night-light", "custom", "motion-detection", "battery")
        val channelServices = setOf("switch", "outlet", "light", "plug", "power-switch")
        val powerServices = setOf("switch", "outlet", "light", "camera-control", "fan", "air-conditioner",
            "heater", "air-purifier", "humidifier", "dehumidifier", "plug", "power-strip", "power-switch")
    }

    fun findCurtainPositionProp(): MijiaPropSpec? {
        return properties.firstOrNull { p ->
            p.isWritable && p.propType.split(':').getOrNull(3) == "target-position" &&
                p.serviceType.split(':').getOrNull(3) in setOf("curtain", "window-opener", "motor-controller", "roller-shutter") &&
                p.valueRange?.min == 0.0 && p.valueRange.max == 100.0
        }
    }

    fun findCurtainMotorProp(): MijiaPropSpec? {
        return properties.firstOrNull { p ->
            p.isWritable && p.propType.split(':').getOrNull(3) == "motor-control" &&
                p.serviceType.split(':').getOrNull(3) in setOf("curtain", "window-opener", "motor-controller", "roller-shutter") &&
                motorValues(p) != null
        }
    }

    fun motorValues(prop: MijiaPropSpec): Pair<Int, Int>? {
        fun value(vararg labels: String) = prop.valueList.singleOrNull { it.description.trim().lowercase() in labels }?.value
        val open = value("open", "打开", "开", "开启", "全开", "开帘") ?: return null
        val close = value("close", "关闭", "关", "全关", "关帘") ?: return null
        return if (open != close) open to close else null
    }

    fun hasPower(siid: Int? = null): Boolean = findPowerProp(siid) != null ||
        (siid == null && (findCurtainPositionProp() != null || findCurtainMotorProp() != null))

    fun readableProps(): List<MijiaPropSpec> = properties.filter { it.isReadable }

    fun writableProps(): List<MijiaPropSpec> = properties.filter { it.isWritable }
}

@Serializable
data class HistoryPoint(
    val timeSec: Long,
    val value: Double,
)

@Serializable
data class SensorHistorySeries(
    val key: String,
    val label: String,
    val unit: String,
    val points: List<HistoryPoint> = emptyList(),
)

@Serializable
data class ManualScene(
    val sceneId: String,
    val name: String,
    val homeId: String = "",
    val homeName: String = "",
    val ownerUid: String = "",
    val roomId: String = "",
    val sceneType: Int = 2,
    val enabled: Boolean = true,
    val didsCount: Int = 0,
)

@Serializable
data class AutomationRule(
    val sceneId: String,
    val usId: String = "",
    val apiKind: String = "v2", // "v2" | "legacy_v1"
    val name: String,
    val homeId: String = "",
    val homeName: String = "",
    val ownerUid: String = "",
    val roomId: String = "",
    val sceneType: Int = 0,
    val stId: String = "15",
    val enabled: Boolean = true,
)

@Serializable
data class AutoSwitchTarget(
    val sceneId: String,
    val usId: String = "",
    val apiKind: String = "v2",
    val name: String,
    val homeId: String = "",
    val homeName: String = "",
    val ownerUid: String = "",
    val roomId: String = "",
    val sceneType: Int = 0,
    val stId: String = "15",
    val enabled: Boolean = true,
    val targetEnable: Boolean = true,
)

@Serializable
data class HomeTimeRule(
    val id: String,
    val did: String,
    val deviceName: String,
    val roomName: String = "",
    val enabled: Boolean = true,
    val startMin: Int = 1140, // 19:00
    val endMin: Int = 300,    // 05:00
    val requireAtHome: Boolean = true,
    val autoOn: Boolean = true,
    val offOnLeave: Boolean = true,
    val offAtEnd: Boolean = true,
)

@Serializable
data class HomeAutoConfig(
    val enabled: Boolean = false,
    val homeSsids: List<String> = emptyList(),
    val homeBssids: List<String> = emptyList(),
    val geofenceEnabled: Boolean = false,
    val homeLat: Double = 0.0,
    val homeLon: Double = 0.0,
    val homeRadiusM: Int = 250,
    val leaveDelayMin: Int = 3,
    val rules: List<HomeTimeRule> = emptyList(),
    val arriveScene: ManualScene? = null,
    val leaveScene: ManualScene? = null,
    val arriveAutoSwitches: List<AutoSwitchTarget> = emptyList(),
    val leaveAutoSwitches: List<AutoSwitchTarget> = emptyList(),
)

@Serializable
data class HomeRuleEvalState(
    val satisfied: Boolean = false,
    val inWindow: Boolean = false,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class HomeAutoRuntime(
    val wifiConnected: Boolean = false,
    val lastSsid: String = "",
    val lastBssid: String = "",
    val lastSysUiEnvTsMs: Long = 0L,
    val hasLocation: Boolean = false,
    val lastLat: Double = 0.0,
    val lastLon: Double = 0.0,
    val lastLocTsMs: Long = 0L,
    val lastHomeDistM: Int = -1,
    val rawAtHome: Boolean = false,
    val matchSource: String = "none", // "wifi" | "geofence" | "none"
    val atHome: Boolean = false,
    val pendingLeaveSinceMs: Long = 0L,
    val ruleStates: Map<String, HomeRuleEvalState> = emptyMap(),
    val logs: List<String> = emptyList(),
)

@Serializable
data class FuseStatus(
    val tripped: Boolean = false,
    val crashCount: Int = 0,
    val threshold: Int = 3,
    val lastTrippedAt: Long = 0L,
    val clearSysUiData: Boolean = false,
)

@Serializable
data class VoiceControlResult(
    val matched: Boolean,
    val ok: Boolean,
    val replyText: String = "",
    val deviceName: String = "",
    val did: String? = null,
)

@Serializable
data class LanDeviceEntry(
    val ip: String,
    val token: String,
    val ssid: String = "",
    val model: String = "",
)

@Serializable
data class TunerPreset(
    val label: String,
    val value: Double,
)

@Serializable
data class TunerSliderItem(
    val siid: Int,
    val piid: Int,
    val name: String,
    val propType: String,
    val unit: String,
    val min: Double,
    val max: Double,
    val step: Double,
    val value: Double,
    val isFloat: Boolean,
    val isPrimary: Boolean,
    val presets: List<TunerPreset> = emptyList(),
    val known: Boolean = true,
)

@Serializable
data class TunerEnumItem(
    val siid: Int,
    val piid: Int,
    val name: String,
    val propType: String,
    val currentValue: Int?,
    val options: List<MijiaEnumValue>,
    val isPrimary: Boolean,
)

@Serializable
data class TunerSwitchItem(
    val key: String, // "sw:siid.piid"
    val siid: Int,
    val piid: Int,
    val name: String,
    val checked: Boolean,
    val isPrimary: Boolean,
    val known: Boolean = true,
)

@Serializable
data class TunerActionItem(
    val siid: Int,
    val aiid: Int,
    val name: String,
)

@Serializable
data class TunerTelemetryItem(
    val name: String,
    val value: String,
)

@Serializable
data class TunerSubChannelItem(
    val did: String,
    val name: String,
    val powerOn: Boolean,
    val online: Boolean,
)

@Serializable
data class CountdownSpec(
    val siid: Int = 0,
    val piid: Int = 0,
    val hwMaxMinutes: Int = 0,
    val hwUnitSeconds: Boolean = false,
    val remainingMinutes: Int = 0,
)

@Serializable
data class RichTunerSnapshot(
    val did: String,
    val name: String,
    val model: String = "",
    val roomName: String = "",
    val online: Boolean = true,
    val powerOn: Boolean? = null,
    val hasPowerSwitch: Boolean = false,
    val hasTemperature: Boolean = false,
    val hasHumidity: Boolean = false,
    val isSensorOnly: Boolean = false,
    val isCamera: Boolean = false,
    val polarityInverted: Boolean = false,
    val sensorSummary: String = "",
    val primaryEnums: List<TunerEnumItem> = emptyList(),
    val secondaryEnums: List<TunerEnumItem> = emptyList(),
    val primarySliders: List<TunerSliderItem> = emptyList(),
    val secondarySliders: List<TunerSliderItem> = emptyList(),
    val switches: List<TunerSwitchItem> = emptyList(),
    val actions: List<TunerActionItem> = emptyList(),
    val telemetry: List<TunerTelemetryItem> = emptyList(),
    val subChannels: List<TunerSubChannelItem> = emptyList(),
    val hiddenSwitches: Map<String, String> = emptyMap(),
    val countdownSpec: CountdownSpec = CountdownSpec(),
)

enum class AppColorMode(val prefValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    MONET_SYSTEM("monet_system"),
    MONET_LIGHT("monet_light"),
    MONET_DARK("monet_dark");

    companion object {
        fun fromPref(value: String?): AppColorMode =
            entries.firstOrNull { it.prefValue == value } ?: SYSTEM
    }
}

enum class AppDarkStyle(val prefValue: String) {
    FOLLOW_SYSTEM("system"),
    ENHANCED("enhanced"),
    MEDIUM("medium"),
    GENTLE("gentle");

    companion object {
        fun fromPref(value: String?): AppDarkStyle =
            entries.firstOrNull { it.prefValue == value } ?: FOLLOW_SYSTEM
    }
}

data class AppThemeConfig(
    val colorMode: AppColorMode = AppColorMode.SYSTEM,
    val darkStyle: AppDarkStyle = AppDarkStyle.FOLLOW_SYSTEM,
    val materialBlurEnabled: Boolean = true,
)
