package com.mijiadirect.coui

import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.backup.BackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {

    @Test
    fun credentialBlacklistAndSlotWhitelist() {
        assertFalse(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_ACCESS_TOKEN))
        assertFalse(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_REFRESH_TOKEN))
        assertFalse(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_UID))
        assertFalse(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_LAN_DIR))
        assertFalse(BackupManager.isKeyAllowedForBackup("some_secret_key"))
        assertFalse(BackupManager.isKeyAllowedForBackup("mijia_tile_slot_0"))
        assertFalse(BackupManager.isKeyAllowedForBackup("mijia_tile_slot_49"))

        assertTrue(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_QS_MODE))
        assertTrue(BackupManager.isKeyAllowedForBackup(MijiaStore.KEY_THEME_COLOR_MODE))
        assertTrue(BackupManager.isKeyAllowedForBackup("mijia_tile_slot_1"))
        assertTrue(BackupManager.isKeyAllowedForBackup("mijia_tile_slot_48"))
        assertTrue(BackupManager.isKeyAllowedForBackup("mijia_scene_tile_slot_48"))
    }

    @Test
    fun exportAndImportRoundtripDesensitized() {
        val rawPrefs = mapOf(
            MijiaStore.KEY_ACCESS_TOKEN to "SECRET_TOKEN_SHOULD_NOT_EXPORT",
            MijiaStore.KEY_UID to "123456789",
            MijiaStore.KEY_QS_MODE to "sysui_card",
            MijiaStore.KEY_FUSE_THRESHOLD to 5,
            MijiaStore.KEY_THEME_MATERIAL_BLUR to true,
            "mijia_tile_slot_1" to "did_lamp_1",
        )
        val json = BackupManager.exportToJsonString(rawPrefs, appVersion = "1.0.0")
        assertFalse(json.contains("SECRET_TOKEN_SHOULD_NOT_EXPORT"))
        assertFalse(json.contains("123456789"))

        val parsed = BackupManager.parseBackupJson(json).getOrThrow()
        assertEquals("sysui_card", parsed.entries[MijiaStore.KEY_QS_MODE])
        assertEquals(5, parsed.entries[MijiaStore.KEY_FUSE_THRESHOLD])
        assertEquals(true, parsed.entries[MijiaStore.KEY_THEME_MATERIAL_BLUR])
        assertEquals("did_lamp_1", parsed.entries["mijia_tile_slot_1"])
        assertFalse(parsed.entries.containsKey(MijiaStore.KEY_ACCESS_TOKEN))
    }

    @Test
    fun rejectOversizedBackup() {
        val huge = "x".repeat(BackupManager.MAX_IMPORT_BYTES + 16)
        assertTrue(BackupManager.parseBackupJson(huge).isFailure)
    }
}
