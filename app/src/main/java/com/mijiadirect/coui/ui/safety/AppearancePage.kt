package com.mijiadirect.coui.ui.safety

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.model.AppColorMode
import com.mijiadirect.coui.core.model.AppDarkStyle
import com.mijiadirect.coui.core.model.AppThemeConfig
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.RadioButtonPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun AppearancePage(
    themeConfig: AppThemeConfig,
    onUpdateThemeConfig: (AppThemeConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSystemDarkStyle = COUITheme.systemDarkStyle != null
    val shaderSupported = isRuntimeShaderSupported()

    CouiPage(
        title = "外观与主题",
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
    ) {
        item(key = "color_mode_section") {
            PreferenceCategory(title = "主题色彩")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    listOf(
                        AppColorMode.SYSTEM to "跟随系统",
                        AppColorMode.LIGHT to "浅色模式",
                        AppColorMode.DARK to "深色模式",
                        AppColorMode.MONET_SYSTEM to "壁纸取色（跟随系统）",
                        AppColorMode.MONET_LIGHT to "壁纸取色（浅色）",
                        AppColorMode.MONET_DARK to "壁纸取色（深色）",
                    ).forEach { (mode, label) ->
                        item {
                            RadioButtonPreference(
                                title = label,
                                selected = themeConfig.colorMode == mode,
                                onClick = { onUpdateThemeConfig(themeConfig.copy(colorMode = mode)) },
                            )
                        }
                    }
                }
            }
        }

        item(key = "dark_style_section") {
            PreferenceCategory(title = "暗色风格")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    if (hasSystemDarkStyle) {
                        item {
                            RadioButtonPreference(
                                title = "跟随系统",
                                selected = themeConfig.darkStyle == AppDarkStyle.FOLLOW_SYSTEM,
                                onClick = { onUpdateThemeConfig(themeConfig.copy(darkStyle = AppDarkStyle.FOLLOW_SYSTEM)) },
                            )
                        }
                    }
                    listOf(
                        AppDarkStyle.ENHANCED to ("增强" to "纯黑背景"),
                        AppDarkStyle.MEDIUM to ("适中" to "深灰背景"),
                        AppDarkStyle.GENTLE to ("柔和" to "柔和灰阶"),
                    ).forEach { (style, pair) ->
                        item {
                            RadioButtonPreference(
                                title = pair.first,
                                summary = pair.second,
                                selected = themeConfig.darkStyle == style,
                                onClick = { onUpdateThemeConfig(themeConfig.copy(darkStyle = style)) },
                            )
                        }
                    }
                }
            }
        }

        item(key = "blur_section") {
            PreferenceCategory(title = "视觉效果")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        SwitchPreference(
                            title = "实时模糊效果",
                            summary = if (shaderSupported) "顶栏、底栏与弹窗模糊" else "当前设备不支持",
                            checked = themeConfig.materialBlurEnabled,
                            enabled = shaderSupported,
                            onCheckedChange = { onUpdateThemeConfig(themeConfig.copy(materialBlurEnabled = it)) },
                        )
                    }
                }
            }
        }
    }
}
