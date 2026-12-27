package com.mijiadirect.coui.ui.control

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.ipc.MijiaDirectProvider
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.tile.TileSlotManager
import com.mijiadirect.coui.ui.overlay.OverlayPanelScreen
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import com.mijiadirect.coui.ui.theme.isWideWindow
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import kotlinx.coroutines.launch

@Composable
fun ControlCenterPage(
    bottomBarPadding: Dp,
    onOpenTileManager: () -> Unit,
    onOpenHomeAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var preview by remember { mutableStateOf(false) }
    var rev by remember { mutableIntStateOf(0) }
    val masterEnabled = remember(rev) { MijiaStore.isMasterEnabled(context) }
    val qsMode = remember(rev) { MijiaStore.getQsMode(context) }
    val unlockOfficial = remember(rev) { MijiaStore.isUnlockOfficialMijia(context) }
    val dsHome = remember(rev) { MijiaStore.isDeviceSpaceHomeEnabled(context) }
    val dsQs = remember(rev) { MijiaStore.isDeviceSpaceQsEnabled(context) }
    val dsPrepend = remember(rev) { MijiaStore.isDeviceSpacePrepend(context) }
    val dsShowAll = remember(rev) { MijiaStore.isDeviceSpaceShowAll(context) }
    val breenoDirect = remember(rev) { MijiaStore.isBreenoDirectEnabled(context) }
    val boundDeviceTiles = remember(rev) { TileSlotManager.getBoundDeviceSlots(context).size }
    val boundSceneTiles = remember(rev) { TileSlotManager.getBoundSceneSlots(context).size }
    val homeAutoCfg = remember(rev) { MijiaStore.getHomeAutoConfig(context) }
    val homeAutoRt = remember(rev) { MijiaStore.getHomeAutoRuntime(context) }

    fun notifyHostConfigChanged() {
        rev++
        runCatching {
            context.contentResolver.notifyChange(Uri.parse(ProviderContract.PROVIDER_URI_STR), null)
            context.contentResolver.notifyChange(Uri.parse(ProviderContract.DEVICES_URI_STR), null)
        }
        listOf("com.android.systemui", "com.heytap.mydevices").forEach { pkg ->
            runCatching {
                context.sendBroadcast(
                    Intent(ProviderContract.ACTION_REFRESH_DEVICE_SPACE)
                        .setPackage(pkg)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                )
            }
        }
    }

    CouiPage(
        title = "控制中心",
        modifier = modifier,
        subtitle = "",
        topBarStyle = CouiTopBarStyle.SettingsHome,
        wide = isWideWindow(),
        extraBottomPadding = bottomBarPadding,
        delegateOverlaysToParent = true,
        snackbarHostState = snackbarHostState,
        overlays = {
            if (preview) OverlayPanelScreen(
                initialTargetDid = null, initialSafetyConfirm = null,
                onDismiss = { preview = false }, parentSnackbar = snackbarHostState,
            )
        },
    ) {
        // 1. Master Switch & SystemUI QS Control Center
        item(key = "qs_section") {
            PreferenceCategory(title = "控制中心与面板")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "启用模块",
                            summary = "关闭后暂停系统联动与拦截",
                            checked = masterEnabled,
                            onCheckedChange = {
                                MijiaStore.setMasterEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        val modeItems = listOf("仅悬浮面板", "融合控制卡片")
                        OverlayDropdownPreference(
                            title = "交互模式",
                            items = modeItems,
                            selectedIndex = if (qsMode == "sysui_card") 1 else 0,
                            onSelectedIndexChange = { idx ->
                                MijiaStore.setQsMode(context, if (idx == 1) "sysui_card" else "overlay_only")
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    if (qsMode == "sysui_card") {
                        item {
                            OverlayDropdownPreference(
                                title = "卡片布局",
                                items = listOf("自动行数", "单行图标", "双行图标"),
                                selectedIndex = when (remember(rev) { MijiaStore.getCardStyle(context) }) {
                                    "compact" -> 1
                                    "double" -> 2
                                    else -> 0
                                },
                                onSelectedIndexChange = {
                                    MijiaStore.setCardStyle(context, listOf("auto", "compact", "double")[it])
                                    notifyHostConfigChanged()
                                },
                            )
                        }
                    }
                    item {
                        ArrowPreference(
                            title = "快捷磁贴管理",
                            summary = "设备 $boundDeviceTiles · 场景 $boundSceneTiles",
                            onClick = onOpenTileManager,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "预览悬浮面板",
                            onClick = { preview = true },
                        )
                    }
                }
            }
        }

        // 2. ColorOS DeviceSpace Integration
        item(key = "devicespace_section") {
            PreferenceCategory(title = "设备空间")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "设备空间首页卡片",
                            summary = "在设备空间中展示并控制米家设备",
                            checked = dsHome,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceHomeEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "控制中心我的设备",
                            summary = "将米家设备融入下拉设备面板",
                            checked = dsQs,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceQsEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "米家设备置顶显示",
                            checked = dsPrepend,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpacePrepend(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "显示全部设备",
                            summary = "关闭后仅显示常用收藏设备",
                            checked = dsShowAll,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceShowAll(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "打开设备空间",
                            onClick = {
                                val tok = MijiaDirectProvider.issueOpenDeviceSpaceToken()
                                runCatching {
                                    context.sendOrderedBroadcast(
                                        Intent(ProviderContract.ACTION_OPEN_DEVICE_SPACE)
                                            .setPackage("com.android.systemui")
                                            .putExtra("token", tok)
                                            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                                        null,
                                        object : android.content.BroadcastReceiver() {
                                            override fun onReceive(c: android.content.Context?, i: Intent?) {
                                                if (resultCode != android.app.Activity.RESULT_OK) {
                                                    scope.launch { snackbarHostState.showSnackbar("请先在 LSPosed 启用系统界面作用域并重启系统界面") }
                                                }
                                            }
                                        },
                                        null,
                                        0,
                                        null,
                                        null,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        // 3. Breeno Voice Direct Control
        item(key = "breeno_section") {
            PreferenceCategory(title = "小布语音")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "小布语音直控",
                            summary = "直接用小布控制米家设备与场景",
                            checked = breenoDirect,
                            onCheckedChange = {
                                MijiaStore.setBreenoDirectEnabled(context, it)
                                rev++
                            },
                        )
                    }
                }
            }
        }

        // 4. 24/7 Home Automation Entry
        item(key = "homeauto_section") {
            PreferenceCategory(title = "居家自动化")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        val stateLabel = if (homeAutoCfg.enabled) {
                            "${if (homeAutoRt.atHome) "在家" else "离家"} · ${homeAutoCfg.rules.count { it.enabled }} 条规则"
                        } else {
                            "未开启"
                        }
                        ArrowPreference(
                            title = "在离家联动与时段规则",
                            summary = stateLabel,
                            onClick = onOpenHomeAuto,
                        )
                    }
                }
            }
        }

        // 5. Official MiHome Hidden Features
        item(key = "mihome_section") {
            PreferenceCategory(title = "米家扩展")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "解锁米家控制中心",
                            summary = "开启官方米家控制中心入口",
                            checked = unlockOfficial,
                            onCheckedChange = {
                                MijiaStore.setUnlockOfficialMijia(context, it)
                                rev++
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "米家控制中心编辑器",
                            onClick = {
                                val error = openControlEditor(context)
                                if (error != null) scope.launch { snackbarHostState.showSnackbar(error) }
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = "以平板模式打开米家",
                            onClick = {
                                val ok = runCatching {
                                    context.startActivity(
                                        Intent().setComponent(
                                            ComponentName(
                                                "com.xiaomi.smarthome",
                                                "com.xiaomi.smarthome.pad.MainActivity",
                                            ),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                    true
                                }.getOrDefault(false)
                                if (!ok) scope.launch { snackbarHostState.showSnackbar("当前米家版本不支持或未安装") }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun openControlEditor(context: android.content.Context): String? {
    if (!MijiaStore.isUnlockOfficialMijia(context)) return "请先开启「解锁米家控制中心」"
    val pkg = "com.xiaomi.smarthome"
    for (path in listOf("control.edit", "device.controlcenter")) {
        val intent = Intent().setClassName(pkg, "$pkg.$path.EditControlCenterActivity")
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return null
        } catch (_: android.content.ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            return "米家限制了编辑器的外部访问"
        }
    }
    return "未找到控制中心编辑器，请检查米家是否已安装或版本是否支持"
}
