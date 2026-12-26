package com.mijiadirect.coui.core.store

import com.mijiadirect.coui.core.model.baseDeviceId
import android.content.Context
import android.content.SharedPreferences
import com.mijiadirect.coui.core.model.AppColorMode
import com.mijiadirect.coui.core.model.AppDarkStyle
import com.mijiadirect.coui.core.model.AppThemeConfig
import com.mijiadirect.coui.core.model.AutomationRule
import com.mijiadirect.coui.core.model.FuseStatus
import com.mijiadirect.coui.core.model.HistoryPoint
import com.mijiadirect.coui.core.model.HomeAutoConfig
import com.mijiadirect.coui.core.model.HomeAutoRuntime
import com.mijiadirect.coui.core.model.LanDeviceEntry
import com.mijiadirect.coui.core.model.ManualScene
import com.mijiadirect.coui.core.model.MijiaAuthState
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.model.MijiaHome
import com.mijiadirect.coui.core.model.SensorHistorySeries
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

object MijiaStore {
    const val PREFS_NAME = "mijia_direct_store"

    // Auth keys (excluded from backup)
    const val KEY_ACCESS_TOKEN = "mijia_access_token"
    const val KEY_REFRESH_TOKEN = "mijia_refresh_token"
    const val KEY_EXPIRES_AT = "mijia_expires_at"
    const val KEY_UID = "mijia_uid"
    const val KEY_NICKNAME = "mijia_nickname"
    const val KEY_CLOUD_SERVER = "mijia_cloud_server"
    const val KEY_LAST_ERROR = "mijia_last_error"
    const val KEY_DEVICE_ID = "mijia_device_id"

    // Cached cloud data
    const val KEY_HOMES_JSON = "mijia_homes_json"
    const val KEY_DEVICES_JSON = "mijia_devices_json"
    const val KEY_POWER_STATES = "mijia_known_power_states"
    const val KEY_LAN_DIR = "mijia_lan_device_dir_v1"
    const val KEY_MANUAL_SCENES_JSON = "mijia_manual_scenes_json"
    const val KEY_MANUAL_SCENES_TS = "mijia_manual_scenes_ts"
    const val KEY_AUTO_SCENES_JSON = "mijia_auto_scenes_json"
    const val KEY_AUTO_SCENES_TS = "mijia_auto_scenes_ts"
    const val KEY_SENSOR_SUMMARY_CACHE = "mijia_sensor_summary_cache_v2"
    const val KEY_SENSOR_HISTORY_PREFIX = "mijia_sensor_history_v1_"
    const val KEY_MODEL_ICON_MAP = "mijia_model_icon_map_v1"
    const val KEY_PRESENCE_TRACKER = "mijia_presence_tracker_v1"
    const val KEY_COUNTDOWN_DEADLINES = "mijia_countdown_deadlines_json"
    const val KEY_HOME_PROMPTED_UID = "mijia_home_prompted_uid"
    const val KEY_FORCE_HOME_PROMPT = "mijia_force_home_prompt"

    // Core settings & UI
    const val KEY_ENABLED = "mijia_enabled"
    const val KEY_HIDE_RECENTS = "mijia_hide_recents"
    const val KEY_QS_MODE = "mijia_qs_mode" // "overlay_only" | "sysui_card"
    const val KEY_SYSUI_PLUGIN_ENABLED = "mijia_sysui_plugin_enabled"
    const val KEY_CARD_STYLE = "mijia_card_style" // "horizontal" | "grid"
    const val KEY_QS_CARD_FROSTED = "mijia_qs_card_frosted"
    const val KEY_BREENO_DIRECT = "mijia_breeno_direct"
    const val KEY_UNLOCK_OFFICIAL = "mijia_unlock_official"
    const val KEY_LAN_MIOT_ENABLED = "mijia_lan_miot_enabled"
    const val KEY_MULTIGANG_MODE = "mijia_multigang_display_mode" // 0=split, 1=merged, 2=both
    const val KEY_FAVORITES_JSON = "mijia_favorites_json"
    const val KEY_SELECTED_HOMES_JSON = "mijia_selected_home_ids_json"
    const val KEY_INVERTED_POLARITY_JSON = "mijia_inverted_polarity_dids_json"
    const val KEY_QUICK_GRID_ORDER = "mijia_quick_grid_order_json"
    const val KEY_QUICK_PILL_ORDER = "mijia_quick_pill_order_json"
    const val KEY_QUICK_HIDDEN_DIDS = "mijia_quick_hidden_dids_json"
    const val KEY_TUNER_HIDDEN_SWITCHES = "mijia_tuner_hidden_switches_json"
    const val KEY_DEVICESPACE_HOME_ENABLED = "mijia_devicespace_home_enabled"
    const val KEY_DEVICESPACE_QS_ENABLED = "mijia_devicespace_qs_enabled"
    const val KEY_DEVICESPACE_PREPEND = "mijia_devicespace_prepend"
    const val KEY_DEVICESPACE_SHOW_ALL = "mijia_devicespace_show_all"
    const val KEY_DEVICESPACE_ORDER = "mijia_devicespace_order_json"
    const val KEY_CUSTOM_TILE_ICONS = "mijia_custom_tile_icons_json"

    // Home Auto
    const val KEY_HOME_AUTO_CONFIG = "mijia_home_auto_config_v1"
    const val KEY_HOME_AUTO_RUNTIME = "mijia_home_auto_runtime_v1"

    // Safety Lock
    const val KEY_SAFETY_LOCK_ENABLED = "mijia_safety_lock_enabled"
    const val KEY_SAFETY_LOCK_AUTO_KEYWORDS = "mijia_safety_lock_auto_keywords"
    const val KEY_SAFETY_LOCK_DIDS = "mijia_safety_lock_dids_json"
    const val KEY_SAFETY_LOCK_EXEMPT_DIDS = "mijia_safety_lock_exempt_dids_json"

    // Fuse
    const val KEY_FUSE_THRESHOLD = "mijia_fuse_threshold"
    const val KEY_FUSE_CLEAR_SYSUI = "mijia_fuse_clear_sysui_data"
    const val KEY_FUSE_TIMESTAMPS = "mijia_fuse_timestamps"
    const val KEY_FUSE_TRIPPED = "mijia_fuse_tripped"
    const val KEY_FUSE_LAST_TRIPPED = "mijia_fuse_last_tripped_at"
    const val KEY_FUSE_CLEARED_WINDOW_ID = "mijia_fuse_cleared_window_id"

    // Theme (COUI 17)
    const val KEY_THEME_COLOR_MODE = "mijia_coui_color_mode"
    const val KEY_THEME_DARK_STYLE = "mijia_coui_dark_style"
    const val KEY_THEME_MATERIAL_BLUR = "mijia_coui_material_blur"

    // Tile Slots
    const val TILE_SLOT_COUNT = 48
    fun deviceTileSlotKey(slot: Int) = "mijia_tile_slot_$slot"
    fun sceneTileSlotKey(slot: Int) = "mijia_scene_tile_slot_$slot"
    fun deviceTileInQsKey(slot: Int) = "mijia_tile_in_qs_dev_$slot"
    fun sceneTileInQsKey(slot: Int) = "mijia_tile_in_qs_scn_$slot"
    fun cameraQualityKey(did: String) = "cam_quality_v3_$did"

    const val MULTIGANG_SPLIT_ONLY = 0
    const val MULTIGANG_MERGED_ONLY = 1
    const val MULTIGANG_SHOW_BOTH = 2

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    // In-memory fast caches & optimistic anti-flicker locks
    private val optimisticPowerState = ConcurrentHashMap<String, Boolean>()
    private val optimisticPowerUntilMs = ConcurrentHashMap<String, Long>()
    private val curtainOpenPctCache = ConcurrentHashMap<String, Int>()
    private val cachedPropsByDid = ConcurrentHashMap<String, MutableMap<String, Any>>()
    private val cachedPropsTimeMs = ConcurrentHashMap<String, Long>()
    private val propUpdateTsMap = ConcurrentHashMap<String, Long>()
    private val fuseLock = Any()

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Auth ---
    fun getAuthState(context: Context): MijiaAuthState {
        val p = prefs(context)
        return MijiaAuthState(
            accessToken = p.getString(KEY_ACCESS_TOKEN, "").orEmpty(),
            refreshToken = p.getString(KEY_REFRESH_TOKEN, "").orEmpty(),
            expiresAtMillis = p.getLong(KEY_EXPIRES_AT, 0L),
            uid = p.getString(KEY_UID, "").orEmpty(),
            nickname = p.getString(KEY_NICKNAME, "").orEmpty(),
            cloudServer = p.getString(KEY_CLOUD_SERVER, "cn").orEmpty().ifBlank { "cn" },
            lastError = p.getString(KEY_LAST_ERROR, "").orEmpty(),
        )
    }

    @Synchronized
    fun saveAuthState(context: Context, state: MijiaAuthState) {
        prefs(context).edit()
            .putString(KEY_ACCESS_TOKEN, state.accessToken)
            .putString(KEY_REFRESH_TOKEN, state.refreshToken)
            .putLong(KEY_EXPIRES_AT, state.expiresAtMillis)
            .putString(KEY_UID, state.uid)
            .putString(KEY_NICKNAME, state.nickname)
            .putString(KEY_CLOUD_SERVER, state.cloudServer.ifBlank { "cn" })
            .putString(KEY_LAST_ERROR, state.lastError)
            .apply()
    }

    @Synchronized
    fun clearAuth(context: Context, lastError: String = "") {
        // Remove account-derived data and LAN credentials, retaining user preferences and rules.
        optimisticPowerState.clear()
        optimisticPowerUntilMs.clear()
        curtainOpenPctCache.clear()
        cachedPropsByDid.clear()
        cachedPropsTimeMs.clear()
        propUpdateTsMap.clear()
        prefs(context).edit()
            .remove(KEY_HOMES_JSON)
            .remove(KEY_DEVICES_JSON)
            .remove(KEY_LAN_DIR)
            .remove(KEY_MANUAL_SCENES_JSON)
            .remove(KEY_AUTO_SCENES_JSON)
            .remove(KEY_MANUAL_SCENES_TS)
            .remove(KEY_AUTO_SCENES_TS)
            .remove(KEY_POWER_STATES)
            .remove(KEY_SENSOR_SUMMARY_CACHE)
            .remove(KEY_COUNTDOWN_DEADLINES)
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_UID)
            .remove(KEY_NICKNAME)
            .apply {
                prefs(context).all.keys.filter { it.startsWith(KEY_SENSOR_HISTORY_PREFIX) }.forEach { remove(it) }
            }
            .putString(KEY_LAST_ERROR, lastError)
            .apply()
    }

    @Synchronized
    fun setCloudServer(context: Context, region: String) {
        prefs(context).edit().putString(KEY_CLOUD_SERVER, region.lowercase().ifBlank { "cn" }).apply()
    }

    fun setLastError(context: Context, err: String) {
        prefs(context).edit().putString(KEY_LAST_ERROR, err).apply()
    }

    // --- Homes & Devices ---
    fun getHomes(context: Context): List<MijiaHome> {
        val raw = prefs(context).getString(KEY_HOMES_JSON, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<MijiaHome>>(raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun publishInventory(context: Context, session: MijiaAuthState, owner: String,
                         homes: List<MijiaHome>, devices: List<MijiaDevice>, lan: Map<String, LanDeviceEntry>) {
        val current = getAuthState(context)
        check(current.isAuthorized && current.cloudServer == session.cloudServer &&
            (if (session.uid.isBlank()) current.refreshToken == session.refreshToken else session.uid == current.uid) &&
            (owner.isBlank() || current.uid.isBlank() || owner == current.uid)) { "登录状态已变更，已取消同步" }
        prefs(context).edit()
            .putString(KEY_HOMES_JSON, json.encodeToString(homes))
            .putString(KEY_DEVICES_JSON, json.encodeToString(devices))
            .putString(KEY_LAN_DIR, json.encodeToString(lan))
            .apply { if (owner.isNotBlank() && current.uid.isBlank()) putString(KEY_UID, owner) }
            .apply()
    }

    fun getAllRawDevices(context: Context): List<MijiaDevice> {
        val raw = prefs(context).getString(KEY_DEVICES_JSON, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<MijiaDevice>>(raw) }.getOrDefault(emptyList())
    }

    fun getSelectedHomeIds(context: Context): Set<String> =
        readStringSet(context, KEY_SELECTED_HOMES_JSON)

    fun setSelectedHomeIds(context: Context, ids: Collection<String>) {
        writeStringSet(context, KEY_SELECTED_HOMES_JSON, ids)
    }

    fun getMultiGangMode(context: Context): Int =
        prefs(context).getInt(KEY_MULTIGANG_MODE, MULTIGANG_SPLIT_ONLY).coerceIn(0, 2)

    fun setMultiGangMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_MULTIGANG_MODE, mode.coerceIn(0, 2)).apply()
    }

    /**
     * Returns devices filtered by selected homes and multi-gang display mode.
     */
    fun getVisibleDevices(context: Context): List<MijiaDevice> {
        val raw = getAllRawDevices(context)
        if (raw.isEmpty()) return emptyList()
        val selectedHomes = getSelectedHomeIds(context)
        val homeFiltered = if (selectedHomes.isEmpty()) {
            raw
        } else {
            raw.filter { it.homeId.isBlank() || it.homeId in selectedHomes }
        }
        val mode = getMultiGangMode(context)
        val parentBaseDidsWithSubs = homeFiltered.asSequence()
            .filter { it.isSubSwitch }
            .map { it.baseDid }
            .toHashSet()
        return when (mode) {
            MULTIGANG_SPLIT_ONLY -> homeFiltered.filter { it.isSubSwitch || it.did !in parentBaseDidsWithSubs }
            MULTIGANG_MERGED_ONLY -> homeFiltered.filter { !it.isSubSwitch }
            else -> homeFiltered
        }
    }

    fun findDevice(context: Context, did: String): MijiaDevice? {
        val all = getAllRawDevices(context)
        return all.firstOrNull { it.did == did }

    }

    // --- Power States & Anti-Flicker ---
    fun getKnownPowerStates(context: Context): MutableMap<String, Boolean> {
        val out = LinkedHashMap<String, Boolean>()
        val raw = prefs(context).getString(KEY_POWER_STATES, null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(raw)
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    out[k] = obj.optBoolean(k)
                }
            }
        }
        val now = System.currentTimeMillis()
        for ((did, until) in optimisticPowerUntilMs) {
            if (now <= until) {
                optimisticPowerState[did]?.let { out[did] = it }
            }
        }
        return out
    }

    fun getDevicePowerState(context: Context, did: String): Boolean? {
        val now = System.currentTimeMillis()
        val until = optimisticPowerUntilMs[did] ?: 0L
        if (now <= until) {
            optimisticPowerState[did]?.let { return it }
        }
        return getKnownPowerStates(context)[did]
    }

    @Synchronized
    fun setDevicePowerState(
        context: Context,
        did: String,
        on: Boolean,
        optimisticLockMs: Long = 3500L,
    ) {
        if (optimisticLockMs > 0L) {
            optimisticPowerState[did] = on
            optimisticPowerUntilMs[did] = System.currentTimeMillis() + optimisticLockMs
        }
        val map = getKnownPowerStates(context)
        map[did] = on
        // If sub-switch toggled, aggregate parent switch state as OR of sub-switches
        val base = baseDeviceId(did)
        if (base != did) {
            val subs = getAllRawDevices(context).filter { it.isSubSwitch && it.baseDid == base }
            if (subs.isNotEmpty()) {
                map[base] = subs.any { map[it.did] == true }
            }
        }
        savePowerStatesMap(context, map)
    }

    @Synchronized
    fun mergeSyncedPowerStates(context: Context, synced: Map<String, Boolean>) {
        val now = System.currentTimeMillis()
        val map = getKnownPowerStates(context)
        for ((did, value) in synced) {
            val until = optimisticPowerUntilMs[did] ?: 0L
            if (now > until) {
                map[did] = value
            }
        }
        val parents = synced.keys.map { baseDeviceId(it) }.toSet()
        getAllRawDevices(context).filter { it.isSubSwitch && it.baseDid in parents }
            .groupBy { it.baseDid }.forEach { (base, channels) ->
                if (channels.any { map[it.did] == true }) map[base] = true
                else if (channels.all { map[it.did] == false }) map[base] = false
            }
        savePowerStatesMap(context, map)
    }

    private fun savePowerStatesMap(context: Context, map: Map<String, Boolean>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs(context).edit().putString(KEY_POWER_STATES, obj.toString()).apply()
    }

    fun setCurtainOpenPct(did: String, pct: Int) {
        if (curtainOpenPctCache.size > 128) curtainOpenPctCache.clear()
        curtainOpenPctCache[did] = pct.coerceIn(0, 100)
    }

    fun getCurtainOpenPct(did: String): Int = curtainOpenPctCache[did] ?: -1

    // --- Property Caches ---
    fun putCachedDeviceProps(did: String, props: Map<String, Any>) {
        val existing = cachedPropsByDid.getOrPut(did) { ConcurrentHashMap() }
        existing.putAll(props)
        cachedPropsTimeMs[did] = System.currentTimeMillis()
    }

    fun putCachedDeviceProp(did: String, siid: Int, piid: Int, value: Any) {
        val existing = cachedPropsByDid.getOrPut(did) { ConcurrentHashMap() }
        existing["$siid.$piid"] = value
        cachedPropsTimeMs[did] = System.currentTimeMillis()
    }

    fun getCachedDeviceProps(did: String): Map<String, Any> =
        cachedPropsByDid[did]?.toMap().orEmpty()

    fun getCachedDevicePropsAgeMs(did: String): Long {
        val ts = cachedPropsTimeMs[did] ?: return Long.MAX_VALUE
        return (System.currentTimeMillis() - ts).coerceAtLeast(0L)
    }

    fun putPropUpdateTimestamp(did: String, siid: Int, piid: Int, tsSec: Long) {
        if (tsSec > 0L) propUpdateTsMap["$did.$siid.$piid"] = tsSec
    }

    fun getPropUpdateTimestamp(did: String, siid: Int, piid: Int): Long =
        propUpdateTsMap["$did.$siid.$piid"] ?: 0L

    // --- Sensor Summaries ---
    fun getSensorSummaries(context: Context): MutableMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val raw = prefs(context).getString(KEY_SENSOR_SUMMARY_CACHE, null) ?: return out
        runCatching {
            val obj = JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k)
                if (v.isNotBlank()) out[k] = v
            }
        }
        return out
    }

    fun saveSensorSummaries(context: Context, map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) if (v.isNotBlank()) obj.put(k, v)
        prefs(context).edit().putString(KEY_SENSOR_SUMMARY_CACHE, obj.toString()).apply()
    }

    // --- LAN Directory ---
    fun getLanDirectory(context: Context): Map<String, LanDeviceEntry> {
        val raw = prefs(context).getString(KEY_LAN_DIR, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, LanDeviceEntry>>(raw) }.getOrDefault(emptyMap())
    }

    fun isLanMiotEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LAN_MIOT_ENABLED, true)

    fun setLanMiotEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LAN_MIOT_ENABLED, enabled).apply()
    }

    // --- Scenes & Automations ---
    fun getManualScenes(context: Context): List<ManualScene> {
        val raw = prefs(context).getString(KEY_MANUAL_SCENES_JSON, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ManualScene>>(raw) }.getOrDefault(emptyList())
    }

    fun saveManualScenes(context: Context, scenes: List<ManualScene>) {
        prefs(context).edit()
            .putString(KEY_MANUAL_SCENES_JSON, json.encodeToString(scenes))
            .putLong(KEY_MANUAL_SCENES_TS, System.currentTimeMillis())
            .apply()
    }

    fun getManualScenesTs(context: Context): Long = prefs(context).getLong(KEY_MANUAL_SCENES_TS, 0L)

    fun getAutomationRules(context: Context): List<AutomationRule> {
        val raw = prefs(context).getString(KEY_AUTO_SCENES_JSON, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<AutomationRule>>(raw) }.getOrDefault(emptyList())
    }

    fun saveAutomationRules(context: Context, rules: List<AutomationRule>) {
        prefs(context).edit()
            .putString(KEY_AUTO_SCENES_JSON, json.encodeToString(rules))
            .putLong(KEY_AUTO_SCENES_TS, System.currentTimeMillis())
            .apply()
    }

    // --- Favorites, Ordering, Polarity, Hidden ---
    fun getFavoriteDids(context: Context): List<String> = readStringList(context, KEY_FAVORITES_JSON)

    fun setFavoriteDids(context: Context, dids: List<String>) {
        writeStringList(context, KEY_FAVORITES_JSON, dids.distinct())
    }

    fun toggleFavoriteDid(context: Context, did: String): Boolean {
        val list = getFavoriteDids(context).toMutableList()
        val added = if (did in list) {
            list.remove(did)
            false
        } else {
            list.add(did)
            true
        }
        setFavoriteDids(context, list)
        return added
    }

    fun getInvertedPolarityDids(context: Context): Set<String> =
        readStringSet(context, KEY_INVERTED_POLARITY_JSON)

    fun isPolarityInverted(context: Context, did: String): Boolean =
        did in getInvertedPolarityDids(context)

    fun togglePolarityInverted(context: Context, did: String): Boolean {
        val set = getInvertedPolarityDids(context).toMutableSet()
        val nowInverted = if (did in set) {
            set.remove(did)
            false
        } else {
            set.add(did)
            true
        }
        writeStringSet(context, KEY_INVERTED_POLARITY_JSON, set)
        getDevicePowerState(context, did)?.let { setDevicePowerState(context, did, !it) }
        return nowInverted
    }

    fun getQuickGridOrder(context: Context): List<String> = readStringList(context, KEY_QUICK_GRID_ORDER)
    fun setQuickGridOrder(context: Context, order: List<String>) = writeStringList(context, KEY_QUICK_GRID_ORDER, order.distinct())

    fun getQuickPillOrder(context: Context): List<String> = readStringList(context, KEY_QUICK_PILL_ORDER)
    fun setQuickPillOrder(context: Context, order: List<String>) = writeStringList(context, KEY_QUICK_PILL_ORDER, order.distinct())

    fun getHiddenQuickGridDids(context: Context): Set<String> = readStringSet(context, KEY_QUICK_HIDDEN_DIDS)
    fun setHiddenQuickGridDids(context: Context, dids: Collection<String>) = writeStringSet(context, KEY_QUICK_HIDDEN_DIDS, dids)

    fun getHiddenTunerSwitches(context: Context, did: String): Map<String, String> {
        val raw = prefs(context).getString(KEY_TUNER_HIDDEN_SWITCHES, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val sub = root.optJSONObject(did) ?: return emptyMap()
            buildMap {
                val it = sub.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    put(k, sub.optString(k, k))
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun updateHiddenTunerSwitch(
        context: Context,
        did: String,
        op: String,
        switchKey: String = "",
        label: String = "",
    ): Map<String, String> {
        val root = runCatching { JSONObject(prefs(context).getString(KEY_TUNER_HIDDEN_SWITCHES, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val sub = root.optJSONObject(did) ?: JSONObject()
        when (op) {
            "hide" -> if (switchKey.isNotBlank()) sub.put(switchKey, label.ifBlank { switchKey })
            "restore" -> if (switchKey.isNotBlank()) sub.remove(switchKey)
            "clear" -> {
                root.remove(did)
                prefs(context).edit().putString(KEY_TUNER_HIDDEN_SWITCHES, root.toString()).apply()
                return emptyMap()
            }
        }
        if (sub.length() == 0) root.remove(did) else root.put(did, sub)
        prefs(context).edit().putString(KEY_TUNER_HIDDEN_SWITCHES, root.toString()).apply()
        return getHiddenTunerSwitches(context, did)
    }

    // --- SystemUI / DeviceSpace / Breeno / Stealth ---
    fun isMasterEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)
    fun setMasterEnabled(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_ENABLED, v).apply()

    fun isHideRecents(context: Context): Boolean = prefs(context).getBoolean(KEY_HIDE_RECENTS, false)
    fun setHideRecents(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_HIDE_RECENTS, v).apply()

    fun getQsMode(context: Context): String = prefs(context).getString(KEY_QS_MODE, "overlay_only").orEmpty().ifBlank { "overlay_only" }
    fun setQsMode(context: Context, mode: String) {
        prefs(context).edit()
            .putString(KEY_QS_MODE, mode)
            .putBoolean(KEY_SYSUI_PLUGIN_ENABLED, mode == "sysui_card")
            .apply()
    }

    fun isSysUiPluginEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SYSUI_PLUGIN_ENABLED, getQsMode(context) == "sysui_card")
    fun getCardStyle(context: Context): String = prefs(context).getString(KEY_CARD_STYLE, "horizontal").orEmpty().ifBlank { "horizontal" }
    fun setCardStyle(context: Context, style: String) = prefs(context).edit().putString(KEY_CARD_STYLE, style).apply()

    fun isQsCardFrosted(context: Context): Boolean = prefs(context).getBoolean(KEY_QS_CARD_FROSTED, true)
    fun setQsCardFrosted(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_QS_CARD_FROSTED, v).apply()

    fun isBreenoDirectEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_BREENO_DIRECT, true)
    fun setBreenoDirectEnabled(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_BREENO_DIRECT, v).apply()

    fun isUnlockOfficialMijia(context: Context): Boolean = prefs(context).getBoolean(KEY_UNLOCK_OFFICIAL, false)
    fun setUnlockOfficialMijia(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_UNLOCK_OFFICIAL, v).apply()

    fun isDeviceSpaceHomeEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_DEVICESPACE_HOME_ENABLED, true)
    fun setDeviceSpaceHomeEnabled(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_DEVICESPACE_HOME_ENABLED, v).apply()

    fun isDeviceSpaceQsEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_DEVICESPACE_QS_ENABLED, true)
    fun setDeviceSpaceQsEnabled(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_DEVICESPACE_QS_ENABLED, v).apply()

    fun isDeviceSpacePrepend(context: Context): Boolean = prefs(context).getBoolean(KEY_DEVICESPACE_PREPEND, true)
    fun setDeviceSpacePrepend(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_DEVICESPACE_PREPEND, v).apply()

    fun isDeviceSpaceShowAll(context: Context): Boolean = prefs(context).getBoolean(KEY_DEVICESPACE_SHOW_ALL, true)
    fun setDeviceSpaceShowAll(context: Context, v: Boolean) = prefs(context).edit().putBoolean(KEY_DEVICESPACE_SHOW_ALL, v).apply()

    fun getDeviceSpaceOrder(context: Context): List<String> = readStringList(context, KEY_DEVICESPACE_ORDER)
    fun setDeviceSpaceOrder(context: Context, order: List<String>) = writeStringList(context, KEY_DEVICESPACE_ORDER, order.distinct())

    // --- Custom Tile Icons ---
    fun getCustomTileIcons(context: Context): Map<String, String> {
        val raw = prefs(context).getString(KEY_CUSTOM_TILE_ICONS, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setCustomTileIcon(context: Context, key: String, category: String?) {
        val map = getCustomTileIcons(context).toMutableMap()
        if (category.isNullOrBlank() || category == "AUTO") map.remove(key) else map[key] = category
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs(context).edit().putString(KEY_CUSTOM_TILE_ICONS, obj.toString()).apply()
    }

    // --- Home Auto ---
    fun getHomeAutoConfig(context: Context): HomeAutoConfig {
        val raw = prefs(context).getString(KEY_HOME_AUTO_CONFIG, null) ?: return HomeAutoConfig()
        return runCatching { json.decodeFromString<HomeAutoConfig>(raw) }.getOrDefault(HomeAutoConfig())
    }

    fun saveHomeAutoConfig(context: Context, cfg: HomeAutoConfig) {
        prefs(context).edit().putString(KEY_HOME_AUTO_CONFIG, json.encodeToString(cfg)).apply()
    }

    fun getHomeAutoRuntime(context: Context): HomeAutoRuntime {
        val raw = prefs(context).getString(KEY_HOME_AUTO_RUNTIME, null) ?: return HomeAutoRuntime()
        return runCatching { json.decodeFromString<HomeAutoRuntime>(raw) }.getOrDefault(HomeAutoRuntime())
    }

    fun saveHomeAutoRuntime(context: Context, rt: HomeAutoRuntime) {
        prefs(context).edit().putString(KEY_HOME_AUTO_RUNTIME, json.encodeToString(rt)).apply()
    }

    // --- SystemUI 60s Sliding-Window Fuse ---
    fun getFuseStatus(context: Context): FuseStatus {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val timestamps = parseTimestamps(p.getString(KEY_FUSE_TIMESTAMPS, null))
            .filter { now - it <= 60_000L }
        return FuseStatus(
            tripped = p.getBoolean(KEY_FUSE_TRIPPED, false),
            crashCount = (timestamps.size - 1).coerceAtLeast(0),
            threshold = p.getInt(KEY_FUSE_THRESHOLD, 3).coerceIn(2, 10),
            lastTrippedAt = p.getLong(KEY_FUSE_LAST_TRIPPED, 0L),
            clearSysUiData = p.getBoolean(KEY_FUSE_CLEAR_SYSUI, false),
        )
    }

    fun setFuseThreshold(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_FUSE_THRESHOLD, value.coerceIn(2, 10)).apply()
    }

    fun setFuseClearSysUiData(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FUSE_CLEAR_SYSUI, enabled).apply()
    }

    fun resetFuse(context: Context) {
        synchronized(fuseLock) {
            prefs(context).edit()
                .remove(KEY_FUSE_TIMESTAMPS)
                .putBoolean(KEY_FUSE_TRIPPED, false)
                .putLong(KEY_FUSE_LAST_TRIPPED, 0L)
                .remove(KEY_FUSE_CLEARED_WINDOW_ID)
                .commit()
        }
    }

    data class FuseCheckOutcome(
        val tripped: Boolean,
        val shouldClearData: Boolean,
        val reloadCountInWindow: Int,
        val threshold: Int,
    )

    fun recordSystemUiStartAndCheckFuse(context: Context, nowMs: Long = System.currentTimeMillis()): FuseCheckOutcome {
        synchronized(fuseLock) {
            val p = prefs(context)
            val threshold = p.getInt(KEY_FUSE_THRESHOLD, 3).coerceIn(2, 10)
            val clearSysUi = p.getBoolean(KEY_FUSE_CLEAR_SYSUI, false)
            val prevTripped = p.getBoolean(KEY_FUSE_TRIPPED, false)
            val recent = parseTimestamps(p.getString(KEY_FUSE_TIMESTAMPS, null))
                .filter { nowMs - it in 0L..60_000L }
                .toMutableList()
            recent.add(nowMs)
            val reloadCount = (recent.size - 1).coerceAtLeast(0)
            val tripped = prevTripped || reloadCount >= threshold
            val windowId = recent.firstOrNull() ?: nowMs
            val lastClearedWindow = p.getLong(KEY_FUSE_CLEARED_WINDOW_ID, -1L)
            val shouldClear = tripped && clearSysUi && lastClearedWindow != windowId

            val editor = p.edit()
                .putString(KEY_FUSE_TIMESTAMPS, recent.joinToString(","))
            if (tripped) {
                editor.putBoolean(KEY_FUSE_TRIPPED, true)
                if (!prevTripped) editor.putLong(KEY_FUSE_LAST_TRIPPED, nowMs)
            }
            if (shouldClear) {
                editor.putLong(KEY_FUSE_CLEARED_WINDOW_ID, windowId)
            }
            editor.commit()
            return FuseCheckOutcome(tripped, shouldClear, reloadCount, threshold)
        }
    }

    private fun parseTimestamps(raw: String?): List<Long> =
        raw.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }

    // --- Theme ---
    fun getThemeConfig(context: Context): AppThemeConfig {
        val p = prefs(context)
        return AppThemeConfig(
            colorMode = AppColorMode.fromPref(p.getString(KEY_THEME_COLOR_MODE, null)),
            darkStyle = AppDarkStyle.fromPref(p.getString(KEY_THEME_DARK_STYLE, null)),
            materialBlurEnabled = p.getBoolean(KEY_THEME_MATERIAL_BLUR, true),
        )
    }

    fun saveThemeConfig(context: Context, config: AppThemeConfig) {
        prefs(context).edit()
            .putString(KEY_THEME_COLOR_MODE, config.colorMode.prefValue)
            .putString(KEY_THEME_DARK_STYLE, config.darkStyle.prefValue)
            .putBoolean(KEY_THEME_MATERIAL_BLUR, config.materialBlurEnabled)
            .apply()
    }

    // --- Countdowns ---
    fun getCountdownDeadlines(context: Context): MutableMap<String, Long> {
        val out = LinkedHashMap<String, Long>()
        val raw = prefs(context).getString(KEY_COUNTDOWN_DEADLINES, null) ?: return out
        runCatching {
            val obj = JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optLong(k, 0L)
                if (v > 0L) out[k] = v
            }
        }
        return out
    }

    fun saveCountdownDeadlines(context: Context, map: Map<String, Long>) {
        val obj = JSONObject()
        for ((k, v) in map) if (v > 0L) obj.put(k, v)
        prefs(context).edit().putString(KEY_COUNTDOWN_DEADLINES, obj.toString()).apply()
    }

    // --- Camera Quality ---
    fun getCameraQuality(context: Context, did: String): Int =
        prefs(context).getInt(cameraQualityKey(did), 0)

    fun setCameraQuality(context: Context, did: String, quality: Int) {
        prefs(context).edit().putInt(cameraQualityKey(did), quality).apply()
    }

    // --- Sensor 24h History Cache ---
    fun getSensorHistorySeries(context: Context, did: String): List<SensorHistorySeries> {
        val raw = prefs(context).getString(KEY_SENSOR_HISTORY_PREFIX + did, null) ?: return emptyList()
        return runCatching {
            val cutoff = (System.currentTimeMillis() / 1000L) - 86_400L - 1800L
            json.decodeFromString<List<SensorHistorySeries>>(raw).map { s ->
                s.copy(points = s.points.filter { it.timeSec >= cutoff }.sortedBy { it.timeSec })
            }.filter { it.points.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    fun saveSensorHistorySeries(context: Context, did: String, series: List<SensorHistorySeries>) {
        val cutoff = (System.currentTimeMillis() / 1000L) - 86_400L - 1800L
        val pruned = series.map { s ->
            s.copy(points = s.points.filter { it.timeSec >= cutoff }.sortedBy { it.timeSec }.takeLast(290))
        }.filter { it.points.isNotEmpty() }
        prefs(context).edit()
            .putString(KEY_SENSOR_HISTORY_PREFIX + did, json.encodeToString(pruned))
            .apply()
    }

    @Synchronized
    fun recordSensorHistorySample(
        context: Context,
        did: String,
        key: String,
        label: String,
        unit: String,
        timeSec: Long,
        value: Double,
    ) {
        val cur = getSensorHistorySeries(context, did).toMutableList()
        val idx = cur.indexOfFirst { it.key == key }
        if (idx >= 0) {
            val existing = cur[idx]
            val pts = existing.points.toMutableList()
            val last = pts.lastOrNull()
            if (last != null && timeSec / 300L == last.timeSec / 300L) {
                pts[pts.lastIndex] = HistoryPoint(timeSec, value)
            } else {
                pts.add(HistoryPoint(timeSec, value))
            }
            cur[idx] = existing.copy(points = pts.sortedBy { it.timeSec }.takeLast(290))
        } else {
            cur.add(SensorHistorySeries(key = key, label = label, unit = unit, points = listOf(HistoryPoint(timeSec, value))))
        }
        saveSensorHistorySeries(context, did, cur)
    }

    // --- Helpers ---
    fun readStringList(context: Context, key: String): List<String> {
        val raw = prefs(context).getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun writeStringList(context: Context, key: String, list: List<String>) {
        val arr = JSONArray()
        list.forEach { if (it.isNotBlank()) arr.put(it) }
        prefs(context).edit().putString(key, arr.toString()).apply()
    }

    fun readStringSet(context: Context, key: String): Set<String> = readStringList(context, key).toSet()

    fun writeStringSet(context: Context, key: String, set: Collection<String>) =
        writeStringList(context, key, set.distinct())
}
