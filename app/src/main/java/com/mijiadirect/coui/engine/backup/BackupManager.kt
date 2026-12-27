package com.mijiadirect.coui.engine.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mijiadirect.coui.BuildConfig
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.homeauto.HomeAutomationEngine
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.tile.TileSlotManager
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupManager {
    const val BACKUP_SCHEMA_V1 = "mijiadirect.backup.v1"
    const val MAX_IMPORT_BYTES = 1_048_576 // 1 MB

    private val BLACKLIST_SUBSTRINGS = listOf("token", "secret", "cert", "supporter", "donation", "ord_dev_seal")
    private val BLACKLIST_EXACT = setOf(
        MijiaStore.KEY_UID,
        MijiaStore.KEY_NICKNAME,
        MijiaStore.KEY_EXPIRES_AT,
        MijiaStore.KEY_DEVICE_ID,
        MijiaStore.KEY_LAN_DIR,
    )

    private val ALLOWED_STATIC_KEYS = setOf(
        MijiaStore.KEY_ENABLED,
        MijiaStore.KEY_HIDE_RECENTS,
        MijiaStore.KEY_QS_MODE,
        MijiaStore.KEY_CARD_STYLE,
        MijiaStore.KEY_QS_CARD_FROSTED,
        MijiaStore.KEY_SYSUI_PLUGIN_ENABLED,
        MijiaStore.KEY_BREENO_DIRECT,
        MijiaStore.KEY_UNLOCK_OFFICIAL,
        MijiaStore.KEY_LAN_MIOT_ENABLED,
        MijiaStore.KEY_FUSE_THRESHOLD,
        MijiaStore.KEY_FUSE_CLEAR_SYSUI,
        MijiaStore.KEY_INVERTED_POLARITY_JSON,
        MijiaStore.KEY_MULTIGANG_MODE,
        MijiaStore.KEY_FAVORITES_JSON,
        MijiaStore.KEY_SELECTED_HOMES_JSON,
        MijiaStore.KEY_HOME_AUTO_CONFIG,
        MijiaStore.KEY_CUSTOM_TILE_ICONS,
        MijiaStore.KEY_DEVICESPACE_HOME_ENABLED,
        MijiaStore.KEY_DEVICESPACE_QS_ENABLED,
        MijiaStore.KEY_DEVICESPACE_PREPEND,
        MijiaStore.KEY_DEVICESPACE_SHOW_ALL,
        MijiaStore.KEY_DEVICESPACE_ORDER,
        MijiaStore.KEY_QUICK_GRID_ORDER,
        MijiaStore.KEY_QUICK_PILL_ORDER,
        MijiaStore.KEY_TUNER_HIDDEN_SWITCHES,
        MijiaStore.KEY_SAFETY_LOCK_ENABLED,
        MijiaStore.KEY_SAFETY_LOCK_AUTO_KEYWORDS,
        MijiaStore.KEY_SAFETY_CUSTOM_KEYWORDS,
        MijiaStore.KEY_SAFETY_LOCK_DIDS,
        MijiaStore.KEY_SAFETY_LOCK_EXEMPT_DIDS,
        MijiaStore.KEY_THEME_COLOR_MODE,
        MijiaStore.KEY_THEME_DARK_STYLE,
        MijiaStore.KEY_THEME_MATERIAL_BLUR,
        MijiaStore.KEY_CLOUD_SERVER,
    )

    fun isKeyAllowedForBackup(key: String): Boolean {
        val lower = key.lowercase(Locale.ROOT)
        if (key in BLACKLIST_EXACT || BLACKLIST_SUBSTRINGS.any { lower.contains(it) }) return false
        if (key in ALLOWED_STATIC_KEYS) return true
        if (key.startsWith("mijia_tile_slot_")) {
            val n = key.removePrefix("mijia_tile_slot_").toIntOrNull()
            return n != null && n in 1..MijiaStore.TILE_SLOT_COUNT
        }
        if (key.startsWith("mijia_scene_tile_slot_")) {
            val n = key.removePrefix("mijia_scene_tile_slot_").toIntOrNull()
            return n != null && n in 1..MijiaStore.TILE_SLOT_COUNT
        }
        return false
    }

    fun exportToJsonString(allEntries: Map<String, *>, appVersion: String = BuildConfig.VERSION_NAME): String {
        val entriesObj = JSONObject()
        val sortedKeys = allEntries.keys.filter { isKeyAllowedForBackup(it) }.sorted()
        var count = 0
        for (k in sortedKeys) {
            val v = allEntries[k] ?: continue
            val item = JSONObject()
            when (v) {
                is Boolean -> item.put("t", "bool").put("v", v)
                is Int -> item.put("t", "int").put("v", v)
                is Long -> item.put("t", "long").put("v", v)
                is Float -> item.put("t", "float").put("v", v.toDouble())
                is String -> {
                    if (v.isEmpty()) continue
                    item.put("t", "str").put("v", v)
                }
                else -> continue
            }
            entriesObj.put(k, item)
            count++
        }
        val root = JSONObject()
            .put("schema", BACKUP_SCHEMA_V1)
            .put("appVersion", appVersion)
            .put("exportedAt", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .put("desensitized", true)
            .put("entryCount", count)
            .put("entries", entriesObj)
        return root.toString(2)
    }

    fun exportFromStore(context: Context): String =
        exportToJsonString(MijiaStore.prefs(context).all)

    data class ParsedBackup(val entries: Map<String, Any>)

    fun parseBackupJson(raw: String): Result<ParsedBackup> {
        val bytes = raw.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_IMPORT_BYTES) {
            return Result.failure(IllegalArgumentException("备份文件超过 1MB 上限"))
        }
        return runCatching {
            val root = JSONObject(raw)
            val schema = root.optString("schema")
            if (schema != BACKUP_SCHEMA_V1) {
                throw IllegalArgumentException("不支持的备份格式：$schema")
            }
            val entriesObj = root.optJSONObject("entries")
                ?: throw IllegalArgumentException("备份缺少 entries 字段")
            val out = LinkedHashMap<String, Any>()
            val it = entriesObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (!isKeyAllowedForBackup(k)) continue
                val item = entriesObj.optJSONObject(k) ?: continue
                val type = item.optString("t")
                when (type) {
                    "bool" -> out[k] = item.optBoolean("v")
                    "int" -> out[k] = item.optInt("v")
                    "long" -> out[k] = item.optLong("v")
                    "float" -> out[k] = item.optDouble("v").toFloat()
                    "str" -> out[k] = item.optString("v")
                }
            }
            ParsedBackup(out)
        }
    }

    fun importIntoStore(context: Context, raw: String): Result<Int> {
        val parsed = parseBackupJson(raw).getOrElse { return Result.failure(it) }
        val editor = MijiaStore.prefs(context).edit()
        // Clear all 96 tile slots first so stale slots don't linger
        for (i in 1..MijiaStore.TILE_SLOT_COUNT) {
            editor.remove(MijiaStore.deviceTileSlotKey(i))
            editor.remove(MijiaStore.sceneTileSlotKey(i))
        }
        for ((k, v) in parsed.entries) {
            when (v) {
                is Boolean -> editor.putBoolean(k, v)
                is Int -> editor.putInt(k, v)
                is Long -> editor.putLong(k, v)
                is Float -> editor.putFloat(k, v)
                is String -> editor.putString(k, v)
            }
        }
        editor.commit()

        // Reconcile 96 TileService components & notify hosts
        TileSlotManager.reconcileAllTileComponents(context)
        runCatching {
            context.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null)
            context.contentResolver.notifyChange(Uri.parse(ProviderContract.DEVICES_URI_STR), null)
        }
        HomeAutomationEngine.requestSysUiEvaluation(context, "backup_restored")
        listOf("com.android.systemui", "com.heytap.mydevices").forEach { pkg ->
            runCatching {
                context.sendBroadcast(
                    Intent(ProviderContract.ACTION_REFRESH_DEVICE_SPACE)
                        .setPackage(pkg)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                )
            }
        }
        return Result.success(parsed.entries.size)
    }

    fun defaultBackupFileName(): String =
        "MijiaDirect_config_backup_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.json"
}
