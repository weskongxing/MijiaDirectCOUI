package com.mijiadirect.coui.ui.control

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.model.VoiceControlResult
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.voice.VoiceCommandEngine
import com.mijiadirect.coui.ipc.MijiaDirectProvider
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.tile.TileSlotManager
import com.mijiadirect.coui.ui.overlay.OverlayPanelActivity
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import com.mijiadirect.coui.ui.theme.isWideWindow
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var rev by remember { mutableIntStateOf(0) }
    val masterEnabled = remember(rev) { MijiaStore.isMasterEnabled(context) }
    val qsMode = remember(rev) { MijiaStore.getQsMode(context) }
    val cardStyle = remember(rev) { MijiaStore.getCardStyle(context) }
    val qsFrosted = remember(rev) { MijiaStore.isQsCardFrosted(context) }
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

    var voiceInput by rememberSaveable { mutableStateOf("") }
    var voiceBusy by remember { mutableStateOf(false) }
    var voiceResult by remember { mutableStateOf<VoiceControlResult?>(null) }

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
                        val modeItems = listOf("仅悬浮面板", "控制中心卡片 + 悬浮面板")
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
                                title = "卡片样式",
                                items = listOf("横向滚动", "双列网格"),
                                selectedIndex = if (cardStyle == "grid") 1 else 0,
                                onSelectedIndexChange = { idx ->
                                    MijiaStore.setCardStyle(context, if (idx == 1) "grid" else "horizontal")
                                    notifyHostConfigChanged()
                                },
                            )
                        }
                        item {
                            SwitchPreference(
                                title = "卡片磨砂背景",
                                checked = qsFrosted,
                                onCheckedChange = {
                                    MijiaStore.setQsCardFrosted(context, it)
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
                        BasicComponent(
                            title = "预览悬浮面板",
                            endActions = {
                                TextButton(
                                    text = "打开",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(context, OverlayPanelActivity::class.java)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                            )
                                        }
                                    },
                                )
                            },
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(context, OverlayPanelActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                    )
                                }
                            },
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
                        BasicComponent(
                            title = "打开设备空间",
                            endActions = {
                                TextButton(
                                    text = "前往",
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
                            },
                        )
                    }
                }
            }
        }

        // 3. Breeno Voice Direct Control & Interactive Tester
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
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Text(
                                text = "语音指令测试",
                                style = styles.bodyM,
                                color = colors.labelPrimary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "例：打开客厅灯 / 空调调到26度",
                                style = styles.bodyS,
                                color = colors.labelSecondary,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextField(
                                    value = voiceInput,
                                    onValueChange = { voiceInput = it },
                                    label = "输入测试口令",
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    text = if (voiceBusy) "执行中" else "测试",
                                    enabled = !voiceBusy && voiceInput.isNotBlank(),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = {
                                        val q = voiceInput.trim()
                                        if (q.isEmpty()) return@TextButton
                                        scope.launch {
                                            voiceBusy = true
                                            val res = withContext(Dispatchers.IO) {
                                                VoiceCommandEngine.handleVoiceCommand(context, q, matchOnly = false)
                                            }
                                            voiceResult = res
                                            voiceBusy = false
                                        }
                                    },
                                )
                            }
                            voiceResult?.let { r ->
                                Spacer(Modifier.height(10.dp))
                                val statusLine = when {
                                    !r.matched -> "未命中米家指令"
                                    r.ok -> "✓ ${r.replyText}"
                                    else -> "⚠ ${r.replyText}"
                                }
                                Text(
                                    text = statusLine,
                                    style = styles.bodyS,
                                    color = when {
                                        !r.matched -> colors.labelSecondary
                                        r.ok -> colors.primary
                                        else -> colors.error
                                    },
                                )
                            }
                        }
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
                        BasicComponent(
                            title = "米家控制中心编辑器",
                            onClick = {
                                val ok = runCatching {
                                    context.startActivity(
                                        Intent().setComponent(
                                            ComponentName(
                                                "com.xiaomi.smarthome",
                                                "com.xiaomi.smarthome.device.controlcenter.EditControlCenterActivity",
                                            ),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                    true
                                }.getOrDefault(false)
                                if (!ok) scope.launch { snackbarHostState.showSnackbar("拉起失败，请先启用解锁开关") }
                            },
                        )
                    }
                    item {
                        BasicComponent(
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
