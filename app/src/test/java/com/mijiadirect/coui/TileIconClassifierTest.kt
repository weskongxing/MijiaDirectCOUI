package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.tile.TileIconRenderer
import org.junit.Assert.assertEquals
import org.junit.Test

class TileIconClassifierTest {

    @Test
    fun classifyDevicesAndSubSwitches() {
        assertEquals("DOWNLIGHT", TileIconRenderer.resolveDeviceCategory(MijiaDevice("1.s2", "玄关筒灯", model = "lumi.ctrl_ln2")))
        assertEquals("LIGHT_STRIP", TileIconRenderer.resolveDeviceCategory(MijiaDevice("2", "客厅电视墙灯带", category = "light")))
        assertEquals("AC", TileIconRenderer.resolveDeviceCategory(MijiaDevice("3", "主卧空调", category = "air-conditioner")))
        assertEquals("BATH_HEATER", TileIconRenderer.resolveDeviceCategory(MijiaDevice("4", "主卫浴霸", model = "yeelink.bhf_light.v5")))
        assertEquals("TEMP_SENSOR", TileIconRenderer.resolveDeviceCategory(MijiaDevice("5", "蓝牙温湿度计", model = "miaomiaoce.sensor_ht.t2")))
        assertEquals("CAMERA", TileIconRenderer.resolveDeviceCategory(MijiaDevice("6", "智能摄像机", model = "chuangmi.camera.ipc022")))
        assertEquals("CURTAIN", TileIconRenderer.resolveDeviceCategory(MijiaDevice("7", "客厅窗帘", category = "curtain")))
    }

    @Test
    fun classifyScenesAndThreeStateCurtain() {
        assertEquals("SCENE_HOME", TileIconRenderer.resolveSceneCategory("我回家了"))
        assertEquals("SCENE_LEAVE", TileIconRenderer.resolveSceneCategory("一键离家"))
        assertEquals("SCENE_SLEEP", TileIconRenderer.resolveSceneCategory("晚安睡眠"))
        assertEquals("SCENE_MOVIE", TileIconRenderer.resolveSceneCategory("观影模式"))
        assertEquals("SCENE_DEFAULT", TileIconRenderer.resolveSceneCategory("自定义快捷触发"))

        assertEquals("CURTAIN_OPEN", TileIconRenderer.resolveCurtainVariant(95, true))
        assertEquals("CURTAIN_CLOSED", TileIconRenderer.resolveCurtainVariant(5, false))
        assertEquals("CURTAIN_HALF", TileIconRenderer.resolveCurtainVariant(50, true))
        assertEquals("CURTAIN_OPEN", TileIconRenderer.resolveCurtainVariant(-1, true))
        assertEquals("CURTAIN_CLOSED", TileIconRenderer.resolveCurtainVariant(-1, false))
    }
}
