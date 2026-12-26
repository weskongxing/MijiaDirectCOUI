package com.mijiadirect.coui

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.net.DeviceInventory
import com.mijiadirect.coui.core.net.InventorySync
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceInventoryTest {
    private fun response() = JSONObject("""
        {"code":0,"result":{
          "homelist":[{"id":1,"dids":["switch"],"roomlist":[]}],
          "share_home_list":[{"id":"2","dids":[],"roomlist":[{"id":3,"name":"Room","dids":[42]}]}]
        }}
    """)
    private val places = DeviceInventory.places(DeviceInventory.homes(response()))

    @Test fun offlineAndSplitDevicesSurviveMissingDetailsAndRoomChanges() {
        val old = listOf(MijiaDevice("42", "sensor"), MijiaDevice("switch.s2", "light", isOnline = true))
        val devices = mutableMapOf<String, MijiaDevice>()
        val missing = DeviceInventory.reconcile(old, devices, places, emptySet()) { error("unexpected") }
        assertTrue(missing.isEmpty())
        assertEquals("Room", devices.getValue("42").roomName)
        assertEquals("1", devices.getValue("switch.s2").homeId)
        assertFalse(devices.getValue("switch.s2").isOnline)
    }

    @Test fun staleDetailsCannotRestoreRemovedDeviceOrOverwriteNewName() {
        val old = listOf(MijiaDevice("gone", "camera"), MijiaDevice("42", "old"))
        val devices = mutableMapOf("42" to MijiaDevice("42", "new"))
        var confirmations = 0
        val removed = DeviceInventory.reconcile(old, devices, places, setOf("gone","42")) {
            confirmations++
            places
        }
        assertEquals(1, confirmations)
        assertEquals(listOf(old.first()), removed)
        assertEquals("new", devices.values.single().name)
    }

    @Test fun changingMembershipAbortsPublication() {
        assertThrows(IllegalStateException::class.java) {
            DeviceInventory.reconcile(listOf(MijiaDevice("42", "sensor")), mutableMapOf(),
                emptyMap(), emptySet()) { places }
        }
    }

    @Test fun incompleteHomeResponsesAreRejected() {
        val cases = listOf<(JSONObject) -> Unit>(
            { it.remove("share_home_list") }, { it.remove("homelist") },
            { it.put("has_more", true) }, { it.put("homelist", "bad") },
            { it.getJSONArray("homelist").getJSONObject(0).remove("roomlist") },
            { it.getJSONArray("homelist").getJSONObject(0).put("has_more", true) },
            { it.getJSONArray("homelist").getJSONObject(0).getJSONArray("dids").put(JSONObject.NULL) }
        )
        for (change in cases) {
            val input = response()
            change(input.getJSONObject("result"))
            assertTrue(runCatching { DeviceInventory.homes(input, true) }.isFailure)
        }
        assertThrows(IllegalStateException::class.java) { DeviceInventory.homes(response().put("code", 1)) }
    }

    @Test fun brokenOrCyclicPaginationFailsClosed() {
        val used = mutableSetOf<String>()
        val page = JSONObject().put("has_more", true)
        assertTrue(runCatching { DeviceInventory.nextCursor(page, used) }.isFailure)
        for (key in listOf("a","b")) assertEquals(key, DeviceInventory.nextCursor(page.put("next_start_did", key), used))
        assertThrows(IllegalStateException::class.java) { DeviceInventory.nextCursor(page.put("next_start_did", "a"), used) }
        assertNull(DeviceInventory.nextCursor(page.put("has_more", false), used))
    }

    @Test fun manualRefreshBypassesCooldownAndFailuresCanRetry() {
        val sync = InventorySync<Int>()
        var count = 0
        fun get(time: Long, force: Boolean = false) = sync.run(force, { time }) {
            count++
            if (count == 2) error("network")
            Result.success(count)
        }
        assertEquals(1, get(0).getOrThrow())
        assertEquals(1, get(500).getOrThrow())
        assertTrue(get(501, true).isFailure)
        assertTrue(get(1000).isFailure)
        assertEquals(3, get(10501).getOrThrow())
        assertEquals(4, get(70501).getOrThrow())
    }
}
