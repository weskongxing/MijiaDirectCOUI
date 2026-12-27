package com.mijiadirect.coui.ui.components

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.graphics.Bitmap
import com.mijiadirect.coui.xposed.mydevices.MyDevicesHook
import io.github.suqi8.coui.kmp.menu.OverlayIconDropdownMenu
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.icon.basic.More
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mijiadirect.coui.core.model.MijiaDevice
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ipc.CameraBridgeClient
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceTunerContent(
    device: MijiaDevice,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    onRequestSafetyConfirm: (MijiaDevice, Boolean?) -> Unit = { _, _ -> },
    onStatusMessage: (String) -> Unit = {},
) {
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    key(device.did, device.specType, device.isOnline) {
        val dark = COUITheme.colorScheme.isDark
        val composition = androidx.compose.runtime.rememberCompositionContext()
        var menu by remember { mutableStateOf<List<DropdownItem>>(emptyList()) }
        Column(modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(minWidth = 60.dp, minHeight = 40.dp,
                    insideMargin = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                    text = msg(R.string.ui_close), onClick = onClose)
                if (menu.isNotEmpty()) {
                    OverlayIconDropdownMenu(entry = DropdownEntry(menu)) {
                        Icon(COUIIcons.Basic.More, contentDescription = msg(R.string.ui_more_options))
                    }
                }
            }
            key(dark) {
                val session = remember {
                    MyDevicesHook.SheetSession(close = onClose,
                        changeVisibility = { key, label ->
                            MijiaStore.updateHiddenTunerSwitch(activity, device.did,
                                if (key == null) "clear" else "hide", key.orEmpty(), label)
                        },
                        live = { body ->
                            body.addView(androidx.compose.ui.platform.ComposeView(activity).apply {
                                setParentCompositionContext(composition)
                                setContent { CameraLiveStageCard(device, onStatusMessage) }
                            })
                        },
                        menu = { labels, choose ->
                            menu = labels.mapIndexed { index, label -> DropdownItem(label, onClick = { choose(index) }) }
                        },
                        confirm = { target ->
                            SafetyLockManager.isDeviceProtected(activity, device).also { protected ->
                                if (protected) onRequestSafetyConfirm(device, target)
                            }
                        })
                }
                DisposableEffect(session) {
                    onDispose { session.active = false; menu = emptyList() }
                }
                AndroidView(factory = { MyDevicesHook.bindAppSheet(activity, device.did, dark, session) },
                    modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun CameraLiveStageCard(
    device: MijiaDevice,
    onStatusMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles

    var zoomed by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(true) }
    var quality by remember(device.did) { mutableIntStateOf(MijiaStore.getCameraQuality(context, device.did)) }
    var showPtz by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf(msg(R.string.ui_connecting)) }
    var coverBitmap by remember(device.did) { mutableStateOf<Bitmap?>(null) }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    LaunchedEffect(device.did) {
        withContext(Dispatchers.IO) {
            CameraBridgeClient.fetchSnapshotBytes(context, device.baseDid)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                    withContext(Dispatchers.Main) { coverBitmap = bmp }
                }
            }
        }
    }

    DisposableEffect(device.did) {
        onDispose {
            scope.launch(Dispatchers.IO) { CameraBridgeClient.stopStream(context, device.baseDid) }
            activeSurface?.release()
            activeSurface = null
        }
    }

    Card(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoomed = !zoomed }) },
            ) {
                coverBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = msg(R.string.ui_camera_preview),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    val s = Surface(st)
                                    activeSurface = s
                                    scope.launch(Dispatchers.IO) {
                                        val ok = CameraBridgeClient.startStream(context, device, s, quality, muted)
                                        withContext(Dispatchers.Main) {
                                            statusLabel = if (ok) "LIVE" else msg(R.string.ui_live_view_unavailable)
                                        }
                                    }
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    activeSurface?.release()
                                    activeSurface = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                    if (statusLabel != "LIVE") statusLabel = "LIVE"
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val sc = if (zoomed) 1.85f else 1f
                            scaleX = sc
                            scaleY = sc
                        },
                )
                // Top HUD overlay
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusLabel,
                        style = styles.bodyS,
                        color = Color.White,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                    TextButton(
                        text = msg(R.string.ui_open_xiaomi_home),
                        onClick = {
                            if (!CameraBridgeClient.launchMijiaNativeDeviceDetail(context, device)) {
                                onStatusMessage(msg(R.string.ui_xiaomi_home_is_not_installed))
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip(
                    label = if (muted) msg(R.string.ui_mute) else msg(R.string.ui_sound),
                    selected = !muted,
                    onClick = {
                        muted = !muted
                        scope.launch(Dispatchers.IO) { CameraBridgeClient.setMute(device.baseDid, muted) }
                    },
                )
                val qualityText = when (quality) {
                    3 -> msg(R.string.ui_quality_hd)
                    1 -> msg(R.string.ui_quality_sd)
                    else -> msg(R.string.ui_quality_auto)
                }
                Chip(
                    label = qualityText,
                    selected = false,
                    onClick = {
                        quality = when (quality) {
                            0 -> 3
                            3 -> 1
                            else -> 0
                        }
                        MijiaStore.setCameraQuality(context, device.did, quality)
                        activeSurface?.let { s ->
                            scope.launch(Dispatchers.IO) { CameraBridgeClient.startStream(context, device, s, quality, muted) }
                        }
                    },
                )
                Chip(
                    label = msg(R.string.ui_pan_and_tilt),
                    selected = showPtz,
                    onClick = { showPtz = !showPtz },
                )
                Chip(
                    label = msg(R.string.ui_reconnect),
                    selected = false,
                    onClick = {
                        statusLabel = msg(R.string.ui_reconnecting)
                        activeSurface?.let { s ->
                            scope.launch(Dispatchers.IO) {
                                CameraBridgeClient.stopStream(context, device.baseDid)
                                val ok = CameraBridgeClient.startStream(context, device, s, quality, muted)
                                withContext(Dispatchers.Main) {
                                    statusLabel = if (ok) msg(R.string.ui_live_reconnected) else msg(R.string.ui_connection_failed)
                                }
                            }
                        }
                    },
                )
            }

            if (showPtz) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(msg(R.string.ui_left) to 1, msg(R.string.ui_up) to 3, msg(R.string.ui_down) to 4, msg(R.string.ui_right) to 2).forEach { (lbl, dir) ->
                        TextButton(
                            text = lbl,
                            onClick = {
                                scope.launch(Dispatchers.IO) { CameraBridgeClient.sendPtz(device.baseDid, dir) }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColors(),
                        )
                    }
                }
            }
        }
    }
}
