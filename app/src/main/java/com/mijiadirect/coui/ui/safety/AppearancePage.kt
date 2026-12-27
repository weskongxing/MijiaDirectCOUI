package com.mijiadirect.coui.ui.safety

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun AppearancePage(
    themeConfig: AppThemeConfig,
    onUpdateThemeConfig: (AppThemeConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(
        AppColorMode.SYSTEM to "跟随系统", AppColorMode.LIGHT to "浅色模式", AppColorMode.DARK to "深色模式",
        AppColorMode.MONET_SYSTEM to "莫奈跟随系统", AppColorMode.MONET_LIGHT to "莫奈浅色",
        AppColorMode.MONET_DARK to "莫奈深色",
    )
    val styles = listOf(AppDarkStyle.FOLLOW_SYSTEM to "跟随系统", AppDarkStyle.ENHANCED to "增强",
        AppDarkStyle.MEDIUM to "适中", AppDarkStyle.GENTLE to "柔和")
    val shaderSupported = isRuntimeShaderSupported()

    CouiPage(
        title = "外观与主题",
        modifier = modifier,
        subtitle = "",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
    ) {
        item(key = "preview") { ThemePreview() }
        item(key = "color_mode_section") {
            PreferenceCategory(title = "主题与配色")
            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                CardListGroup {
                    item {
                        OverlayDropdownPreference(
                            title = "主题模式", items = modes.map { it.second },
                            selectedIndex = modes.indexOfFirst { it.first == themeConfig.colorMode },
                            onSelectedIndexChange = { onUpdateThemeConfig(themeConfig.copy(colorMode = modes[it].first)) },
                        )
                    }
                    item {
                        OverlayDropdownPreference(
                            title = "暗色风格", items = styles.map { it.second },
                            selectedIndex = styles.indexOfFirst { it.first == themeConfig.darkStyle },
                            onSelectedIndexChange = { onUpdateThemeConfig(themeConfig.copy(darkStyle = styles[it].first)) },
                        )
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

@Composable
private fun ThemePreview() {
    val c = COUITheme.colorScheme
    Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Canvas(Modifier.fillMaxWidth().height(280.dp)) {
            drawRect(Brush.radialGradient(listOf(c.primary.copy(alpha = .28f), c.cardBackground)))
            val unit = size.height / 280f
            val left = center.x - 60 * unit
            fun pill(x: Int, y: Int, w: Int, h: Int, radius: Int, color: androidx.compose.ui.graphics.Color) {
                drawRoundRect(color, Offset(left + x * unit, y * unit), Size(w * unit, h * unit),
                    CornerRadius(radius * unit))
            }
            pill(-1, 11, 122, 258, 20, c.labelSecondary)
            pill(0, 12, 120, 256, 19, c.backgroundWithCard)
            pill(46, 18, 28, 4, 2, c.labelSecondary)
            pill(12, 40, 48, 8, 4, c.labelPrimary)
            pill(8, 59, 104, 32, 10, c.primary.copy(alpha = .25f))
            pill(15, 71, 36, 6, 3, c.primary)
            pill(86, 69, 19, 10, 5, c.primary)
            pill(8, 99, 104, 134, 10, c.cardBackground)
            repeat(5) {
                pill(15, 108 + it * 24, 30 + it % 3 * 7, 4, 2, c.labelPrimary)
                pill(15, 115 + it * 24, 62 - it % 3 * 6, 3, 2, c.labelSecondary)
            }
            pill(19, 225, 82, 24, 12, c.labelSecondary.copy(alpha = .22f))
            repeat(3) { pill(31 + it * 25, 233, 8, 8, 4, if (it == 0) c.primary else c.labelSecondary) }
            pill(48, 260, 24, 2, 1, c.labelSecondary)
        }
    }
}
