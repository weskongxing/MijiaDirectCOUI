package com.mijiadirect.coui.ui.devices

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mijiadirect.coui.MijiaDirectApp
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.net.LanMiotClient
import com.mijiadirect.coui.core.net.MijiaCloudClient
import com.mijiadirect.coui.core.net.MijiaOAuthClient
import com.mijiadirect.coui.core.spec.RichTunerBuilder
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ui.components.DeviceTunerContent
import com.mijiadirect.coui.ui.theme.CouiPageScaffold
import com.mijiadirect.coui.ui.theme.CouiTopBarStyle
import com.mijiadirect.coui.ui.theme.couiPageScroll
import com.mijiadirect.coui.ui.theme.isWideWindow
import io.github.libxposed.service.XposedService
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.SnackbarHostState
import io.github.suqi8.coui.kmp.basic.Switch
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.basic.TopAppBarSearchBar
import io.github.suqi8.coui.kmp.basic.rememberTopAppBarSearchState
import io.github.suqi8.coui.kmp.basic.topAppBarSearchContent
import io.github.suqi8.coui.kmp.basic.topAppBarSearchResults
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Favorites
import io.github.suqi8.coui.kmp.icon.extended.FavoritesFill
import io.github.suqi8.coui.kmp.icon.extended.Refresh
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet
import com.mijiadirect.coui.ui.components.PanelDialog
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.CheckboxPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DevicesPage(
    bottomBarPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val xposedStatus by MijiaDirectApp.xposedStatus.collectAsState()

    var rev by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val prefs = MijiaStore.prefs(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == MijiaStore.KEY_DEVICES_JSON || key == MijiaStore.KEY_HOMES_JSON) rev++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val auth = remember(rev) { MijiaStore.getAuthState(context) }
    val homes = remember(rev) { MijiaStore.getHomes(context) }
    val devices = remember(rev) { MijiaStore.getVisibleDevices(context) }
    val favDids = remember(rev) { MijiaStore.getFavoriteDids(context).toSet() }
    val powerMap = remember(rev) { MijiaStore.getKnownPowerStates(context) }
    val lanDir = remember(rev) { MijiaStore.getLanDirectory(context) }
    val multiGangMode = remember(rev) { MijiaStore.getMultiGangMode(context) }
    val selectedHomeIds = remember(rev) { MijiaStore.getSelectedHomeIds(context) }

    var syncing by remember { mutableStateOf(false) }
    var selectedRoom by rememberSaveable { mutableStateOf("ALL") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    var showLoginChoice by remember { mutableStateOf(false) }
    var showWebViewLogin by remember { mutableStateOf(false) }
    var showPasteCodeDialog by remember { mutableStateOf(false) }
    var pasteCodeInput by remember { mutableStateOf("") }
    var showLogout by remember { mutableStateOf(false) }
    var showHomeFilterDialog by remember { mutableStateOf(false) }
    var showLanDialog by remember { mutableStateOf(false) }
    var tunerDevice by remember { mutableStateOf<MijiaDevice?>(null) }
    var safetyConfirmTarget by remember { mutableStateOf<Pair<MijiaDevice, Boolean?>?>(null) }

    val searchState = rememberTopAppBarSearchState(active = searching)
    val pageListState = rememberLazyListState()

    val rooms = remember(devices) {
        devices.map { it.roomName.ifBlank { "默认房间" } }.distinct()
    }
    val filteredDevices = remember(devices, selectedRoom, favDids) {
        when (selectedRoom) {
            "ALL" -> devices
            "FAV" -> devices.filter { it.did in favDids }
            else -> devices.filter { it.roomName.ifBlank { "默认房间" } == selectedRoom }
        }
    }
    val searchResults = remember(devices, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else devices.filter {
            it.name.lowercase().contains(q) ||
                it.roomName.lowercase().contains(q) ||
                it.model.lowercase().contains(q) ||
                it.did.lowercase().contains(q)
        }
    }

    fun triggerCloudSync() {
        if (syncing) return
        scope.launch {
            syncing = true
            val res = withContext(Dispatchers.IO) {
                val s = MijiaCloudClient.syncHomesAndDevices(context)
                if (s.isSuccess) {
                    MijiaCloudClient.syncPowerStates(context, MijiaStore.getVisibleDevices(context))
                    MijiaCloudClient.fetchManualScenes(context, force = false)
                }
                s
            }
            syncing = false
            rev++
            val msg = res.fold(
                onSuccess = { "同步成功：${it.homeCount} 家庭，${it.deviceCount} 设备（${it.onlineCount} 在线）" },
                onFailure = { "同步失败：${it.message}" },
            )
            snackbarHostState.showSnackbar(msg)
        }
    }

    val onlineCount = devices.count { it.isOnline }
    val subtitle = if (auth.isAuthorized && devices.isNotEmpty()) {
        "在线 $onlineCount / 共 ${devices.size} 台"
    } else {
        ""
    }

    CouiPageScaffold(
        title = "米家直连",
        modifier = modifier,
        subtitle = subtitle,
        topBarStyle = CouiTopBarStyle.SettingsHome,
        wide = isWideWindow(),
        extraBottomPadding = bottomBarPadding,
        delegateOverlaysToParent = true,
        snackbarHostState = snackbarHostState,
        topBarSearchState = searchState,
        actions = {
            if (auth.isAuthorized) {
                IconButton(onClick = { triggerCloudSync() }) {
                    if (syncing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        Icon(COUIIcons.Refresh, contentDescription = "同步设备", tint = COUITheme.colorScheme.labelPrimary)
                    }
                }
            }
        },
        topBarBottomContent = {
            TopAppBarSearchBar(
                query = query,
                onQueryChange = { query = it },
                expanded = searching,
                onExpandedChange = {
                    searching = it
                    if (!it) query = ""
                },
                cancelText = "取消",
                label = "搜索设备、房间或型号",
            )
        },
    ) { pageScope ->
        Box(Modifier.fillMaxSize()) {
            if (searchState.isContentVisible) {
                LazyColumn(
                    state = pageListState,
                    modifier = Modifier.couiPageScroll(pageScope).topAppBarSearchContent(searchState),
                    contentPadding = pageScope.contentPadding,
                ) {
                    // 1. LSPosed XposedService Live Status Card
                    item(key = "xposed_status") {
                        val missingScope = MijiaDirectApp.RECOMMENDED_SCOPE.filter { it !in xposedStatus.scope }
                        Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                            CardListGroup {
                                item {
                                    BasicComponent(
                                        title = if (xposedStatus.bound) "模块已激活" else "模块未激活",
                                        summary = if (xposedStatus.bound) {
                                            "已生效 ${xposedStatus.scope.size} 个应用"
                                        } else {
                                            "请在 LSPosed 中启用模块并勾选作用域"
                                        },
                                        endActions = {
                                            if (xposedStatus.bound && missingScope.isNotEmpty()) {
                                                TextButton(
                                                    text = "一键授权",
                                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                                    onClick = {
                                                        MijiaDirectApp.xposedService?.requestScope(
                                                            missingScope,
                                                            object : XposedService.OnScopeEventListener {
                                                                override fun onScopeRequestApproved(approved: List<String>) {
                                                                    MijiaDirectApp.refreshXposedStatus()
                                                                    scope.launch { snackbarHostState.showSnackbar("已授权作用域：${approved.joinToString()}") }
                                                                }
                                                                override fun onScopeRequestFailed(message: String) {
                                                                    scope.launch { snackbarHostState.showSnackbar("授权请求失败：$message") }
                                                                }
                                                            },
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                        onClick = { MijiaDirectApp.refreshXposedStatus() },
                                    )
                                }
                            }
                        }
                    }

                    // 2. Xiaomi Account & Connection Options Card
                    item(key = "account_card") {
                        PreferenceCategory(title = "小米账号")
                        Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                            CardListGroup {
                                item {
                                    BasicComponent(
                                        title = if (auth.isAuthorized) {
                                            auth.nickname.ifBlank { "已登录" }
                                        } else {
                                            "登录小米账号"
                                        },
                                        summary = if (auth.isAuthorized) {
                                            "节点 ${auth.cloudServer.uppercase()} · ${homes.size} 个家庭"
                                        } else {
                                            auth.lastError.ifBlank { "登录后同步米家家庭与设备" }
                                        },
                                        endActions = {
                                            TextButton(
                                                text = if (auth.isAuthorized) "退出" else "登录",
                                                modifier = Modifier.width(76.dp),
                                                colors = if (auth.isAuthorized) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColorsPrimary(),
                                                onClick = {
                                                    if (auth.isAuthorized) {
                                                        showLogout = true
                                                    } else {
                                                        showLoginChoice = true
                                                    }
                                                },
                                            )
                                        },
                                        onClick = { if (!auth.isAuthorized) showLoginChoice = true },
                                    )
                                }
                                item {
                                    val regionIdx = MijiaOAuthClient.SUPPORTED_REGIONS.indexOf(auth.cloudServer).coerceAtLeast(0)
                                    OverlayDropdownPreference(
                                        title = "服务器节点",
                                        items = MijiaOAuthClient.SUPPORTED_REGIONS.map { it.uppercase() },
                                        selectedIndex = regionIdx,
                                        onSelectedIndexChange = { idx ->
                                            MijiaStore.setCloudServer(context, MijiaOAuthClient.SUPPORTED_REGIONS[idx])
                                            rev++
                                        },
                                    )
                                }
                                if (homes.size > 1) {
                                    item {
                                        val desc = if (selectedHomeIds.isEmpty()) "全部家庭 (${homes.size})" else "已选 ${selectedHomeIds.size}/${homes.size} 个家庭"
                                        ArrowPreference(
                                            title = "显示的家庭",
                                            summary = desc,
                                            onClick = { showHomeFilterDialog = true },
                                        )
                                    }
                                }
                                item {
                                    OverlayDropdownPreference(
                                        title = "多键开关显示",
                                        items = listOf("拆分独立分路", "仅合并主卡", "同时显示"),
                                        selectedIndex = multiGangMode,
                                        onSelectedIndexChange = { mode ->
                                            MijiaStore.setMultiGangMode(context, mode)
                                            rev++
                                        },
                                    )
                                }
                                item {
                                    ArrowPreference(
                                        title = "局域网直控",
                                        summary = if (MijiaStore.isLanMiotEnabled(context)) {
                                            "已开启（${lanDir.size} 台可用）"
                                        } else {
                                            "已关闭"
                                        },
                                        onClick = { showLanDialog = true },
                                    )
                                }
                            }
                        }
                    }

                    // 3. Room Filter Chips + Device List
                    if (devices.isNotEmpty()) {
                        item(key = "room_strip") {
                            PreferenceCategory(title = "智能设备 (${filteredDevices.size})")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Chip(label = "全部", selected = selectedRoom == "ALL", onClick = { selectedRoom = "ALL" })
                                if (favDids.isNotEmpty()) {
                                    Chip(label = "常用 (${favDids.size})", selected = selectedRoom == "FAV", onClick = { selectedRoom = "FAV" })
                                }
                                rooms.forEach { room ->
                                    Chip(label = room, selected = selectedRoom == room, onClick = { selectedRoom = room })
                                }
                            }
                        }

                        item(key = "device_list_card") {
                            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                                CardListGroup {
                                    filteredDevices.forEach { dev ->
                                        item {
                                            DeviceListRow(
                                                dev = dev,
                                                isFav = dev.did in favDids,
                                                powerOn = powerMap[dev.did],
                                                onToggleFav = {
                                                    MijiaStore.toggleFavoriteDid(context, dev.did)
                                                    rev++
                                                },
                                                onTogglePower = { target ->
                                                    if (SafetyLockManager.isDeviceProtected(context, dev)) {
                                                        safetyConfirmTarget = dev to target
                                                    } else {
                                                        scope.launch(Dispatchers.IO) {
                                                            val r = MijiaCloudClient.controlDevicePower(context, dev, target)
                                                            withContext(Dispatchers.Main) {
                                                                rev++
                                                                if (r.isFailure) {
                                                                    snackbarHostState.showSnackbar("控制失败：${r.exceptionOrNull()?.message}")
                                                                }
                                                            }
                                                        }
                                                    }
                                                },
                                                onOpenTuner = { tunerDevice = dev },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "empty_devices") {
                            EmptyState(
                                title = if (auth.isAuthorized) "暂无设备" else "未登录小米账号",
                                subtitle = if (auth.isAuthorized) "点击右上角刷新同步设备" else "点击上方按钮登录",
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            )
                        }
                    }

                    item(key = "tail_spacer") { Spacer(Modifier.height(32.dp)) }
                }
            }

            if (searchState.isResultsVisible) {
                LazyColumn(
                    modifier = Modifier.couiPageScroll(pageScope).topAppBarSearchResults(searchState),
                    contentPadding = pageScope.contentPadding,
                ) {
                    if (searchResults.isEmpty()) {
                        item {
                            EmptyState(
                                title = if (query.isBlank()) "搜索设备" else "未找到匹配设备",
                                subtitle = "支持设备名、房间或型号",
                                modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            )
                        }
                    } else {
                        item {
                            Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                                CardListGroup {
                                    searchResults.forEach { dev ->
                                        item {
                                            DeviceListRow(
                                                dev = dev,
                                                isFav = dev.did in favDids,
                                                powerOn = powerMap[dev.did],
                                                onToggleFav = {
                                                    MijiaStore.toggleFavoriteDid(context, dev.did)
                                                    rev++
                                                },
                                                onTogglePower = { target ->
                                                    if (SafetyLockManager.isDeviceProtected(context, dev)) {
                                                        safetyConfirmTarget = dev to target
                                                    } else {
                                                        scope.launch(Dispatchers.IO) {
                                                            val r = MijiaCloudClient.controlDevicePower(context, dev, target)
                                                            withContext(Dispatchers.Main) {
                                                                rev++
                                                                if (r.isFailure) {
                                                                    snackbarHostState.showSnackbar("控制失败：${r.exceptionOrNull()?.message}")
                                                                }
                                                            }
                                                        }
                                                    }
                                                },
                                                onOpenTuner = {
                                                    searching = false
                                                    tunerDevice = dev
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

            // --- Overlays (all inside Scaffold so COUI 17 material blur works automatically!) ---
            PanelDialog(
                show = showLoginChoice,
                title = "登录小米账号",
                summary = "选择登录方式",
                renderInRootScaffold = true,
                onDismissRequest = { showLoginChoice = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("浏览器登录") {
                        showLoginChoice = false
                        val url = MijiaOAuthClient.buildAuthorizeUrl(context)
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        showPasteCodeDialog = true
                    },
                    positive = DialogButtonBarAction("应用内登录", recommended = true) {
                        showLoginChoice = false
                        showWebViewLogin = true
                    },
                )
            }

            PanelDialog(
                show = showPasteCodeDialog,
                title = "粘贴回调链接",
                summary = "在浏览器登录后复制跳转地址并粘贴到下方",
                renderInRootScaffold = true,
                onDismissRequest = { showPasteCodeDialog = false },
            ) {
                TextField(
                    value = pasteCodeInput,
                    onValueChange = { pasteCodeInput = it },
                    label = "回调 URL 或 code",
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showPasteCodeDialog = false },
                    positive = DialogButtonBarAction("完成授权", recommended = true) {
                        val raw = pasteCodeInput
                        showPasteCodeDialog = false
                        pasteCodeInput = ""
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { MijiaOAuthClient.exchangeAuthCode(context, raw) }
                            rev++
                            if (r.isSuccess) {
                                triggerCloudSync()
                            } else {
                                snackbarHostState.showSnackbar("授权失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    },
                )
            }

            OverlayBottomSheet(
                show = showWebViewLogin,
                title = "小米账号登录",
                showInMaxHeight = false,
                draggable = false,
                enableNestedScroll = false,
                renderInRootScaffold = true,
                onDismissRequest = { showWebViewLogin = false },
            ) {
                OAuthWebViewSheet(
                    onCodeCaptured = { callbackUrl ->
                        showWebViewLogin = false
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { MijiaOAuthClient.exchangeAuthCode(context, callbackUrl) }
                            rev++
                            if (r.isSuccess) {
                                triggerCloudSync()
                            } else {
                                snackbarHostState.showSnackbar("授权失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    },
                    onSwitchToBrowser = {
                        showWebViewLogin = false
                        val url = MijiaOAuthClient.buildAuthorizeUrl(context)
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        showPasteCodeDialog = true
                    },
                )
            }

            PanelDialog(
                show = showLogout, title = "退出小米账号？",
                summary = "退出后，设备空间和小布将无法读取或控制米家设备。",
                renderInRootScaffold = true, onDismissRequest = { showLogout = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showLogout = false },
                    positive = DialogButtonBarAction("退出登录") {
                        MijiaStore.clearAuth(context)
                        showLogout = false
                        rev++
                    },
                )
            }

            PanelDialog(
                show = showHomeFilterDialog,
                title = "显示的家庭",
                summary = "选择要在设备列表和悬浮面板中显示的家庭",
                renderInRootScaffold = true,
                onDismissRequest = { showHomeFilterDialog = false },
            ) {
                val ids = homes.map { it.id }.toSet()
                val counts = remember(rev) { MijiaStore.getAllRawDevices(context)
                    .distinctBy { it.baseDid }.groupingBy { it.homeId }.eachCount() }
                var draft by remember(showHomeFilterDialog, ids) {
                    mutableStateOf(selectedHomeIds.intersect(ids).ifEmpty { ids })
                }
                Column(Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    CheckboxPreference(
                        title = "全部家庭", checked = draft == ids,
                        onCheckedChange = { draft = if (it) ids else emptySet() },
                    )
                    homes.forEach { h ->
                        CheckboxPreference(
                            title = h.name,
                            summary = (if (h.isShared) "共享家庭 · " else "") +
                                "${h.rooms.size} 个房间 · ${counts[h.id] ?: 0} 台设备",
                            checked = h.id in draft,
                            onCheckedChange = { draft = if (it) draft + h.id else draft - h.id },
                        )
                    }
                    if (draft.isEmpty()) Text(text = "请至少选择一个家庭", modifier = Modifier.padding(start = 16.dp))
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { showHomeFilterDialog = false },
                    positive = DialogButtonBarAction("确定", recommended = true, enabled = draft.isNotEmpty()) {
                        if (draft.isNotEmpty()) {
                            MijiaStore.setSelectedHomeIds(context, if (draft == ids) emptySet() else draft)
                            selectedRoom = "ALL"
                            showHomeFilterDialog = false
                            rev++
                        }
                    },
                )
            }

            PanelDialog(
                show = showLanDialog,
                title = "局域网直控",
                summary = "同一局域网下优先本地直连，失败自动切回云端。",
                renderInRootScaffold = true,
                onDismissRequest = { showLanDialog = false },
            ) {
                var lanEnabled by remember(showLanDialog) { mutableStateOf(MijiaStore.isLanMiotEnabled(context)) }
                Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                    CardListGroup {
                        item {
                            SwitchPreference(
                                title = "启用局域网直控",
                                summary = "当前可用 ${lanDir.size} 台设备",
                                checked = lanEnabled,
                                onCheckedChange = {
                                    lanEnabled = it
                                    MijiaStore.setLanMiotEnabled(context, it)
                                    rev++
                                },
                            )
                        }
                    }
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction("清除冷却并刷新") {
                        LanMiotClient.clearCooldowns()
                        showLanDialog = false
                        triggerCloudSync()
                    },
                    positive = DialogButtonBarAction("完成", recommended = true) { showLanDialog = false },
                )
            }

            OverlayBottomSheet(
                show = tunerDevice != null,
                title = tunerDevice?.name ?: "设备调参",
                showInMaxHeight = true,
                renderInRootScaffold = true,
                onDismissRequest = { tunerDevice = null },
            ) {
                tunerDevice?.let { dev ->
                    DeviceTunerContent(
                        device = dev,
                        onRequestSafetyConfirm = { d, t -> safetyConfirmTarget = d to t },
                        onStatusMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                        onStateMutated = { rev++ },
                    )
                }
            }

            PanelDialog(
                show = safetyConfirmTarget != null,
                title = "安全锁确认",
                summary = safetyConfirmTarget?.let { (d, target) ->
                    val act = if (target == true) "开启" else "关闭"
                    "确认${act}「${d.name}」？"
                },
                renderInRootScaffold = true,
                onDismissRequest = { safetyConfirmTarget = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction("取消") { safetyConfirmTarget = null },
                    positive = null,
                    neutral = DialogButtonBarAction("确认执行") {
                        val (d, target) = safetyConfirmTarget ?: return@DialogButtonBarAction
                        safetyConfirmTarget = null
                        scope.launch(Dispatchers.IO) {
                            MijiaCloudClient.controlDevicePower(context, d, target)
                            withContext(Dispatchers.Main) { rev++ }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DeviceListRow(
    dev: MijiaDevice,
    isFav: Boolean,
    powerOn: Boolean?,
    onToggleFav: () -> Unit,
    onTogglePower: (Boolean) -> Unit,
    onOpenTuner: () -> Unit,
) {
    val context = LocalContext.current
    val hasPower = RichTunerBuilder.hasCachedPower(context, dev)
    val subtitle = RichTunerBuilder.formatMainAppDeviceSubtitle(context, dev, powerOn.takeIf { hasPower })
    BasicComponent(
        title = dev.name,
        summary = subtitle,
        startAction = {
            IconButton(onClick = onToggleFav) {
                Icon(
                    imageVector = if (isFav) COUIIcons.FavoritesFill else COUIIcons.Favorites,
                    contentDescription = "收藏",
                    tint = if (isFav) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        endActions = {
            if (hasPower && dev.isOnline) {
                Switch(
                    checked = powerOn == true,
                    onCheckedChange = onTogglePower,
                )
            }
        },
        onClick = onOpenTuner,
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OAuthWebViewSheet(
    onCodeCaptured: (String) -> Unit,
    onSwitchToBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var captured by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val authUrl = remember { MijiaOAuthClient.buildAuthorizeUrl(context) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                text = "刷新重试",
                onClick = {
                    errorMsg = null
                    captured = false
                    webViewRef?.loadUrl(authUrl)
                },
            )
            TextButton(
                text = "清除缓存",
                onClick = {
                    errorMsg = null
                    captured = false
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    webViewRef?.clearCache(true)
                    webViewRef?.loadUrl(authUrl)
                },
            )
            TextButton(
                text = "改用浏览器",
                onClick = onSwitchToBrowser,
            )
            if (progress in 1..99) {
                Text(
                    text = "加载中 $progress%",
                    style = styles.bodyS,
                    color = colors.labelSecondary,
                )
            }
        }

        errorMsg?.let { err ->
            Text(
                text = "加载提示：$err",
                style = styles.bodyS,
                color = colors.error,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(500.dp)
                .clip(RoundedCornerShape(16.dp)),
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            javaScriptCanOpenWindowsAutomatically = true
                            setSupportMultipleWindows(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        }
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            private fun checkUrl(url: String?): Boolean {
                                if (url != null && url.startsWith(MijiaOAuthClient.REDIRECT_URI, ignoreCase = true)) {
                                    stopLoading()
                                    if (!captured) {
                                        captured = true
                                        onCodeCaptured(url)
                                    }
                                    return true
                                }
                                return false
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: return false
                                if (checkUrl(u)) return true
                                // Block custom app schemes (e.g. miaccount://, intent://) so WebView stays on web OAuth
                                if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                errorMsg = null
                                checkUrl(url)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    val failedUrl = request.url?.toString().orEmpty()
                                    if (!failedUrl.startsWith(MijiaOAuthClient.REDIRECT_URI, ignoreCase = true)) {
                                        errorMsg = "${error?.description ?: "网络异常"} (${error?.errorCode})"
                                    }
                                }
                            }

                            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                errorMsg = "SSL 证书校验失败"
                                handler?.cancel()
                            }
                        }
                        loadUrl(authUrl)
                        webViewRef = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
