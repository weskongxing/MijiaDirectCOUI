package com.mijiadirect.coui.ui.safety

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

    val tags = listOf("ALL" to "全部", "XposedService" to "Xposed", "Voice" to "语音", "HomeAuto" to "自动化", "Scene" to "场景", "Security" to "安全", "Camera" to "摄像机")

    CouiPage(
        title = "运行日志",
        modifier = modifier,
        subtitle = "共 ${filtered.size} 条",
        onBack = onBack,
        topBarStyle = CouiTopBarStyle.Small,
        snackbarHostState = snackbarHostState,
        overlays = {
            PromptDialog(show = confirmClear, title = "清空全部日志？",
                summary = "将删除全部运行记录，包括当前筛选范围以外的日志。",
                renderInRootScaffold = true, onDismissRequest = { confirmClear = false }) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { confirmClear = false },
                    positive = DialogButtonBarAction("清空") {
                        TraceLogger.clearLogs(context)
                        confirmClear = false
                        rev++
                        scope.launch { snackbarHostState.showSnackbar("已清空追踪日志") }
                    },
                )
            }
        },
        actions = {
            IconButton(onClick = { rev++ }) {
                Icon(COUIIcons.Refresh, contentDescription = "刷新", tint = colors.labelPrimary)
            }
            IconButton(onClick = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("MijiaDirectLogs", filtered.joinToString("\n")))
                scope.launch { snackbarHostState.showSnackbar("已复制 ${filtered.size} 条日志到剪贴板") }
            }) {
                Icon(COUIIcons.Copy, contentDescription = "复制", tint = colors.labelPrimary)
            }
            IconButton(onClick = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { DiagExporter.exportDiagnosticZip(context) }
                    res.fold(
                        onSuccess = { exp ->
                            runCatching { context.startActivity(Intent.createChooser(DiagExporter.buildShareIntent(exp), "分享诊断日志")) }
                        },
                        onFailure = { snackbarHostState.showSnackbar("导出失败：${it.message}") },
                    )
                }
            }) {
                Icon(COUIIcons.Share, contentDescription = "导出 ZIP", tint = colors.labelPrimary)
            }
            IconButton(onClick = { confirmClear = true }) {
                Icon(COUIIcons.Delete, contentDescription = "清空", tint = colors.labelPrimary)
            }
        },
    ) {
        item(key = "filter_bar") {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                TextField(
                    value = search,
                    onValueChange = { search = it },
                    label = "按关键词过滤日志内容",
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
                    title = "暂无日志",
                    subtitle = "触发控制或联动后将在此显示",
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
