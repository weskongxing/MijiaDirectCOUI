package com.mijiadirect.coui.ui

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.app.ActivityManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mijiadirect.coui.MijiaDirectApp
import com.mijiadirect.coui.core.model.AppThemeConfig
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.backup.BackupManager
import com.mijiadirect.coui.ui.theme.MijiaDirectTheme

class MainActivity : ComponentActivity() {
    private var themeConfig by mutableStateOf(AppThemeConfig())

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val payload = BackupManager.exportFromStore(this)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            } ?: error(msg(R.string.ui_cannot_open_output_stream))
        }.fold(
            onSuccess = { Toast.makeText(this, msg(R.string.ui_sanitized_backup_exported), Toast.LENGTH_SHORT).show() },
            onFailure = { Toast.makeText(this, msg(R.string.ui_export_failed, it.message), Toast.LENGTH_LONG).show() },
        )
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val raw = contentResolver.openInputStream(uri)?.use { ins ->
                val buf = ins.readBytes()
                if (buf.size > BackupManager.MAX_IMPORT_BYTES) error(msg(R.string.ui_backup_exceeds_1_mb))
                buf.toString(Charsets.UTF_8)
            } ?: error(msg(R.string.ui_cannot_read_backup))
            BackupManager.importIntoStore(this, raw).getOrThrow()
        }.fold(
            onSuccess = { count ->
                themeConfig = MijiaStore.getThemeConfig(this)
                Toast.makeText(this, msg(R.string.ui_restored_settings_and_synced_tiles, count), Toast.LENGTH_LONG).show()
            },
            onFailure = { Toast.makeText(this, msg(R.string.ui_restore_failed, it.message), Toast.LENGTH_LONG).show() },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        themeConfig = MijiaStore.getThemeConfig(this)
        applyHideRecents()

        setContent {
            MijiaDirectTheme(themeConfig = themeConfig) {
                MainShell(
                    themeConfig = themeConfig,
                    onUpdateThemeConfig = { next ->
                        themeConfig = next
                        MijiaStore.saveThemeConfig(this, next)
                    },
                    onRequestExportBackup = {
                        exportBackupLauncher.launch(BackupManager.defaultBackupFileName())
                    },
                    onRequestImportBackup = {
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyHideRecents()
        MijiaDirectApp.refreshXposedStatus()
    }

    private fun applyHideRecents() {
        val hide = MijiaStore.isHideRecents(this)
        runCatching {
            val am = getSystemService(ActivityManager::class.java)
            am?.appTasks?.forEach { it.setExcludeFromRecents(hide) }
        }
    }
}
