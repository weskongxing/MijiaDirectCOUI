package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.*
import com.mijiadirect.coui.core.spec.*
import com.mijiadirect.coui.engine.voice.*
import org.junit.Assert.*
import org.junit.Test

class PanelAuditTest {
    private val dev = MijiaDevice("test", "加湿器", specType="urn:miot-spec-v2:device:humidifier:0", isOnline=true)
    private val humidity = MijiaPropSpec(2,6,"humidifier","加湿器","target-humidity","目标湿度","uint8",listOf("read","write"),
        valueRange=MijiaValueRange(40.0,70.0,1.0))
    private val fan = humidity.copy(piid=5,propType="fan-level",valueRange=null,
        valueList=listOf("Level1","Level2","Level3","Constant Humidity").mapIndexed { i,v -> MijiaEnumValue(if(i==3)4 else i,v) })
    private fun parse(s:String) = VoiceParamParser.parseParamIntent(VoicePhonetics.normalizeVoiceQuery(s),dev)
    @Test fun explicitHumidityBeatsDegree() {
        assertEquals(VoiceParamParser.ParamKind.HUMIDITY,parse("加湿器湿度调到55度")?.kind)
    }
    @Test fun adjacentGearIsNotModelNumber() {
        assertEquals(VoiceParamParser.ParamKind.FAN_SPEED,parse("加湿器2档")?.kind)
    }
    @Test fun maximumGearNeverSelectsAutomaticMode() {
        val intent=VoiceParamParser.ParsedParamIntent(VoiceParamParser.ParamKind.FAN_SPEED,presetName="max")
        assertEquals(2,VoiceParamParser.computeTargetValue(intent,fan,null))
    }
    @Test fun invalidEnumIsUnknown() {
        val panel=RichTunerBuilder.composeSnapshot(dev,MijiaDeviceSpec(dev.specType,properties=listOf(fan)),mapOf("2.5" to 1.9))
        assertNull((panel.primaryEnums+panel.secondaryEnums).single().currentValue)
    }
    @Test fun relativeDoesNotInventBase() {
        val intent=VoiceParamParser.ParsedParamIntent(VoiceParamParser.ParamKind.HUMIDITY,relativeDirection=1)
        assertFalse(DeviceControls.validWrite(humidity,VoiceParamParser.computeTargetValue(intent,humidity,null)))
    }
    @Test fun nonFiniteNeverSnapsToMinimum() {
        val intent=VoiceParamParser.ParsedParamIntent(VoiceParamParser.ParamKind.HUMIDITY,explicitValue=Double.NaN)
        assertFalse(DeviceControls.validWrite(humidity,VoiceParamParser.computeTargetValue(intent,humidity,null)))
    }
    @Test fun rapidWritesKeepLastAndSeparateChannels() {
        val jobs = ArrayDeque<Runnable>()
        val writes = PanelWrites { jobs.addLast(it) }
        val result = mutableListOf<Int>()
        repeat(10000) { i -> writes.enqueue("2.6") { result.add(i) } }
        writes.enqueue("2.5") { result.add(-1) }
        assertEquals(2,jobs.size)
        while(jobs.isNotEmpty()) jobs.removeFirst().run()
        assertEquals(listOf(0,-1,9999),result)
    }
    @Test fun failedTaskReleasesQueue() {
        val jobs = ArrayDeque<Runnable>()
        val writes = PanelWrites { jobs.addLast(it) }
        var count=0
        writes.enqueue("5.1",false) { error("timeout") }
        repeat(3) { writes.enqueue("5.1",false) { count++ } }
        while(jobs.isNotEmpty()) runCatching { jobs.removeFirst().run() }
        assertEquals(3,count)
    }
    @Test fun unknownHumidityIsNotFortyPercent() {
        for (v in listOf("null","NaN","100","39.9","")) {
            val p=RichTunerBuilder.composeSnapshot(dev,MijiaDeviceSpec(dev.specType,properties=listOf(humidity)),mapOf("2.6" to v))
            val sl=(p.primarySliders+p.secondarySliders).single()
            assertFalse(sl.known)
            assertEquals("未同步",RichTunerBuilder.formatHumanSliderValue(sl))
        }
    }
    @Test fun acknowledgementsRejectMalformedOrCrossDeviceRows() {
        val client=com.mijiadirect.coui.core.net.MijiaCloudClient
        val item=org.json.JSONObject().put("did","test").put("siid",2).put("piid",6).put("code",0)
        val rows=org.json.JSONArray().put(item)
        val body=org.json.JSONObject().put("result",rows)
        fun ack()=client.propertyAck(body,"test",2,6)
        assertEquals(0,ack())
        for ((field,bad) in mapOf("did" to "other","siid" to 3,"piid" to "x","code" to 0.5)) {
            val old=item.get(field)
            item.put(field,bad)
            assertEquals(-1,ack())
            item.put(field,old)
        }
        body.put("code",-2)
        assertEquals(-1,ack())
        body.put("code",0)
        rows.put(item)
        assertEquals(-1,ack())
    }
    @Test fun floatReadbackRespectsSinglePrecision() {
        val client=com.mijiadirect.coui.core.net.MijiaCloudClient
        assertTrue(client.writeConfirmed(23.1f.toDouble(),23.1))
        assertFalse(client.writeConfirmed(23.11,23.1))
    }
    @Test fun missingPowerCannotBecomeLastStoredValue() {
        val power=humidity.copy(piid=1,propType="on",format="bool",valueRange=null)
        val panel=RichTunerBuilder.composeSnapshot(dev,MijiaDeviceSpec(dev.specType,properties=listOf(power)),emptyMap(),storedPower=true)
        assertNull(panel.powerOn)
    }
    @Test fun ambiguousServiceDoesNotTargetFirstChannel() {
        val spec=MijiaDeviceSpec(dev.specType,properties=listOf(fan,fan.copy(siid=4)))
        assertNull(VoiceParamParser.findMatchingProp(spec,VoiceParamParser.ParamKind.FAN_SPEED,false))
    }
    @Test fun humidifierGearSpokenWithModel() {
        val d=dev.copy(name="米家智能除菌加湿器2",model="xiaomi.humidifier.jsq2g")
        for ((query,value) in listOf("把加湿器调到二档" to 1, "加湿器调到三挡" to 2,"米家智能除菌加湿器2调到一档" to 0)) {
            val q=VoicePhonetics.normalizeVoiceQuery(query)
            val intent=requireNotNull(VoiceParamParser.parseParamIntent(q,d)) { q }
            assertEquals(q,VoiceParamParser.ParamKind.FAN_SPEED,intent.kind)
            assertEquals(q,value,VoiceParamParser.computeTargetValue(intent,fan,null))
        }
    }
    @Test fun humidifierPercentIsAbsolute() {
        val intent=requireNotNull(parse("把加湿器湿度设为百分之五十五"))
        assertEquals(55,VoiceParamParser.computeTargetValue(intent,humidity,null))
    }
    @Test fun quickMissingReadIsRetriedWithoutWritingAgain() {
        val api=com.mijiadirect.coui.core.net.MijiaCloudClient
        for (target in listOf(true,false,3,55)) {
            val delays=mutableListOf<Long>()
            val observed=api.confirmReadback(target,retryMissing={true}) {
                delays.add(it)
                if(delays.size==1) null else target
            }
            assertEquals(listOf(500L,900L),delays)
            assertEquals(target,observed)
            var reads=0
            assertNull(api.confirmReadback(target,retryMissing={false}) { reads++; null })
            assertEquals(1,reads)
        }
    }
}
