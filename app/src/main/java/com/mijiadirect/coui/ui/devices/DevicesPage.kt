package com.mijiadirect.coui.ui.devices

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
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
import com.mijiadirect.coui.ui.components.PromptDialog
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
    var closingTuner by remember { mutableStateOf(false) }
    var tunerDevice by remember { mutableStateOf<MijiaDevice?>(null) }
    var safetyConfirmTarget by remember { mutableStateOf<Pair<MijiaDevice, Boolean?>?>(null) }

    val searchState = rememberTopAppBarSearchState(active = searching)
    val pageListState = rememberLazyListState()

    val rooms = remember(devices) {
        devices.map { it.roomName.ifBlank { msg(R.string.ui_default_room) } }.distinct()
    }
    val filteredDevices = remember(devices, selectedRoom, favDids) {
        when (selectedRoom) {
            "ALL" -> devices
            "FAV" -> devices.filter { it.did in favDids }
            else -> devices.filter { it.roomName.ifBlank { msg(R.string.ui_default_room) } == selectedRoom }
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
                onSuccess = { msg(R.string.ui_synced_homes_devices_online, it.homeCount, it.deviceCount, it.onlineCount) },
                onFailure = { msg(R.string.ui_sync_failed_193, it.message) },
            )
            snackbarHostState.showSnackbar(msg)
        }
    }

    val onlineCount = devices.count { it.isOnline }
    val subtitle = if (auth.isAuthorized && devices.isNotEmpty()) {
        msg(R.string.ui_online_194, onlineCount, devices.size)
    } else {
        ""
    }

    CouiPageScaffold(
        title = msg(R.string.ui_mijia_direct),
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
                        Icon(COUIIcons.Refresh, contentDescription = msg(R.string.ui_sync_devices), tint = COUITheme.colorScheme.labelPrimary)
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
                cancelText = msg(R.string.ui_cancel),
                label = msg(R.string.ui_search_devices_rooms_or_models),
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
                                        title = if (xposedStatus.bound) msg(R.string.ui_module_active) else msg(R.string.ui_module_inactive),
                                        summary = if (xposedStatus.bound) {
                                            msg(R.string.ui_active_in_apps, xposedStatus.scope.size)
                                        } else {
                                            msg(R.string.ui_enable_the_module_and_select_scopes_in_lsposed)
                                        },
                                        endActions = {
                                            if (xposedStatus.bound && missingScope.isNotEmpty()) {
                                                TextButton(
                                                    text = msg(R.string.ui_grant_access),
                                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                                    onClick = {
                                                        MijiaDirectApp.xposedService?.requestScope(
                                                            missingScope,
                                                            object : XposedService.OnScopeEventListener {
                                                                override fun onScopeRequestApproved(approved: List<String>) {
                                                                    MijiaDirectApp.refreshXposedStatus()
                                                                    scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_approved_scopes, approved.joinToString())) }
                                                                }
                                                                override fun onScopeRequestFailed(message: String) {
                                                                    scope.launch { snackbarHostState.showSnackbar(msg(R.string.ui_access_failed, message)) }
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
                        PreferenceCategory(title = msg(R.string.ui_xiaomi_account))
                        Card(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                            CardListGroup {
                                item {
                                    ArrowPreference(
                                        title = if (auth.isAuthorized) {
                                            auth.nickname.ifBlank { msg(R.string.ui_signed_in) }
                                        } else {
                                            msg(R.string.ui_sign_in_to_xiaomi)
                                        },
                                        summary = if (auth.isAuthorized) {
                                            msg(R.string.ui_region_homes, auth.cloudServer.uppercase(), homes.size)
                                        } else {
                                            auth.lastError.ifBlank { msg(R.string.ui_sign_in_to_sync_homes_and_devices) }
                                        },
                                        onClick = {
                                            if (auth.isAuthorized) showLogout = true else showLoginChoice = true
                                        },
                                    )
                                }
                                item {
                                    val regionIdx = MijiaOAuthClient.SUPPORTED_REGIONS.indexOf(auth.cloudServer).coerceAtLeast(0)
                                    OverlayDropdownPreference(
                                        title = msg(R.string.ui_server_region),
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
                                        val desc = if (selectedHomeIds.isEmpty()) msg(R.string.ui_all_homes, homes.size) else msg(R.string.ui_selected_homes, selectedHomeIds.size, homes.size)
                                        ArrowPreference(
                                            title = msg(R.string.ui_visible_homes),
                                            summary = desc,
                                            onClick = { showHomeFilterDialog = true },
                                        )
                                    }
                                }
                                item {
                                    OverlayDropdownPreference(
                                        title = msg(R.string.ui_multi_button_switches),
                                        items = listOf(msg(R.string.ui_separate_channels), msg(R.string.ui_combined_only), msg(R.string.ui_both)),
                                        selectedIndex = multiGangMode,
                                        onSelectedIndexChange = { mode ->
                                            MijiaStore.setMultiGangMode(context, mode)
                                            rev++
                                        },
                                    )
                                }
                                item {
                                    ArrowPreference(
                                        title = msg(R.string.ui_lan_control),
                                        summary = if (MijiaStore.isLanMiotEnabled(context)) {
                                            msg(R.string.ui_enabled_available, lanDir.size)
                                        } else {
                                            msg(R.string.ui_off_220)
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
                            PreferenceCategory(title = msg(R.string.ui_smart_devices, filteredDevices.size))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Chip(label = msg(R.string.ui_all), selected = selectedRoom == "ALL", onClick = { selectedRoom = "ALL" })
                                if (favDids.isNotEmpty()) {
                                    Chip(label = msg(R.string.ui_favorites, favDids.size), selected = selectedRoom == "FAV", onClick = { selectedRoom = "FAV" })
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
                                                                    snackbarHostState.showSnackbar(msg(R.string.ui_control_failed, r.exceptionOrNull()?.message))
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
                                title = if (auth.isAuthorized) msg(R.string.ui_no_devices) else msg(R.string.ui_not_signed_in),
                                subtitle = if (auth.isAuthorized) msg(R.string.ui_tap_refresh_to_sync) else msg(R.string.ui_tap_above_to_sign_in),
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
                                title = if (query.isBlank()) msg(R.string.ui_search_devices) else msg(R.string.ui_no_matches),
                                subtitle = msg(R.string.ui_search_by_device_room_or_model),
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
                                                                    snackbarHostState.showSnackbar(msg(R.string.ui_control_failed, r.exceptionOrNull()?.message))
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
            PromptDialog(
                show = showLoginChoice,
                title = msg(R.string.ui_sign_in_to_xiaomi),
                summary = msg(R.string.ui_sign_in_method),
                renderInRootScaffold = true,
                onDismissRequest = { showLoginChoice = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_browser)) {
                        showLoginChoice = false
                        val url = MijiaOAuthClient.buildAuthorizeUrl(context)
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        showPasteCodeDialog = true
                    },
                    positive = DialogButtonBarAction(msg(R.string.ui_in_app), recommended = true) {
                        showLoginChoice = false
                        showWebViewLogin = true
                    },
                )
            }

            PanelDialog(
                show = showPasteCodeDialog,
                title = msg(R.string.ui_paste_callback_link),
                summary = msg(R.string.ui_sign_in_through_a_browser_and_paste_the_redirect_u),
                renderInRootScaffold = true,
                onDismissRequest = { showPasteCodeDialog = false },
            ) {
                TextField(
                    value = pasteCodeInput,
                    onValueChange = { pasteCodeInput = it },
                    label = msg(R.string.ui_callback_url_or_code),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                )
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showPasteCodeDialog = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_authorize), recommended = true) {
                        val raw = pasteCodeInput
                        showPasteCodeDialog = false
                        pasteCodeInput = ""
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { MijiaOAuthClient.exchangeAuthCode(context, raw) }
                            rev++
                            if (r.isSuccess) {
                                triggerCloudSync()
                            } else {
                                snackbarHostState.showSnackbar(msg(R.string.ui_authorization_failed, r.exceptionOrNull()?.message))
                            }
                        }
                    },
                )
            }

            OverlayBottomSheet(
                show = showWebViewLogin,
                title = msg(R.string.ui_xiaomi_sign_in),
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
                                snackbarHostState.showSnackbar(msg(R.string.ui_authorization_failed, r.exceptionOrNull()?.message))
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

            PromptDialog(
                show = showLogout, title = msg(R.string.ui_sign_out_of_xiaomi),
                summary = msg(R.string.ui_device_space_and_breeno_will_lose_access_to_your_d),
                renderInRootScaffold = true, onDismissRequest = { showLogout = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showLogout = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_sign_out)) {
                        MijiaStore.clearAuth(context)
                        showLogout = false
                        rev++
                    },
                )
            }

            PanelDialog(
                show = showHomeFilterDialog,
                title = msg(R.string.ui_visible_homes),
                summary = msg(R.string.ui_choose_homes_for_the_device_list_and_panel),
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
                        title = msg(R.string.ui_all_homes_245), checked = draft == ids,
                        onCheckedChange = { draft = if (it) ids else emptySet() },
                    )
                    homes.forEach { h ->
                        CheckboxPreference(
                            title = h.name,
                            summary = (if (h.isShared) msg(R.string.ui_shared) else "") +
                                msg(R.string.ui_rooms_devices, h.rooms.size, counts[h.id] ?: 0),
                            checked = h.id in draft,
                            onCheckedChange = { draft = if (it) draft + h.id else draft - h.id },
                        )
                    }
                    if (draft.isEmpty()) Text(text = msg(R.string.ui_select_at_least_one_home), modifier = Modifier.padding(start = 16.dp))
                }
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { showHomeFilterDialog = false },
                    positive = DialogButtonBarAction(msg(R.string.ui_ok), recommended = true, enabled = draft.isNotEmpty()) {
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
                title = msg(R.string.ui_lan_control),
                summary = msg(R.string.ui_prefer_lan_and_fall_back_to_cloud_if_needed),
                renderInRootScaffold = true,
                onDismissRequest = { showLanDialog = false },
            ) {
                var lanEnabled by remember(showLanDialog) { mutableStateOf(MijiaStore.isLanMiotEnabled(context)) }
                Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                    CardListGroup {
                        item {
                            SwitchPreference(
                                title = msg(R.string.ui_enable_lan_control),
                                summary = msg(R.string.ui_devices_available, lanDir.size),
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
                    negative = DialogButtonBarAction(msg(R.string.ui_reset_cooldown_and_refresh)) {
                        LanMiotClient.clearCooldowns()
                        showLanDialog = false
                        triggerCloudSync()
                    },
                    positive = DialogButtonBarAction(msg(R.string.ui_done), recommended = true) { showLanDialog = false },
                )
            }

            com.mijiadirect.coui.ui.components.SheetBlur(tunerDevice != null && !closingTuner)
            OverlayBottomSheet(
                show = tunerDevice != null && !closingTuner,
                onDismissFinished = {
                    if (closingTuner) { tunerDevice = null; closingTuner = false; rev++ }
                },
                title = null,
                showInMaxHeight = true,
                renderInRootScaffold = true,
                onDismissRequest = { closingTuner = true },
            ) {
                tunerDevice?.let { dev ->
                    DeviceTunerContent(
                        onClose = { closingTuner = true },
                        device = dev,
                        onRequestSafetyConfirm = { d, t -> safetyConfirmTarget = d to t },
                        onStatusMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                    )
                }
            }

            PromptDialog(
                show = safetyConfirmTarget != null,
                title = msg(R.string.ui_safety_lock),
                summary = safetyConfirmTarget?.let { (d, target) ->
                    val act = if (target == true) msg(R.string.ui_turn_on) else msg(R.string.ui_turn_off)
                    msg(R.string.ui_confirm_action, act, d.name)
                },
                renderInRootScaffold = true,
                onDismissRequest = { safetyConfirmTarget = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(msg(R.string.ui_cancel)) { safetyConfirmTarget = null },
                    positive = null,
                    neutral = DialogButtonBarAction(msg(R.string.ui_confirm)) {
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
                    contentDescription = msg(R.string.ui_favorite),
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
                text = msg(R.string.ui_retry),
                onClick = {
                    errorMsg = null
                    captured = false
                    webViewRef?.loadUrl(authUrl)
                },
            )
            TextButton(
                text = msg(R.string.ui_clear_cache),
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
                text = msg(R.string.ui_use_browser),
                onClick = onSwitchToBrowser,
            )
            if (progress in 1..99) {
                Text(
                    text = msg(R.string.ui_loading, progress),
                    style = styles.bodyS,
                    color = colors.labelSecondary,
                )
            }
        }

        errorMsg?.let { err ->
            Text(
                text = msg(R.string.ui_loading_264, err),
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
                                        errorMsg = "${error?.description ?: msg(R.string.ui_network_error)} (${error?.errorCode})"
                                    }
                                }
                            }

                            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                errorMsg = msg(R.string.ui_ssl_verification_failed)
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
