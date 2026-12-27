package com.mijiadirect.coui.ui.safety

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.mijiadirect.coui.ui.components.PromptDialog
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

    val services = listOf(msg(R.string.ui_system_ui) to "com.android.systemui", msg(R.string.ui_device_space) to "com.heytap.mydevices",
        msg(R.string.ui_breeno_351) to "com.heytap.speechassist")
    var restart by remember { mutableStateOf<Pair<String, String>?>(null) }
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
            snackbarHostState.showSnackbar(if (ok) msg(R.string.ui_restarted_with_root, label) else msg(R.string.ui_restart_failed_root_required_kernelsu_magisk))
        }
    }

    CouiPage(
        title = msg(R.string.ui_settings),
        modifier = modifier,
        subtitle = "",
        topBarStyle = CouiTopBarStyle.SettingsHome,
        wide = isWideWindow(),
        extraBottomPadding = bottomBarPadding,
        delegateOverlaysToParent = true,
        snackbarHostState = snackbarHostState,
        overlays = {
            PromptDialog(
                show = restart != null, title = msg(R.string.ui_restart, restart?.first.orEmpty()),
                summary = msg(R.string.ui_requires_root_service_will_be_interrupted_briefly),
                renderInRootScaffold = true, onDismissRequest = { restart = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { restart = null },
                    positive = DialogButtonBarAction(msg(R.string.ui_restart_356)) {
                        restart?.let { (label, pkg) -> execRootRestart(pkg, label) }
                        restart = null
                    },
                )
            }
            PromptDialog(
                show = showHideIconConfirm,
                title = msg(R.string.ui_hide_launcher_icon),
                summary = msg(R.string.ui_open_via_lsposed_or_press_and_hold_the_panel_tile),
                renderInRootScaffold = true,
                onDismissRequest = { showHideIconConfirm = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showHideIconConfirm = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_hide), recommended = true) {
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

            PromptDialog(
                show = showAboutDialog,
                title = msg(R.string.ui_about_mijia_direct),
                summary = msg(R.string.ui_version_v_nxiaomi_home_controls_for_coloros_17, BuildConfig.VERSION_NAME),
                renderInRootScaffold = true,
                onDismissRequest = { showAboutDialog = false },
            ) {
                DialogButtonBar(
                    negative = null,
                    positive = DialogButtonBarAction(msg(R.string.ui_got_it), recommended = true) { showAboutDialog = false },
                )
            }
        },
    ) {
        // 1. SystemUI 60s Crash Fuse Protection
        item(key = "fuse_section") {
            PreferenceCategory(title = msg(R.string.ui_stability))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = if (fuse.tripped) msg(R.string.ui_circuit_breaker_triggered) else msg(R.string.ui_restart_protection_active),
                            summary = msg(R.string.ui_recent_crashes, fuse.crashCount, fuse.threshold),
                            endActions = {
                                if (fuse.tripped || fuse.crashCount > 0) {
                                    TextButton(
                                        text = msg(R.string.ui_reset),
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        onClick = {
                                            MijiaStore.resetFuse(context)
                                            rev++
                                            scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_crash_count_reset)) }
                                        },
                                    )
                                }
                            },
                        )
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                text = msg(R.string.ui_crash_threshold, fuse.threshold),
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
                            title = msg(R.string.ui_clear_system_ui_cache_when_triggered),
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
            PreferenceCategory(title = msg(R.string.ui_security_and_appearance))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_safety_lock_328),
                            summary = if (SafetyLockManager.isEnabled(context)) {
                                msg(R.string.ui_protected_devices, protectedCount)
                            } else {
                                msg(R.string.ui_off_220)
                            },
                            onClick = onOpenSafetyLock,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_appearance),
                            summary = msg(R.string.ui_theme_language_and_blur),
                            onClick = onOpenAppearance,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_logs),
                            summary = msg(R.string.ui_view_and_share_logs),
                            onClick = onOpenLogViewer,
                        )
                    }
                }
            }
        }

        // 3. Stealth & Root Process Reload
        item(key = "stealth_and_root") {
            PreferenceCategory(title = msg(R.string.ui_privacy_and_restart))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_hide_from_recents),
                            summary = msg(R.string.ui_avoid_closing_the_app_accidentally),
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
                            title = msg(R.string.ui_hide_launcher_icon),
                            summary = msg(R.string.ui_open_via_lsposed_or_tile),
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
                        io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference(
                            title = msg(R.string.ui_restart_service), summary = msg(R.string.ui_root_required),
                            items = services.map { it.first }, selectedIndex = -1, showValue = false,
                            onSelectedIndexChange = { restart = services[it] },
                        )
                    }
                }
            }
        }

        // 4. Desensitized Backup & 5-in-1 Diagnostic Export
        item(key = "backup_diag_section") {
            PreferenceCategory(title = msg(R.string.ui_backup_and_diagnostics))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        BasicComponent(
                            title = msg(R.string.ui_export_settings),
                            summary = msg(R.string.ui_settings_and_tiles_only_no_account_data),
                            onClick = onRequestExportBackup,
                        )
                    }
                    item {
                        BasicComponent(
                            title = msg(R.string.ui_import_settings),
                            summary = msg(R.string.ui_restore_from_a_local_file),
                            onClick = onRequestImportBackup,
                        )
                    }
                    item {
                        BasicComponent(
                            title = if (exportingDiag) msg(R.string.ui_packaging_logs) else msg(R.string.ui_export_diagnostics),
                            summary = msg(R.string.ui_include_runtime_and_crash_logs),
                            onClick = {
                                if (exportingDiag) return@BasicComponent
                                scope.launch {
                                    exportingDiag = true
                                    val res = withContext(Dispatchers.IO) { DiagExporter.exportDiagnosticZip(context) }
                                    exportingDiag = false
                                    res.fold(
                                        onSuccess = { exp ->
                                            snackbarHostState.showSnackbar(msg(R.string.ui_exported, exp.fileName))
                                            runCatching {
                                                context.startActivity(Intent.createChooser(DiagExporter.buildShareIntent(exp), msg(R.string.ui_share_diagnostics)))
                                            }
                                        },
                                        onFailure = { snackbarHostState.showSnackbar(msg(R.string.ui_export_failed, it.message)) },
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
            PreferenceCategory(title = msg(R.string.ui_about))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_mijia_direct),
                            summary = "v${BuildConfig.VERSION_NAME}",
                            onClick = { showAboutDialog = true },
                        )
                    }
                }
            }
        }
    }
}
