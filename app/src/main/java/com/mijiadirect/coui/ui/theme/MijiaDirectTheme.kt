package com.mijiadirect.coui.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.mijiadirect.coui.core.model.AppColorMode
import com.mijiadirect.coui.core.model.AppDarkStyle
import com.mijiadirect.coui.core.model.AppThemeConfig
import io.github.suqi8.coui.kmp.effect.LocalCOUIMaterialEffectEnabled
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.COUIThemeColors
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.ThemeController

@Composable
fun MijiaDirectTheme(
    themeConfig: AppThemeConfig,
    content: @Composable () -> Unit,
) {
    val controller = remember(themeConfig.colorMode, themeConfig.darkStyle) {
        val mode = when (themeConfig.colorMode) {
            AppColorMode.SYSTEM -> ColorSchemeMode.System
            AppColorMode.LIGHT -> ColorSchemeMode.Light
            AppColorMode.DARK -> ColorSchemeMode.Dark
            AppColorMode.MONET_SYSTEM -> ColorSchemeMode.MonetSystem
            AppColorMode.MONET_LIGHT -> ColorSchemeMode.MonetLight
            AppColorMode.MONET_DARK -> ColorSchemeMode.MonetDark
        }
        val darkStyle = when (themeConfig.darkStyle) {
            AppDarkStyle.FOLLOW_SYSTEM -> null
            AppDarkStyle.ENHANCED -> DarkStyle.Enhanced
            AppDarkStyle.MEDIUM -> DarkStyle.Medium
            AppDarkStyle.GENTLE -> DarkStyle.Gentle
        }
        ThemeController(
            colorSchemeMode = mode,
            themeColor = COUIThemeColors.Green,
            darkStyle = darkStyle,
        )
    }
    CompositionLocalProvider(
        LocalCouiBlurEnabled provides themeConfig.materialBlurEnabled,
        LocalCOUIMaterialEffectEnabled provides themeConfig.materialBlurEnabled,
    ) {
        COUITheme(controller = controller, content = content)
    }
}
