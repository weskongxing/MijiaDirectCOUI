package com.mijiadirect.coui.ui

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
            } ?: error("无法打开输出文件流")
        }.fold(
            onSuccess = { Toast.makeText(this, "脱敏配置备份已导出", Toast.LENGTH_SHORT).show() },
            onFailure = { Toast.makeText(this, "导出失败：${it.message}", Toast.LENGTH_LONG).show() },
        )
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val raw = contentResolver.openInputStream(uri)?.use { ins ->
                val buf = ins.readBytes()
                if (buf.size > BackupManager.MAX_IMPORT_BYTES) error("备份文件超过 1MB 限制")
                buf.toString(Charsets.UTF_8)
            } ?: error("无法读取备份文件")
            BackupManager.importIntoStore(this, raw).getOrThrow()
        }.fold(
            onSuccess = { count ->
                themeConfig = MijiaStore.getThemeConfig(this)
                Toast.makeText(this, "已恢复 $count 项配置并同步全部磁贴", Toast.LENGTH_LONG).show()
            },
            onFailure = { Toast.makeText(this, "恢复失败：${it.message}", Toast.LENGTH_LONG).show() },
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
