package com.mijiadirect.coui.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.mijiadirect.coui.ui.theme.rememberPageBackdrop
import com.mijiadirect.coui.ui.theme.rememberPopupMaterialBlur
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun PanelDialog(
    show: Boolean, title: String, summary: String? = null,
    renderInRootScaffold: Boolean = true, onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    OverlayBottomSheet(show = show, title = title, renderInRootScaffold = renderInRootScaffold,
        onDismissRequest = onDismissRequest) {
        SheetColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            if (!summary.isNullOrBlank()) Text(text = summary, style = COUITheme.textStyles.bodyM,
                color = COUITheme.colorScheme.labelSecondary, modifier = Modifier.padding(bottom = 14.dp))
            content()
        }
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
