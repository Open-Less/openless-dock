package com.openless.dock.platform

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.TextEditLogic
import com.openless.dock.model.TextUndoStack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Zero-focus-steal input bridge for Android:
 * - Tracks live editable text focus across all apps to drive displayMode == "auto" (Text Input only).
 * - Performs Unicode-safe Backspace, Enter, Undo snapshot restore, and AI/OpenLess Voice Polish
 *   directly on the focused editable AccessibilityNodeInfo without opening an IME or stealing focus.
 */
class DockAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val polishExecutor = Executors.newSingleThreadExecutor()
    private val undoStack = TextUndoStack(maxEntries = 24)
    private var lastContextKey: String? = null
    private val debouncedRefreshRunnable = Runnable { refreshFocusState() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _isRunning.value = true
        refreshFocusState()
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
        }
    }

    override fun onInterrupt() {
        // Nothing to interrupt
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        mainHandler.removeCallbacks(debouncedRefreshRunnable)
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
        val changed = _hasEditableInputFocus.value != hasFocus || _focusedPackage.value != pkg
        _hasEditableInputFocus.value = hasFocus
        _focusedPackage.value = pkg
        if (changed) {
            Log.i(TAG, "A11Y_FOCUS editable=$hasFocus pkg=${pkg ?: "none"}")
            DockOverlayService.requestRefresh(this)
        }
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

        // 3. Scan interactive application windows (prioritizing focused application window)
        val winList = runCatching { windows }.getOrNull().orEmpty()
        val prioritized = winList.sortedByDescending { win ->
            (if (win.isFocused) 4 else 0) +
                (if (win.isActive) 2 else 0) +
                (if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) 1 else 0)
        }
        for (win in prioritized) {
            if (win.type == AccessibilityWindowInfo.TYPE_SYSTEM ||
                win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
            ) continue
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
     * Bounded BFS across virtual accessibility trees (Jetpack Compose OutlinedTextField / BasicTextField,
     * Flutter, custom editors) where Android's native View FOCUS_INPUT resolves only to the host view
     * rather than the focused editable semantics node.
     */
    private fun findFocusedEditableInTree(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 280) {
            val node = queue.removeFirst()
            visited++
            if (node.isFocused && isEditableTarget(node)) {
                return node
            }
            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child)
            }
        }
        return null
    }

    private fun isEditableTarget(node: AccessibilityNodeInfo): Boolean {
        if (!node.isEnabled || node.isPassword) return false
        if (node.isEditable) return true
        // Some custom editors expose ACTION_SET_TEXT even without setting isEditable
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

    private fun syncUndoContext(node: AccessibilityNodeInfo) {
        val key = "${node.packageName ?: ""}:${node.viewIdResourceName ?: node.className ?: ""}"
        if (lastContextKey != key) {
            undoStack.clear()
            lastContextKey = key
        }
    }

    private fun applyTextAndCursor(node: AccessibilityNodeInfo, text: String, cursorIndex: Int): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        if (ok) {
            val safeCursor = cursorIndex.coerceIn(0, text.length)
            // ACTION_SET_TEXT already places the caret at text.length in both EditText and
            // Jetpack Compose BasicTextField. Sending ACTION_SET_SELECTION synchronously in the
            // same frame on Compose can capture the pre-recomposition TextFieldValue and revert
            // the edit, so mid-text cursor positioning is deferred cleanly to the next frame.
            if (safeCursor < text.length) {
                mainHandler.postDelayed({
                    if (activeInstance !== this@DockAccessibilityService) return@postDelayed
                    val liveNode = findFocusedEditableNode() ?: return@postDelayed
                    if (readNodeText(liveNode) != text) return@postDelayed
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, safeCursor)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, safeCursor)
                    }
                    runCatching { liveNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs) }
                }, 60L)
            }
        }
        return ok
    }

    fun executeBackspace(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        syncUndoContext(node)
        val currentText = readNodeText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val result = TextEditLogic.applyBackspace(currentText, selStart, selEnd)
        if (!result.changed) return true
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length
        undoStack.pushSnapshot(currentText, preCursor)
        val ok = applyTextAndCursor(node, result.text, result.cursorIndex)
        Log.i(TAG, "A11Y_ACTION backspace ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeEnter(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        syncUndoContext(node)
        val currentText = readNodeText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length
        undoStack.pushSnapshot(currentText, preCursor)

        // Single-line inputs (search/URL/chat send bars) prefer IME submit action on API 30+,
        // whereas multi-line editors (including Jetpack Compose OutlinedTextField which leaves
        // legacy AccessibilityNodeInfo.isMultiLine=false) should insert a real newline.
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val multiLineHeightPx = (76f * resources.displayMetrics.density).toInt()
        val looksMultiLine = node.isMultiLine || bounds.height() >= multiLineHeightPx

        if (!looksMultiLine && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val hasImeEnter = node.actionList.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
            }
            if (hasImeEnter) {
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
        val ok = applyTextAndCursor(node, result.text, result.cursorIndex)
        Log.i(TAG, "A11Y_ACTION enter mode=newline ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeUndo(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        syncUndoContext(node)
        val currentText = readNodeText(node)
        val previous = undoStack.popDifferentFrom(currentText) ?: return false
        val ok = applyTextAndCursor(node, previous.first, previous.second)
        Log.i(TAG, "A11Y_ACTION undo ok=$ok len=${currentText.length}->${previous.first.length}")
        return ok
    }

    fun executeRuntimePolish(onComplete: (Boolean, String?) -> Unit) {
        val node = findFocusedEditableNode()
        if (node == null) {
            onComplete(false, "no_editable_focus")
            return
        }
        syncUndoContext(node)
        val currentText = readNodeText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val hasSelection = selStart in 0..currentText.length &&
            selEnd in 0..currentText.length &&
            selStart != selEnd
        val targetSlice = if (hasSelection) {
            currentText.substring(min(selStart, selEnd), max(selStart, selEnd))
        } else {
            currentText
        }
        if (targetSlice.isBlank()) {
            onComplete(false, "empty_text")
            return
        }
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length
        undoStack.pushSnapshot(currentText, preCursor)

        polishExecutor.execute {
            val result = DeepSeekPolishClient.polishBlocking(targetSlice)
            mainHandler.post {
                result.fold(
                    onSuccess = { polished ->
                        val liveNode = findFocusedEditableNode()
                        if (liveNode == null) {
                            onComplete(false, "focus_lost")
                            return@fold
                        }
                        val liveText = readNodeText(liveNode)
                        val edit = if (hasSelection && liveText == currentText) {
                            TextEditLogic.replaceRangeOrAll(liveText, selStart, selEnd, polished)
                        } else {
                            TextEditLogic.replaceRangeOrAll(liveText, -1, -1, polished)
                        }
                        val applied = applyTextAndCursor(liveNode, edit.text, edit.cursorIndex)
                        Log.i(TAG, "A11Y_ACTION polish ok=$applied len=${liveText.length}->${edit.text.length}")
                        onComplete(applied, if (applied) polished else "apply_failed")
                    },
                    onFailure = { err ->
                        Log.w(TAG, "A11Y_ACTION polish failed: ${err.message}")
                        onComplete(false, err.message)
                    },
                )
            }
        }
    }

    companion object {
        private const val TAG = "OpenLessDock"

        @Volatile
        private var activeInstance: DockAccessibilityService? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _hasEditableInputFocus = MutableStateFlow(false)
        val hasEditableInputFocus: StateFlow<Boolean> = _hasEditableInputFocus.asStateFlow()

        private val _focusedPackage = MutableStateFlow<String?>(null)
        val focusedPackage: StateFlow<String?> = _focusedPackage.asStateFlow()

        fun performBackspace(): Boolean = activeInstance?.executeBackspace() ?: false
        fun performEnter(): Boolean = activeInstance?.executeEnter() ?: false
        fun performUndo(): Boolean = activeInstance?.executeUndo() ?: false

        fun performRuntimePolish(onComplete: (Boolean, String?) -> Unit) {
            val instance = activeInstance
            if (instance == null) {
                onComplete(false, "a11y_disabled")
                return
            }
            instance.executeRuntimePolish(onComplete)
        }

        fun forceRefreshFocus() {
            activeInstance?.refreshFocusState()
        }
    }
}
