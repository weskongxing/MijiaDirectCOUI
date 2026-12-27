package com.mijiadirect.coui.ui.safety

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import com.mijiadirect.coui.ui.components.PromptDialog
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mijiadirect.coui.engine.diag.DiagExporter
import com.mijiadirect.coui.engine.diag.TraceLogger
import com.mijiadirect.coui.ui.theme.CouiPage
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Copy
import io.github.suqi8.coui.kmp.icon.extended.Delete
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.icon.extended.Share
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LogViewerPage(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = COUITheme.colorScheme

    var confirmClear by remember { mutableStateOf(false) }
    var rev by remember { mutableIntStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var tagFilter by rememberSaveable { mutableStateOf("ALL") }

    val allLines = remember(rev) { TraceLogger.readAllLines(context, maxLines = 400).asReversed() }
    val filtered = remember(allLines, search, tagFilter) {
        val q = search.trim().lowercase()
        allLines.filter { line ->
            val tagOk = tagFilter == "ALL" || line.contains("[$tagFilter]", ignoreCase = true)
            val qOk = q.isEmpty() || line.lowercase().contains(q)
            tagOk && qOk
        }
    }

    val tags = listOf("ALL" to msg(R.string.ui_all), "XposedService" to "Xposed", "Voice" to msg(R.string.ui_voice), "HomeAuto" to msg(R.string.ui_automation_311), "Scene" to msg(R.string.ui_scenes), "Security" to msg(R.string.ui_security), "Camera" to msg(R.string.ui_camera))

    CouiPage(
        title = msg(R.string.ui_logs),
        modifier = modifier,
        subtitle = msg(R.string.ui_entries, filtered.size),
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        snackbarHostState = snackbarHostState,
        overlays = {
            PromptDialog(show = confirmClear, title = msg(R.string.ui_clear_all_logs),
                summary = msg(R.string.ui_this_also_removes_entries_outside_the_current_filt),
                renderInRootScaffold = true, onDismissRequest = { confirmClear = false }) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { confirmClear = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_clear)) {
                        TraceLogger.clearLogs(context)
                        confirmClear = false
                        rev++
                        scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_logs_cleared)) }
                    },
                )
            }
        },
        actions = {
            IconButton(onClick = { rev++ }) {
                Icon(COUIIcons.Refresh, contentDescription = msg(R.string.ui_refresh), tint = colors.labelPrimary)
            }
            IconButton(onClick = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("MijiaDirectLogs", filtered.joinToString("\n")))
                scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_copied_entries, filtered.size)) }
            }) {
                Icon(COUIIcons.Copy, contentDescription = msg(R.string.ui_copy), tint = colors.labelPrimary)
            }
            IconButton(onClick = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { DiagExporter.exportDiagnosticZip(context) }
                    res.fold(
                        onSuccess = { exp ->
                            runCatching { context.startActivity(Intent.createChooser(DiagExporter.buildShareIntent(exp), msg(R.string.ui_share_diagnostics))) }
                        },
                        onFailure = { snackbarHostState.showSnackbar(msg(R.string.ui_export_failed, it.message)) },
                    )
                }
            }) {
                Icon(COUIIcons.Share, contentDescription = msg(R.string.ui_export_zip), tint = colors.labelPrimary)
            }
            IconButton(onClick = { confirmClear = true }) {
                Icon(COUIIcons.Delete, contentDescription = msg(R.string.ui_clear), tint = colors.labelPrimary)
            }
        },
    ) {
        item(key = "filter_bar") {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                TextField(
                    value = search,
                    onValueChange = { search = it },
                    label = msg(R.string.ui_filter_logs),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tags.forEach { (key, label) ->
                        Chip(
                            label = label,
                            selected = tagFilter == key,
                            onClick = { tagFilter = key },
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty_logs") {
                EmptyState(
                    title = msg(R.string.ui_no_logs),
                    subtitle = msg(R.string.ui_control_a_device_or_run_a_rule_to_see_logs),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                )
            }
        } else {
            item(key = "log_card") {
                Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                        filtered.forEach { line ->
                            Text(
                                text = line,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.labelSecondary,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
