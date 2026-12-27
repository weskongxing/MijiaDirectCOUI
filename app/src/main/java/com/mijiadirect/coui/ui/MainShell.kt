package com.mijiadirect.coui.ui

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mijiadirect.coui.core.model.AppThemeConfig
import com.mijiadirect.coui.ui.control.ControlCenterPage
import com.mijiadirect.coui.ui.control.HomeAutoPage
import com.mijiadirect.coui.ui.control.TileManagerPage
import com.mijiadirect.coui.ui.devices.DevicesPage
import com.mijiadirect.coui.ui.safety.AppearancePage
import com.mijiadirect.coui.ui.safety.LogViewerPage
import com.mijiadirect.coui.ui.safety.SafetyLockPage
import com.mijiadirect.coui.ui.safety.SafetySettingsPage
import com.mijiadirect.coui.ui.theme.LocalPageBackdrop
import com.mijiadirect.coui.ui.theme.rememberMaterialBackdropProvider
import com.mijiadirect.coui.ui.theme.rememberPageBackdrop
import com.mijiadirect.coui.ui.theme.rememberPopupMaterialBlur
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBar
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarItem
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarScrim
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPanelMaterialBlur
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.GridView
import io.github.suqi8.coui.kmp.icon.extended.GridViewFill
import io.github.suqi8.coui.kmp.icon.extended.Home
import io.github.suqi8.coui.kmp.icon.extended.Settings
import io.github.suqi8.coui.kmp.icon.extended.SettingsFill
import io.github.suqi8.coui.kmp.nav.core.NavDisplay
import io.github.suqi8.coui.kmp.nav.core.NavKey
import io.github.suqi8.coui.kmp.nav.core.rememberNavBackStack
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Home : AppRoute

    @Serializable
    data object TileManager : AppRoute

    @Serializable
    data object HomeAuto : AppRoute

    @Serializable
    data object SafetyLock : AppRoute

    @Serializable
    data object Appearance : AppRoute

    @Serializable
    data object LogViewer : AppRoute
}

@Composable
fun MainShell(
    themeConfig: AppThemeConfig,
    onUpdateThemeConfig: (AppThemeConfig) -> Unit,
    onRequestExportBackup: () -> Unit,
    onRequestImportBackup: () -> Unit,
) {
    val backStack = rememberNavBackStack<AppRoute>(AppRoute.Home)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    fun pushRoute(route: AppRoute) {
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun popRoute() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = { popRoute() },
    ) {
        entry<AppRoute.Home> {
            HomeTabsHost(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                themeConfig = themeConfig,
                onOpenTileManager = { pushRoute(AppRoute.TileManager) },
                onOpenHomeAuto = { pushRoute(AppRoute.HomeAuto) },
                onOpenSafetyLock = { pushRoute(AppRoute.SafetyLock) },
                onOpenAppearance = { pushRoute(AppRoute.Appearance) },
                onOpenLogViewer = { pushRoute(AppRoute.LogViewer) },
                onRequestExportBackup = onRequestExportBackup,
                onRequestImportBackup = onRequestImportBackup,
            )
        }
        entry<AppRoute.TileManager> { TileManagerPage(onBack = { popRoute() }) }
        entry<AppRoute.HomeAuto> { HomeAutoPage(onBack = { popRoute() }) }
        entry<AppRoute.SafetyLock> { SafetyLockPage(onBack = { popRoute() }) }
        entry<AppRoute.Appearance> {
            AppearancePage(
                themeConfig = themeConfig,
                onUpdateThemeConfig = onUpdateThemeConfig,
                onBack = { popRoute() },
            )
        }
        entry<AppRoute.LogViewer> { LogViewerPage(onBack = { popRoute() }) }
    }
}

@Composable
private fun HomeTabsHost(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    themeConfig: AppThemeConfig,
    onOpenTileManager: () -> Unit,
    onOpenHomeAuto: () -> Unit,
    onOpenSafetyLock: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenLogViewer: () -> Unit,
    onRequestExportBackup: () -> Unit,
    onRequestImportBackup: () -> Unit,
) {
    // overlayBackdrop captures content + FloatingNavigationBar so popups/dialogs render ABOVE
    // FloatingNavigationBar and still sample true live blur over the full window.
    val sheetBlur = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val radius by androidx.compose.animation.core.animateDpAsState(
        if (sheetBlur.value && themeConfig.materialBlurEnabled) 12.dp else 0.dp, label = "SheetBlur")
    val overlayBackdrop = rememberPageBackdrop()
    val overlayPopupBlur = rememberPopupMaterialBlur(overlayBackdrop)
    val navBackdrop = rememberPageBackdrop()
    val materialBackdrop = rememberMaterialBackdropProvider(navBackdrop)
    val navInsetsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarReservedPadding = 88.dp + navInsetsBottom

    // The popup host must be outside its own backdrop recording.
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { _ ->
        CompositionLocalProvider(
            LocalPopupMaterialBlur provides overlayPopupBlur,
            LocalPanelMaterialBlur provides overlayPopupBlur,
            com.mijiadirect.coui.ui.components.LocalSheetBlur provides sheetBlur,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .blur(radius)
                    .then(if (overlayBackdrop != null) Modifier.layerBackdrop(overlayBackdrop) else Modifier),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (navBackdrop != null) Modifier.layerBackdrop(navBackdrop) else Modifier),
                ) {
                    Crossfade(targetState = selectedTab, label = "MainTabCrossfade") { tab ->
                        when (tab) {
                            0 -> DevicesPage(bottomBarPadding = bottomBarReservedPadding)
                            1 -> ControlCenterPage(
                                bottomBarPadding = bottomBarReservedPadding,
                                onOpenTileManager = onOpenTileManager,
                                onOpenHomeAuto = onOpenHomeAuto,
                            )
                            else -> SafetySettingsPage(
                                bottomBarPadding = bottomBarReservedPadding,
                                themeConfig = themeConfig,
                                onOpenSafetyLock = onOpenSafetyLock,
                                onOpenAppearance = onOpenAppearance,
                                onOpenLogViewer = onOpenLogViewer,
                                onRequestExportBackup = onRequestExportBackup,
                                onRequestImportBackup = onRequestImportBackup,
                            )
                        }
                    }
                    FloatingNavigationBarScrim(modifier = Modifier.align(Alignment.BottomCenter))
                }

                CompositionLocalProvider(
                    LocalPageBackdrop provides navBackdrop,
                    LocalMaterialBackdrop provides materialBackdrop,
                ) {
                    FloatingNavigationBar(
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        FloatingNavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { onSelectTab(0) },
                            icon = COUIIcons.Home,
                            selectedIcon = COUIIcons.Home,
                            label = msg(R.string.ui_devices),
                        )
                        FloatingNavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { onSelectTab(1) },
                            icon = COUIIcons.GridView,
                            selectedIcon = COUIIcons.GridViewFill,
                            label = msg(R.string.ui_control_center),
                        )
                        FloatingNavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { onSelectTab(2) },
                            icon = COUIIcons.Settings,
                            selectedIcon = COUIIcons.SettingsFill,
                            label = msg(R.string.ui_settings),
                        )
                    }
                }
            }
        }
    }
}
