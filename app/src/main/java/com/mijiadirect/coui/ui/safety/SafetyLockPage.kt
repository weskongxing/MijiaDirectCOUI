package com.mijiadirect.coui.ui.safety

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.input.pointer.pointerInput
import com.mijiadirect.coui.ui.components.PromptDialog
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.DropdownDefaults
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.popup.OverlayDropdownPopup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.CheckboxPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SafetyLockPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var rev by remember { mutableIntStateOf(0) }
    val enabled = remember(rev) { SafetyLockManager.isEnabled(context) }
    val autoKw = remember(rev) { SafetyLockManager.isAutoKeywordsEnabled(context) }
    val devices = remember(rev) { MijiaStore.getVisibleDevices(context) }

    val words = remember(rev) { SafetyLockManager.keywords(context) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    fun save(next: List<String>) {
        SafetyLockManager.saveKeywords(context, next)
        rev++
    }

    CouiPage(
        title = msg(R.string.ui_safety_lock_328),
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        overlays = {
            val word = draft.trim()
            val duplicate = (SafetyLockManager.CRITICAL_OUTLET_KEYWORDS.toList() + "智能门锁" +
                words.filterNot { it == editing }).any { it.equals(word, ignoreCase = true) }
            PromptDialog(editing != null, if (editing.isNullOrEmpty()) msg(R.string.ui_add_keyword) else msg(R.string.ui_edit_keyword),
                onDismissRequest = { editing = null }) {
                Column(Modifier.fillMaxWidth()) {
                    TextField(value = draft, onValueChange = { draft = it },
                        label = if (duplicate) msg(R.string.ui_keyword_already_exists) else msg(R.string.ui_device_name_keyword),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp))
                    DialogButtonBar(
                        negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { editing = null },
                        positive = DialogButtonBarAction(msg(R.string.ui_ok), recommended = true, enabled = word.isNotBlank() && !duplicate) {
                            val old = editing ?: return@DialogButtonBarAction
                            save(if (old.isEmpty()) words + word else words.map { if (it == old) word else it })
                            editing = null
                        },
                    )
                }
            }
            PromptDialog(deleting != null, msg(R.string.ui_delete_keyword),
                msg(R.string.ui_devices_matching_only_will_lose_automatic_protecti, deleting.orEmpty()),
                onDismissRequest = { deleting = null }) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { deleting = null },
                    positive = DialogButtonBarAction(msg(R.string.ui_delete)) {
                        save(words.filterNot { it == deleting })
                        deleting = null
                    },
                )
            }
        },
    ) {
        item(key = "lock_master") {
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_enable_safety_lock),
                            summary = msg(R.string.ui_confirm_sensitive_actions),
                            checked = enabled,
                            onCheckedChange = {
                                SafetyLockManager.setEnabled(context, it)
                                rev++
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = msg(R.string.ui_protect_locks_and_critical_outlets),
                            summary = msg(R.string.ui_exclude_lights_and_sensors),
                            checked = autoKw,
                            enabled = enabled,
                            onCheckedChange = {
                                SafetyLockManager.setAutoKeywordsEnabled(context, it)
                                rev++
                            },
                        )
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(text = msg(R.string.ui_detection_keywords), style = styles.bodyS, color = colors.labelSecondary)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Chip(label = msg(R.string.ui_smart_lock), selected = autoKw, onClick = {})
                                SafetyLockManager.CRITICAL_OUTLET_KEYWORDS.forEach { kw ->
                                    Chip(label = kw, selected = autoKw, onClick = {})
                                }
                                words.forEach { kw -> key(kw) {
                                    var open by remember { mutableStateOf(false) }
                                    Box {
                                        Chip(label = kw, selected = autoKw, onClick = {})
                                        Box(Modifier.matchParentSize().pointerInput(kw) {
                                            detectTapGestures(onLongPress = { open = true })
                                        })
                                        OverlayDropdownPopup(
                                            entry = DropdownEntry(listOf(
                                                DropdownItem(msg(R.string.ui_edit), onClick = { draft = kw; editing = kw }),
                                                DropdownItem(msg(R.string.ui_delete), onClick = { deleting = kw }),
                                            )),
                                            show = open, onDismiss = { open = false }, onDismissFinished = {},
                                            maxHeight = null, dropdownColors = DropdownDefaults.dropdownColors(),
                                            renderInRootScaffold = true,
                                        )
                                    }
                                } }
                                Chip(label = "＋", selected = false, minWidth = 52.dp,
                                    onClick = { draft = ""; editing = "" })
                            }
                        }
                    }
                }
            }
        }

        item(key = "device_locks") {
            PreferenceCategory(title = msg(R.string.ui_devices_343, devices.size))
            if (devices.isEmpty()) {
                EmptyState(
                    title = msg(R.string.ui_no_devices),
                    subtitle = msg(R.string.ui_sync_devices_first_344),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                )
            } else {
                Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    CardListGroup {
                        devices.forEach { dev ->
                            val isAuto = enabled && autoKw && SafetyLockManager.isAutoProtectedDevice(dev, words)
                            val isProtected = SafetyLockManager.isDeviceProtected(context, dev)
                            val badge = when {
                                !enabled -> msg(R.string.ui_safety_lock_off)
                                isAuto && isProtected -> msg(R.string.ui_auto_protected)
                                isAuto -> msg(R.string.ui_exempt)
                                isProtected -> msg(R.string.ui_protected_manually)
                                else -> msg(R.string.ui_unprotected)
                            }
                            item {
                                CheckboxPreference(
                                    title = dev.name,
                                    summary = "${dev.roomName.ifBlank { msg(R.string.ui_default_room) }} · $badge",
                                    checked = isProtected,
                                    enabled = enabled,
                                    onCheckedChange = { checked ->
                                        SafetyLockManager.setDeviceManualLockState(context, dev, checked)
                                        rev++
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
