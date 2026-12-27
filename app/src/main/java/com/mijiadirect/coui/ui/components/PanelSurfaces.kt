package com.mijiadirect.coui.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.mijiadirect.coui.ui.theme.rememberPageBackdrop
import com.mijiadirect.coui.ui.theme.rememberPopupMaterialBlur
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import androidx.compose.ui.unit.dp

@Composable
internal fun PromptDialog(
    show: Boolean, title: String, summary: String? = null,
    renderInRootScaffold: Boolean = true, onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    io.github.suqi8.coui.kmp.overlay.OverlayDialog(
        show = show, title = title, summary = summary, largeScreen = false,
        outsideMargin = androidx.compose.ui.unit.DpSize(16.dp, 16.dp),
        renderInRootScaffold = renderInRootScaffold,
        onDismissRequest = onDismissRequest, content = content,
    )
}

internal val LocalSheetBlur = staticCompositionLocalOf<MutableState<Boolean>?> { null }

@Composable
internal fun SheetBlur(active: Boolean) {
    val blur = LocalSheetBlur.current
    if (active && blur != null) DisposableEffect(blur) {
        blur.value = true
        onDispose { blur.value = false }
    }
}

@Composable
fun PanelDialog(
    show: Boolean, title: String, summary: String? = null,
    renderInRootScaffold: Boolean = true, onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    PromptDialog(show, title, summary, renderInRootScaffold, onDismissRequest) {
        SheetColumn(Modifier.fillMaxWidth(), content = content)
    }
}

// COUI clears the page provider in BottomSheetContentLayout. Sample the sheet itself.
@Composable
internal fun SheetColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val layer = rememberPageBackdrop()
    CompositionLocalProvider(LocalPopupMaterialBlur provides rememberPopupMaterialBlur(layer)) {
        Column(if (layer == null) modifier else modifier.layerBackdrop(layer), content = content)
    }
}
