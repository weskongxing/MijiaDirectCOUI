package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.spec.MiotSpecRepository
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import org.json.JSONObject
import java.io.File

/** Run the exact same checks on Android ART with just the compiled debug APK and public spec files. */
object SpecReplay {
    @JvmStatic fun main(args: Array<String>) {
        val seen = mutableSetOf<String>()
        for (file in File(args.single()).listFiles().orEmpty()) {
            if (file.extension != "json") continue
            val raw = file.readText()
            val urn = JSONObject(raw).getString("type")
            val kind = urn.split(':')[3]
            val spec = MiotSpecRepository.parseSpecJson(urn, raw)
            val dev = MijiaDevice("fixture", "测试设备", specType = urn, isOnline = true)
            val values = mapOf("2.1" to true, "2.1001" to 23.1, "2.1002" to 51, "3.1003" to 80,
                "3.7" to 22.5, "3.1" to 55, "2.6" to 53, "2.5" to 1)
            val snap = RichTunerBuilder.composeSnapshot(dev, spec, values)
            val sliders = (snap.primarySliders + snap.secondarySliders).map { it.propType }
            val enums = (snap.primaryEnums + snap.secondaryEnums).map { it.propType }
            val switches = snap.switches.map { it.key }.toSet()
            check(snap.actions.isEmpty()) { "Unexpected action on $kind" }
            when (kind) {
                "camera" -> {
                    check(snap.hasPowerSwitch && snap.isCamera && !snap.hasHumidity && !snap.hasTemperature)
                    check(switches == setOf("sw:2.5", "sw:2.6", "sw:2.8", "sw:2.9", "sw:3.1", "sw:5.1",
                        "sw:6.2", "sw:10000.1", "sw:10001.2"))
                    check(enums.toSet() == setOf("night-shot", "recording-mode", "detection-sensitivity"))
                    check(sliders.toSet() == setOf("image-rollover", "alarm-interval", "volume"))
                }
                "gateway" -> {
                    check(!snap.hasPowerSwitch && !snap.isCamera && !snap.hasHumidity && !snap.hasTemperature)
                    check(switches == setOf("sw:3.1") && sliders.isEmpty() && enums.isEmpty())
                }
                "humidifier" -> {
                    check(snap.hasPowerSwitch && snap.hasTemperature && snap.hasHumidity && !snap.isCamera)
                    check(enums.toSet() == setOf("mode", "fan-level") && sliders == listOf("target-humidity"))
                    check(switches == setOf("sw:5.1", "sw:6.1", "sw:7.6", "sw:7.8"))
                }
                "temperature-humidity-sensor" -> {
                    check(snap.isSensorOnly && !snap.hasPowerSwitch && snap.hasHumidity && snap.hasTemperature)
                    check(sliders.isEmpty() && enums.isEmpty() && switches.isEmpty() && snap.telemetry.size == 3)
                }
                else -> error("Unexpected fixture $kind")
            }
            val offline = RichTunerBuilder.composeSnapshot(dev.copy(isOnline = false), spec, values)
            check(offline.primarySliders.isEmpty() && offline.secondarySliders.isEmpty() &&
                offline.primaryEnums.isEmpty() && offline.secondaryEnums.isEmpty() &&
                offline.switches.isEmpty() && offline.actions.isEmpty())
            seen.add(kind)
            println("PASS $kind power=${snap.hasPowerSwitch} sliders=$sliders enums=$enums switches=${switches.size} offline=ok")
        }
        check(seen.size == 4)
    }
}
