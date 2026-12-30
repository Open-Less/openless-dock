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
        windowManager = getSystemService(WindowManager::class.java)
        currentConfig = ConfigStore.load(this)
        currentDictation = OpenLessAndroidBridge.dictationState.value
        currentHasEditableFocus = DockAccessibilityService.hasEditableInputFocus.value

        ensureNotificationChannel()
        startForegroundSafe()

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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        currentConfig = ConfigStore.current(this)
        when (intent?.action) {
            ACTION_STOP -> {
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
        // Flush or cancel any owned hold/deferred-stop BEFORE clearing handler callbacks so
        // companion recording is never abandoned during overlay teardown.
        if (pendingDeferredHoldStop) {
            pendingDeferredHoldStop = false
            OpenLessAndroidBridge.stopDictationForHold(this)
        } else if (OpenLessAndroidBridge.hasActiveHold()) {
            OpenLessAndroidBridge.cancelActiveSession(this)
        } else if (!OpenLessAndroidBridge.isVerifiedCompanionInstalled(this) &&
            OpenLessAndroidBridge.dictationState.value != DictationState.Idle
        ) {
            OpenLessAndroidBridge.setStateInternal(DictationState.Idle)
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
        }.onFailure { err ->
            Log.e(TAG, "Failed to add overlay view: ${err.message}")
        }
    }

    private fun detachOverlay() {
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
        if (!OpenLessAndroidBridge.isOpenLessInstalled(this)) {
            mainHandler.postDelayed(standaloneProcessingResetRunnable, 1200L)
        }
    }

    private fun handleButtonTap(kind: DockButtonKind) {
        val lang = currentConfig.language
        when (kind) {
            DockButtonKind.Voice -> {
                polishOwnedProcessingState = false
                val installed = OpenLessAndroidBridge.toggleDictation(this)
                if (OpenLessAndroidBridge.dictationState.value == DictationState.Processing) {
                    scheduleStandaloneProcessingReset()
                }
                if (!installed) {
                    Log.i(TAG, "VOICE_TAP standalone_state=${OpenLessAndroidBridge.dictationState.value}")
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
                    OpenLessAndroidBridge.cancelActiveSession(this)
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
                "edge=${currentConfig.anchorEdge} display=${currentConfig.displayMode} " +
                "voiceTrigger=${currentConfig.voiceTriggerMode} dictation=$currentDictation " +
                "editableFocus=$currentHasEditableFocus",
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

        private fun activeButtons(): List<DockButtonKind> = buildList {
            if (cfg.showVoice) add(DockButtonKind.Voice)
            if (cfg.showBackspace) add(DockButtonKind.Backspace)
            if (cfg.showEnter) add(DockButtonKind.Enter)
            if (cfg.showUndo) add(DockButtonKind.Undo)
            if (cfg.showEdit) add(DockButtonKind.Edit)
            add(DockButtonKind.Collapse)
            if (cfg.showSettingsButton) add(DockButtonKind.Settings)
        }

        fun computeDesiredSizePx(): Pair<Int, Int> {
            if (cfg.collapsed) {
                return dp(24) to dp(56)
            }
            val pad = dp(6)
            val gap = dp(4)
            val btn = dp(cfg.buttonDip())
            val util = dp(24)
            val buttons = activeButtons()
            val horizontal = cfg.orientation == "horizontal"
            var major = pad * 2
            buttons.forEachIndexed { idx, kind ->
                val isUtil = kind == DockButtonKind.Collapse || kind == DockButtonKind.Settings
                major += if (isUtil) util else btn
                if (idx < buttons.lastIndex) major += gap
            }
            val minor = btn + pad * 2
            return if (horizontal) major to minor else minor to major
        }

        private fun rebuildSlots() {
            slots.clear()
            if (cfg.collapsed) return
            val pad = dpf(6f)
            val gap = dpf(4f)
            val btn = dpf(cfg.buttonDip().toFloat())
            val util = dpf(24f)
            val horizontal = cfg.orientation == "horizontal"
            var cursor = pad
            for (kind in activeButtons()) {
                val isUtil = kind == DockButtonKind.Collapse || kind == DockButtonKind.Settings
                val sizeMajor = if (isUtil) util else btn
                val rect = if (horizontal) {
                    RectF(cursor, pad, cursor + sizeMajor, pad + btn)
                } else {
                    RectF(pad, cursor, pad + btn, cursor + sizeMajor)
                }
                slots.add(ButtonSlot(kind, rect))
                cursor += sizeMajor + gap
            }
        }

        private fun hitTest(x: Float, y: Float): DockButtonKind? {
            if (cfg.collapsed) return null
            return slots.firstOrNull { it.rect.contains(x, y) }?.kind
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return

            if (cfg.collapsed) {
                drawCollapsedEar(canvas)
                return
            }

            // Shadowless matte-graphite outer capsule with 1dp crisp hairline
            val shellRect = RectF(dpf(0.5f), dpf(0.5f), width - dpf(0.5f), height - dpf(0.5f))
            val outerRadius = dpf(18f)
            bgPaint.color = Color.argb(242, 22, 24, 30) // #F216181E
            canvas.drawRoundRect(shellRect, outerRadius, outerRadius, bgPaint)

            strokePaint.color = Color.argb(46, 255, 255, 255)
            strokePaint.strokeWidth = dpf(1f)
            canvas.drawRoundRect(shellRect, outerRadius, outerRadius, strokePaint)

            for (slot in slots) {
                drawButtonSlot(canvas, slot)
            }
        }

        private fun drawCollapsedEar(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = dpf(14f)
            val onLeft = cfg.anchorEdge == "left"
            val radii = if (onLeft) {
                floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            } else {
                floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            }
            val path = Path().apply {
                addRoundRect(RectF(0f, 0f, w, h), radii, Path.Direction.CW)
            }
            bgPaint.color = Color.argb(240, 22, 24, 30)
            canvas.drawPath(path, bgPaint)

            strokePaint.color = Color.argb(56, 255, 255, 255)
            strokePaint.strokeWidth = dpf(1f)
            canvas.drawPath(path, strokePaint)

            // Status accent bar + tiny inward chevron
            val accentColor = when (dictation) {
                DictationState.Recording -> Color.rgb(225, 29, 72)
                DictationState.Processing -> Color.rgb(217, 119, 6)
                DictationState.Idle -> Color.rgb(29, 99, 237)
            }
            fillIconPaint.color = accentColor
            val barW = dpf(3.2f)
            val barH = dpf(20f)
            val barX = if (onLeft) dpf(5f) else w - dpf(5f) - barW
            val barY = (h - barH) / 2f
            canvas.drawRoundRect(RectF(barX, barY, barX + barW, barY + barH), barW / 2f, barW / 2f, fillIconPaint)

            iconPaint.color = Color.argb(215, 237, 242, 250)
            iconPaint.strokeWidth = dpf(1.6f)
            val cx = if (onLeft) w * 0.66f else w * 0.34f
            val cy = h / 2f
            val dx = dpf(2.8f)
            val dy = dpf(4.2f)
            val chev = Path().apply {
                if (onLeft) {
                    moveTo(cx - dx / 2f, cy - dy)
                    lineTo(cx + dx / 2f, cy)
                    lineTo(cx - dx / 2f, cy + dy)
                } else {
                    moveTo(cx + dx / 2f, cy - dy)
                    lineTo(cx - dx / 2f, cy)
                    lineTo(cx + dx / 2f, cy + dy)
                }
            }
            canvas.drawPath(chev, iconPaint)
        }

        private fun drawButtonSlot(canvas: Canvas, slot: ButtonSlot) {
            val r = slot.rect
            val isPressed = pressedKind == slot.kind
            val isUtil = slot.kind == DockButtonKind.Collapse || slot.kind == DockButtonKind.Settings
            val corner = dpf(12f)

            when (slot.kind) {
                DockButtonKind.Voice -> {
                    val baseColor = when (dictation) {
                        DictationState.Recording -> if (isPressed) Color.rgb(190, 18, 60) else Color.rgb(225, 29, 72)
                        DictationState.Processing -> Color.rgb(217, 119, 6)
                        DictationState.Idle -> if (isPressed) Color.rgb(21, 81, 204) else Color.rgb(29, 99, 237)
                    }
                    bgPaint.color = baseColor
                    canvas.drawRoundRect(r, corner, corner, bgPaint)

                    if (dictation == DictationState.Recording) {
                        val ringAlpha = (90 + 110 * (0.5f + 0.5f * sin(phase * Math.PI * 2.0).toFloat())).roundToInt()
                        strokePaint.color = Color.argb(ringAlpha.coerceIn(40, 220), 255, 255, 255)
                        strokePaint.strokeWidth = dpf(1.6f)
                        val inset = dpf(2.2f)
                        canvas.drawRoundRect(
                            RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset),
                            corner - dpf(1.5f),
                            corner - dpf(1.5f),
                            strokePaint,
                        )
                    }
                }
                else -> {
                    val fill = when {
                        isPressed -> Color.argb(54, 255, 255, 255)
                        isUtil -> Color.TRANSPARENT
                        else -> Color.argb(20, 255, 255, 255)
                    }
                    if (fill != Color.TRANSPARENT) {
                        bgPaint.color = fill
                        canvas.drawRoundRect(r, corner, corner, bgPaint)
                    }
                }
            }

            drawGlyph(canvas, slot.kind, r)
        }

        private fun drawGlyph(canvas: Canvas, kind: DockButtonKind, r: RectF) {
            val cx = r.centerX()
            val cy = r.centerY()
            val unit = min(r.width(), r.height())
            iconPaint.strokeWidth = dpf(1.75f)
            iconPaint.color = Color.rgb(237, 242, 250)

            when (kind) {
                DockButtonKind.Voice -> {
                    if (dictation == DictationState.Processing) {
                        val arcR = unit * 0.24f
                        iconPaint.color = Color.WHITE
                        canvas.drawArc(
                            RectF(cx - arcR, cy - arcR, cx + arcR, cy + arcR),
                            phase * 360f,
                            250f,
                            false,
                            iconPaint,
                        )
                    } else {
                        iconPaint.color = Color.WHITE
                        val micW = unit * 0.17f
                        val micH = unit * 0.30f
                        val micTop = cy - unit * 0.24f
                        canvas.drawRoundRect(
                            RectF(cx - micW / 2f, micTop, cx + micW / 2f, micTop + micH),
                            micW / 2f,
                            micW / 2f,
                            iconPaint,
                        )
                        val cradleR = unit * 0.18f
                        canvas.drawArc(
                            RectF(cx - cradleR, cy - unit * 0.08f, cx + cradleR, cy + unit * 0.20f),
                            15f,
                            150f,
                            false,
                            iconPaint,
                        )
                        canvas.drawLine(cx, cy + unit * 0.20f, cx, cy + unit * 0.29f, iconPaint)
                        canvas.drawLine(cx - unit * 0.10f, cy + unit * 0.29f, cx + unit * 0.10f, cy + unit * 0.29f, iconPaint)
                    }
                }

                DockButtonKind.Backspace -> {
                    val w = unit * 0.44f
                    val h = unit * 0.29f
                    val tip = unit * 0.12f
                    val path = Path().apply {
                        moveTo(cx - w / 2f, cy)
                        lineTo(cx - w / 2f + tip, cy - h / 2f)
                        lineTo(cx + w / 2f, cy - h / 2f)
                        lineTo(cx + w / 2f, cy + h / 2f)
                        lineTo(cx - w / 2f + tip, cy + h / 2f)
                        close()
                    }
                    canvas.drawPath(path, iconPaint)
                    val xOff = unit * 0.055f
                    val xCx = cx + tip * 0.25f
                    canvas.drawLine(xCx - xOff, cy - xOff, xCx + xOff, cy + xOff, iconPaint)
                    canvas.drawLine(xCx + xOff, cy - xOff, xCx - xOff, cy + xOff, iconPaint)
                }

                DockButtonKind.Enter -> {
                    val half = unit * 0.19f
                    val p = Path().apply {
                        moveTo(cx + half, cy - half * 0.72f)
                        lineTo(cx + half, cy + half * 0.28f)
                        lineTo(cx - half, cy + half * 0.28f)
                    }
                    canvas.drawPath(p, iconPaint)
                    val ah = unit * 0.09f
                    canvas.drawLine(cx - half, cy + half * 0.28f, cx - half + ah, cy + half * 0.28f - ah, iconPaint)
                    canvas.drawLine(cx - half, cy + half * 0.28f, cx - half + ah, cy + half * 0.28f + ah, iconPaint)
                }

                DockButtonKind.Undo -> {
                    val rad = unit * 0.17f
                    canvas.drawArc(
                        RectF(cx - rad, cy - rad * 0.65f, cx + rad, cy + rad * 1.15f),
                        -145f,
                        235f,
                        false,
                        iconPaint,
                    )
                    val ax = cx - rad * 0.78f
                    val ay = cy - rad * 0.35f
                    val ah = unit * 0.09f
                    canvas.drawLine(ax, ay, ax + ah * 1.1f, ay - ah * 0.45f, iconPaint)
                    canvas.drawLine(ax, ay, ax + ah * 0.25f, ay + ah * 1.05f, iconPaint)
                }

                DockButtonKind.Edit -> {
                    // Clean 4-point sparkle glyph for Voice Polish
                    val big = unit * 0.20f
                    val mid = unit * 0.055f
                    val spark = Path().apply {
                        moveTo(cx, cy - big)
                        quadTo(cx + mid * 0.5f, cy - mid * 0.5f, cx + big, cy)
                        quadTo(cx + mid * 0.5f, cy + mid * 0.5f, cx, cy + big)
                        quadTo(cx - mid * 0.5f, cy + mid * 0.5f, cx - big, cy)
                        quadTo(cx - mid * 0.5f, cy - mid * 0.5f, cx, cy - big)
                        close()
                    }
                    canvas.drawPath(spark, iconPaint)
                }

                DockButtonKind.Collapse -> {
                    iconPaint.color = Color.rgb(148, 163, 184)
                    iconPaint.strokeWidth = dpf(1.6f)
                    val dx = dpf(3.2f)
                    val dy = dpf(4.4f)
                    val pointLeft = cfg.anchorEdge == "left"
                    val p = Path().apply {
                        if (pointLeft) {
                            moveTo(cx + dx / 2f, cy - dy)
                            lineTo(cx - dx / 2f, cy)
                            lineTo(cx + dx / 2f, cy + dy)
                        } else {
                            moveTo(cx - dx / 2f, cy - dy)
                            lineTo(cx + dx / 2f, cy)
                            lineTo(cx - dx / 2f, cy + dy)
                        }
                    }
                    canvas.drawPath(p, iconPaint)
                }

                DockButtonKind.Settings -> {
                    fillIconPaint.color = Color.rgb(148, 163, 184)
                    val dotR = dpf(1.75f)
                    val step = dpf(5.4f)
                    canvas.drawCircle(cx - step, cy, dotR, fillIconPaint)
                    canvas.drawCircle(cx, cy, dotR, fillIconPaint)
                    canvas.drawCircle(cx + step, cy, dotR, fillIconPaint)
                }
            }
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
                        OpenLessAndroidBridge.stopDictationForHold(context)
                        scheduleStandaloneProcessingReset()
                    }

                    val btn = downButton
                    if (!cfg.collapsed && btn != null) {
                        if (VoiceTouchPolicy.shouldStartVoiceOnDown(btn, cfg.voiceTriggerMode, dictation)) {
                            holdVoiceActive = true
                            polishOwnedProcessingState = false
                            pendingDeferredHoldStop = false
                            OpenLessAndroidBridge.startDictationForHold(context)
                            Log.i(TAG, "VOICE_HOLD_DOWN started=true")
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
                            OpenLessAndroidBridge.cancelActiveSession(context)
                        } else {
                            when (VoiceTouchPolicy.classifyHoldRelease(heldMs)) {
                                HoldReleaseDecision.CancelStrayTap -> {
                                    OpenLessAndroidBridge.cancelActiveSession(context)
                                    Log.i(TAG, "VOICE_HOLD_UP heldMs=$heldMs action=cancel_stray")
                                }
                                HoldReleaseDecision.DeferredStop -> {
                                    val delay = VoiceTouchPolicy.deferredStopDelayMs(heldMs)
                                    pendingDeferredHoldStop = true
                                    val r = Runnable {
                                        pendingDeferredHoldStop = false
                                        OpenLessAndroidBridge.stopDictationForHold(context)
                                        scheduleStandaloneProcessingReset()
                                    }
                                    deferredStopRunnable = r
                                    mainHandler.postDelayed(r, delay)
                                    Log.i(TAG, "VOICE_HOLD_UP heldMs=$heldMs action=deferred_stop delay=$delay")
                                }
                                HoldReleaseDecision.ImmediateStop -> {
                                    OpenLessAndroidBridge.stopDictationForHold(context)
                                    scheduleStandaloneProcessingReset()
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
