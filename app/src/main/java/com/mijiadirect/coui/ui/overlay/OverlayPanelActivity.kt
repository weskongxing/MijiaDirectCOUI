package com.mijiadirect.coui.ui.overlay

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.tile.TileSlotManager
import com.mijiadirect.coui.ui.theme.MijiaDirectTheme

class OverlayPanelActivity : ComponentActivity() {
    private var targetDid by mutableStateOf<String?>(null)
    private var pendingSafetyConfirm by mutableStateOf<SafetyLockManager.PendingConfirmSlot?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (handleIncomingIntent(intent)) return
        val themeConfig = MijiaStore.getThemeConfig(this)
        applyTranslucentWindowBlur(themeConfig.materialBlurEnabled)
        setContent {
            MijiaDirectTheme(themeConfig = themeConfig) {
                OverlayPanelScreen(
                    initialTargetDid = targetDid,
                    initialSafetyConfirm = pendingSafetyConfirm,
                    onDismiss = { finishWithoutAnim() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val km = getSystemService(KeyguardManager::class.java)
        val isPrefs = intent.action == android.service.quicksettings.TileService.ACTION_QS_TILE_PREFERENCES ||
            intent.getBooleanExtra("mijia_from_qs_long_click", false)
        if (isPrefs) {
            if (km?.isKeyguardLocked == true) {
                km.requestDismissKeyguard(
                    this,
                    object : KeyguardManager.KeyguardDismissCallback() {
                        override fun onDismissSucceeded() {
                            if (!TileSlotManager.handleQsTilePreferencesIntent(this@OverlayPanelActivity, intent)) {
                                targetDid = intent.getStringExtra("target_did")
                            }
                        }

                        override fun onDismissCancelled() {
                            finishWithoutAnim()
                        }
                    },
                )
                return false
            }
            if (TileSlotManager.handleQsTilePreferencesIntent(this, intent)) {
                return true
            }
        }
        pendingSafetyConfirm = SafetyLockManager.consumePendingConfirm(intent)
        targetDid = intent.getStringExtra("target_did")?.takeIf { it.isNotBlank() }
        return false
    }

    private fun applyTranslucentWindowBlur(enabled: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val blur = enabled && windowManager.isCrossWindowBlurEnabled
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(if (blur) 0.14f else 0.32f)
        if (blur) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = (resources.displayMetrics.density * 12).toInt()
            }
        }
    }

    private fun finishWithoutAnim() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
