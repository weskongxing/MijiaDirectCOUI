package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaEnumValue
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.model.MijiaValueRange
import com.mijiadirect.coui.engine.voice.VoiceCommandEngine
import com.mijiadirect.coui.engine.voice.VoiceParamParser
import com.mijiadirect.coui.engine.voice.VoicePhonetics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandEngineTest {
    private val meter = MijiaDevice("ht", "米家智能温湿度计 3 mini", "miaomiaoce.sensor_ht.t9", roomName = "宿舍")
    private val appliances = listOf(meter, MijiaDevice("h", "加湿器", roomName = "宿舍"))

    @Test fun indoorQueriesSelectMeterOnly() {
        for (q in listOf("查一下宿舍里现在的温度是多少", "宿舍温度多少", "查一下室内湿度", "家里现在几度", "宿舍的温湿度是多少", "温湿度计电量", "读取传感器信息", "现在室温", "米家智能温湿度计 3 mini 的读数")) {
            val match = VoiceCommandEngine.matchEnvironment(VoicePhonetics.normalizeVoiceQuery(q), appliances)
            assertEquals(q, meter, (match as? VoiceCommandEngine.DeviceMatchOutcome.Single)?.device)
        }
    }

    @Test fun unrelatedAndWriteQueriesStayOutsideMeter() {
        for (q in listOf("手机温度多少", "明天温度", "哈尔滨湿度", "室外温度", "电量多少", "厨房湿度", "加湿器湿度多少", "室温调到26度", "打开温度计", "空调温度", "今天气温多少")) {
            assertEquals(q, VoiceCommandEngine.DeviceMatchOutcome.None,
                VoiceCommandEngine.matchEnvironment(VoicePhonetics.normalizeVoiceQuery(q), appliances))
        }
    }

    @Test fun roomAndMetricDisambiguation() {
        val both = appliances + meter.copy(did = "b", roomName = "客厅")
        assertTrue(VoiceCommandEngine.matchEnvironment("室内温度", both) is VoiceCommandEngine.DeviceMatchOutcome.Ambiguous)
        assertEquals("b", (VoiceCommandEngine.matchEnvironment("客厅温度", both) as VoiceCommandEngine.DeviceMatchOutcome.Single).device.did)
        assertEquals(setOf("relative-humidity"), VoiceCommandEngine.requestedMetrics("温湿度计湿度"))
        assertEquals(setOf("temperature"), VoiceCommandEngine.requestedMetrics("温湿度计温度"))
        assertEquals(setOf("temperature", "relative-humidity"), VoiceCommandEngine.requestedMetrics("室内温湿度"))
        assertEquals(setOf("battery-level"), VoiceCommandEngine.requestedMetrics("温湿度计电量多少"))
    }


    @Test
    fun sanitizeAndExplicitPrefix() {
        assertEquals("打开客厅吸顶灯", VoicePhonetics.sanitizeIncomingQuery("嘿小布，打开客厅吸顶灯！"))
        assertEquals("关闭卧室空调", VoicePhonetics.sanitizeIncomingQuery("小布关闭卧室空调。"))
        val (explicit, body) = VoicePhonetics.stripExplicitPrefix("/米家 打开书房台灯")
        assertTrue(explicit)
        assertEquals("打开书房台灯", body)
    }

    @Test
    fun chineseNumeralsAndHomophones() {
        assertEquals("客厅吸顶灯色温调到4500k", VoicePhonetics.normalizeVoiceQuery("客听西顶灯色温调到四千五百K"))
        assertEquals("空调调到26度", VoicePhonetics.normalizeVoiceQuery("空条调到二十六度"))
        assertEquals("卧室窗帘开合度60%", VoicePhonetics.normalizeVoiceQuery("卧室窗连开合度百分之六十"))
        assertEquals("主卧线型灯", VoicePhonetics.normalizeVoiceQuery("主握现行灯"))
        assertEquals("玄关筒灯", VoicePhonetics.normalizeVoiceQuery("悬关桶灯"))
    }

    @Test
    fun phoneticRoomCanonicalizationWithGuards() {
        val rooms = listOf("玄关", "次卧", "主卧", "东卧", "西卧")
        val (rewritten, changed) = VoicePhonetics.canonicalizeQueryRoomsByPhonetics("打开选关灯", rooms, emptyList())
        assertTrue(changed)
        assertEquals("打开玄关灯", rewritten)

        // Direction guards must prevent 东/西 conflation
        assertFalse(VoicePhonetics.phoneticRoomNameEquals("东卧", "西卧"))
        assertFalse(VoicePhonetics.phoneticDeviceNameEquals("左键开关", "右键开关"))
    }

    @Test
    fun voiceParamParsingAndComputation() {
        val lightDev = MijiaDevice(did = "1", name = "客厅吸顶灯", roomName = "客厅", category = "light", isOnline = true)
        val ctIntent = VoiceParamParser.parseParamIntent("客厅吸顶灯色温调到4500k", lightDev)
        assertNotNull(ctIntent)
        assertEquals(VoiceParamParser.ParamKind.COLOR_TEMP, ctIntent!!.kind)
        assertEquals(4500.0, ctIntent.explicitValue!!, 0.01)

        val offIntent = VoiceParamParser.parseParamIntent("客厅吸顶灯亮度调到0%", lightDev)
        assertNotNull(offIntent)
        assertTrue(offIntent!!.turnOffInstead)

        val acDev = MijiaDevice(did = "2", name = "主卧空调", roomName = "主卧", category = "air-conditioner", isOnline = true)
        val hotIntent = VoiceParamParser.parseParamIntent("主卧空调太热了", acDev)
        assertNotNull(hotIntent)
        assertEquals(VoiceParamParser.ParamKind.TEMPERATURE, hotIntent!!.kind)
        assertEquals(-1, hotIntent.relativeDirection)

        val tempProp = MijiaPropSpec(
            siid = 2,
            piid = 4,
            serviceType = "urn:miot-spec-v2:service:air-conditioner:0000780F",
            serviceDescription = "空调",
            propType = "urn:miot-spec-v2:property:target-temperature:00000021",
            description = "目标温度",
            format = "float",
            access = listOf("read", "write"),
            unit = "celsius",
            valueRange = MijiaValueRange(16.0, 31.0, 0.5),
        )
        val computed = VoiceParamParser.computeTargetValue(hotIntent, tempProp, 26.0)
        assertEquals(25.0, (computed as Number).toDouble(), 0.01)
    }

    @Test
    fun phoneHardwareExclusions() {
        assertTrue(VoiceParamParser.isPhoneHardwareExcluded("屏幕亮度调高", explicitPrefix = false))
        assertTrue(VoiceParamParser.isPhoneHardwareExcluded("打开手电筒", explicitPrefix = false))
        assertFalse(VoiceParamParser.isPhoneHardwareExcluded("屏幕亮度调高", explicitPrefix = true))
        assertFalse(VoiceParamParser.isPhoneHardwareExcluded("客厅灯亮度调高", explicitPrefix = false))
    }

    @Test
    fun deviceScoringAndMultiRoomDisambiguation() {
        val devs = listOf(
            MijiaDevice(did = "d1", name = "吸顶灯", roomName = "客厅", category = "light", isOnline = true),
            MijiaDevice(did = "d2", name = "吸顶灯", roomName = "主卧", category = "light", isOnline = true),
            MijiaDevice(did = "d3", name = "书房台灯", roomName = "书房", category = "light", isOnline = true),
        )
        val ambig = VoiceCommandEngine.matchBestDevice("打开吸顶灯", devs, explicitPrefix = false, allowSensor = false)
        assertTrue(ambig is VoiceCommandEngine.DeviceMatchOutcome.Ambiguous)

        val exact = VoiceCommandEngine.matchBestDevice("打开客厅吸顶灯", devs, explicitPrefix = false, allowSensor = false)
        assertTrue(exact is VoiceCommandEngine.DeviceMatchOutcome.Single)
        assertEquals("d1", (exact as VoiceCommandEngine.DeviceMatchOutcome.Single).device.did)
    }

    @Test
    fun humidifierZeroIndexedGearAndHumidityParsing() {
        val hum = MijiaDevice(
            did = "2278773210",
            name = "米家智能除菌加湿器2",
            model = "xiaomi.humidifier.jsq2g",
            roomName = "宿舍",
            category = "humidifier",
            isOnline = true,
        )
        val fanLevelProp = MijiaPropSpec(
            siid = 2,
            piid = 5,
            serviceType = "urn:miot-spec-v2:service:humidifier:00007818",
            serviceDescription = "加湿器",
            propType = "urn:miot-spec-v2:property:fan-level:00000016",
            description = "风机档位",
            format = "uint8",
            access = listOf("read", "write"),
            valueList = listOf(
                MijiaEnumValue(0, "1挡"),
                MijiaEnumValue(1, "2挡"),
                MijiaEnumValue(2, "3挡"),
                MijiaEnumValue(4, "恒湿"),
            ),
        )

        // Gear command on device whose name contains a digit ("加湿器2")
        val normGear = VoicePhonetics.normalizeVoiceQuery("米家智能除菌加湿器2调到2挡")
        val gearIntent = VoiceParamParser.parseParamIntent(normGear, hum)
        assertNotNull(gearIntent)
        assertEquals(VoiceParamParser.ParamKind.FAN_SPEED, gearIntent!!.kind)
        assertEquals(2.0, gearIntent.explicitValue!!, 0.01)
        val gearVal = VoiceParamParser.computeTargetValue(gearIntent, fanLevelProp, 0.0)
        assertEquals(1, gearVal)
        assertEquals("2挡", VoiceParamParser.formatValueWithUnit(gearIntent.kind, fanLevelProp, gearVal))

        // Gear command with shortened device name ("加湿器2调到1档")
        val gear1Intent = VoiceParamParser.parseParamIntent(VoicePhonetics.normalizeVoiceQuery("加湿器2调到1档"), hum)
        assertNotNull(gear1Intent)
        assertEquals(VoiceParamParser.ParamKind.FAN_SPEED, gear1Intent!!.kind)
        assertEquals(0, VoiceParamParser.computeTargetValue(gear1Intent, fanLevelProp, 1.0))

        // Max fan speed picks highest gear ("3挡"), not "恒湿"
        val maxFanIntent = VoiceParamParser.parseParamIntent(VoicePhonetics.normalizeVoiceQuery("加湿器最大风"), hum)
        assertNotNull(maxFanIntent)
        assertEquals(2, VoiceParamParser.computeTargetValue(maxFanIntent!!, fanLevelProp, 0.0))

        // Humidity command on device whose name has digit "2" must extract 55%, NOT 2
        val humIntent = VoiceParamParser.parseParamIntent(VoicePhonetics.normalizeVoiceQuery("米家智能除菌加湿器2湿度调到55%"), hum)
        assertNotNull(humIntent)
        assertEquals(VoiceParamParser.ParamKind.HUMIDITY, humIntent!!.kind)
        assertEquals(55.0, humIntent.explicitValue!!, 0.01)

        // Named mode ("加湿器2调成恒湿模式") must NOT misparse digit "2" as humidity=2
        val modeIntent = VoiceParamParser.parseParamIntent(VoicePhonetics.normalizeVoiceQuery("加湿器2调成恒湿模式"), hum)
        assertEquals(null, modeIntent)
    }

    @Test
    fun sensorStatusQueryMatchesThermometer() {
        val devs = listOf(
            MijiaDevice(did = "blt.1", name = "米家智能温湿度计3 mini", model = "xiaomi.sensor_ht.mini", roomName = "宿舍", category = "sensor", isOnline = true),
            MijiaDevice(did = "2278773210", name = "米家智能除菌加湿器2", model = "xiaomi.humidifier.jsq2g", roomName = "宿舍", category = "humidifier", isOnline = true),
        )
        val q1 = VoicePhonetics.normalizeVoiceQuery("宿舍温湿度计现在几度")
        assertTrue(VoiceParamParser.isStatusQuery(q1))
        val m1 = VoiceCommandEngine.matchBestDevice(q1, devs, explicitPrefix = false, allowSensor = true)
        assertTrue(m1 is VoiceCommandEngine.DeviceMatchOutcome.Single)
        assertEquals("blt.1", (m1 as VoiceCommandEngine.DeviceMatchOutcome.Single).device.did)

        val q2 = VoicePhonetics.normalizeVoiceQuery("查询宿舍温湿度计")
        assertTrue(VoiceParamParser.isStatusQuery(q2))
        val m2 = VoiceCommandEngine.matchBestDevice(q2, devs, explicitPrefix = false, allowSensor = true)
        assertTrue(m2 is VoiceCommandEngine.DeviceMatchOutcome.Single)
        assertEquals("blt.1", (m2 as VoiceCommandEngine.DeviceMatchOutcome.Single).device.did)
    }
}
