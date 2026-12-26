package com.mijiadirect.coui.ui.safety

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

    CouiPage(
        title = "高危设备安全锁",
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
    ) {
        item(key = "lock_master") {
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "启用安全锁",
                            summary = "操作高危设备前弹出确认，防止误触",
                            checked = enabled,
                            onCheckedChange = {
                                SafetyLockManager.setEnabled(context, it)
                                rev++
                            },
                        )
                    }
                    item {
                        SwitchPreference(
                            title = "自动保护门锁与高危插座",
                            summary = "自动排除灯具与传感器",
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
                            Text(text = "自动识别关键词", style = styles.bodyS, color = colors.labelSecondary)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Chip(label = "智能门锁", selected = autoKw, onClick = {})
                                SafetyLockManager.CRITICAL_OUTLET_KEYWORDS.forEach { kw ->
                                    Chip(label = kw, selected = autoKw, onClick = {})
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "device_locks") {
            PreferenceCategory(title = "设备列表 (${devices.size})")
            if (devices.isEmpty()) {
                EmptyState(
                    title = "暂无设备",
                    subtitle = "请在设备页同步后配置",
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                )
            } else {
                Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    CardListGroup {
                        devices.forEach { dev ->
                            val isAuto = SafetyLockManager.isAutoProtectedDevice(dev)
                            val isProtected = SafetyLockManager.isDeviceProtected(context, dev)
                            val badge = when {
                                isAuto && isProtected -> "自动保护"
                                isAuto && !isProtected -> "已豁免"
                                !isAuto && isProtected -> "手动保护"
                                else -> dev.roomName.ifBlank { "默认房间" }
                            }
                            item {
                                CheckboxPreference(
                                    title = dev.name,
                                    summary = "${dev.roomName.ifBlank { "默认房间" }} · $badge",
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
