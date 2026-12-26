package com.mijiadirect.coui.ui.safety

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.BuildConfig
import com.mijiadirect.coui.core.model.AppThemeConfig
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.DiagExporter
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import com.mijiadirect.coui.ui.theme.isWideWindow
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PanelDialog
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SafetySettingsPage(
    bottomBarPadding: Dp,
    themeConfig: AppThemeConfig,
    onOpenSafetyLock: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogViewer: () -> Unit,
    onRequestExportBackup: () -> Unit,
    onRequestImportBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var rev by remember { mutableIntStateOf(0) }
    val fuse = remember(rev) { MijiaStore.getFuseStatus(context) }
    val hideRecents = remember(rev) { MijiaStore.isHideRecents(context) }
    val launcherAliasCn = remember { ComponentName(context, "com.mijiadirect.coui.MainActivityAlias") }
    val iconHidden = remember(rev) {
        context.packageManager.getComponentEnabledSetting(launcherAliasCn) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    val protectedCount = remember(rev) {
        MijiaStore.getVisibleDevices(context).count { SafetyLockManager.isDeviceProtected(context, it) }
    }

    var showHideIconConfirm by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var exportingDiag by remember { mutableStateOf(false) }

    fun execRootRestart(pkg: String, label: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val cmd = if (pkg == "com.android.systemui") {
                        "killall com.android.systemui || pkill -f com.android.systemui"
                    } else {
                        "am force-stop $pkg"
                    }
                    val p = ProcessBuilder("su", "-c", cmd).start()
                    p.waitFor() == 0
                }.getOrDefault(false)
            }
            snackbarHostState.showSnackbar(if (ok) "已通过 Root 重启 $label" else "重启失败：需要 Root 权限 (KernelSU / Magisk)")
        }
    }

    CouiPage(
        title = "设置",
        modifier = modifier,
        subtitle = "",
        topBarStyle = CouiTopBarStyle.SettingsHome,
        wide = isWideWindow(),
        extraBottomPadding = bottomBarPadding,
        delegateOverlaysToParent = true,
        snackbarHostState = snackbarHostState,
        overlays = {
            PanelDialog(
                show = showHideIconConfirm,
                title = "隐藏桌面图标",
                summary = "隐藏后可通过 LSPosed 模块设置或长按面板磁贴打开本应用。",
                renderInRootScaffold = true,
                onDismissRequest = { showHideIconConfirm = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showHideIconConfirm = false },
                    positive = DialogButtonBarAction("隐藏", recommended = true) {
                        runCatching {
                            context.packageManager.setComponentEnabledSetting(
                                launcherAliasCn,
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                PackageManager.DONT_KILL_APP,
                            )
                        }
                        showHideIconConfirm = false
                        rev++
                    },
                )
            }

            PanelDialog(
                show = showAboutDialog,
                title = "关于米家直连",
                summary = "版本 v${BuildConfig.VERSION_NAME}\n适配 ColorOS 17 的米家智能家居控制模块。",
                renderInRootScaffold = true,
                onDismissRequest = { showAboutDialog = false },
            ) {
                DialogButtonBar(
                    negative = null,
                    positive = DialogButtonBarAction("知道了", recommended = true) { showAboutDialog = false },
                )
            }
        },
    ) {
        // 1. SystemUI 60s Crash Fuse Protection
        item(key = "fuse_section") {
            PreferenceCategory(title = "稳定性保护")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = if (fuse.tripped) "已触发熔断保护" else "防重启熔断正常",
                            summary = "近期异常 ${fuse.crashCount} / ${fuse.threshold} 次",
                            endActions = {
                                if (fuse.tripped || fuse.crashCount > 0) {
                                    TextButton(
                                        text = "重置",
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        onClick = {
                                            MijiaStore.resetFuse(context)
                                            rev++
                                            scope.launch { snackbarHostState.showSnackbar("已重置熔断计数") }
                                        },
                                    )
                                }
                            },
                        )
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                text = "熔断阈值：${fuse.threshold} 次",
                                style = styles.bodyM,
                                color = colors.labelPrimary,
                            )
                            Slider(
                                value = fuse.threshold.toFloat(),
                                onValueChange = {
                                    MijiaStore.setFuseThreshold(context, it.roundToInt())
                                    rev++
                                },
                                valueRange = 2f..10f,
                            )
                        }
                    }
                    item {
                        SwitchPreference(
                            title = "熔断时清理系统界面缓存",
                            checked = fuse.clearSysUiData,
                            onCheckedChange = {
                                MijiaStore.setFuseClearSysUiData(context, it)
                                rev++
                            },
                        )
                    }
                }
            }
        }

        // 2. Safety Lock, Appearance & Logs Navigation
        item(key = "core_prefs_section") {
            PreferenceCategory(title = "安全与外观")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = "高危设备安全锁",
                            summary = if (SafetyLockManager.isEnabled(context)) {
                                "已保护 $protectedCount 台设备"
                            } else {
                                "已关闭"
                            },
                            onClick = onOpenSafetyLock,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "外观与主题",
                            summary = "深浅色与模糊效果",
                            onClick = onOpenAppearance,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "运行日志",
                            summary = "查看与分享日志",
                            onClick = onOpenLogViewer,
                        )
                    }
                }
            }
        }

        // 3. Stealth & Root Process Reload
        item(key = "stealth_and_root") {
            PreferenceCategory(title = "隐身与重启")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "最近任务隐藏",
                            summary = "防止清理后台时误关",
                            checked = hideRecents,
                            onCheckedChange = { v ->
                                MijiaStore.setHideRecents(context, v)
                                (context as? Activity)?.let { act ->
                                    runCatching {
                                        val am = act.getSystemService(ActivityManager::class.java)
                                        am?.appTasks?.forEach { it.setExcludeFromRecents(v) }
                                    }
                                }
                                rev++
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "隐藏桌面图标",
                            summary = "可通过 LSPosed 或磁贴进入",
                            checked = iconHidden,
                            onCheckedChange = { hide ->
                                if (hide) {
                                    showHideIconConfirm = true
                                } else {
                                    runCatching {
                                        context.packageManager.setComponentEnabledSetting(
                                            launcherAliasCn,
                                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                                            PackageManager.DONT_KILL_APP,
                                        )
                                    }
                                    rev++
                                }
                            },
                        )
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(text = "重启系统服务（需 Root）", style = styles.bodyM, color = colors.labelPrimary)
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "系统界面",
                                    onClick = { execRootRestart("com.android.systemui", "系统界面") },
                                )
                                TextButton(
                                    text = "设备空间",
                                    onClick = { execRootRestart("com.heytap.mydevices", "设备空间") },
                                )
                                TextButton(
                                    text = "小布助手",
                                    onClick = { execRootRestart("com.heytap.speechassist", "小布助手") },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Desensitized Backup & 5-in-1 Diagnostic Export
        item(key = "backup_diag_section") {
            PreferenceCategory(title = "备份与诊断")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = "导出配置备份",
                            summary = "仅保存设置与磁贴，不含账号信息",
                            onClick = onRequestExportBackup,
                        )
                    }
                    item {
                        BasicComponent(
                            title = "导入配置备份",
                            summary = "从本地文件恢复设置",
                            onClick = onRequestImportBackup,
                        )
                    }
                    item {
                        BasicComponent(
                            title = if (exportingDiag) "正在打包日志…" else "导出诊断日志包",
                            summary = "打包运行与崩溃日志用于排查问题",
                            onClick = {
                                if (exportingDiag) return@BasicComponent
                                scope.launch {
                                    exportingDiag = true
                                    val res = withContext(Dispatchers.IO) { DiagExporter.exportDiagnosticZip(context) }
                                    exportingDiag = false
                                    res.fold(
                                        onSuccess = { exp ->
                                            snackbarHostState.showSnackbar("已导出 ${exp.fileName}")
                                            runCatching {
                                                context.startActivity(Intent.createChooser(DiagExporter.buildShareIntent(exp), "分享诊断日志"))
                                            }
                                        },
                                        onFailure = { snackbarHostState.showSnackbar("导出失败：${it.message}") },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        // 5. About
        item(key = "about_section") {
            PreferenceCategory(title = "关于")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = "米家直连",
                            summary = "v${BuildConfig.VERSION_NAME}",
                            onClick = { showAboutDialog = true },
                        )
                    }
                }
            }
        }
    }
}
