package com.mijiadirect.coui.core.net

import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaHome
import com.mijiadirect.coui.core.model.MijiaRoom
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

internal object DeviceInventory {
    data class Place(val homeId: String, val homeName: String, val roomId: String, val roomName: String)

    fun id(value: Any): String {
        require(value is String || value is Long || value is Int)
        return value.toString().also { require(it.isNotBlank() && it != "null") }
    }

    fun result(response: JSONObject): JSONObject {
        check(response.get("code").toString() == "0")
        return response.getJSONObject("result")
    }

    private fun JSONObject.more() = when (opt("has_more")?.toString()) {
        null, "false", "0" -> false
        "true", "1" -> true
        else -> error("分页状态异常")
    }

    fun nextCursor(page: JSONObject, used: MutableSet<String>): String? {
        if (!page.more()) return null
        return id(page.get("next_start_did")).also { check(used.add(it)) }
    }

    private fun <T> JSONObject.items(key: String, parse: (Any) -> T): List<T> {
        val array = getJSONArray(key)
        return List(array.length()) { parse(array.get(it)) }
    }

    fun homes(response: JSONObject, hadShared: Boolean = false): List<MijiaHome> {
        val data = result(response)
        check(!data.more())
        fun group(key: String, shared: Boolean) = data.items(key) { entry ->
            val h = entry as JSONObject
            check(!h.more())
            val rooms = h.items("roomlist") {
                val room = it as JSONObject
                check(!room.more())
                MijiaRoom(id = id(room.get("id")), name = room.optString("name").ifBlank { "未命名房间" },
                    dids = room.items("dids", ::id))
            }
            MijiaHome(id = id(h.get("id")), name = h.optString("name").ifBlank { if (shared) "共享家庭" else "我的家" },
                uid = h.optString("uid"), isShared = shared, rooms = rooms, dids = h.items("dids", ::id))
        }
        val owned = group("homelist", false)
        val shared = if (hadShared || data.has("share_home_list")) group("share_home_list", true) else emptyList()
        check(owned.size + shared.size in 1 until 150)
        return owned + shared
    }

    fun places(homes: List<MijiaHome>) = buildMap<String, Place> {
        for (home in homes) {
            val base = Place(home.id, home.name, "", "未分配房间")
            home.dids.forEach { putIfAbsent(it, base) }
            for (room in home.rooms) {
                val place = base.copy(roomId = room.id, roomName = room.name)
                room.dids.forEach { put(it, place) }
            }
        }
    }

    fun reconcile(previous: List<MijiaDevice>, devices: MutableMap<String, MijiaDevice>,
                  places: Map<String, Place>, seen: Set<String>, confirm: () -> Map<String, Place>): List<MijiaDevice> {
        val missing = mutableListOf<MijiaDevice>()
        for (old in previous) {
            if (old.did in devices) continue
            val place = places[old.did] ?: places[old.baseDid]
            if (place == null) missing.add(old)
            else if (old.did !in seen) {
                devices[old.did] = old.copy(isOnline = false, homeId = place.homeId,
                    homeName = place.homeName, roomId = place.roomId, roomName = place.roomName)
            }
        }
        if (missing.isNotEmpty()) {
            check(places == confirm()) { "家庭清单正在变化，已保留上次同步结果" }
        }
        return missing
    }
}

internal class InventorySync<T> {
    private var pending: CompletableFuture<Result<T>>? = null
    private var last: Result<T>? = null
    private var retryAt = 0L

    fun run(force: Boolean, now: () -> Long, fetch: () -> Result<T>): Result<T> {
        val task = CompletableFuture<Result<T>>()
        val active = synchronized(this) {
            pending ?: run {
                if (!force && now() < retryAt) last?.let { return it }
                task.also { pending = it }
            }
        }
        if (active !== task) return active.join()
        val result = runCatching { fetch().getOrThrow() }
        synchronized(this) {
            last = result
            retryAt = now() + if (result.isSuccess) 60_000 else 10_000
            pending = null
        }
        task.complete(result)
        return result
    }
}
