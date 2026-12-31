package com.openless.dock.platform

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.openless.dock.BuildConfig
import com.openless.dock.bridge.CompanionLinkMode
import com.openless.dock.bridge.OfficialInteropStateParser
import com.openless.dock.bridge.OpenLessAndroidBridge
import com.openless.dock.bridge.PendingCompanionAction
import com.openless.dock.bridge.PendingTerminationTracker
import com.openless.dock.data.ConfigStore
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.DictationState
import com.openless.dock.model.DockStrings
import com.openless.dock.model.PolishApplyGuard
import com.openless.dock.model.RuntimePolishPolicy
import com.openless.dock.model.SoftKeyboardPolicy
import com.openless.dock.model.TextEditLogic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

enum class OfficialVoiceTriggerResult {
    TriggeredOverlay,
    TriggeredIme,
    AlreadyStopped,
    OpenLessUiNotActive,
    AccessibilityNotRunning,
}

/**
 * Pure identity & lifetime guard for deferred OfficialInterop IME STOP/CANCEL recovery.
 * Because unmodified official OpenLess exposes no recording session ID in its accessibility tree,
 * deferred recovery is STRICTLY bound to the originating IME windowId and a short grace TTL so
 * it can NEVER cancel or stop an unrelated newer recording in a recreated IME window.
 */
data class OfficialHoldRecoveryGuard(
    val boundImeWindowId: Int,
    val expiresAtUptimeMs: Long,
) {
    fun canAutoActOnWindow(candidateWindowId: Int, nowUptimeMs: Long): Boolean =
        boundImeWindowId > 0 &&
            candidateWindowId == boundImeWindowId &&
            nowUptimeMs <= expiresAtUptimeMs

    fun isExpired(nowUptimeMs: Long): Boolean = nowUptimeMs > expiresAtUptimeMs
}

/**
 * Undo entry bound strictly to the exact post-edit text produced by OpenLess Dock so Undo can
 * never clobber intervening native typing or unrelated fields.
 */
data class VerifiedUndoEntry(
    val beforeText: String,
    val beforeCursor: Int,
    val expectedAfterText: String,
)

class VerifiedUndoStack(private val maxEntries: Int = 24) {
    private val history = ArrayDeque<VerifiedUndoEntry>()

    fun pushCommittedEdit(beforeText: String, beforeCursor: Int, afterText: String) {
        if (beforeText == afterText) return
        if (history.size >= maxEntries) history.removeFirst()
        history.addLast(VerifiedUndoEntry(beforeText, beforeCursor, afterText))
    }

    /**
     * Peeks the previous snapshot ONLY if [currentText] exactly matches the top committed edit's
     * resulting text. Call [commitTopPop] only after ACTION_SET_TEXT succeeds so a failed undo
     * never discards the recovery snapshot.
     */
    fun peekIfMatchesCurrent(currentText: String): Pair<String, Int>? {
        val top = history.lastOrNull() ?: return null
        if (top.expectedAfterText != currentText) {
            history.clear()
            return null
        }
        return top.beforeText to top.beforeCursor
    }

    fun commitTopPop() {
        if (history.isNotEmpty()) history.removeLast()
    }

    fun popIfMatchesCurrent(currentText: String): Pair<String, Int>? {
        val entry = peekIfMatchesCurrent(currentText) ?: return null
        commitTopPop()
        return entry
    }

    fun clear() = history.clear()
}

/**
 * Pure logical cursor carry-over for rapid mid-text edits that arrive within the 60ms Compose
 * deferred selection restoration window.
 */
data class PendingLogicalCursor(
    val editorIdentity: String,
    val expectedText: String,
    val logicalCursor: Int,
    val expiresAtMs: Long,
) {
    fun resolveSelection(
        editorIdentity: String,
        currentText: String,
        reportedStart: Int,
        reportedEnd: Int,
        nowMs: Long,
    ): Pair<Int, Int> {
        if (nowMs <= expiresAtMs &&
            this.editorIdentity == editorIdentity &&
            this.expectedText == currentText
        ) {
            return logicalCursor to logicalCursor
        }
        return reportedStart to reportedEnd
    }
}

/**
 * Zero-focus-steal input bridge for Android:
 * - Tracks live editable focus ONLY in focused/active windows (including Jetpack Compose virtual
 *   semantics trees via bounded BFS) to drive displayMode == "auto".
 * - Performs Unicode-safe Backspace, Enter, verified post-commit Undo, and operation-scoped
 *   guarded Voice Polish without stealing input focus.
 */
class DockAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val polishExecutor = Executors.newSingleThreadExecutor()
    private val undoStack = VerifiedUndoStack(maxEntries = 24)
    private val editRevision = AtomicLong(0L)
    private val activePolishOpId = AtomicLong(0L)
    private val polishCompletionLock = Any()
    private var activePolishCompletion: Pair<Long, (Long, Boolean, String?) -> Unit>? = null

    private var lastEditorIdentity: String? = null
    private var pendingSelectionRunnable: Runnable? = null
    private var pendingLogicalCursor: PendingLogicalCursor? = null
    private var weSuppressedSoftKeyboard: Boolean = false
    private var officialRecoveryScheduled: Boolean = false
    private val debouncedRefreshRunnable = Runnable { refreshFocusState() }
    private val officialHoldRecoveryRunnable = Runnable {
        officialRecoveryScheduled = false
        flushPendingOfficialHoldActionIfReady()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _isRunning.value = true
        refreshFocusState()
        syncSoftKeyboardState()
        flushPendingOfficialHoldActionIfReady()
        if (OpenLessAndroidBridge.hasPendingRecovery()) {
            OpenLessAndroidBridge.flushPendingRecovery(this)
        }
        DockOverlayService.requestRefresh(this)
        Log.i(TAG, "DockAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                mainHandler.removeCallbacks(debouncedRefreshRunnable)
                refreshFocusState()
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                mainHandler.removeCallbacks(debouncedRefreshRunnable)
                mainHandler.postDelayed(debouncedRefreshRunnable, 45L)
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                handleOfficialOpenLessNotification(event)
            }
        }
    }

    private fun handleOfficialOpenLessNotification(event: AccessibilityEvent) {
        if (event.packageName?.toString() != OpenLessAndroidBridge.OPENLESS_PACKAGE) return
        if (OpenLessAndroidBridge.detectLinkMode(this) != CompanionLinkMode.OfficialInterop) return
        val combined = event.text.joinToString(" ") { it?.toString().orEmpty() }
        val hint = OfficialInteropStateParser.parseNotificationOrToastText(combined) ?: return
        OpenLessAndroidBridge.onOfficialInteropStateHint(this, hint)
        val cleared = synchronized(officialHoldLock) {
            val satisfied = officialHoldRecovery.clearIfExternalStateSatisfies(hint)
            if (satisfied || hint == DictationState.Idle) {
                activeOfficialImeHold = false
                activeOfficialHoldWindowId = -1
                officialHoldGuard = null
            }
            satisfied
        }
        if (cleared) {
            cancelOfficialHoldRecoveryTimer()
        }
        Log.i(TAG, "OFFICIAL_INTEROP_STATE source=notification state=$hint")
    }

    override fun onInterrupt() {
        restoreSoftKeyboardIfOwned()
        activePolishOpId.incrementAndGet()
        abortPendingPolishCompletion("interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        restoreSoftKeyboardIfOwned()
        activePolishOpId.incrementAndGet()
        abortPendingPolishCompletion("unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        restoreSoftKeyboardIfOwned(forceClear = true)
        if (activeInstance === this) {
            activeInstance = null
        }
        activePolishOpId.incrementAndGet()
        abortPendingPolishCompletion("service_destroyed")
        mainHandler.removeCallbacksAndMessages(null)
        officialRecoveryScheduled = false
        pendingSelectionRunnable = null
        pendingLogicalCursor = null
        undoStack.clear()
        _isRunning.value = false
        _hasEditableInputFocus.value = false
        _focusedPackage.value = null
        polishExecutor.shutdownNow()
        DockOverlayService.requestRefresh(this)
        super.onDestroy()
    }

    private fun refreshFocusState() {
        val node = findFocusedEditableNode()
        val hasFocus = node != null
        val pkg = node?.packageName?.toString()
        val identity = node?.let { buildEditorIdentity(it) }
        if (identity != lastEditorIdentity) {
            cancelPendingSelection()
            pendingLogicalCursor = null
            // Always clear undo snapshots on focus switch AND focus loss (prevents leaking sensitive text)
            undoStack.clear()
            editRevision.incrementAndGet()
            lastEditorIdentity = identity
        }
        val changed = _hasEditableInputFocus.value != hasFocus || _focusedPackage.value != pkg
        _hasEditableInputFocus.value = hasFocus
        _focusedPackage.value = pkg
        if (changed) {
            Log.i(TAG, "A11Y_FOCUS editable=$hasFocus")
            DockOverlayService.requestRefresh(this)
        }
        syncSoftKeyboardState()
        syncOfficialOpenLessImeStateIfVisible()
        flushPendingOfficialHoldActionIfReady()
        if (OpenLessAndroidBridge.hasPendingRecovery()) {
            OpenLessAndroidBridge.flushPendingRecovery(this)
        }
    }

    fun syncSoftKeyboardState() {
        val cfg = ConfigStore.current(this)
        val shouldSuppress = SoftKeyboardPolicy.shouldSuppressSoftKeyboard(
            config = cfg,
            overlayServiceActive = DockOverlayService.isOverlayAttachedLive,
            overlayPermissionGranted = Settings.canDrawOverlays(this),
        )
        applySoftKeyboardSuppression(shouldSuppress)
    }

    private fun applySoftKeyboardSuppression(shouldSuppress: Boolean) {
        val controller = runCatching { softKeyboardController }.getOrNull() ?: return
        if (shouldSuppress) {
            val currentMode = runCatching { controller.showMode }.getOrDefault(SHOW_MODE_AUTO)
            // Only claim ownership if WE transition the keyboard from AUTO -> HIDDEN so we never
            // hijack or later undo another accessibility service's pre-existing HIDDEN mode.
            if (currentMode != SHOW_MODE_HIDDEN) {
                val ok = runCatching { controller.setShowMode(SHOW_MODE_HIDDEN) }.getOrDefault(false)
                if (ok) {
                    weSuppressedSoftKeyboard = true
                    Log.i(TAG, "SOFT_KEYBOARD_MODE mode=HIDDEN")
                }
            }
        } else if (weSuppressedSoftKeyboard) {
            restoreSoftKeyboardIfOwned(forceClear = false)
        }
    }

    private fun restoreSoftKeyboardIfOwned(forceClear: Boolean = false) {
        if (!weSuppressedSoftKeyboard) return
        val controller = runCatching { softKeyboardController }.getOrNull()
        val ok = if (controller != null) {
            val alreadyAuto = runCatching { controller.showMode == SHOW_MODE_AUTO }.getOrDefault(false)
            alreadyAuto || runCatching { controller.setShowMode(SHOW_MODE_AUTO) }.getOrDefault(false)
        } else {
            false
        }
        if (ok || forceClear) {
            weSuppressedSoftKeyboard = false
        }
        Log.i(TAG, "SOFT_KEYBOARD_MODE mode=AUTO ok=$ok forceClear=$forceClear")
    }

    private fun readOfficialOpenLessImeState(requiredWindowId: Int? = null): DictationState? {
        val imeVoiceNode = findOfficialOpenLessImeNode(wantCancel = false, requiredWindowId = requiredWindowId) ?: return null
        return OfficialInteropStateParser.parseImeVoiceContentDescription(
            imeVoiceNode.contentDescription?.toString(),
        )
    }

    private fun findOfficialOpenLessImeWindowId(): Int? {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        for (win in winList) {
            if (win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            if (root.packageName?.toString() == OpenLessAndroidBridge.OPENLESS_PACKAGE) {
                return win.id
            }
        }
        return null
    }

    private fun clearOfficialHoldStateLocked() {
        activeOfficialImeHold = false
        activeOfficialHoldWindowId = -1
        officialHoldGuard = null
        officialHoldRecovery.clearOnConfirmedSuccess()
    }

    private fun scheduleOfficialHoldRecoveryTimer() {
        val nowMs = SystemClock.uptimeMillis()
        val delayMs = synchronized(officialHoldLock) {
            if (officialRecoveryScheduled || !officialHoldRecovery.hasPending()) {
                null
            } else {
                val guard = officialHoldGuard
                val next = officialHoldRecovery.nextRetryDelayMs()
                val effectiveDelay = when {
                    guard == null -> null
                    guard.isExpired(nowMs) -> 0L
                    next != null -> min(next, (guard.expiresAtUptimeMs - nowMs).coerceAtLeast(1L))
                    else -> (guard.expiresAtUptimeMs - nowMs).coerceAtLeast(1L)
                }
                if (effectiveDelay != null) {
                    officialRecoveryScheduled = true
                }
                effectiveDelay
            }
        }
        if (delayMs != null) {
            mainHandler.postDelayed(officialHoldRecoveryRunnable, delayMs)
        }
    }

    private fun cancelOfficialHoldRecoveryTimer() {
        synchronized(officialHoldLock) {
            officialRecoveryScheduled = false
        }
        mainHandler.removeCallbacks(officialHoldRecoveryRunnable)
    }

    internal fun flushPendingOfficialHoldActionIfReady() {
        val nowMs = SystemClock.uptimeMillis()
        val (action, guard) = synchronized(officialHoldLock) {
            officialHoldRecovery.pendingAction to officialHoldGuard
        }
        if (action == PendingCompanionAction.NONE) return

        if (OpenLessAndroidBridge.detectLinkMode(this) != CompanionLinkMode.OfficialInterop) {
            synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
            cancelOfficialHoldRecoveryTimer()
            return
        }

        val liveImeWindowId = findOfficialOpenLessImeWindowId()
        val windowChanged = liveImeWindowId != null &&
            (guard == null || !guard.canAutoActOnWindow(liveImeWindowId, nowMs))
        val expired = guard == null || guard.isExpired(nowMs)

        if (windowChanged || expired) {
            // Original IME window closed/changed or short grace TTL expired: NEVER blindly click
            // Cancel/Stop in a recreated IME window that could belong to a brand-new recording.
            synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
            cancelOfficialHoldRecoveryTimer()
            Log.w(TAG, "OFFICIAL_INTEROP_RECOVERY_EXPIRED windowChanged=$windowChanged expired=$expired")
            val msg = DockStrings.t("toast.openLessManualStopNeeded", ConfigStore.current(this).language)
            runCatching { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
            return
        }

        val boundWinId = guard.boundImeWindowId
        if (liveImeWindowId == null) {
            scheduleOfficialHoldRecoveryTimer()
            return
        }

        when (action) {
            PendingCompanionAction.CANCEL_SESSION -> {
                val res = executeCancelOfficialOpenLessVoiceInWindow(requiredWindowId = boundWinId)
                if (res == OfficialVoiceTriggerResult.TriggeredIme) {
                    synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
                    cancelOfficialHoldRecoveryTimer()
                    OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Idle)
                    Log.i(TAG, "OFFICIAL_INTEROP_RECOVERY action=cancel result=triggered_ime win=$boundWinId")
                    return
                }
                if (readOfficialOpenLessImeState(requiredWindowId = boundWinId) == DictationState.Idle) {
                    synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
                    cancelOfficialHoldRecoveryTimer()
                    OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Idle)
                    Log.i(TAG, "OFFICIAL_INTEROP_RECOVERY action=cancel result=already_idle win=$boundWinId")
                    return
                }
                scheduleOfficialHoldRecoveryTimer()
            }
            PendingCompanionAction.STOP_HOLD -> {
                val res = executeStopOfficialOpenLessVoiceInWindow(requiredWindowId = boundWinId)
                if (res == OfficialVoiceTriggerResult.TriggeredIme) {
                    synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
                    cancelOfficialHoldRecoveryTimer()
                    OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Processing)
                    Log.i(TAG, "OFFICIAL_INTEROP_RECOVERY action=stop result=triggered_ime win=$boundWinId")
                    return
                }
                if (res == OfficialVoiceTriggerResult.AlreadyStopped) {
                    synchronized(officialHoldLock) { clearOfficialHoldStateLocked() }
                    cancelOfficialHoldRecoveryTimer()
                    OpenLessAndroidBridge.onOfficialInteropStateHint(this, DictationState.Idle)
                    Log.i(TAG, "OFFICIAL_INTEROP_RECOVERY action=stop result=already_stopped win=$boundWinId")
                    return
                }
                scheduleOfficialHoldRecoveryTimer()
            }
            PendingCompanionAction.NONE -> Unit
        }
    }

    private fun syncOfficialOpenLessImeStateIfVisible() {
        if (OpenLessAndroidBridge.detectLinkMode(this) != CompanionLinkMode.OfficialInterop) return
        val parsed = readOfficialOpenLessImeState() ?: return
        if (OpenLessAndroidBridge.dictationState.value != parsed) {
            OpenLessAndroidBridge.onOfficialInteropStateHint(this, parsed)
            Log.i(TAG, "OFFICIAL_INTEROP_STATE source=ime_desc state=$parsed")
        }
    }

    fun executeTriggerOfficialOpenLessVoice(): OfficialVoiceTriggerResult {
        // 1. Prefer live OpenLess IME voice control if OpenLess keyboard is visible
        findOfficialOpenLessImeNode(wantCancel = false)?.let { imeBtn ->
            val ok = runCatching { imeBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (ok) {
                Log.i(TAG, "OFFICIAL_INTEROP_TRIGGER target=ime ok=true")
                return OfficialVoiceTriggerResult.TriggeredIme
            }
        }
        // 2. Otherwise click OpenLess's official floating overlay bubble (contentDescription == "OpenLess")
        findOfficialOpenLessOverlayNode()?.let { overlayNode ->
            val ok = runCatching { overlayNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (ok) {
                Log.i(TAG, "OFFICIAL_INTEROP_TRIGGER target=overlay ok=true")
                return OfficialVoiceTriggerResult.TriggeredOverlay
            }
        }
        Log.i(TAG, "OFFICIAL_INTEROP_TRIGGER target=none")
        return OfficialVoiceTriggerResult.OpenLessUiNotActive
    }

    fun executeCancelOfficialOpenLessVoice(): OfficialVoiceTriggerResult =
        executeCancelOfficialOpenLessVoiceInWindow(requiredWindowId = null)

    private fun executeCancelOfficialOpenLessVoiceInWindow(requiredWindowId: Int?): OfficialVoiceTriggerResult {
        // Strictly click only an explicit Cancel control — never delegate to voice toggle, which
        // could accidentally commit/finish dictation or start a new recording when idle.
        findOfficialOpenLessImeNode(wantCancel = true, requiredWindowId = requiredWindowId)?.let { cancelBtn ->
            val ok = runCatching { cancelBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (ok) {
                Log.i(TAG, "OFFICIAL_INTEROP_CANCEL target=ime_cancel ok=true")
                return OfficialVoiceTriggerResult.TriggeredIme
            }
        }
        Log.i(TAG, "OFFICIAL_INTEROP_CANCEL target=none")
        return OfficialVoiceTriggerResult.OpenLessUiNotActive
    }

    private fun findOfficialOpenLessOverlayNode(): AccessibilityNodeInfo? {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        for (win in winList) {
            if (win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            if (root.packageName?.toString() != OpenLessAndroidBridge.OPENLESS_PACKAGE) continue
            val match = findNodeInBoundedTree(root) { node ->
                node.packageName?.toString() == OpenLessAndroidBridge.OPENLESS_PACKAGE &&
                    node.isClickable &&
                    node.isEnabled &&
                    node.contentDescription?.toString().equals("OpenLess", ignoreCase = true)
            }
            if (match != null) return match
        }
        return null
    }

    private fun findOfficialOpenLessImeNode(
        wantCancel: Boolean,
        requiredWindowId: Int? = null,
    ): AccessibilityNodeInfo? {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        for (win in winList) {
            if (win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            if (requiredWindowId != null && win.id != requiredWindowId) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            if (root.packageName?.toString() != OpenLessAndroidBridge.OPENLESS_PACKAGE) continue
            val match = findNodeInBoundedTree(root) { node ->
                if (node.packageName?.toString() != OpenLessAndroidBridge.OPENLESS_PACKAGE) return@findNodeInBoundedTree false
                if (!node.isClickable || !node.isEnabled) return@findNodeInBoundedTree false
                val desc = node.contentDescription?.toString()
                if (wantCancel) {
                    OfficialInteropStateParser.isImeCancelButtonDescription(desc)
                } else {
                    OfficialInteropStateParser.isImeVoiceButtonDescription(desc)
                }
            }
            if (match != null) return match
        }
        return null
    }

    private fun findNodeInBoundedTree(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_BFS_VISITED) {
            val node = queue.removeFirst()
            visited++
            if (predicate(node)) return node
            val remainingCapacity = MAX_BFS_QUEUE - queue.size
            if (remainingCapacity <= 0) continue
            val limit = min(min(node.childCount, MAX_BFS_CHILDREN_PER_NODE), remainingCapacity)
            for (i in 0 until limit) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child)
            }
        }
        return null
    }

    private fun findFocusedEditableNode(): AccessibilityNodeInfo? {
        // 1. Fast path: global View input focus (native EditText / WebView)
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.let { focused ->
            if (isEditableTarget(focused)) return focused
        }

        // 2. Active window root input focus & virtual semantics tree (Jetpack Compose / Flutter)
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            runCatching { activeRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.let { focused ->
                if (isEditableTarget(focused)) return focused
            }
            findFocusedEditableInTree(activeRoot)?.let { return it }
        }

        // 3. Scan ONLY focused or active application windows — never mutate inactive background windows
        val winList = runCatching { windows }.getOrNull().orEmpty()
        val eligible = winList
            .filter { win ->
                (win.isFocused || win.isActive) &&
                    win.type != AccessibilityWindowInfo.TYPE_SYSTEM &&
                    win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD
            }
            .sortedByDescending { win ->
                (if (win.isFocused) 4 else 0) + (if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) 1 else 0)
            }

        for (win in eligible) {
            val root = runCatching { win.root }.getOrNull() ?: continue
            val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            if (focused != null && isEditableTarget(focused)) {
                return focused
            }
            findFocusedEditableInTree(root)?.let { return it }
        }
        return null
    }

    /**
     * Strictly bounded BFS across virtual accessibility trees (Compose / Flutter) capping both
     * visited nodes and enqueued children so huge view hierarchies cannot cause memory/CPU spikes.
     */
    private fun findFocusedEditableInTree(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_BFS_VISITED) {
            val node = queue.removeFirst()
            visited++
            if (node.isFocused && isEditableTarget(node)) {
                return node
            }
            val remainingCapacity = MAX_BFS_QUEUE - queue.size
            if (remainingCapacity <= 0) continue
            val limit = min(min(node.childCount, MAX_BFS_CHILDREN_PER_NODE), remainingCapacity)
            for (i in 0 until limit) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child)
            }
        }
        return null
    }

    private fun isEditableTarget(node: AccessibilityNodeInfo): Boolean {
        if (!node.isEnabled || node.isPassword) return false
        if (node.isEditable) return true
        val supportsSetText = node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        val className = node.className?.toString().orEmpty()
        return supportsSetText && (className.contains("EditText", ignoreCase = true) || node.isFocused)
    }

    private fun readNodeText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        return node.text?.toString().orEmpty()
    }

    private fun buildEditorIdentity(node: AccessibilityNodeInfo): String {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val idPart = node.viewIdResourceName ?: node.className?.toString().orEmpty()
        val stableNodeId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !node.uniqueId.isNullOrEmpty()) {
            node.uniqueId!!
        } else {
            // AccessibilityNodeInfo.hashCode() hashes underlying (mSourceNodeId, mWindowId),
            // distinguishing distinct same-class EditTexts at identical coordinates on API < 33.
            "node#${node.hashCode()}"
        }
        // Use stable top-left origin rather than mutable right/bottom so auto-growing multiline
        // editors retain identity when inserting newlines.
        return "${node.windowId}|${node.packageName ?: ""}|$idPart|$stableNodeId|${bounds.left},${bounds.top}"
    }

    private fun syncUndoContext(node: AccessibilityNodeInfo): String {
        val identity = buildEditorIdentity(node)
        if (lastEditorIdentity != identity) {
            undoStack.clear()
            pendingLogicalCursor = null
            lastEditorIdentity = identity
        }
        return identity
    }

    private fun resolveEffectiveSelection(
        editorId: String,
        currentText: String,
        node: AccessibilityNodeInfo,
    ): Pair<Int, Int> {
        val pending = pendingLogicalCursor
        if (pending != null) {
            val resolved = pending.resolveSelection(
                editorIdentity = editorId,
                currentText = currentText,
                reportedStart = node.textSelectionStart,
                reportedEnd = node.textSelectionEnd,
                nowMs = SystemClock.uptimeMillis(),
            )
            if (resolved.first == pending.logicalCursor && resolved.second == pending.logicalCursor) {
                return resolved
            }
        }
        return node.textSelectionStart to node.textSelectionEnd
    }

    private fun cancelPendingSelection() {
        pendingSelectionRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSelectionRunnable = null
    }

    private fun applyTextAndCursor(
        node: AccessibilityNodeInfo,
        editorIdentity: String,
        text: String,
        cursorIndex: Int,
    ): Boolean {
        cancelPendingSelection()
        pendingLogicalCursor = null
        val revision = editRevision.incrementAndGet()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        if (ok) {
            val safeCursor = cursorIndex.coerceIn(0, text.length)
            if (safeCursor < text.length) {
                // Record logical cursor so any rapid follow-up edit within 60ms uses the true
                // logical caret rather than the temporary end-of-text caret left by ACTION_SET_TEXT.
                pendingLogicalCursor = PendingLogicalCursor(
                    editorIdentity = editorIdentity,
                    expectedText = text,
                    logicalCursor = safeCursor,
                    expiresAtMs = SystemClock.uptimeMillis() + 250L,
                )
                val task = Runnable {
                    pendingSelectionRunnable = null
                    if (activeInstance !== this@DockAccessibilityService) return@Runnable
                    if (editRevision.get() != revision) return@Runnable
                    val liveNode = findFocusedEditableNode() ?: return@Runnable
                    if (buildEditorIdentity(liveNode) != editorIdentity) return@Runnable
                    if (readNodeText(liveNode) != text) return@Runnable
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, safeCursor)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, safeCursor)
                    }
                    runCatching { liveNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs) }
                    pendingLogicalCursor = null
                }
                pendingSelectionRunnable = task
                mainHandler.postDelayed(task, 60L)
            }
        }
        return ok
    }

    fun executeStartOfficialOpenLessImeHold(): OfficialVoiceTriggerResult {
        // Hold-to-Talk in OfficialInterop strictly requires OpenLess IME so we can observe live
        // Idle/Recording state and expose an explicit Cancel button (the stateless overlay bubble
        // is toggle-only and supports Tap Toggle cleanly without hold ambiguity).
        findOfficialOpenLessImeNode(wantCancel = false)?.let { imeBtn ->
            val currentImeState = OfficialInteropStateParser.parseImeVoiceContentDescription(
                imeBtn.contentDescription?.toString(),
            )
            if (currentImeState != DictationState.Idle) {
                Log.i(TAG, "OFFICIAL_INTEROP_HOLD_START target=ime busy_state=$currentImeState")
                return OfficialVoiceTriggerResult.OpenLessUiNotActive
            }
            val ok = runCatching { imeBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (ok) {
                synchronized(officialHoldLock) {
                    activeOfficialImeHold = true
                    activeOfficialHoldWindowId = imeBtn.windowId
                    officialHoldGuard = null
                    officialHoldRecovery.clearOnConfirmedSuccess()
                }
                cancelOfficialHoldRecoveryTimer()
                Log.i(TAG, "OFFICIAL_INTEROP_HOLD_START target=ime ok=true win=${imeBtn.windowId}")
                return OfficialVoiceTriggerResult.TriggeredIme
            }
        }
        Log.i(TAG, "OFFICIAL_INTEROP_HOLD_START target=none")
        return OfficialVoiceTriggerResult.OpenLessUiNotActive
    }

    fun executeStopOfficialOpenLessVoice(): OfficialVoiceTriggerResult =
        executeStopOfficialOpenLessVoiceInWindow(requiredWindowId = null)

    private fun executeStopOfficialOpenLessVoiceInWindow(requiredWindowId: Int?): OfficialVoiceTriggerResult {
        // Strictly inspect live OpenLess IME voice state before clicking; NEVER click the
        // stateless floating overlay bubble on release so a hold release can never restart an
        // already-stopped dictation session.
        findOfficialOpenLessImeNode(wantCancel = false, requiredWindowId = requiredWindowId)?.let { imeBtn ->
            val currentImeState = OfficialInteropStateParser.parseImeVoiceContentDescription(
                imeBtn.contentDescription?.toString(),
            )
            if (currentImeState != DictationState.Recording) {
                Log.i(TAG, "OFFICIAL_INTEROP_STOP target=ime already_state=$currentImeState")
                return OfficialVoiceTriggerResult.AlreadyStopped
            }
            val ok = runCatching { imeBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (ok) {
                Log.i(TAG, "OFFICIAL_INTEROP_STOP target=ime ok=true")
                return OfficialVoiceTriggerResult.TriggeredIme
            }
        }
        Log.i(TAG, "OFFICIAL_INTEROP_STOP target=none")
        return OfficialVoiceTriggerResult.OpenLessUiNotActive
    }

    fun executeBackspace(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
        val currentText = readNodeText(node)
        val (selStart, selEnd) = resolveEffectiveSelection(editorId, currentText, node)
        val result = TextEditLogic.applyBackspace(currentText, selStart, selEnd)
        if (!result.changed) return true
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length
        val ok = applyTextAndCursor(node, editorId, result.text, result.cursorIndex)
        if (ok) {
            undoStack.pushCommittedEdit(currentText, preCursor, result.text)
        }
        Log.i(TAG, "A11Y_ACTION backspace ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeEnter(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
        val currentText = readNodeText(node)
        val (selStart, selEnd) = resolveEffectiveSelection(editorId, currentText, node)
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val multiLineHeightPx = (76f * resources.displayMetrics.density).toInt()
        val looksMultiLine = node.isMultiLine || bounds.height() >= multiLineHeightPx

        if (!looksMultiLine && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val hasImeEnter = node.actionList.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
            }
            if (hasImeEnter) {
                cancelPendingSelection()
                pendingLogicalCursor = null
                editRevision.incrementAndGet()
                val submitted = runCatching {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }.getOrDefault(false)
                if (submitted) {
                    Log.i(TAG, "A11Y_ACTION enter mode=ime_action ok=true")
                    return true
                }
            }
        }

        val result = TextEditLogic.insertNewline(currentText, selStart, selEnd)
        val ok = applyTextAndCursor(node, editorId, result.text, result.cursorIndex)
        if (ok) {
            undoStack.pushCommittedEdit(currentText, preCursor, result.text)
        }
        Log.i(TAG, "A11Y_ACTION enter mode=newline ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeUndo(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
        val currentText = readNodeText(node)
        val previous = undoStack.peekIfMatchesCurrent(currentText) ?: return false
        val ok = applyTextAndCursor(node, editorId, previous.first, previous.second)
        if (ok) {
            undoStack.commitTopPop()
        }
        Log.i(TAG, "A11Y_ACTION undo ok=$ok len=${currentText.length}->${previous.first.length}")
        return ok
    }

    fun cancelInFlightPolish() {
        activePolishOpId.incrementAndGet()
        abortPendingPolishCompletion("cancelled")
    }

    private fun completePendingPolishOnce(opId: Long, ok: Boolean, detail: String?) {
        val callback = synchronized(polishCompletionLock) {
            val current = activePolishCompletion
            if (current != null && current.first == opId) {
                activePolishCompletion = null
                current.second
            } else {
                null
            }
        }
        callback?.invoke(opId, ok, detail)
    }

    private fun abortPendingPolishCompletion(reason: String) {
        val pending = synchronized(polishCompletionLock) {
            val current = activePolishCompletion
            activePolishCompletion = null
            current
        } ?: return
        runCatching { pending.second(pending.first, false, reason) }
    }

    /**
     * Launches an operation-scoped async Voice Polish job. Returns the non-zero operation ID when
     * submitted to the background executor, or `null` if rejected synchronously (in which case
     * [onComplete] is NOT invoked so callers never see stale/unassigned operation IDs).
     */
    fun executeRuntimePolish(onComplete: (Long, Boolean, String?) -> Unit): Long? {
        val node = findFocusedEditableNode() ?: return null
        val snapshotEditorId = syncUndoContext(node)
        val snapshotText = readNodeText(node)
        val (selStart, selEnd) = resolveEffectiveSelection(snapshotEditorId, snapshotText, node)
        val hasSelection = selStart in 0..snapshotText.length &&
            selEnd in 0..snapshotText.length &&
            selStart != selEnd

        if (!RuntimePolishPolicy.isAllowed(
                isDebugBuild = BuildConfig.DEBUG,
                targetPackage = node.packageName?.toString(),
                ownPackage = packageName,
                hasExplicitSelection = hasSelection,
            )
        ) {
            return null
        }

        val targetSlice = if (hasSelection) {
            snapshotText.substring(min(selStart, selEnd), max(selStart, selEnd))
        } else {
            snapshotText
        }
        if (targetSlice.isBlank()) {
            return null
        }

        val opId = activePolishOpId.incrementAndGet()
        val snapshotRevision = editRevision.get()
        val preCursor = if (selEnd in 0..snapshotText.length) selEnd else snapshotText.length
        abortPendingPolishCompletion("superseded")
        synchronized(polishCompletionLock) {
            activePolishCompletion = opId to onComplete
        }

        polishExecutor.execute {
            // Check cancellation/supersession BEFORE transmitting any editor text over HTTPS
            if (activeInstance !== this@DockAccessibilityService || activePolishOpId.get() != opId) {
                mainHandler.post { completePendingPolishOnce(opId, false, "cancelled") }
                return@execute
            }
            val result = DeepSeekPolishClient.polishBlocking(targetSlice)
            mainHandler.post {
                if (activeInstance !== this@DockAccessibilityService || activePolishOpId.get() != opId) {
                    completePendingPolishOnce(opId, false, "cancelled")
                    return@post
                }
                result.fold(
                    onSuccess = { polished ->
                        val liveNode = findFocusedEditableNode()
                        if (liveNode == null) {
                            completePendingPolishOnce(opId, false, "focus_lost")
                            return@fold
                        }
                        val liveEditorId = buildEditorIdentity(liveNode)
                        val liveText = readNodeText(liveNode)
                        if (!PolishApplyGuard.canApply(
                                snapshotEditorId = snapshotEditorId,
                                liveEditorId = liveEditorId,
                                snapshotText = snapshotText,
                                liveText = liveText,
                                snapshotRevision = snapshotRevision,
                                liveRevision = editRevision.get(),
                            )
                        ) {
                            Log.w(TAG, "A11Y_ACTION polish aborted: target field or text changed in flight")
                            completePendingPolishOnce(opId, false, "stale_target")
                            return@fold
                        }

                        val edit = if (hasSelection) {
                            TextEditLogic.replaceRangeOrAll(liveText, selStart, selEnd, polished)
                        } else {
                            TextEditLogic.replaceRangeOrAll(liveText, -1, -1, polished)
                        }
                        val applied = applyTextAndCursor(liveNode, liveEditorId, edit.text, edit.cursorIndex)
                        if (applied) {
                            undoStack.pushCommittedEdit(snapshotText, preCursor, edit.text)
                        }
                        Log.i(TAG, "A11Y_ACTION polish ok=$applied len=${liveText.length}->${edit.text.length}")
                        completePendingPolishOnce(opId, applied, if (applied) polished else "apply_failed")
                    },
                    onFailure = { err ->
                        Log.w(TAG, "A11Y_ACTION polish failed: ${err.message}")
                        completePendingPolishOnce(opId, false, err.message)
                    },
                )
            }
        }
        return opId
    }

    companion object {
        private const val TAG = "OpenLessDock"
        private const val MAX_BFS_VISITED = 240
        private const val MAX_BFS_QUEUE = 256
        private const val MAX_BFS_CHILDREN_PER_NODE = 64
        private const val OFFICIAL_RECOVERY_TTL_MS = 5_000L

        @Volatile
        private var activeInstance: DockAccessibilityService? = null

        private val officialHoldLock = Any()

        @Volatile
        private var activeOfficialImeHold: Boolean = false

        @Volatile
        private var activeOfficialHoldWindowId: Int = -1

        @Volatile
        private var officialHoldGuard: OfficialHoldRecoveryGuard? = null

        private val officialHoldRecovery = PendingTerminationTracker(maxAutoRetries = 6)

        private fun armOfficialRecoveryLocked(action: PendingCompanionAction) {
            if (!activeOfficialImeHold || activeOfficialHoldWindowId <= 0) return
            officialHoldRecovery.arm(action)
            officialHoldRecovery.resetAutoRetryBudget()
            officialHoldGuard = OfficialHoldRecoveryGuard(
                boundImeWindowId = activeOfficialHoldWindowId,
                expiresAtUptimeMs = SystemClock.uptimeMillis() + OFFICIAL_RECOVERY_TTL_MS,
            )
        }

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _hasEditableInputFocus = MutableStateFlow(false)
        val hasEditableInputFocus: StateFlow<Boolean> = _hasEditableInputFocus.asStateFlow()

        private val _focusedPackage = MutableStateFlow<String?>(null)
        val focusedPackage: StateFlow<String?> = _focusedPackage.asStateFlow()

        fun performBackspace(): Boolean = activeInstance?.executeBackspace() ?: false
        fun performEnter(): Boolean = activeInstance?.executeEnter() ?: false
        fun performUndo(): Boolean = activeInstance?.executeUndo() ?: false

        fun hasActiveOfficialImeHold(): Boolean = synchronized(officialHoldLock) {
            activeOfficialImeHold || officialHoldRecovery.hasPending()
        }

        fun flushPendingOfficialHoldAction() {
            val instance = activeInstance ?: return
            instance.mainHandler.post { instance.flushPendingOfficialHoldActionIfReady() }
        }

        fun triggerOfficialOpenLessVoice(): OfficialVoiceTriggerResult =
            activeInstance?.executeTriggerOfficialOpenLessVoice()
                ?: OfficialVoiceTriggerResult.AccessibilityNotRunning

        fun startOfficialOpenLessImeHold(): OfficialVoiceTriggerResult =
            activeInstance?.executeStartOfficialOpenLessImeHold()
                ?: OfficialVoiceTriggerResult.AccessibilityNotRunning

        fun stopOfficialOpenLessVoice(): OfficialVoiceTriggerResult {
            val instance = activeInstance
            if (instance == null) {
                synchronized(officialHoldLock) {
                    armOfficialRecoveryLocked(PendingCompanionAction.STOP_HOLD)
                }
                return OfficialVoiceTriggerResult.AccessibilityNotRunning
            }
            val boundWin = synchronized(officialHoldLock) {
                activeOfficialHoldWindowId.takeIf { activeOfficialImeHold && it > 0 }
            }
            val result = instance.executeStopOfficialOpenLessVoiceInWindow(requiredWindowId = boundWin)
            when (result) {
                OfficialVoiceTriggerResult.TriggeredIme,
                OfficialVoiceTriggerResult.AlreadyStopped,
                -> {
                    synchronized(officialHoldLock) {
                        activeOfficialImeHold = false
                        activeOfficialHoldWindowId = -1
                        officialHoldGuard = null
                        officialHoldRecovery.clearOnConfirmedSuccess()
                    }
                    instance.cancelOfficialHoldRecoveryTimer()
                }
                OfficialVoiceTriggerResult.OpenLessUiNotActive,
                OfficialVoiceTriggerResult.AccessibilityNotRunning,
                OfficialVoiceTriggerResult.TriggeredOverlay,
                -> {
                    val shouldRetry = synchronized(officialHoldLock) {
                        if (activeOfficialImeHold && activeOfficialHoldWindowId > 0) {
                            armOfficialRecoveryLocked(PendingCompanionAction.STOP_HOLD)
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldRetry) {
                        instance.scheduleOfficialHoldRecoveryTimer()
                    }
                }
            }
            return result
        }

        fun cancelOfficialOpenLessVoice(): OfficialVoiceTriggerResult {
            val instance = activeInstance
            if (instance == null) {
                synchronized(officialHoldLock) {
                    armOfficialRecoveryLocked(PendingCompanionAction.CANCEL_SESSION)
                }
                return OfficialVoiceTriggerResult.AccessibilityNotRunning
            }
            val boundWin = synchronized(officialHoldLock) {
                activeOfficialHoldWindowId.takeIf { activeOfficialImeHold && it > 0 }
            }
            val result = instance.executeCancelOfficialOpenLessVoiceInWindow(requiredWindowId = boundWin)
            if (result == OfficialVoiceTriggerResult.TriggeredIme) {
                synchronized(officialHoldLock) {
                    activeOfficialImeHold = false
                    activeOfficialHoldWindowId = -1
                    officialHoldGuard = null
                    officialHoldRecovery.clearOnConfirmedSuccess()
                }
                instance.cancelOfficialHoldRecoveryTimer()
                return result
            }
            if (instance.readOfficialOpenLessImeState(requiredWindowId = boundWin) == DictationState.Idle) {
                synchronized(officialHoldLock) {
                    activeOfficialImeHold = false
                    activeOfficialHoldWindowId = -1
                    officialHoldGuard = null
                    officialHoldRecovery.clearOnConfirmedSuccess()
                }
                instance.cancelOfficialHoldRecoveryTimer()
                return OfficialVoiceTriggerResult.AlreadyStopped
            }
            val shouldRetry = synchronized(officialHoldLock) {
                if (activeOfficialImeHold && activeOfficialHoldWindowId > 0) {
                    armOfficialRecoveryLocked(PendingCompanionAction.CANCEL_SESSION)
                    true
                } else {
                    false
                }
            }
            if (shouldRetry) {
                instance.scheduleOfficialHoldRecoveryTimer()
            }
            return result
        }

        fun cancelActivePolish() {
            activeInstance?.cancelInFlightPolish()
        }

        fun performRuntimePolish(onComplete: (Long, Boolean, String?) -> Unit): Long? {
            val instance = activeInstance ?: return null
            return instance.executeRuntimePolish(onComplete)
        }

        fun forceRefreshFocus() {
            activeInstance?.refreshFocusState()
        }

        fun syncSoftKeyboardPolicy() {
            val instance = activeInstance ?: return
            instance.mainHandler.post { instance.syncSoftKeyboardState() }
        }
    }
}
