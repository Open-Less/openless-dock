package com.openless.dock.platform

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.openless.dock.R
import com.openless.dock.bridge.CompanionLinkMode
import com.openless.dock.bridge.OpenLessAndroidBridge
import com.openless.dock.data.ConfigStore
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.DictationState
import com.openless.dock.model.DockButtonKind
import com.openless.dock.model.DockConfig
import com.openless.dock.model.DockGeometry
import com.openless.dock.model.DockStrings
import com.openless.dock.model.HoldReleaseDecision
import com.openless.dock.model.VoiceTouchPolicy
import com.openless.dock.ui.DockGlyphs
import com.openless.dock.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Non-activating TYPE_APPLICATION_OVERLAY foreground service rendering the shadowless
 * matte-graphite OpenLess Dock capsule and flush 24x56dp screen-edge ear.
 */
class DockOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private var overlayView: DockCanvasView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var isOverlayAttached = false

    private var currentConfig: DockConfig = DockConfig()
    private var currentDictation: DictationState = DictationState.Idle
    private var currentHasEditableFocus: Boolean = false
    private var isIdleDimmed: Boolean = false
    private var isDraggingNow: Boolean = false
    private var pendingSnapAnimation: Boolean = false
    private var inFlightPolishOpId: Long = 0L
    private var polishOwnedProcessingState: Boolean = false
    private var pendingDeferredHoldStop: Boolean = false

    private var snapAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var pulsePhase: Float = 0f

    private val idleDimRunnable = Runnable {
        if (currentConfig.idleDimEnabled && currentDictation == DictationState.Idle && !isDraggingNow) {
            isIdleDimmed = true
            applyEffectiveAlpha()
        }
    }

    private val standaloneProcessingResetRunnable = Runnable {
        if (OpenLessAndroidBridge.isVerifiedCompanionInstalled(this) ||
            OpenLessAndroidBridge.dictationState.value != DictationState.Processing
        ) {
            return@Runnable
        }
        if (inFlightPolishOpId != 0L) {
            // Re-arm instead of dropping while standalone polish is still running
            scheduleStandaloneProcessingReset()
            return@Runnable
        }
        OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
    }

    override fun onCreate() {
        super.onCreate()
        isServiceActive = true
        windowManager = getSystemService(WindowManager::class.java)
        currentConfig = ConfigStore.load(this)
        currentDictation = OpenLessAndroidBridge.dictationState.value
        currentHasEditableFocus = DockAccessibilityService.hasEditableInputFocus.value

        ensureNotificationChannel()
        startForegroundSafe()
        DockAccessibilityService.syncSoftKeyboardPolicy()
        OpenLessAndroidBridge.flushPendingRecovery(applicationContext)
        DockAccessibilityService.flushPendingOfficialHoldAction()

        serviceScope.launch {
            ConfigStore.configFlow.collectLatest { cfg ->
                currentConfig = cfg
                val animate = pendingSnapAnimation
                pendingSnapAnimation = false
                rebuildAndSyncOverlay(animateSnap = animate)
            }
        }
        serviceScope.launch {
            OpenLessAndroidBridge.dictationState.collectLatest { state ->
                currentDictation = state
                updatePulseAnimation()
                if (state == DictationState.Processing && inFlightPolishOpId == 0L) {
                    scheduleStandaloneProcessingReset()
                }
                if (state != DictationState.Idle) {
                    wakeFromIdleDim()
                } else {
                    scheduleIdleDim()
                }
                rebuildAndSyncOverlay(animateSnap = false)
            }
        }
        serviceScope.launch {
            DockAccessibilityService.hasEditableInputFocus.collectLatest { editable ->
                currentHasEditableFocus = editable
                rebuildAndSyncOverlay(animateSnap = false)
            }
        }
        serviceScope.launch {
            DockAccessibilityService.isRunning.collectLatest { running ->
                if (!running && inFlightPolishOpId != 0L) {
                    inFlightPolishOpId = 0L
                    if (polishOwnedProcessingState &&
                        !OpenLessAndroidBridge.hasActiveHold() &&
                        OpenLessAndroidBridge.dictationState.value == DictationState.Processing
                    ) {
                        polishOwnedProcessingState = false
                        OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
                    } else {
                        polishOwnedProcessingState = false
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        currentConfig = ConfigStore.current(this)
        when (intent?.action) {
            ACTION_STOP -> {
                isServiceActive = false
                DockAccessibilityService.syncSoftKeyboardPolicy()
                detachOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DUMP_STATE -> {
                logDockState("DUMP")
            }
            else -> {
                startForegroundSafe()
                rebuildAndSyncOverlay(animateSnap = false)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Re-anchor smoothly across portrait <-> landscape rotations without losing screen bounds
        mainHandler.post {
            rebuildAndSyncOverlay(animateSnap = false)
            logDockState("ROTATION")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isServiceActive = false
        DockAccessibilityService.syncSoftKeyboardPolicy()
        // Flush or hand off any owned hold/deferred-stop BEFORE clearing overlay handler callbacks.
        // Ownership stays preserved inside process-scoped OpenLessAndroidBridge / DockAccessibilityService
        // recovery trackers if dispatch fails so teardown never abandons an active recording.
        val hadPendingDeferredStop = pendingDeferredHoldStop
        if (pendingDeferredHoldStop) {
            if (stopVoiceHoldAcrossModes(fromTeardown = true)) {
                pendingDeferredHoldStop = false
            }
        } else if (OpenLessAndroidBridge.hasActiveHold() ||
            OpenLessAndroidBridge.hasCompanionOwnedSession() ||
            OpenLessAndroidBridge.hasPendingRecovery() ||
            DockAccessibilityService.hasActiveOfficialImeHold()
        ) {
            cancelVoiceAcrossModes(fromTeardown = true)
        } else if (!OpenLessAndroidBridge.isVerifiedCompanionInstalled(this) &&
            OpenLessAndroidBridge.dictationState.value != DictationState.Idle
        ) {
            OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
        }
        if (OpenLessAndroidBridge.hasActiveHold() ||
            OpenLessAndroidBridge.hasCompanionOwnedSession() ||
            OpenLessAndroidBridge.hasPendingRecovery()
        ) {
            OpenLessAndroidBridge.onOverlayTeardown(applicationContext, hadPendingDeferredStop)
        }
        mainHandler.removeCallbacksAndMessages(null)
        snapAnimator?.cancel()
        pulseAnimator?.cancel()
        if (inFlightPolishOpId != 0L) {
            inFlightPolishOpId = 0L
            polishOwnedProcessingState = false
            DockAccessibilityService.cancelActivePolish()
        }
        detachOverlay()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "OpenLess Dock",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val lang = currentConfig.language
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dock_notification)
            .setContentTitle(DockStrings.t("notif.running", lang))
            .setContentText(DockStrings.t("notif.tapSettings", lang))
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun screenMetrics(): ScreenMetrics {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            ScreenMetrics(
                width = bounds.width(),
                height = bounds.height(),
                topInset = insets.top + dp(8),
                bottomInset = insets.bottom + dp(12),
            )
        } else {
            val dm = resources.displayMetrics
            ScreenMetrics(
                width = dm.widthPixels,
                height = dm.heightPixels,
                topInset = dp(32),
                bottomInset = dp(48),
            )
        }
    }

    private fun shouldShowOverlay(): Boolean {
        if (!Settings.canDrawOverlays(this)) return false
        if (!currentConfig.enabled || !currentConfig.hasAnyActionButton()) return false
        if (currentConfig.displayMode == "auto") {
            return currentHasEditableFocus || currentDictation != DictationState.Idle
        }
        return true
    }

    private fun rebuildAndSyncOverlay(animateSnap: Boolean) {
        DockAccessibilityService.syncSoftKeyboardPolicy()
        if (!Settings.canDrawOverlays(this)) {
            detachOverlay()
            return
        }

        val visible = shouldShowOverlay()
        if (!isOverlayAttached) {
            attachOverlay()
        }
        val view = overlayView ?: return
        val lp = windowParams ?: return

        view.updateModel(currentConfig, currentDictation, pulsePhase)
        val (dockW, dockH) = view.computeDesiredSizePx()
        val sm = screenMetrics()
        val (targetX, targetY) = DockGeometry.computeAnchoredPosition(
            config = currentConfig,
            dockWidth = dockW,
            dockHeight = dockH,
            screenWidth = sm.width,
            screenHeight = sm.height,
            topInset = sm.topInset,
            bottomInset = sm.bottomInset,
            edgeMarginPx = dp(8),
        )

        val sizeChanged = lp.width != dockW || lp.height != dockH
        lp.width = dockW
        lp.height = dockH

        view.visibility = if (visible) View.VISIBLE else View.GONE

        if (!visible) {
            mainHandler.removeCallbacks(idleDimRunnable)
            updateLayoutSafe(view, lp)
            logDockState("HIDDEN")
            return
        }

        if (animateSnap && !sizeChanged) {
            animateWindowPosition(lp.x, lp.y, targetX, targetY)
        } else {
            snapAnimator?.cancel()
            lp.x = targetX
            lp.y = targetY
            updateLayoutSafe(view, lp)
        }

        applyEffectiveAlpha()
        scheduleIdleDim()
        view.invalidate()
        logDockState("SYNC")
    }

    private fun attachOverlay() {
        if (isOverlayAttached || !Settings.canDrawOverlays(this)) return
        val view = DockCanvasView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        runCatching {
            windowManager.addView(view, lp)
            overlayView = view
            windowParams = lp
            isOverlayAttached = true
            isOverlayAttachedLive = true
            DockAccessibilityService.syncSoftKeyboardPolicy()
        }.onFailure { err ->
            isOverlayAttachedLive = false
            DockAccessibilityService.syncSoftKeyboardPolicy()
            Log.e(TAG, "Failed to add overlay view: ${err.message}")
        }
    }

    private fun detachOverlay() {
        isOverlayAttachedLive = false
        DockAccessibilityService.syncSoftKeyboardPolicy()
        if (!isOverlayAttached) return
        val view = overlayView
        overlayView = null
        windowParams = null
        isOverlayAttached = false
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
    }

    private fun updateLayoutSafe(view: View, lp: WindowManager.LayoutParams) {
        if (!isOverlayAttached) return
        runCatching { windowManager.updateViewLayout(view, lp) }
    }

    private fun animateWindowPosition(fromX: Int, fromY: Int, toX: Int, toY: Int) {
        snapAnimator?.cancel()
        val view = overlayView ?: return
        val lp = windowParams ?: return
        if (fromX == toX && fromY == toY) return
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                lp.x = (fromX + (toX - fromX) * f).roundToInt()
                lp.y = (fromY + (toY - fromY) * f).roundToInt()
                updateLayoutSafe(view, lp)
            }
            start()
        }
    }

    private fun wakeFromIdleDim() {
        mainHandler.removeCallbacks(idleDimRunnable)
        if (isIdleDimmed) {
            isIdleDimmed = false
            applyEffectiveAlpha()
        }
    }

    private fun scheduleIdleDim() {
        mainHandler.removeCallbacks(idleDimRunnable)
        if (currentConfig.idleDimEnabled && currentDictation == DictationState.Idle && shouldShowOverlay()) {
            mainHandler.postDelayed(idleDimRunnable, currentConfig.idleSeconds * 1000L)
        }
    }

    private fun applyEffectiveAlpha() {
        val view = overlayView ?: return
        val pct = if (isIdleDimmed && currentConfig.idleDimEnabled && currentDictation == DictationState.Idle) {
            currentConfig.effectiveIdleOpacity()
        } else {
            currentConfig.opacity
        }
        view.alpha = (pct / 100f).coerceIn(0.20f, 1.0f)
    }

    private fun updatePulseAnimation() {
        if (currentDictation == DictationState.Idle) {
            pulseAnimator?.cancel()
            pulseAnimator = null
            pulsePhase = 0f
            overlayView?.updateModel(currentConfig, currentDictation, pulsePhase)
            return
        }
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (currentDictation == DictationState.Recording) 1100L else 900L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                pulsePhase = anim.animatedValue as Float
                overlayView?.updateModel(currentConfig, currentDictation, pulsePhase)
            }
            start()
        }
    }

    private fun scheduleStandaloneProcessingReset() {
        mainHandler.removeCallbacks(standaloneProcessingResetRunnable)
        val linkMode = OpenLessAndroidBridge.detectLinkMode(this)
        if (linkMode == CompanionLinkMode.Standalone) {
            mainHandler.postDelayed(standaloneProcessingResetRunnable, 1200L)
        } else if (linkMode == CompanionLinkMode.OfficialInterop) {
            mainHandler.postDelayed(standaloneProcessingResetRunnable, 5500L)
        }
    }

    private fun startVoiceHoldAcrossModes(): Boolean {
        return when (OpenLessAndroidBridge.detectLinkMode(this)) {
            CompanionLinkMode.SignedBridge,
            CompanionLinkMode.Standalone,
            -> OpenLessAndroidBridge.startDictationForHold(this)
            CompanionLinkMode.OfficialInterop -> {
                when (DockAccessibilityService.startOfficialOpenLessImeHold()) {
                    OfficialVoiceTriggerResult.TriggeredIme -> {
                        OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Recording)
                        true
                    }
                    OfficialVoiceTriggerResult.AccessibilityNotRunning -> {
                        showShortToast(DockStrings.t("toast.a11yNeeded", currentConfig.language))
                        false
                    }
                    OfficialVoiceTriggerResult.TriggeredOverlay,
                    OfficialVoiceTriggerResult.OpenLessUiNotActive,
                    OfficialVoiceTriggerResult.AlreadyStopped,
                    -> {
                        showShortToast(DockStrings.t("toast.openLessHoldNeedsIme", currentConfig.language))
                        false
                    }
                }
            }
        }
    }

    private fun stopVoiceHoldAcrossModes(fromTeardown: Boolean = false): Boolean {
        if (OpenLessAndroidBridge.hasCompanionOwnedSession() ||
            OpenLessAndroidBridge.hasPendingRecovery() ||
            OpenLessAndroidBridge.detectLinkMode(this) == CompanionLinkMode.SignedBridge
        ) {
            val ok = OpenLessAndroidBridge.stopDictationForHold(this)
            if (!ok && OpenLessAndroidBridge.hasActiveHold()) {
                // Retain pendingDeferredHoldStop while process-scoped bridge recovery retries STOP.
                pendingDeferredHoldStop = true
                return false
            }
            return true
        }
        return when (OpenLessAndroidBridge.detectLinkMode(this)) {
            CompanionLinkMode.SignedBridge -> true
            CompanionLinkMode.Standalone -> {
                OpenLessAndroidBridge.stopDictationForHold(this)
                if (!fromTeardown) {
                    scheduleStandaloneProcessingReset()
                }
                true
            }
            CompanionLinkMode.OfficialInterop -> {
                when (DockAccessibilityService.stopOfficialOpenLessVoice()) {
                    OfficialVoiceTriggerResult.TriggeredOverlay,
                    OfficialVoiceTriggerResult.TriggeredIme,
                    -> {
                        OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Processing)
                        if (!fromTeardown) {
                            scheduleStandaloneProcessingReset()
                        }
                        true
                    }
                    OfficialVoiceTriggerResult.AlreadyStopped -> {
                        OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Idle)
                        true
                    }
                    OfficialVoiceTriggerResult.OpenLessUiNotActive,
                    OfficialVoiceTriggerResult.AccessibilityNotRunning,
                    -> {
                        // DockAccessibilityService retains activeOfficialImeHold + STOP_HOLD recovery.
                        if (DockAccessibilityService.hasActiveOfficialImeHold()) {
                            pendingDeferredHoldStop = true
                        }
                        Log.w(TAG, "OFFICIAL_INTEROP_STOP deferred for recovery while hold active")
                        false
                    }
                }
            }
        }
    }

    private fun cancelVoiceAcrossModes(fromTeardown: Boolean = false): Boolean {
        if (OpenLessAndroidBridge.hasCompanionOwnedSession() ||
            OpenLessAndroidBridge.hasPendingRecovery() ||
            OpenLessAndroidBridge.detectLinkMode(this) == CompanionLinkMode.SignedBridge
        ) {
            val ok = OpenLessAndroidBridge.cancelActiveSession(this)
            if (!ok) {
                Log.w(TAG, "SIGNED_BRIDGE_CANCEL deferred for process-scoped recovery")
            }
            return ok
        }
        return when (OpenLessAndroidBridge.detectLinkMode(this)) {
            CompanionLinkMode.SignedBridge -> true
            CompanionLinkMode.Standalone -> {
                OpenLessAndroidBridge.cancelActiveSession(this)
                true
            }
            CompanionLinkMode.OfficialInterop -> {
                // Strictly invoke dedicated IME cancel; NEVER click normal STOP/finish controls
                // (which would commit text instead of discarding it). If no IME cancel node exists,
                // DockAccessibilityService retains activeOfficialImeHold + CANCEL_SESSION recovery.
                when (DockAccessibilityService.cancelOfficialOpenLessVoice()) {
                    OfficialVoiceTriggerResult.TriggeredIme,
                    OfficialVoiceTriggerResult.AlreadyStopped,
                    -> {
                        OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Idle)
                        true
                    }
                    OfficialVoiceTriggerResult.AccessibilityNotRunning -> {
                        if (!fromTeardown) {
                            showShortToast(DockStrings.t("toast.a11yNeeded", currentConfig.language))
                        }
                        false
                    }
                    OfficialVoiceTriggerResult.TriggeredOverlay,
                    OfficialVoiceTriggerResult.OpenLessUiNotActive,
                    -> {
                        if (!fromTeardown) {
                            showShortToast(DockStrings.t("toast.openLessCancelNeedsIme", currentConfig.language))
                        }
                        Log.w(TAG, "OFFICIAL_INTEROP_CANCEL deferred while OpenLess IME cancel button unavailable")
                        false
                    }
                }
            }
        }
    }

    private fun handleButtonTap(kind: DockButtonKind) {
        val lang = currentConfig.language
        when (kind) {
            DockButtonKind.Voice -> {
                polishOwnedProcessingState = false
                when (OpenLessAndroidBridge.detectLinkMode(this)) {
                    CompanionLinkMode.SignedBridge,
                    CompanionLinkMode.Standalone,
                    -> {
                        val installed = OpenLessAndroidBridge.toggleDictation(this)
                        if (OpenLessAndroidBridge.dictationState.value == DictationState.Processing) {
                            scheduleStandaloneProcessingReset()
                        }
                        if (!installed) {
                            Log.i(TAG, "VOICE_TAP standalone_state=${OpenLessAndroidBridge.dictationState.value}")
                        }
                    }
                    CompanionLinkMode.OfficialInterop -> {
                        when (DockAccessibilityService.triggerOfficialOpenLessVoice()) {
                            OfficialVoiceTriggerResult.TriggeredOverlay,
                            OfficialVoiceTriggerResult.TriggeredIme,
                            -> {
                                val next = when (OpenLessAndroidBridge.dictationState.value) {
                                    DictationState.Idle -> DictationState.Recording
                                    DictationState.Recording -> DictationState.Processing
                                    DictationState.Processing -> DictationState.Idle
                                }
                                OpenLessAndroidBridge.onOfficialInteropStateHint(this, next)
                                if (next == DictationState.Processing) {
                                    scheduleStandaloneProcessingReset()
                                }
                            }
                            OfficialVoiceTriggerResult.AccessibilityNotRunning -> {
                                showShortToast(DockStrings.t("toast.a11yNeeded", lang))
                            }
                            OfficialVoiceTriggerResult.OpenLessUiNotActive,
                            OfficialVoiceTriggerResult.AlreadyStopped,
                            -> {
                                showShortToast(DockStrings.t("toast.openLessUiNeeded", lang))
                            }
                        }
                    }
                }
            }
            DockButtonKind.Backspace -> {
                if (!DockAccessibilityService.isRunning.value) {
                    showShortToast(DockStrings.t("toast.a11yNeeded", lang))
                } else {
                    DockAccessibilityService.performBackspace()
                }
            }
            DockButtonKind.Enter -> {
                if (!DockAccessibilityService.isRunning.value) {
                    showShortToast(DockStrings.t("toast.a11yNeeded", lang))
                } else {
                    DockAccessibilityService.performEnter()
                }
            }
            DockButtonKind.Undo -> {
                if (inFlightPolishOpId != 0L) {
                    inFlightPolishOpId = 0L
                    DockAccessibilityService.cancelActivePolish()
                    if (polishOwnedProcessingState &&
                        !OpenLessAndroidBridge.hasActiveHold() &&
                        OpenLessAndroidBridge.dictationState.value == DictationState.Processing
                    ) {
                        polishOwnedProcessingState = false
                        OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
                    }
                } else if (currentDictation != DictationState.Idle) {
                    polishOwnedProcessingState = false
                    cancelVoiceAcrossModes()
                } else if (!DockAccessibilityService.isRunning.value) {
                    showShortToast(DockStrings.t("toast.a11yNeeded", lang))
                } else {
                    DockAccessibilityService.performUndo()
                }
            }
            DockButtonKind.Edit -> {
                if (OpenLessAndroidBridge.isVerifiedCompanionInstalled(this)) {
                    OpenLessAndroidBridge.triggerSelectionPolish(this)
                } else if (DeepSeekPolishClient.hasRuntimeApiKey()) {
                    if (!DockAccessibilityService.isRunning.value) {
                        showShortToast(DockStrings.t("toast.a11yNeeded", lang))
                        return
                    }
                    val opId = DockAccessibilityService.performRuntimePolish { finishedOpId, ok, _ ->
                        if (inFlightPolishOpId == finishedOpId) {
                            inFlightPolishOpId = 0L
                            if (polishOwnedProcessingState &&
                                !OpenLessAndroidBridge.hasActiveHold() &&
                                OpenLessAndroidBridge.dictationState.value == DictationState.Processing
                            ) {
                                polishOwnedProcessingState = false
                                OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
                            } else if (!polishOwnedProcessingState &&
                                !OpenLessAndroidBridge.isVerifiedCompanionInstalled(this) &&
                                OpenLessAndroidBridge.dictationState.value == DictationState.Processing
                            ) {
                                scheduleStandaloneProcessingReset()
                            }
                        }
                        if (ok) {
                            showShortToast(DockStrings.t("toast.polishDone", lang))
                        }
                    } ?: return
                    inFlightPolishOpId = opId
                    if (!OpenLessAndroidBridge.hasActiveHold() &&
                        OpenLessAndroidBridge.dictationState.value == DictationState.Idle
                    ) {
                        mainHandler.removeCallbacks(standaloneProcessingResetRunnable)
                        polishOwnedProcessingState = true
                        OpenLessAndroidBridge.setStateInternal(DictationState.Processing)
                    }
                } else {
                    showShortToast(DockStrings.t("toast.polishNoKey", lang))
                }
            }
            DockButtonKind.Collapse -> {
                ConfigStore.update(this) { it.copy(collapsed = true) }
            }
            DockButtonKind.Settings -> {
                val intent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
            }
        }
    }

    private fun showShortToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun logDockState(reason: String) {
        val lp = windowParams
        val vis = overlayView?.visibility == View.VISIBLE
        Log.i(
            TAG,
            "DOCK_STATE reason=$reason visible=$vis collapsed=${currentConfig.collapsed} " +
                "x=${lp?.x ?: -1} y=${lp?.y ?: -1} w=${lp?.width ?: 0} h=${lp?.height ?: 0} " +
                "orientation=${currentConfig.orientation} size=${currentConfig.sizePreset} " +
                "edge=${currentConfig.anchorEdge} display=${currentConfig.displayMode} " +
                "voiceTrigger=${currentConfig.voiceTriggerMode} dictation=$currentDictation " +
                "link=${OpenLessAndroidBridge.detectLinkMode(this)} editableFocus=$currentHasEditableFocus",
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    private data class ScreenMetrics(
        val width: Int,
        val height: Int,
        val topInset: Int,
        val bottomInset: Int,
    )

    private data class ButtonSlot(
        val kind: DockButtonKind,
        val rect: RectF,
    )

    @SuppressLint("ViewConstructor")
    private inner class DockCanvasView(context: Context) : View(context) {

        private var cfg: DockConfig = currentConfig
        private var dictation: DictationState = currentDictation
        private var phase: Float = 0f

        private val slots = mutableListOf<ButtonSlot>()
        private var pressedKind: DockButtonKind? = null
        private var hasDivider = false
        private var divStartX = 0f
        private var divStartY = 0f
        private var divEndX = 0f
        private var divEndY = 0f

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // Touch & gesture state
        private var downRawX = 0f
        private var downRawY = 0f
        private var winStartX = 0
        private var winStartY = 0
        private var downTimeMs = 0L
        private var downButton: DockButtonKind? = null
        private var dragging = false
        private var holdVoiceActive = false
        private var backspaceRepeated = false
        private var deferredStopRunnable: Runnable? = null

        private val backspaceRepeatRunnable = object : Runnable {
            override fun run() {
                if (dragging || downButton != DockButtonKind.Backspace) return
                backspaceRepeated = true
                invalidate()
                DockAccessibilityService.performBackspace()
                mainHandler.postDelayed(this, 70L)
            }
        }

        fun updateModel(newCfg: DockConfig, newDictation: DictationState, newPhase: Float) {
            cfg = newCfg
            dictation = newDictation
            phase = newPhase
            rebuildSlots()
            invalidate()
        }

        private fun actionButtons(): List<DockButtonKind> = buildList {
            if (cfg.showVoice) add(DockButtonKind.Voice)
            if (cfg.showBackspace) add(DockButtonKind.Backspace)
            if (cfg.showEnter) add(DockButtonKind.Enter)
            if (cfg.showUndo) add(DockButtonKind.Undo)
            if (cfg.showEdit) add(DockButtonKind.Edit)
        }

        fun computeDesiredSizePx(): Pair<Int, Int> {
            if (cfg.collapsed) {
                return dp(24) to dp(56)
            }
            val actions = actionButtons()
            val hasCollapse = actions.isNotEmpty()
            val hasSettings = cfg.showSettingsButton || actions.isEmpty()
            val margin = dp(1)
            val pad = dp(5)
            val gap = dp(5)
            val btn = dp(cfg.buttonDip())
            val collapseLen = dp(22)
            val handleLen = if (actions.isNotEmpty()) dp(22) else btn
            val utilGap = if (hasCollapse && hasSettings) dp(2) else 0
            val dividerSpace = if (actions.isNotEmpty() && (hasCollapse || hasSettings)) dp(8) else 0

            var major = pad * 2
            actions.forEachIndexed { idx, _ ->
                major += btn
                if (idx > 0) major += gap
            }
            if (hasCollapse || hasSettings) {
                major += dividerSpace
                if (hasCollapse) major += collapseLen
                major += utilGap
                if (hasSettings) major += handleLen
            }
            val minor = btn + pad * 2
            val w = (if (cfg.orientation == "horizontal") major else minor) + margin * 2
            val h = (if (cfg.orientation == "horizontal") minor else major) + margin * 2
            return w to h
        }

        private fun rebuildSlots() {
            slots.clear()
            hasDivider = false
            if (cfg.collapsed) return

            val actions = actionButtons()
            val hasCollapse = actions.isNotEmpty()
            val hasSettings = cfg.showSettingsButton || actions.isEmpty()
            val horizontal = cfg.orientation == "horizontal"
            val margin = dpf(1f)
            val pad = dpf(5f)
            val gap = dpf(5f)
            val btn = dpf(cfg.buttonDip().toFloat())
            val collapseLen = dpf(22f)
            val handleLen = if (actions.isNotEmpty()) dpf(22f) else btn
            val utilGap = if (hasCollapse && hasSettings) dpf(2f) else 0f
            val dividerSpace = if (actions.isNotEmpty() && (hasCollapse || hasSettings)) dpf(8f) else 0f
            val (desiredW, desiredH) = computeDesiredSizePx()

            var cursor = margin + pad
            actions.forEachIndexed { idx, kind ->
                val rect = if (horizontal) {
                    RectF(cursor, margin + pad, cursor + btn, margin + pad + btn)
                } else {
                    RectF(margin + pad, cursor, margin + pad + btn, cursor + btn)
                }
                slots.add(ButtonSlot(kind, rect))
                cursor += btn
                if (idx < actions.lastIndex) cursor += gap
            }

            if (hasCollapse || hasSettings) {
                if (actions.isNotEmpty()) {
                    val divPos = cursor + dividerSpace / 2f
                    val inset = dpf(8f)
                    hasDivider = true
                    if (horizontal) {
                        divStartX = divPos
                        divStartY = margin + pad + inset
                        divEndX = divPos
                        divEndY = desiredH - margin - pad - inset
                    } else {
                        divStartX = margin + pad + inset
                        divStartY = divPos
                        divEndX = desiredW - margin - pad - inset
                        divEndY = divPos
                    }
                    cursor += dividerSpace
                }

                if (hasCollapse) {
                    val rect = if (horizontal) {
                        RectF(cursor, margin + pad, cursor + collapseLen, margin + pad + btn)
                    } else {
                        RectF(margin + pad, cursor, margin + pad + btn, cursor + collapseLen)
                    }
                    slots.add(ButtonSlot(DockButtonKind.Collapse, rect))
                    cursor += collapseLen + utilGap
                }

                if (hasSettings) {
                    val rect = if (horizontal) {
                        RectF(cursor, margin + pad, cursor + handleLen, margin + pad + btn)
                    } else {
                        RectF(margin + pad, cursor, margin + pad + btn, cursor + handleLen)
                    }
                    slots.add(ButtonSlot(DockButtonKind.Settings, rect))
                }
            }
        }

        private fun hitTest(x: Float, y: Float): DockButtonKind? {
            if (cfg.collapsed) return null
            val slop = dpf(2f)
            return slots.firstOrNull { slot ->
                x >= slot.rect.left - slop &&
                    x <= slot.rect.right + slop &&
                    y >= slot.rect.top - slop &&
                    y <= slot.rect.bottom + slop
            }?.kind
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return

            if (cfg.collapsed) {
                drawCollapsedEar(canvas)
                return
            }

            // Concentric shadowless matte-graphite stadium pill matching Windows DockForm.cs
            val margin = dpf(1f)
            val pad = dpf(5f)
            val btnSize = dpf(cfg.buttonDip().toFloat())
            val outerRadius = btnSize * 0.5f + pad
            val shellRect = RectF(margin, margin, width - margin, height - margin)

            bgPaint.color = Color.argb(242, 22, 24, 30) // #F216181E
            canvas.drawRoundRect(shellRect, outerRadius, outerRadius, bgPaint)

            strokePaint.color = Color.argb(54, 255, 255, 255)
            strokePaint.strokeWidth = dpf(0.95f)
            canvas.drawRoundRect(shellRect, outerRadius, outerRadius, strokePaint)

            if (hasDivider) {
                strokePaint.color = Color.argb(34, 255, 255, 255)
                strokePaint.strokeWidth = dpf(0.85f)
                canvas.drawLine(divStartX, divStartY, divEndX, divEndY, strokePaint)
            }

            for (slot in slots) {
                drawButtonSlot(canvas, slot)
            }
        }

        private fun drawCollapsedEar(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = dpf(11f)
            val inset = dpf(0.6f)
            val bleed = dpf(1.6f)
            val onLeft = cfg.anchorEdge == "left"
            val bodyRect = if (onLeft) {
                RectF(-bleed, inset, w - inset, h - inset)
            } else {
                RectF(inset, inset, w + bleed, h - inset)
            }
            val radii = if (onLeft) {
                floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            } else {
                floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            }
            val path = Path().apply {
                addRoundRect(bodyRect, radii, Path.Direction.CW)
            }
            bgPaint.color = if (pressedKind != null) {
                Color.argb(245, 36, 42, 54)
            } else {
                Color.argb(238, 22, 24, 30)
            }
            canvas.drawPath(path, bgPaint)

            strokePaint.color = Color.argb(62, 255, 255, 255)
            strokePaint.strokeWidth = dpf(0.95f)
            canvas.drawPath(path, strokePaint)

            // Bezel-hugging status stripe + optically centered desktop Microphone glyph
            val (accentColor, glyphColor) = when (dictation) {
                DictationState.Recording -> {
                    val wave = 0.5f + 0.5f * sin(phase * Math.PI * 2.0).toFloat()
                    Color.argb((190 + 65 * wave).roundToInt().coerceIn(190, 255), 225, 29, 72) to
                        Color.rgb(254, 205, 211)
                }
                DictationState.Processing -> Color.rgb(245, 158, 11) to Color.rgb(254, 243, 199)
                DictationState.Idle -> Color.rgb(29, 99, 237) to Color.rgb(242, 246, 252)
            }

            fillIconPaint.color = accentColor
            val barW = dpf(2.6f)
            val barH = dpf(18f)
            val barX = if (onLeft) dpf(2.2f) else w - barW - dpf(2.2f)
            val barY = (h - barH) / 2f
            canvas.drawRoundRect(RectF(barX, barY, barX + barW, barY + barH), barW / 2f, barW / 2f, fillIconPaint)

            val gSz = dpf(12.5f)
            val gx = if (onLeft) {
                barX + barW + (w - barX - barW - gSz) / 2f - dpf(0.8f)
            } else {
                (w - barW - dpf(3.5f) - gSz) / 2f + dpf(1.2f)
            }
            val gy = (h - gSz) / 2f
            DockGlyphs.drawOnCanvas(
                canvas = canvas,
                kind = DockButtonKind.Voice,
                box = RectF(gx, gy, gx + gSz, gy + gSz),
                color = glyphColor,
                strokeWidth = dpf(1.35f),
                dictationState = dictation,
                pulsePhase = phase,
                strokePaint = iconPaint,
                fillPaint = fillIconPaint,
            )
        }

        private fun drawButtonSlot(canvas: Canvas, slot: ButtonSlot) {
            val isPressed = pressedKind == slot.kind && !dragging
            val r = RectF(slot.rect)

            if (slot.kind == DockButtonKind.Collapse) {
                if (isPressed) {
                    val hl = RectF(r).apply { inset(dpf(2f), dpf(1f)) }
                    bgPaint.color = Color.argb(34, 255, 255, 255)
                    val rad = min(hl.width(), hl.height()) / 2f
                    canvas.drawRoundRect(hl, rad, rad, bgPaint)
                }
                val cSz = dpf(13f)
                val cBox = RectF(r.centerX() - cSz / 2f, r.centerY() - cSz / 2f, r.centerX() + cSz / 2f, r.centerY() + cSz / 2f)
                val chevronColor = if (isPressed) Color.rgb(248, 250, 252) else Color.rgb(164, 174, 190)
                DockGlyphs.drawChevronOnCanvas(
                    canvas = canvas,
                    box = cBox,
                    color = chevronColor,
                    strokeWidth = dpf(1.55f),
                    pointRight = cfg.anchorEdge != "left",
                    strokePaint = iconPaint,
                )
                return
            }

            if (slot.kind == DockButtonKind.Settings && actionButtons().isNotEmpty()) {
                if (isPressed) {
                    val hl = RectF(r).apply { inset(dpf(2f), dpf(1f)) }
                    bgPaint.color = Color.argb(32, 255, 255, 255)
                    val rad = min(hl.width(), hl.height()) / 2f
                    canvas.drawRoundRect(hl, rad, rad, bgPaint)
                }
                fillIconPaint.color = if (isPressed) Color.rgb(245, 248, 252) else Color.rgb(148, 158, 174)
                val cx = r.centerX()
                val cy = r.centerY()
                val dotR = dpf(1.35f)
                val step = dpf(5.4f)
                val verticalDock = cfg.orientation != "horizontal"
                for (i in -1..1) {
                    if (verticalDock) {
                        canvas.drawCircle(cx + i * step, cy, dotR, fillIconPaint)
                    } else {
                        canvas.drawCircle(cx, cy + i * step, dotR, fillIconPaint)
                    }
                }
                return
            }

            if (isPressed) {
                r.inset(dpf(1.2f), dpf(1.2f))
            }

            // Circular action buttons matching Windows DockForm.cs (single cobalt accent + calm graphite)
            var iconColor = Color.rgb(248, 250, 252)
            val fill = when {
                slot.kind == DockButtonKind.Voice -> when (dictation) {
                    DictationState.Recording -> if (isPressed) Color.rgb(190, 18, 60) else Color.rgb(225, 29, 72)
                    DictationState.Processing -> if (isPressed) Color.rgb(180, 83, 9) else Color.rgb(217, 119, 6)
                    DictationState.Idle -> if (isPressed) Color.rgb(23, 82, 204) else Color.rgb(29, 99, 237)
                }
                slot.kind == DockButtonKind.Backspace && backspaceRepeated -> Color.rgb(29, 99, 237)
                else -> {
                    iconColor = if (isPressed) Color.WHITE else Color.rgb(226, 232, 240)
                    if (isPressed) Color.rgb(56, 63, 78) else Color.rgb(35, 39, 48)
                }
            }

            bgPaint.color = fill
            canvas.drawOval(r, bgPaint)

            if (slot.kind == DockButtonKind.Voice && dictation == DictationState.Recording) {
                val wave = 0.5f + 0.5f * sin(phase * Math.PI * 2.0).toFloat()
                val ringA = (110 + 120 * wave).roundToInt().coerceIn(80, 240)
                strokePaint.color = Color.argb(ringA, 253, 164, 175)
                strokePaint.strokeWidth = dpf(1.7f)
                val ringRect = RectF(r).apply { inset(dpf(1.1f), dpf(1.1f)) }
                canvas.drawOval(ringRect, strokePaint)
            }

            val gSize = r.width() * 0.48f
            val gBox = RectF(r.centerX() - gSize / 2f, r.centerY() - gSize / 2f, r.centerX() + gSize / 2f, r.centerY() + gSize / 2f)
            DockGlyphs.drawOnCanvas(
                canvas = canvas,
                kind = slot.kind,
                box = gBox,
                color = iconColor,
                strokeWidth = dpf(1.65f),
                dictationState = dictation,
                pulsePhase = phase,
                strokePaint = iconPaint,
                fillPaint = fillIconPaint,
                pointRight = cfg.anchorEdge != "left",
            )
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val lp = windowParams ?: return false
            val dragSlopPx = dpf(7f)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    wakeFromIdleDim()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    winStartX = lp.x
                    winStartY = lp.y
                    downTimeMs = SystemClock.uptimeMillis()
                    downButton = hitTest(event.x, event.y)
                    pressedKind = downButton
                    dragging = false
                    isDraggingNow = false
                    holdVoiceActive = false
                    backspaceRepeated = false
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

                    // Flush any pending deferred hold STOP before handling a new touch so rapid
                    // follow-up taps (e.g. Backspace) never discard a scheduled companion STOP.
                    if (pendingDeferredHoldStop) {
                        deferredStopRunnable?.let { mainHandler.removeCallbacks(it) }
                        deferredStopRunnable = null
                        pendingDeferredHoldStop = false
                        stopVoiceHoldAcrossModes()
                    }

                    val btn = downButton
                    if (!cfg.collapsed && btn != null) {
                        if (VoiceTouchPolicy.shouldStartVoiceOnDown(btn, cfg.voiceTriggerMode, dictation)) {
                            polishOwnedProcessingState = false
                            pendingDeferredHoldStop = false
                            holdVoiceActive = startVoiceHoldAcrossModes()
                            Log.i(TAG, "VOICE_HOLD_DOWN started=$holdVoiceActive")
                        } else if (btn == DockButtonKind.Backspace) {
                            mainHandler.postDelayed(backspaceRepeatRunnable, 420L)
                        }
                    }
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    val btn = downButton
                    val allowDrag = cfg.collapsed ||
                        btn == null ||
                        VoiceTouchPolicy.canButtonDrag(btn, cfg.voiceTriggerMode)

                    if (!allowDrag) {
                        // Hold-to-Talk Voice key NEVER drags
                        return true
                    }

                    if (!dragging && DockGeometry.exceedsDragThreshold(dx, dy, dragSlopPx)) {
                        dragging = true
                        isDraggingNow = true
                        pressedKind = null
                        mainHandler.removeCallbacks(backspaceRepeatRunnable)
                        invalidate()
                    }
                    if (dragging) {
                        lp.x = winStartX + dx.roundToInt()
                        lp.y = winStartY + dy.roundToInt()
                        updateLayoutSafe(this, lp)
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                    pressedKind = null
                    isDraggingNow = false

                    if (holdVoiceActive) {
                        val heldMs = SystemClock.uptimeMillis() - downTimeMs
                        if (cancelled) {
                            cancelVoiceAcrossModes()
                        } else {
                            when (VoiceTouchPolicy.classifyHoldRelease(heldMs)) {
                                HoldReleaseDecision.CancelStrayTap -> {
                                    cancelVoiceAcrossModes()
                                    Log.i(TAG, "VOICE_HOLD_UP heldMs=$heldMs action=cancel_stray")
                                }
                                HoldReleaseDecision.DeferredStop -> {
                                    val delay = VoiceTouchPolicy.deferredStopDelayMs(heldMs)
                                    pendingDeferredHoldStop = true
                                    val r = Runnable {
                                        pendingDeferredHoldStop = false
                                        stopVoiceHoldAcrossModes()
                                    }
                                    deferredStopRunnable = r
                                    mainHandler.postDelayed(r, delay)
                                    Log.i(TAG, "VOICE_HOLD_UP heldMs=$heldMs action=deferred_stop delay=$delay")
                                }
                                HoldReleaseDecision.ImmediateStop -> {
                                    stopVoiceHoldAcrossModes()
                                    Log.i(TAG, "VOICE_HOLD_UP heldMs=$heldMs action=immediate_stop")
                                }
                            }
                        }
                        holdVoiceActive = false
                    } else if (dragging) {
                        val sm = screenMetrics()
                        val anchor = DockGeometry.resolveDropAnchor(
                            dropX = lp.x,
                            dropY = lp.y,
                            dockWidth = lp.width,
                            dockHeight = lp.height,
                            screenWidth = sm.width,
                            screenHeight = sm.height,
                            topInset = sm.topInset,
                            bottomInset = sm.bottomInset,
                            bezelPushThresholdPx = dp(24),
                            currentlyCollapsed = cfg.collapsed,
                        )
                        val shouldCollapse = cfg.collapsed || anchor.collapsedByBezelPush
                        pendingSnapAnimation = !shouldCollapse
                        ConfigStore.update(context) { prev ->
                            prev.copy(
                                anchorEdge = anchor.edge,
                                anchorYRatio = anchor.yRatio,
                                freeXRatio = anchor.freeXRatio,
                                collapsed = shouldCollapse,
                                hasCustomPosition = true,
                                x = anchor.x,
                                y = anchor.y,
                            )
                        }
                    } else if (!cancelled) {
                        if (cfg.collapsed) {
                            ConfigStore.update(context) { it.copy(collapsed = false) }
                        } else {
                            val tapped = downButton
                            if (tapped != null && !(tapped == DockButtonKind.Backspace && backspaceRepeated)) {
                                handleButtonTap(tapped)
                            }
                        }
                    }

                    downButton = null
                    dragging = false
                    backspaceRepeated = false
                    scheduleIdleDim()
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    companion object {
        private const val TAG = "OpenLessDock"
        private const val CHANNEL_ID = "openless_dock_channel"
        private const val NOTIFICATION_ID = 1743

        @Volatile
        var isServiceActive: Boolean = false
            private set

        @Volatile
        var isOverlayAttachedLive: Boolean = false
            private set

        private const val ACTION_START_OR_UPDATE = "com.openless.dock.service.START_OR_UPDATE"
        private const val ACTION_REFRESH = "com.openless.dock.service.REFRESH"
        private const val ACTION_STOP = "com.openless.dock.service.STOP"
        private const val ACTION_DUMP_STATE = "com.openless.dock.service.DUMP_STATE"

        fun startOrUpdate(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, DockOverlayService::class.java).apply {
                action = ACTION_START_OR_UPDATE
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun requestRefresh(context: Context) {
            val cfg = ConfigStore.current(context)
            if (!cfg.enabled || !Settings.canDrawOverlays(context)) return
            val intent = Intent(context, DockOverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun requestDumpState(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, DockOverlayService::class.java).apply {
                action = ACTION_DUMP_STATE
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DockOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
