package com.mijiadirect.coui.ui.control

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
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
        title = msg(R.string.ui_control_center),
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
            PreferenceCategory(title = msg(R.string.ui_control_center_and_panel))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_enable_module),
                            summary = msg(R.string.ui_turn_off_to_pause_system_integration),
                            checked = masterEnabled,
                            onCheckedChange = {
                                MijiaStore.setMasterEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        val modeItems = listOf(msg(R.string.ui_floating_panel_only), msg(R.string.ui_integrated_card))
                        OverlayDropdownPreference(
                            title = msg(R.string.ui_interaction_mode),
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
                                title = msg(R.string.ui_card_layout),
                                items = listOf(msg(R.string.ui_automatic), msg(R.string.ui_one_row), msg(R.string.ui_two_rows)),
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
                            title = msg(R.string.ui_manage_quick_tiles),
                            summary = msg(R.string.ui_devices_scenes, boundDeviceTiles, boundSceneTiles),
                            onClick = onOpenTileManager,
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_preview_panel),
                            onClick = { preview = true },
                        )
                    }
                }
            }
        }

        // 2. ColorOS DeviceSpace Integration
        item(key = "devicespace_section") {
            PreferenceCategory(title = msg(R.string.ui_device_space))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_device_space_home_card),
                            summary = msg(R.string.ui_show_and_control_xiaomi_home_devices),
                            checked = dsHome,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceHomeEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_my_devices),
                            summary = msg(R.string.ui_show_devices_in_the_pull_down_panel),
                            checked = dsQs,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceQsEnabled(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_pin_xiaomi_devices_first),
                            checked = dsPrepend,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpacePrepend(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_show_all_devices),
                            summary = msg(R.string.ui_turn_off_to_show_favorites_only),
                            checked = dsShowAll,
                            onCheckedChange = {
                                MijiaStore.setDeviceSpaceShowAll(context, it)
                                notifyHostConfigChanged()
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_open_device_space),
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
                                                    scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_enable_system_ui_in_lsposed_and_restart_system_ui_)) }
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
            PreferenceCategory(title = msg(R.string.ui_breeno))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_breeno_voice_control),
                            summary = msg(R.string.ui_control_devices_and_scenes_with_breeno),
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
            PreferenceCategory(title = msg(R.string.ui_home_automation))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        val stateLabel = if (homeAutoCfg.enabled) {
                            "${if (homeAutoRt.atHome) msg(R.string.ui_home) else msg(R.string.ui_away)} · ${homeAutoCfg.rules.count { it.enabled }} · ${msg(R.string.ui_automation_311)}"
                        } else {
                            msg(R.string.ui_disabled)
                        }
                        ArrowPreference(
                            title = msg(R.string.ui_presence_and_schedule_rules),
                            summary = stateLabel,
                            onClick = onOpenHomeAuto,
                        )
                    }
                }
            }
        }

        // 5. Official MiHome Hidden Features
        item(key = "mihome_section") {
            PreferenceCategory(title = msg(R.string.ui_xiaomi_home_extras))
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_unlock_xiaomi_home_control_center),
                            summary = msg(R.string.ui_show_the_official_control_center_entry),
                            checked = unlockOfficial,
                            onCheckedChange = {
                                MijiaStore.setUnlockOfficialMijia(context, it)
                                rev++
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_control_center_editor),
                            onClick = {
                                val error = openControlEditor(context)
                                if (error != null) scope.launch { snackbarHostState.showSnackbar(error) }
                            },
                        )
                    }
                    item {
                        ArrowPreference(
                            title = msg(R.string.ui_open_xiaomi_home_in_tablet_mode),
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
                                if (!ok) scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_xiaomi_home_is_missing_or_incompatible)) }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun openControlEditor(context: android.content.Context): String? {
    if (!MijiaStore.isUnlockOfficialMijia(context)) return msg(R.string.ui_unlock_xiaomi_home_control_center_first)
    val pkg = "com.xiaomi.smarthome"
    for (path in listOf("control.edit", "device.controlcenter")) {
        val intent = Intent().setClassName(pkg, "$pkg.$path.EditControlCenterActivity")
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return null
        } catch (_: android.content.ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            return msg(R.string.ui_xiaomi_home_blocked_access_to_the_editor)
        }
    }
    return msg(R.string.ui_editor_unavailable_check_your_xiaomi_home_version)
}
