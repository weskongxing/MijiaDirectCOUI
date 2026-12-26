package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.*
import com.mijiadirect.coui.core.spec.*
import com.mijiadirect.coui.engine.voice.VoiceCommandEngine
import com.mijiadirect.coui.engine.voice.VoiceParamParser
import org.junit.Assert.*
import org.junit.Test

class ControlRegressionTest {
    @Test fun delayedWriteChecksAgainOnlyOnMismatch() {
        val api = com.mijiadirect.coui.core.net.MijiaCloudClient
        for (target in listOf(true, false, 0, 3, 55.0)) {
            var reads = 0
            assertEquals(target, api.confirmReadback(target) { reads++; target })
            assertEquals(1, reads)
            reads = 0
            assertNull(api.confirmReadback(target) { reads++; null })
            assertEquals(1, reads)
            reads = 0
            assertEquals(target, api.confirmReadback(target) { if (++reads == 1) "stale" else target })
            assertEquals(2, reads)
            reads = 0
            assertFalse(api.writeConfirmed(api.confirmReadback(target) { reads++; "stale" }, target))
            assertEquals(2, reads)
        }
    }

    @Test fun malformedReadbackCannotConfirmWrites() {
        val api = com.mijiadirect.coui.core.net.MijiaCloudClient
        for (bad in listOf(null, "", "null", "unknown", Double.NaN, Double.POSITIVE_INFINITY, -1, 2)) {
            assertFalse(api.writeConfirmed(bad, true))
            assertFalse(api.writeConfirmed(bad, false))
        }
    }

    private fun prop(service: String, type: String = "on", id: Int = 2) = MijiaPropSpec(
        id, 1, "urn:miot-spec-v2:service:$service:0", service,
        "urn:miot-spec-v2:property:$type:0", "开关", "bool", listOf("read", "write"),
    )
    private fun spec(vararg props: MijiaPropSpec) = MijiaDeviceSpec("urn:miot-spec-v2:device:switch:0", properties = props.toList())
    private val light = MijiaDevice("1", "台灯", specType = "urn:miot-spec-v2:device:light:0", isOnline = true, roomName = "客厅")

    @Test fun auxiliaryReadIsNotInferredFromPowerOrAlarm() {
        val s = spec(prop("light"), prop("indicator-light", id = 5), prop("alarm", "alarm", 6))
        val live = RichTunerBuilder.composeSnapshot(light, s, mapOf("2.1" to true, "5.1" to true, "6.1" to false), storedPower = false)
        assertEquals(true, live.powerOn)
        val byKey = live.switches.associateBy { it.key }
        assertTrue(byKey.getValue("sw:5.1").checked)
        assertFalse(byKey.getValue("sw:6.1").checked)
        assertTrue(byKey.values.all { it.known })
    }

    @Test fun missingOrInvalidBooleanDoesNotMeanOff() {
        val s = spec(prop("light"), prop("indicator-light", id = 5))
        for (values in listOf(emptyMap(), mapOf("5.1" to "null"), mapOf("5.1" to -1))) {
            assertFalse(RichTunerBuilder.composeSnapshot(light, s, values).switches.single().known)
        }
        val off = RichTunerBuilder.composeSnapshot(light, s, mapOf("5.1" to 0)).switches.single()
        assertTrue(off.known)
        assertFalse(off.checked)
    }

    @Test fun missingGangMustNotWriteFirstChannel() {
        assertNull(spec(prop("switch")).findPowerProp(3))
    }

    @Test fun displayTextCannotGrantPower() {
        val aux = prop("custom", "overwet-protect-on").copy(description = "过湿保护开关")
        assertNull(spec(aux).findPowerProp())
    }

    @Test fun preferredGangCannotBeAnIndicator() {
        assertNull(spec(prop("indicator-light")).findPowerProp(2))
    }

    @Test fun opaqueDidStaysIntact() {
        assertEquals("blt.sensor.foo", light.copy(did = "blt.sensor.foo").baseDid)
    }

    @Test fun nestedDidResolvesLastGangOnly() {
        assertEquals(3, light.copy(did = "blt.sensor.foo.s3").subSwitchSiid)
    }

    @Test fun nicknameCannotEnableCamera() {
        assertFalse(RichTunerBuilder.isCameraDevice(light.copy(name = "摄像头旁的台灯")))
    }

    @Test fun nameDoesNotChangeDeviceClass() {
        assertFalse(RichTunerBuilder.isSensorOnlyDevice(light.copy(name = "温湿度计旁的台灯")))
    }

    @Test fun invalidRangeCannotCreateSlider() {
        val parsed = MiotSpecRepository.parseSpecJson("test", """{"services":[{"iid":2,"properties":[
          {"iid":1,"format":"uint8","access":["write"],"value-range":["bad",100,1]}]}]}""")
        assertTrue(parsed.writableProps().none { it.valueRange != null })
    }

    @Test fun voiceUsesExactPropertyAndPreference() {
        val gear = prop("fan","fan-level").copy(format = "uint8", valueRange = MijiaValueRange(1.0,3.0))
        val speed = gear.copy(piid = 2, propType = "stepless-fan-level", valueRange = MijiaValueRange(1.0,100.0))
        val kind = VoiceParamParser.ParamKind.FAN_SPEED
        assertEquals(speed, VoiceParamParser.findMatchingProp(spec(gear, speed), kind, true))
        assertEquals(gear, VoiceParamParser.findMatchingProp(spec(speed, gear), kind, false))
    }

    @Test fun voiceNeverUsesIndicatorBrightnessForLamp() {
        val aux = prop("indicator-light","brightness").copy(format = "uint8", valueRange = MijiaValueRange(0.0,100.0))
        assertNull(VoiceParamParser.findMatchingProp(spec(aux), VoiceParamParser.ParamKind.BRIGHTNESS, true))
    }

    @Test fun voiceRejectsWrongRoomEvenWithPrefix() {
        val fan = light.copy(did = "2", name = "风扇", specType = "urn:miot-spec-v2:device:fan:0", roomName = "书房")
        assertEquals(VoiceCommandEngine.DeviceMatchOutcome.None,
            VoiceCommandEngine.matchBestDevice("打开书房台灯", listOf(light, fan), true, false))
    }

    @Test fun voiceRejectsAmbiguousNamesInSameRoom() {
        assertTrue(VoiceCommandEngine.matchBestDevice("打开客厅台灯", listOf(light, light.copy(did = "2")), true, false)
            is VoiceCommandEngine.DeviceMatchOutcome.Ambiguous)
    }

    @Test fun modeChangeIsNotPowerToggle() {
        assertNull(VoiceCommandEngine.resolveSwitchAction("切换加湿器到睡眠模式"))
    }

    @Test fun noPowerActionForNegatedCommand() {
        assertNull(VoiceCommandEngine.resolveSwitchAction("不要打开加湿器"))
    }

    @Test fun subChannelOwnsOnlyItsPropertiesAndActions() {
        val child = light.copy(did = "100.s3")
        val sp = spec(prop("switch"), prop("switch", id = 3), prop("switch", "child-lock", 3).copy(piid = 2),
            prop("indicator-light", id = 4)).copy(actions = listOf(2,3).map {
                MijiaActionSpec(it, 1, "switch", "", "identify", "定位")
            })
        val panel = RichTunerBuilder.composeSnapshot(child, sp, mapOf("3.1" to "1"))
        assertEquals(true, panel.powerOn)
        assertEquals(listOf("sw:3.2"), panel.switches.map { it.key })
        assertEquals(listOf(3), panel.actions.map { it.siid })
        assertNull(sp.findPowerProp())
        assertTrue(DeviceControls.scoped(child.copy(did = "100.s9"), sp).properties.isEmpty())
    }

    @Test fun noControlsWhenOfflineOrMissingSpec() {
        val missing = RichTunerBuilder.composeSnapshot(light, null, emptyMap(), storedPower = true)
        assertFalse(missing.hasPowerSwitch)
        assertNull(missing.powerOn)
        val panel = RichTunerBuilder.composeSnapshot(light.copy(isOnline = false),
            spec(prop("light"), prop("indicator-light", id = 3)), emptyMap())
        assertTrue(panel.switches.isEmpty())
    }

    @Test fun maintenanceIsNotAQuickAction() {
        val action = MijiaActionSpec(2,1,"camera-control","","identify","定位")
        assertTrue(DeviceControls.allowedAction(action))
        for (type in listOf("format","reset","reset-filter","upload-video","stop-stream","pop-up","unlock"))
            assertFalse(DeviceControls.allowedAction(action.copy(actionType = type)))
        assertFalse(DeviceControls.allowedAction(action.copy(inPiids = listOf(1))))
        assertFalse(DeviceControls.allowedAction(action.copy(serviceType = "self-check")))
    }

    @Test fun oneSensorOnlyGetsOneChart() {
        val temp = prop("environment","temperature").copy(access = listOf("read"), format = "float")
        val panel = RichTunerBuilder.composeSnapshot(light, spec(temp), mapOf("2.1" to 21.2))
        assertTrue(panel.hasTemperature)
        assertFalse(panel.hasHumidity)
        assertEquals("21.2°C",panel.sensorSummary)
        assertFalse(panel.hasPowerSwitch)
    }

    @Test fun countdownMustBelongToPowerAndUseKnownUnits() {
        val timer = prop("light","countdown-time").copy(piid = 2, unit = "seconds", format = "uint32",
            valueRange = MijiaValueRange(0.0, 3599.0))
        fun panel(p: MijiaPropSpec) = RichTunerBuilder.composeSnapshot(light, spec(prop("light"), p), emptyMap())
        assertEquals(59, panel(timer).countdownSpec.hwMaxMinutes)
        assertTrue(panel(timer).secondarySliders.isEmpty())
        assertEquals(0, panel(timer.copy(siid = 3)).countdownSpec.siid)
        assertEquals(0, panel(timer.copy(unit = "hours")).countdownSpec.siid)
        assertEquals(0, panel(timer.copy(propType = "delay-time")).countdownSpec.siid)
    }

    @Test fun rejectsWrongModelOrDuplicateProperties() {
        for (raw in listOf("""{"type":"wrong","services":[]}""", """{"type":"${light.specType}","services":[
            {"iid":2,"properties":[{"iid":1},{"iid":1}]}]}""", """{"code":-1}""")) {
            assertTrue(runCatching { MiotSpecRepository.parseSpecJson(light.specType, raw) }.isFailure)
        }
    }

    @Test fun wireValuesRespectRangesEnumsAndTypes() {
        val p = prop("light","image-rollover").copy(format = "uint16", valueRange = MijiaValueRange(0.0,180.0,180.0))
        assertFalse(DeviceControls.validWrite(p, 90))
        assertTrue(DeviceControls.validWrite(p, 180))
        assertFalse(DeviceControls.validWrite(p, Double.NaN))
        assertFalse(DeviceControls.validWrite(p, false))
        assertFalse(DeviceControls.validWrite(p.copy(access = listOf("read")), 0))
        assertFalse(DeviceControls.validWrite(prop("switch"), 1))
        assertTrue(DeviceControls.validWrite(prop("switch"), true))
        val mode = p.copy(valueRange = null, valueList = listOf(MijiaEnumValue(4,"恒湿")))
        assertFalse(DeviceControls.validWrite(mode, 3))
        assertTrue(DeviceControls.validWrite(mode, 4))
    }

    @Test fun stepFuzzNeverEmitsInvalidValue() {
        val random = java.util.Random(42)
        repeat(10000) {
            val min = (random.nextInt(200)-100)/10.0
            val max = min + (1 + random.nextInt(300))/10.0
            val step = (1 + random.nextInt(100))/100.0
            val value = DeviceControls.snap(random.nextGaussian()*30, min, max, step)
            val p = prop("fan","speed").copy(format = "float",valueRange = MijiaValueRange(min,max,step))
            assertTrue(DeviceControls.validWrite(p,value))
            assertEquals(value,DeviceControls.snap(value,min,max,step),1e-8)
        }
    }

    @Test fun pendingWritesNeedRealConfirmation() {
        val client = com.mijiadirect.coui.core.net.MijiaCloudClient
        assertTrue(client.writeConfirmed("1", true))
        assertTrue(client.writeConfirmed(20, 20.0))
        assertFalse(client.writeConfirmed(null, false))
        assertFalse(client.writeConfirmed("0", true))
        assertFalse(client.writeConfirmed(20, 21))
    }

    @Test fun voiceTargetsIndicatorNotPower() {
        val aux = prop("indicator-light", id = 3)
        val engine = VoiceCommandEngine
        assertEquals(aux,engine.resolveAuxiliary(spec(prop("light"),aux), "关闭台灯指示灯"))
        assertNull(engine.resolveAuxiliary(spec(prop("light")), "关闭台灯指示灯"))
        assertNull(engine.resolveAuxiliary(spec(aux,aux.copy(siid = 4)), "关闭台灯指示灯"))
    }

    @Test fun normalizedRelativeCommandRetainsDirection() {
        val query = com.mijiadirect.coui.engine.voice.VoicePhonetics.normalizeVoiceQuery("客厅台灯亮一点")
        assertEquals(1, VoiceParamParser.parseParamIntent(query,light)?.relativeDirection)
    }

    @Test fun relativeGearCannotSwitchToConstantHumidity() {
        val p = prop("humidifier","fan-level").copy(format = "uint8",valueList =
            listOf("1挡","2挡","3挡","恒湿").mapIndexed { i,v -> MijiaEnumValue(i,v) })
        val intent = VoiceParamParser.ParsedParamIntent(VoiceParamParser.ParamKind.FAN_SPEED,relativeDirection = 1)
        assertEquals(2, VoiceParamParser.computeTargetValue(intent,p,2.0))
        val invalid = VoiceParamParser.computeTargetValue(intent.copy(relativeDirection = 0,explicitValue = 4.0),p,0.0)
        assertFalse(DeviceControls.validWrite(p,invalid))
    }

    @Test fun unknownRoomIsNotWholeHouse() {
        assertFalse(VoiceCommandEngine.isUnqualifiedBatch("关闭书房所有灯"))
        assertFalse(VoiceCommandEngine.isUnqualifiedBatch("打开全部未知设备"))
        assertTrue(VoiceCommandEngine.isUnqualifiedBatch("打开全屋灯"))
        assertTrue(VoiceCommandEngine.isUnqualifiedBatch("关闭所有加湿器"))
    }

    @Test fun specificLightDoesNotFallBackToDifferentLamp() {
        val ceiling = light.copy(name = "吸顶灯")
        assertEquals(VoiceCommandEngine.DeviceMatchOutcome.None,
            VoiceCommandEngine.matchBestDevice("打开客厅台灯", listOf(ceiling), true, false))
    }

    @Test fun faultIsTelemetryAndNotASwitch() {
        val fault = prop("humidifier", "fault").copy(access = listOf("read"), format = "uint8",
            valueList = listOf(MijiaEnumValue(0, "正常"), MijiaEnumValue(1, "缺水")))
        val panel = RichTunerBuilder.composeSnapshot(light, spec(fault),mapOf("2.1" to 1))
        assertTrue(panel.switches.isEmpty())
        assertEquals("缺水",panel.telemetry.single().value)
        assertTrue(RichTunerBuilder.composeSnapshot(light, spec(fault),mapOf("2.1" to 0)).telemetry.isEmpty())
    }
}
