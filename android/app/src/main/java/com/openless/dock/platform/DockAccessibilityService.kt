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
import com.openless.dock.BuildConfig
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.PolishApplyGuard
import com.openless.dock.model.RuntimePolishPolicy
import com.openless.dock.model.TextEditLogic
import com.openless.dock.model.TextUndoStack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * Zero-focus-steal input bridge for Android:
 * - Tracks live editable text focus across all apps (including Jetpack Compose / Flutter virtual
 *   semantics trees) to drive displayMode == "auto" (Text Input only).
 * - Performs Unicode-safe Backspace, Enter, per-editor-scoped Undo snapshot restore, and guarded
 *   AI/OpenLess Voice Polish directly on the focused AccessibilityNodeInfo without stealing focus.
 */
class DockAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val polishExecutor = Executors.newSingleThreadExecutor()
    private val undoStack = TextUndoStack(maxEntries = 24)
    private val editRevision = AtomicLong(0L)

    private var lastEditorIdentity: String? = null
    private var pendingSelectionRunnable: Runnable? = null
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
        mainHandler.removeCallbacksAndMessages(null)
        pendingSelectionRunnable = null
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
            editRevision.incrementAndGet()
            if (identity != null) {
                undoStack.clear()
                lastEditorIdentity = identity
            } else {
                lastEditorIdentity = null
            }
        }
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

    /**
     * Builds a fine-grained editor identity combining windowId, package, resource/class, and
     * screen bounds so distinct Compose fields or repeated list editors in the same app never
     * cross-contaminate Undo history or async polish completions.
     */
    private fun buildEditorIdentity(node: AccessibilityNodeInfo): String {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val idPart = node.viewIdResourceName ?: node.className?.toString().orEmpty()
        val unique = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            node.uniqueId.orEmpty()
        } else {
            ""
        }
        return "${node.windowId}|${node.packageName ?: ""}|$idPart|$unique|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
    }

    private fun syncUndoContext(node: AccessibilityNodeInfo): String {
        val identity = buildEditorIdentity(node)
        if (lastEditorIdentity != identity) {
            undoStack.clear()
            lastEditorIdentity = identity
        }
        return identity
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
        val revision = editRevision.incrementAndGet()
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
            // the edit, so mid-text cursor positioning is deferred cleanly and revision-guarded.
            if (safeCursor < text.length) {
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
                }
                pendingSelectionRunnable = task
                mainHandler.postDelayed(task, 60L)
            }
        }
        return ok
    }

    fun executeBackspace(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
        val currentText = readNodeText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val result = TextEditLogic.applyBackspace(currentText, selStart, selEnd)
        if (!result.changed) return true
        val preCursor = if (selEnd in 0..currentText.length) selEnd else currentText.length
        undoStack.pushSnapshot(currentText, preCursor)
        val ok = applyTextAndCursor(node, editorId, result.text, result.cursorIndex)
        Log.i(TAG, "A11Y_ACTION backspace ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeEnter(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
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
                cancelPendingSelection()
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
        Log.i(TAG, "A11Y_ACTION enter mode=newline ok=$ok len=${currentText.length}->${result.text.length}")
        return ok
    }

    fun executeUndo(): Boolean {
        val node = findFocusedEditableNode() ?: return false
        val editorId = syncUndoContext(node)
        val currentText = readNodeText(node)
        val previous = undoStack.popDifferentFrom(currentText) ?: return false
        val ok = applyTextAndCursor(node, editorId, previous.first, previous.second)
        Log.i(TAG, "A11Y_ACTION undo ok=$ok len=${currentText.length}->${previous.first.length}")
        return ok
    }

    fun executeRuntimePolish(onComplete: (Boolean, String?) -> Unit) {
        val node = findFocusedEditableNode()
        if (node == null) {
            onComplete(false, "no_editable_focus")
            return
        }
        val snapshotEditorId = syncUndoContext(node)
        val snapshotText = readNodeText(node)
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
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
            onComplete(false, "selection_required_or_release_disabled")
            return
        }

        val targetSlice = if (hasSelection) {
            snapshotText.substring(min(selStart, selEnd), max(selStart, selEnd))
        } else {
            snapshotText
        }
        if (targetSlice.isBlank()) {
            onComplete(false, "empty_text")
            return
        }

        val snapshotRevision = editRevision.get()
        val preCursor = if (selEnd in 0..snapshotText.length) selEnd else snapshotText.length

        polishExecutor.execute {
            val result = DeepSeekPolishClient.polishBlocking(targetSlice)
            mainHandler.post {
                if (activeInstance !== this@DockAccessibilityService) {
                    onComplete(false, "service_destroyed")
                    return@post
                }
                result.fold(
                    onSuccess = { polished ->
                        val liveNode = findFocusedEditableNode()
                        if (liveNode == null) {
                            onComplete(false, "focus_lost")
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
                            onComplete(false, "stale_target")
                            return@fold
                        }

                        undoStack.pushSnapshot(snapshotText, preCursor)
                        val edit = if (hasSelection) {
                            TextEditLogic.replaceRangeOrAll(liveText, selStart, selEnd, polished)
                        } else {
                            TextEditLogic.replaceRangeOrAll(liveText, -1, -1, polished)
                        }
                        val applied = applyTextAndCursor(liveNode, liveEditorId, edit.text, edit.cursorIndex)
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
