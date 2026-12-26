package com.mijiadirect.coui.core.spec

import com.mijiadirect.coui.core.model.*
import com.mijiadirect.coui.core.spec.MiotI18nCatalog.extractShortType
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/** The same service boundary applies to reads, both sheets, voice and writes. */
object DeviceControls {
    private val internalServices = setOf(
        "device-information", "virtual-service", "self-check", "sd-status", "ai-scene",
        "p2p-stream", "camera-stream", "firmware-update", "ota", "factory-test",
    )
    private val internalProperties = setOf(
        "access-mode", "wifi-ssid", "ip-address", "dhcp-server-mac-adress", "identity-id",
        "manual-check-results", "self-check-results", "ejected", "serial-number",
    )
    private val excludedActions = setOf(
        "toggle", "turn-on", "turn-off", "brightness-up", "brightness-down",
        "color-temperature-up", "color-temperature-down", "format", "pop-up", "eject",
        "start-p2p-stream", "stop-stream", "upload-video", "reset", "reboot", "restart",
        "factory-reset", "restore-factory-settings", "unlock", "open-lock", "delete", "unbind",
    )

    fun allowedAction(action: MijiaActionSpec): Boolean {
        val type = extractShortType(action.actionType)
        val service = extractShortType(action.serviceType)
        return action.inPiids.isEmpty() && type.isNotBlank() && type !in excludedActions &&
            service !in internalServices && service != "memory-card-management" &&
            !type.startsWith("reset-") && !type.startsWith("format-")
    }

    fun scoped(dev: MijiaDevice, spec: MijiaDeviceSpec): MijiaDeviceSpec {
        val channel = dev.subSwitchSiid
        fun accepts(id: Int, service: String) =
            (channel == null || id == channel) && extractShortType(service) !in internalServices
        return spec.copy(
            properties = spec.properties.filter { p ->
                accepts(p.siid, p.serviceType) && extractShortType(p.propType) !in internalProperties &&
                    !RichTunerBuilder.isNoiseProperty(p)
            },
            actions = spec.actions.filter { accepts(it.siid, it.serviceType) && allowedAction(it) },
        )
    }

    fun boolValue(value: Any?): Boolean? = when (value?.toString()?.lowercase()) {
        "true", "1", "1.0" -> true
        "false", "0", "0.0" -> false
        else -> null
    }

    fun snap(value: Double, min: Double, max: Double, step: Double): Double {
        if (!value.isFinite() || !step.isFinite() || step <= 0 || max <= min) return min
        val last = floor((max - min) / step + 1e-8)
        val n = floor((value.coerceIn(min, max) - min) / step + 0.5 + 1e-8).coerceIn(0.0, last)
        return (round((min + step * n) * 1e9) / 1e9).coerceIn(min, max)
    }

    fun validWrite(p: MijiaPropSpec, value: Any): Boolean {
        if (!p.isWritable) return false
        if (p.format.equals("bool", true)) return value is Boolean
        val number = (value as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return false
        if (!p.format.equals("float", true) && number != floor(number)) return false
        if (p.valueList.isNotEmpty()) return p.valueList.any { it.value.toDouble() == number }
        val range = p.valueRange ?: return false
        return number in range.min..range.max &&
            abs(snap(number, range.min, range.max, range.step) - number) < 1e-7
    }
}
