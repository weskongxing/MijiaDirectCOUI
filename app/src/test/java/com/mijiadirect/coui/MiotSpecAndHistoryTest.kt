package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDeviceSpec
import com.mijiadirect.coui.core.model.MijiaPropSpec
import com.mijiadirect.coui.core.model.TunerTelemetryItem
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MiotSpecAndHistoryTest {

    @Test
    fun gatewayIndicatorLightNotMistakenForMainPower() {
        val gatewaySpec = MijiaDeviceSpec(
            urn = "urn:miot-spec-v2:device:gateway:0000A019:xiaomi-hub1:3",
            properties = listOf(
                MijiaPropSpec(
                    siid = 3,
                    piid = 1,
                    serviceType = "urn:miot-spec-v2:service:indicator-light:00007803:xiaomi-hub1:1",
                    serviceDescription = "指示灯",
                    propType = "urn:miot-spec-v2:property:on:00000006:xiaomi-hub1:1",
                    description = "开关",
                    format = "bool",
                    access = listOf("read", "write", "notify"),
                ),
            ),
        )
        assertNull(gatewaySpec.findPowerProp())

        val humSpec = MijiaDeviceSpec(
            urn = "urn:miot-spec-v2:device:humidifier:0000A00E:xiaomi-jsq2g:1",
            properties = listOf(
                MijiaPropSpec(
                    siid = 2,
                    piid = 1,
                    serviceType = "urn:miot-spec-v2:service:humidifier:00007818:xiaomi-jsq2g:1",
                    serviceDescription = "加湿器",
                    propType = "urn:miot-spec-v2:property:on:00000006:xiaomi-jsq2g:1",
                    description = "开关",
                    format = "bool",
                    access = listOf("read", "write", "notify"),
                ),
                MijiaPropSpec(
                    siid = 5,
                    piid = 1,
                    serviceType = "urn:miot-spec-v2:service:indicator-light:00007803:xiaomi-jsq2g:1",
                    serviceDescription = "指示灯",
                    propType = "urn:miot-spec-v2:property:on:00000006:xiaomi-jsq2g:1",
                    description = "开关",
                    format = "bool",
                    access = listOf("read", "write", "notify"),
                ),
            ),
        )
        val power = humSpec.findPowerProp()
        assertNotNull(power)
        assertEquals(2, power!!.siid)
        assertEquals(1, power.piid)
    }

    @Test
    fun xiaomiHistoryValueParserHandlesJsonAndBleScaling() {
        assertEquals(25.3, MijiaCloudClient.parseHistoryPointValue(25.3, "temperature")!!, 0.01)
        assertEquals(25.3, MijiaCloudClient.parseHistoryPointValue("[25.3]", "temperature")!!, 0.01)
        assertEquals(25.3, MijiaCloudClient.parseHistoryPointValue("253", "temperature")!!, 0.01)
        assertEquals(57.0, MijiaCloudClient.parseHistoryPointValue("570", "relative-humidity")!!, 0.01)
        assertEquals(58.0, MijiaCloudClient.parseHistoryPointValue("[58]", "relative-humidity")!!, 0.01)
        assertEquals(24.8, MijiaCloudClient.parseHistoryPointValue("{\"avg\":24.8,\"min\":24.1,\"max\":25.5}", "temperature")!!, 0.01)
        assertNull(MijiaCloudClient.parseHistoryPointValue(99999, "temperature"))
        assertNull(MijiaCloudClient.parseHistoryPointValue(-50, "relative-humidity"))
    }

    @Test
    fun compactSensorSummaryPrioritizesEnvMetricsOverStatus() {
        val summary = RichTunerBuilder.formatCompactSensorSummary(
            listOf(
                TunerTelemetryItem("工作状态", "运行中"),
                TunerTelemetryItem("相对湿度", "64%"),
                TunerTelemetryItem("温度", "26.0°C"),
                TunerTelemetryItem("电池电量", "100%"),
            ),
        )
        assertEquals("64% · 26.0°C", summary)
    }
}
