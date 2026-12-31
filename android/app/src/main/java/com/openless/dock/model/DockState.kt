package com.openless.dock.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DockButtonKind {
    Voice,
    Backspace,
    Enter,
    Undo,
    Edit,
    Collapse,
    Settings,
}

enum class DictationState {
    Idle,
    Recording,
    Processing,
}

enum class HoldReleaseDecision {
    CancelStrayTap,
    DeferredStop,
    ImmediateStop,
}

/**
 * Pure interaction & geometry policy — zero Android framework dependencies so every rule is
 * exhaustively unit-tested on JVM.
 */
object VoiceTouchPolicy {
    const val STRAY_TAP_CANCEL_MS = 180L
    const val SHORT_UTTERANCE_GUARD_MS = 380L
    const val DEFERRED_STOP_TARGET_MS = 400L

    /**
     * When voiceTriggerMode == "hold", the Voice button NEVER supports dragging so thumb jitter
     * cannot conflict with Hold-to-Talk. In "toggle" mode, Voice remains draggable like every other key.
     */
    fun canButtonDrag(kind: DockButtonKind, voiceTriggerMode: String): Boolean =
        !(kind == DockButtonKind.Voice && voiceTriggerMode == "hold")

    fun shouldStartVoiceOnDown(
        kind: DockButtonKind,
        voiceTriggerMode: String,
        currentDictationState: DictationState,
    ): Boolean =
        kind == DockButtonKind.Voice &&
            voiceTriggerMode == "hold" &&
            currentDictationState != DictationState.Recording

    fun classifyHoldRelease(heldMs: Long): HoldReleaseDecision = when {
        heldMs < STRAY_TAP_CANCEL_MS -> HoldReleaseDecision.CancelStrayTap
        heldMs < SHORT_UTTERANCE_GUARD_MS -> HoldReleaseDecision.DeferredStop
        else -> HoldReleaseDecision.ImmediateStop
    }

    fun deferredStopDelayMs(heldMs: Long): Long =
        max(120L, DEFERRED_STOP_TARGET_MS - heldMs)
}

data class DockAnchor(
    val x: Int,
    val y: Int,
    val edge: String,
    val yRatio: Double,
    val freeXRatio: Double,
    val collapsedByBezelPush: Boolean,
)

object DockGeometry {
    fun computeAnchoredPosition(
        config: DockConfig,
        dockWidth: Int,
        dockHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        topInset: Int,
        bottomInset: Int,
        edgeMarginPx: Int,
    ): Pair<Int, Int> {
        val usableTop = topInset
        val usableBottom = max(usableTop + dockHeight, screenHeight - bottomInset)
        val availY = max(0, usableBottom - usableTop - dockHeight)
        val y = (usableTop + (availY * config.anchorYRatio.coerceIn(0.0, 1.0)).roundToInt())
            .coerceIn(usableTop, max(usableTop, usableBottom - dockHeight))

        val x = when {
            config.collapsed -> if (config.anchorEdge == "left") 0 else max(0, screenWidth - dockWidth)
            config.edgeSnap -> {
                val maxX = max(0, screenWidth - dockWidth)
                val targetX = if (config.anchorEdge == "left") edgeMarginPx else screenWidth - dockWidth - edgeMarginPx
                targetX.coerceIn(0, maxX)
            }
            else -> {
                val availX = max(0, screenWidth - dockWidth)
                (availX * config.freeXRatio.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, availX)
            }
        }
        return x to y
    }

    fun resolveDropAnchor(
        dropX: Int,
        dropY: Int,
        dockWidth: Int,
        dockHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        topInset: Int,
        bottomInset: Int,
        bezelPushThresholdPx: Int,
        currentlyCollapsed: Boolean,
    ): DockAnchor {
        val usableTop = topInset
        val usableBottom = max(usableTop + dockHeight, screenHeight - bottomInset)
        val availX = max(1, screenWidth - dockWidth)
        val availY = max(1, usableBottom - usableTop - dockHeight)

        val pushedLeft = !currentlyCollapsed && dropX <= -bezelPushThresholdPx
        val pushedRight = !currentlyCollapsed && (dropX + dockWidth) >= (screenWidth + bezelPushThresholdPx)

        val centerX = dropX + dockWidth / 2.0
        val edge = when {
            pushedLeft -> "left"
            pushedRight -> "right"
            centerX < screenWidth / 2.0 -> "left"
            else -> "right"
        }

        val clampedY = dropY.coerceIn(usableTop, max(usableTop, usableBottom - dockHeight))
        val clampedX = dropX.coerceIn(0, max(0, screenWidth - dockWidth))
        val yRatio = ((clampedY - usableTop).toDouble() / availY.toDouble()).coerceIn(0.0, 1.0)
        val freeXRatio = (clampedX.toDouble() / availX.toDouble()).coerceIn(0.0, 1.0)

        return DockAnchor(
            x = clampedX,
            y = clampedY,
            edge = edge,
            yRatio = yRatio,
            freeXRatio = freeXRatio,
            collapsedByBezelPush = pushedLeft || pushedRight,
        )
    }

    fun exceedsDragThreshold(dx: Float, dy: Float, thresholdPx: Float): Boolean =
        abs(dx) > thresholdPx || abs(dy) > thresholdPx
}

data class TextEditResult(
    val text: String,
    val cursorIndex: Int,
    val changed: Boolean,
)

/**
 * Pure Unicode-safe text manipulation for AccessibilityService Backspace, Enter, and Undo stack.
 */
object TextEditLogic {
    fun applyBackspace(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
    ): TextEditResult {
        if (text.isEmpty()) return TextEditResult(text, 0, changed = false)

        val len = text.length
        val hasSelection = selectionStart in 0..len && selectionEnd in 0..len
        val rawStart = if (hasSelection) min(selectionStart, selectionEnd) else len
        val rawEnd = if (hasSelection) max(selectionStart, selectionEnd) else len

        if (rawEnd > rawStart) {
            val next = text.removeRange(rawStart, rawEnd)
            return TextEditResult(next, rawStart, changed = true)
        }

        if (rawStart <= 0) {
            return TextEditResult(text, 0, changed = false)
        }

        // Delete one full Unicode code point (handles surrogate pairs like emoji cleanly)
        val prevCpIndex = Character.offsetByCodePoints(text, rawStart, -1)
        val next = text.removeRange(prevCpIndex, rawStart)
        return TextEditResult(next, prevCpIndex, changed = true)
    }

    fun insertNewline(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
    ): TextEditResult {
        val len = text.length
        val hasSelection = selectionStart in 0..len && selectionEnd in 0..len
        val start = if (hasSelection) min(selectionStart, selectionEnd) else len
        val end = if (hasSelection) max(selectionStart, selectionEnd) else len
        val next = buildString(len + 1) {
            append(text, 0, start)
            append('\n')
            append(text, end, len)
        }
        return TextEditResult(next, start + 1, changed = true)
    }

    fun replaceRangeOrAll(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        replacement: String,
    ): TextEditResult {
        val len = text.length
        val hasSelection = selectionStart in 0..len && selectionEnd in 0..len && selectionStart != selectionEnd
        return if (hasSelection) {
            val start = min(selectionStart, selectionEnd)
            val end = max(selectionStart, selectionEnd)
            val next = buildString(len - (end - start) + replacement.length) {
                append(text, 0, start)
                append(replacement)
                append(text, end, len)
            }
            TextEditResult(next, start + replacement.length, changed = next != text)
        } else {
            TextEditResult(replacement, replacement.length, changed = replacement != text)
        }
    }
}

class TextUndoStack(private val maxEntries: Int = 24) {
    private val history = ArrayDeque<Pair<String, Int>>()

    fun pushSnapshot(text: String, cursor: Int) {
        val top = history.lastOrNull()
        if (top != null && top.first == text) return
        if (history.size >= maxEntries) history.removeFirst()
        history.addLast(text to cursor)
    }

    fun popDifferentFrom(currentText: String): Pair<String, Int>? {
        while (history.isNotEmpty()) {
            val entry = history.removeLast()
            if (entry.first != currentText) return entry
        }
        return null
    }

    fun clear() = history.clear()
}

/**
 * Pure identity + revision guard preventing asynchronous Voice Polish completions from overwriting
 * intervening edits or an unrelated newly-focused field/app.
 */
object PolishApplyGuard {
    fun canApply(
        snapshotEditorId: String,
        liveEditorId: String,
        snapshotText: String,
        liveText: String,
        snapshotRevision: Long,
        liveRevision: Long,
    ): Boolean =
        snapshotEditorId.isNotEmpty() &&
            snapshotEditorId == liveEditorId &&
            snapshotRevision == liveRevision &&
            snapshotText == liveText
}

/**
 * Privacy boundary for the debug-only standalone DeepSeek test polish backend:
 * never sends an unrelated app's entire unfocused/unselected private text to an external API.
 */
object RuntimePolishPolicy {
    fun isAllowed(
        isDebugBuild: Boolean,
        targetPackage: String?,
        ownPackage: String,
        hasExplicitSelection: Boolean,
    ): Boolean {
        if (!isDebugBuild) return false
        if (targetPackage == ownPackage) return true
        return hasExplicitSelection
    }
}

/**
 * Non-trapping soft-keyboard suppression policy for Android AccessibilityService.SoftKeyboardController.
 * Suppresses the typing keyboard ONLY while the user opted in AND the dock is actively running,
 * permitted, enabled, has action buttons, and is expanded (not collapsed to the edge ear).
 */
object SoftKeyboardPolicy {
    fun shouldSuppressSoftKeyboard(
        config: DockConfig,
        overlayServiceActive: Boolean,
        overlayPermissionGranted: Boolean,
    ): Boolean =
        config.suppressSoftKeyboard &&
            config.enabled &&
            !config.collapsed &&
            config.hasAnyActionButton() &&
            overlayServiceActive &&
            overlayPermissionGranted
}
