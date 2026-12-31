package com.openless.dock.bridge

import android.app.Activity
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.openless.dock.model.DictationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class PendingCompanionAction {
    NONE,
    STOP_HOLD,
    CANCEL_SESSION,
}

/**
 * Pure state tracker for deferred STOP/CANCEL recovery across transient dispatch failures
 * and overlay teardown. Ownership is NEVER cleared before the termination action succeeds
 * or the target confirms termination.
 */
class PendingTerminationTracker(private val maxAutoRetries: Int = 12) {
    @Volatile
    var pendingAction: PendingCompanionAction = PendingCompanionAction.NONE
        private set

    @Volatile
    var targetSessionId: Long = 0L
        private set

    @Volatile
    var retryAttempts: Int = 0
        private set

    fun arm(action: PendingCompanionAction, targetSessionId: Long = 0L) {
        if (action == PendingCompanionAction.NONE) return
        // CANCEL supersedes pending STOP for the same/active session; STOP never downgrades CANCEL.
        if (pendingAction == PendingCompanionAction.CANCEL_SESSION &&
            action == PendingCompanionAction.STOP_HOLD &&
            (this.targetSessionId == 0L || targetSessionId == this.targetSessionId)
        ) {
            return
        }
        if (pendingAction != action || this.targetSessionId != targetSessionId) {
            retryAttempts = 0
        }
        pendingAction = action
        this.targetSessionId = targetSessionId
    }

    fun hasPending(): Boolean = pendingAction != PendingCompanionAction.NONE

    fun nextRetryDelayMs(): Long? {
        if (pendingAction == PendingCompanionAction.NONE) return null
        if (retryAttempts >= maxAutoRetries) return null
        val shift = retryAttempts.coerceAtMost(4)
        retryAttempts += 1
        return (300L shl shift).coerceAtMost(4800L)
    }

    fun resetAutoRetryBudget() {
        retryAttempts = 0
    }

    fun clearOnConfirmedSuccess() {
        pendingAction = PendingCompanionAction.NONE
        targetSessionId = 0L
        retryAttempts = 0
    }

    /**
     * Clears any deferred STOP/CANCEL bound to an older session once a newer or externally-owned
     * companion session takes over, preventing stale recovery from killing a newer recording.
     */
    fun clearIfSupersededBySession(incomingSessionId: Long, isExternalOwner: Boolean): Boolean {
        if (!hasPending()) return false
        val boundId = targetSessionId
        if (boundId > 0L && incomingSessionId > 0L && incomingSessionId != boundId &&
            (isExternalOwner || incomingSessionId > boundId)
        ) {
            clearOnConfirmedSuccess()
            return true
        }
        return false
    }

    fun clearIfExternalStateSatisfies(nextState: DictationState, incomingSessionId: Long = 0L): Boolean {
        if (!hasPending()) return false
        if (targetSessionId > 0L && incomingSessionId > 0L && incomingSessionId != targetSessionId) {
            return false
        }
        val satisfied = when (pendingAction) {
            PendingCompanionAction.NONE -> false
            PendingCompanionAction.STOP_HOLD -> nextState == DictationState.Processing || nextState == DictationState.Idle
            PendingCompanionAction.CANCEL_SESSION -> nextState == DictationState.Idle
        }
        if (satisfied) {
            clearOnConfirmedSuccess()
        }
        return satisfied
    }
}

enum class CompanionLinkMode {
    /** Same-signature OpenLess companion with full Route A Intent/Broadcast protocol. */
    SignedBridge,

    /** Official OpenLess package installed under a different signing key; bridged via Accessibility UI interop. */
    OfficialInterop,

    /** OpenLess package not installed; Dock operates as standalone floating keypad. */
    Standalone,
}

/**
 * Pure parser mapping official OpenLess Android Accessibility/Notification hints to DictationState.
 */
object OfficialInteropStateParser {
    private val imeRecordingLabels = setOf("finish dictation", "结束听写")
    private val imeProcessingLabels = setOf("processing dictation", "正在处理听写")
    private val imeIdleLabels = setOf("start dictation", "开始听写", "voice input", "语音输入", "语音输入 / voice input")
    private val imeCancelLabels = setOf("cancel dictation", "取消听写")

    fun parseImeVoiceContentDescription(desc: String?): DictationState? {
        val norm = desc?.trim()?.lowercase().orEmpty()
        return when {
            norm in imeRecordingLabels -> DictationState.Recording
            norm in imeProcessingLabels -> DictationState.Processing
            norm in imeIdleLabels -> DictationState.Idle
            else -> null
        }
    }

    fun isImeVoiceButtonDescription(desc: String?): Boolean =
        parseImeVoiceContentDescription(desc) != null

    fun isImeCancelButtonDescription(desc: String?): Boolean {
        val norm = desc?.trim()?.lowercase().orEmpty()
        return norm in imeCancelLabels
    }

    fun parseNotificationOrToastText(text: String?): DictationState? {
        val norm = text?.trim()?.lowercase().orEmpty()
        if (norm.isEmpty()) return null
        return when {
            norm.contains("已取消") || norm.contains("cancelled") || norm.contains("canceled") ||
                norm.contains("失败") || norm.contains("错误") || norm.contains("未就绪") ||
                norm.contains("权限") || norm.contains("未配置") || norm.contains("not configured") ||
                norm.contains("failed") || norm.contains("error") ->
                DictationState.Idle
            norm.contains("录音中") || norm.contains("recording") -> DictationState.Recording
            norm.contains("转写") || norm.contains("润色") || norm.contains("transcribing") || norm.contains("polishing") ->
                DictationState.Processing
            else -> null
        }
    }
}

/**
 * Pure session-monotonic state tracker separating hold-session ownership from stale/out-of-order
 * external broadcasts:
 * - Only locally issued session IDs (1..seq) are accepted for versioned updates, preventing
 *   arbitrary Long.MAX_VALUE poisoning or allocator regression.
 * - Within the same sessionId, phase transitions are monotonic (Recording -> Processing -> Idle),
 *   so a delayed Recording echo can never reverse a completed endHold().
 * - While a hold session is actively depressed, stale/unversioned non-recording updates are ignored
 *   and releasing Hold unconditionally emits STOP for that session.
 */
class DictationSessionTracker {
    companion object {
        internal const val MAX_VALID_SESSION_ID: Long = Long.MAX_VALUE / 2L
    }

    private val seq = AtomicLong(0L)

    @Volatile
    private var latestLocalSessionId: Long = 0L

    @Volatile
    private var latestExternalSessionId: Long = 0L

    @Volatile
    private var ownerIsLocal: Boolean = false

    @Volatile
    private var activeHoldSessionId: Long = 0L

    @Volatile
    private var activeHoldCompanionOwned: Boolean = false

    @Volatile
    private var activeCompanionSessionOwned: Boolean = false

    @Volatile
    private var externallyConfirmedSessionId: Long = 0L

    @Volatile
    private var sessionPhaseRank: Int = 0 // 0=init, 1=recording, 2=processing, 3=idle/done

    @Volatile
    var state: DictationState = DictationState.Idle
        private set

    fun currentIssuedSessionId(): Long = seq.get()

    fun currentLocalSessionId(): Long = latestLocalSessionId

    fun currentActiveSessionId(): Long =
        activeHoldSessionId.takeIf { it != 0L }
            ?: if (ownerIsLocal) latestLocalSessionId else latestExternalSessionId

    fun isLocallyOwned(): Boolean = ownerIsLocal

    private fun allocateLocalSessionId(): Long {
        val id = maxOf(seq.get(), latestExternalSessionId) + 1L
        seq.set(id)
        return id
    }

    fun beginHold(companionOwned: Boolean = false): Long? {
        if (activeHoldSessionId != 0L) return null
        val id = allocateLocalSessionId()
        latestLocalSessionId = id
        ownerIsLocal = true
        activeHoldSessionId = id
        activeHoldCompanionOwned = companionOwned
        activeCompanionSessionOwned = companionOwned
        sessionPhaseRank = 1
        state = DictationState.Recording
        return id
    }

    fun activeHoldSessionIdOrNull(): Long? = activeHoldSessionId.takeIf { it != 0L }

    fun isActiveHoldCompanionOwned(): Boolean = activeHoldSessionId != 0L && activeHoldCompanionOwned

    fun hasCompanionOwnedSession(): Boolean = activeHoldCompanionOwned || activeCompanionSessionOwned

    fun endHold(): Long? {
        val id = activeHoldSessionId
        if (id == 0L) return null
        activeHoldSessionId = 0L
        activeHoldCompanionOwned = false
        // If the companion already confirmed terminal Idle for this exact session, retain Idle.
        if (ownerIsLocal && latestLocalSessionId == id && sessionPhaseRank >= 3) {
            activeCompanionSessionOwned = false
            state = DictationState.Idle
            return null
        }
        if (ownerIsLocal && latestLocalSessionId == id && sessionPhaseRank < 2) {
            sessionPhaseRank = 2
        }
        state = DictationState.Processing
        return id
    }

    fun toggle(companionOwned: Boolean = false): Pair<Long, DictationState> {
        activeHoldSessionId = 0L
        activeHoldCompanionOwned = false
        val id = allocateLocalSessionId()
        latestLocalSessionId = id
        ownerIsLocal = true
        val next = when (state) {
            DictationState.Idle -> DictationState.Recording
            DictationState.Recording -> DictationState.Processing
            DictationState.Processing -> DictationState.Idle
        }
        activeCompanionSessionOwned = companionOwned && next != DictationState.Idle
        sessionPhaseRank = phaseRankOf(next)
        state = next
        return id to next
    }

    fun markSessionExternallyConfirmed(sessionId: Long) {
        if (sessionId > 0L) {
            externallyConfirmedSessionId = maxOf(externallyConfirmedSessionId, sessionId)
        }
    }

    fun hasExternalConfirmationFor(sessionId: Long): Boolean =
        sessionId > 0L && externallyConfirmedSessionId >= sessionId

    fun rollbackUnacknowledgedStart(sessionId: Long): Boolean {
        if (!ownerIsLocal || latestLocalSessionId != sessionId) return false
        if (hasExternalConfirmationFor(sessionId)) return false
        if (state != DictationState.Recording) return false
        activeHoldSessionId = 0L
        activeHoldCompanionOwned = false
        activeCompanionSessionOwned = false
        sessionPhaseRank = 3
        state = DictationState.Idle
        return true
    }

    fun markCompanionToggleStopped(sessionId: Long): Boolean {
        if (currentActiveSessionId() != sessionId || state != DictationState.Recording) {
            return false
        }
        if (sessionPhaseRank < 2) {
            sessionPhaseRank = 2
        }
        state = DictationState.Processing
        return true
    }

    fun nextCancelSessionId(): Long = allocateLocalSessionId()

    fun commitCancel(sessionId: Long) {
        activeHoldSessionId = 0L
        activeHoldCompanionOwned = false
        activeCompanionSessionOwned = false
        if (ownerIsLocal) {
            latestLocalSessionId = maxOf(latestLocalSessionId, sessionId)
        } else {
            latestExternalSessionId = maxOf(latestExternalSessionId, sessionId)
        }
        sessionPhaseRank = 3
        state = DictationState.Idle
    }

    fun cancel(): Long {
        val id = nextCancelSessionId()
        commitCancel(id)
        return id
    }

    fun applyExternalState(rawState: String?, incomingSessionId: Long = 0L): Boolean {
        val parsed = when (rawState?.trim()?.lowercase()) {
            "recording" -> DictationState.Recording
            "processing" -> DictationState.Processing
            "idle" -> DictationState.Idle
            else -> return false
        }
        if (incomingSessionId < 0L || incomingSessionId >= MAX_VALID_SESSION_ID) {
            return false
        }
        val incomingRank = phaseRankOf(parsed)

        // While a hold gesture is actively depressed, ONLY accept exact-session updates for that hold
        if (activeHoldSessionId != 0L) {
            if (incomingSessionId != activeHoldSessionId) {
                return false
            }
            if (incomingRank < sessionPhaseRank) {
                return false
            }
            sessionPhaseRank = incomingRank
            state = parsed
            markSessionExternallyConfirmed(incomingSessionId)
            if (parsed == DictationState.Idle) {
                activeHoldSessionId = 0L
                activeHoldCompanionOwned = false
                activeCompanionSessionOwned = false
            }
            return true
        }

        // Unversioned broadcast (sessionId == 0): advance current active session monotonically only;
        // never reopen a completed/idle session and never allow a stale unversioned Processing or
        // Idle update to prematurely terminate any active versioned (local or external) session.
        if (incomingSessionId == 0L) {
            if (state == DictationState.Idle && parsed != DictationState.Idle) {
                return false
            }
            if (ownerIsLocal && latestLocalSessionId > 0L && state != DictationState.Idle) {
                return false
            }
            if (!ownerIsLocal && latestExternalSessionId > 0L && state != DictationState.Idle) {
                return false
            }
            if (incomingRank < sessionPhaseRank) {
                return false
            }
            sessionPhaseRank = incomingRank
            state = parsed
            return true
        }

        // Versioned echo matching our active locally-initiated session
        if (ownerIsLocal && incomingSessionId == latestLocalSessionId) {
            if (incomingRank < sessionPhaseRank) {
                return false
            }
            sessionPhaseRank = incomingRank
            state = parsed
            markSessionExternallyConfirmed(incomingSessionId)
            if (parsed == DictationState.Idle) {
                activeCompanionSessionOwned = false
            }
            return true
        }

        // Reject stale older locally-issued session IDs
        if (ownerIsLocal && incomingSessionId < latestLocalSessionId) {
            return false
        }

        // Companion-initiated session (started directly in OpenLess app, even when local seq == 0):
        // enforce strictly increasing external watermark so completed external sessions can never replay.
        if (incomingSessionId < latestExternalSessionId) {
            return false
        }
        if (incomingSessionId == latestExternalSessionId) {
            if (ownerIsLocal || incomingRank < sessionPhaseRank || (state == DictationState.Idle && parsed != DictationState.Idle)) {
                return false
            }
        }
        if (incomingSessionId > latestExternalSessionId) {
            latestExternalSessionId = incomingSessionId
        }
        markSessionExternallyConfirmed(incomingSessionId)
        ownerIsLocal = false
        sessionPhaseRank = incomingRank
        state = parsed
        return true
    }

    fun forceState(next: DictationState) {
        if (next == DictationState.Idle) {
            activeHoldSessionId = 0L
            activeHoldCompanionOwned = false
            activeCompanionSessionOwned = false
            sessionPhaseRank = 3
        } else {
            sessionPhaseRank = phaseRankOf(next)
        }
        state = next
    }

    fun hasActiveHold(): Boolean = activeHoldSessionId != 0L

    private fun phaseRankOf(s: DictationState): Int = when (s) {
        DictationState.Recording -> 1
        DictationState.Processing -> 2
        DictationState.Idle -> 3
    }
}

/**
 * Route A companion bridge between standalone OpenLess Dock and OpenLess Android (com.openless.app).
 * - SignedBridge: verifies matching signing certificates via PackageManager.checkSignatures before
 *   trusting or routing signature-protected companion broadcasts.
 * - OfficialInterop: when official com.openless.app is installed with a different signing certificate,
 *   never sends/accepts privileged broadcasts; DockOverlayService delegates UI clicks through
 *   DockAccessibilityService to OpenLess's official overlay bubble or IME voice button.
 */
object OpenLessAndroidBridge {
    const val OPENLESS_PACKAGE = "com.openless.app"
    const val PERMISSION_DOCK_BRIDGE = "com.openless.dock.permission.DOCK_BRIDGE"

    const val ACTION_DOCK_TOGGLE = "com.openless.app.action.DOCK_TOGGLE_DICTATION"
    const val ACTION_DOCK_START = "com.openless.app.action.DOCK_START_DICTATION"
    const val ACTION_DOCK_STOP = "com.openless.app.action.DOCK_STOP_DICTATION"
    const val ACTION_DOCK_CANCEL = "com.openless.app.action.DOCK_CANCEL_DICTATION"
    const val ACTION_DOCK_POLISH = "com.openless.app.action.DOCK_VOICE_POLISH"

    const val ACTION_STATE_CHANGED = "com.openless.dock.action.OPENLESS_STATE_CHANGED"
    const val EXTRA_STATE = "state"
    const val EXTRA_SESSION_ID = "sessionId"

    private val lock = Any()
    private val tracker = DictationSessionTracker()
    private val recoveryTracker = PendingTerminationTracker(maxAutoRetries = 12)
    private var recoveryAppContext: Context? = null
    private var recoveryRunnableScheduled: Boolean = false
    private var inFlightAckAction: PendingCompanionAction = PendingCompanionAction.NONE
    private var inFlightAckSessionId: Long = 0L
    private val recoveryHandler by lazy { Handler(Looper.getMainLooper()) }
    private val recoveryRunnable = Runnable { runScheduledRecoveryTick() }

    private val _dictationState = MutableStateFlow(DictationState.Idle)
    val dictationState: StateFlow<DictationState> = _dictationState.asStateFlow()

    fun isOpenLessInstalled(context: Context): Boolean = isVerifiedCompanionInstalled(context)

    fun isAnyOpenLessPackageInstalled(context: Context): Boolean = try {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(OPENLESS_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(OPENLESS_PACKAGE, 0)
        }
        true
    } catch (_: Throwable) {
        false
    }

    fun detectLinkMode(context: Context): CompanionLinkMode = when {
        isVerifiedCompanionInstalled(context) -> CompanionLinkMode.SignedBridge
        isAnyOpenLessPackageInstalled(context) -> CompanionLinkMode.OfficialInterop
        else -> CompanionLinkMode.Standalone
    }

    fun hasRegisteredBridgeReceiver(context: Context, action: String = ACTION_DOCK_TOGGLE): Boolean {
        return try {
            val pm = context.packageManager
            if (pm.checkPermission(PERMISSION_DOCK_BRIDGE, OPENLESS_PACKAGE) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            val probe = Intent(action).setPackage(OPENLESS_PACKAGE)
            val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryBroadcastReceivers(probe, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryBroadcastReceivers(probe, 0)
            }
            receivers.any { info ->
                val ai = info.activityInfo
                ai != null && ai.packageName == OPENLESS_PACKAGE && ai.enabled
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isVerifiedCompanionInstalled(context: Context): Boolean = try {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(OPENLESS_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(OPENLESS_PACKAGE, 0)
        }
        @Suppress("DEPRECATION")
        pm.checkSignatures(context.packageName, OPENLESS_PACKAGE) == PackageManager.SIGNATURE_MATCH &&
            hasRegisteredBridgeReceiver(context, ACTION_DOCK_TOGGLE)
    } catch (_: Throwable) {
        false
    }

    fun hasActiveHold(): Boolean = synchronized(lock) { tracker.hasActiveHold() }

    fun hasCompanionOwnedSession(): Boolean = synchronized(lock) { tracker.hasCompanionOwnedSession() }

    fun hasPendingRecovery(): Boolean = synchronized(lock) { recoveryTracker.hasPending() }

    fun openOpenLessApp(context: Context): Boolean {
        if (!isAnyOpenLessPackageInstalled(context)) return false
        val launch = context.packageManager.getLaunchIntentForPackage(OPENLESS_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    fun toggleDictation(context: Context): Boolean {
        val appCtx = context.applicationContext
        val verified = isVerifiedCompanionInstalled(appCtx)
        val pendingExists = synchronized(lock) { recoveryTracker.hasPending() }
        if (pendingExists) {
            // Never abandon pending termination recovery for an earlier session; flush it instead.
            flushPendingRecovery(appCtx)
            return false
        }
        val (prevState, companionOwned, hasHold, activeId) = synchronized(lock) {
            ToggleSnapshot(
                state = tracker.state,
                companionOwned = tracker.hasCompanionOwnedSession() || (!tracker.isLocallyOwned() && tracker.state != DictationState.Idle),
                hasHold = tracker.hasActiveHold(),
                activeSessionId = tracker.currentActiveSessionId(),
            )
        }
        if (hasHold) {
            return stopDictationForHold(appCtx)
        }
        if (prevState == DictationState.Recording && (companionOwned || verified)) {
            val targetId = activeId
            if (!verified) {
                armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, targetId)
                return false
            }
            val stopAction = if (hasRegisteredBridgeReceiver(appCtx, ACTION_DOCK_STOP)) {
                ACTION_DOCK_STOP
            } else {
                ACTION_DOCK_TOGGLE
            }
            // Keep recovery armed until ordered-broadcast delivery ACK (Activity.RESULT_OK) or
            // explicit companion state broadcast confirms the stop was actually delivered.
            synchronized(lock) {
                recoveryAppContext = appCtx
                recoveryTracker.arm(PendingCompanionAction.STOP_HOLD, targetId)
            }
            val sent = dispatchBridgeBroadcast(appCtx, stopAction, targetId) { delivered ->
                handleToggleStopAck(appCtx, targetId, delivered)
            }
            if (!sent) {
                armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, targetId)
                return false
            }
            return true
        }
        if (prevState == DictationState.Processing && (companionOwned || verified)) {
            return cancelActiveSession(appCtx)
        }
        val (sessionId, next) = synchronized(lock) { tracker.toggle(companionOwned = verified) }
        if (verified) {
            val sent = dispatchBridgeBroadcast(appCtx, ACTION_DOCK_TOGGLE, sessionId) { delivered ->
                handleStartAck(sessionId, delivered)
            }
            if (!sent) {
                // Starting from Idle failed before companion began recording; safe to revert Idle.
                synchronized(lock) { tracker.forceState(DictationState.Idle) }
                _dictationState.value = DictationState.Idle
                return false
            }
        }
        _dictationState.value = next
        return verified
    }

    private data class ToggleSnapshot(
        val state: DictationState,
        val companionOwned: Boolean,
        val hasHold: Boolean,
        val activeSessionId: Long,
    )

    fun startDictationForHold(context: Context): Boolean {
        val appCtx = context.applicationContext
        val verified = isVerifiedCompanionInstalled(appCtx)
        val blockedByActiveOrPending = synchronized(lock) {
            tracker.hasActiveHold() || recoveryTracker.hasPending()
        }
        if (blockedByActiveOrPending) {
            // Preserve existing hold ownership and pending termination recovery; flush instead of clearing.
            flushPendingRecovery(appCtx)
            return false
        }
        val sessionId = synchronized(lock) {
            tracker.beginHold(companionOwned = verified)
        } ?: return false
        if (verified) {
            val sent = dispatchBridgeBroadcast(appCtx, ACTION_DOCK_START, sessionId) { delivered ->
                handleStartAck(sessionId, delivered)
            }
            if (!sent) {
                synchronized(lock) { tracker.forceState(DictationState.Idle) }
                _dictationState.value = DictationState.Idle
                return false
            }
        }
        _dictationState.value = DictationState.Recording
        return true
    }

    fun stopDictationForHold(context: Context, retryTargetSessionId: Long? = null): Boolean {
        val appCtx = context.applicationContext
        val verified = isVerifiedCompanionInstalled(appCtx)
        val (sessionId, companionOwned) = synchronized(lock) {
            val id = tracker.activeHoldSessionIdOrNull() ?: return verified
            if (retryTargetSessionId != null && retryTargetSessionId > 0L && id != retryTargetSessionId) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
                return true
            }
            id to tracker.isActiveHoldCompanionOwned()
        }
        if (companionOwned) {
            if (!verified) {
                // Companion verification failed while a companion hold is live — retain hold
                // ownership and arm process-scoped recovery retries surviving overlay teardown.
                armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, sessionId)
                return false
            }
            synchronized(lock) {
                recoveryAppContext = appCtx
                recoveryTracker.arm(PendingCompanionAction.STOP_HOLD, sessionId)
            }
            val sent = dispatchBridgeBroadcast(appCtx, ACTION_DOCK_STOP, sessionId) { delivered ->
                handleHoldStopAck(appCtx, sessionId, delivered)
            }
            if (!sent) {
                armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, sessionId)
                return false
            }
            return true
        } else if (verified) {
            synchronized(lock) {
                recoveryAppContext = appCtx
                recoveryTracker.arm(PendingCompanionAction.STOP_HOLD, sessionId)
            }
            val sent = dispatchBridgeBroadcast(appCtx, ACTION_DOCK_STOP, sessionId) { delivered ->
                handleHoldStopAck(appCtx, sessionId, delivered)
            }
            if (!sent) {
                armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, sessionId)
                return false
            }
            return true
        }
        // Standalone hold (no verified companion): commit endHold immediately.
        synchronized(lock) {
            recoveryTracker.clearOnConfirmedSuccess()
            cancelRecoveryTimerLocked()
            tracker.endHold()
        }
        _dictationState.value = tracker.state
        return false
    }

    private fun stopCompanionToggleSession(context: Context, targetSessionId: Long): Boolean {
        val appCtx = context.applicationContext
        val verified = isVerifiedCompanionInstalled(appCtx)
        val stillActive = synchronized(lock) {
            tracker.currentActiveSessionId() == targetSessionId &&
                tracker.state == DictationState.Recording
        }
        if (!stillActive) {
            synchronized(lock) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
            }
            return true
        }
        if (!verified) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, targetSessionId)
            return false
        }
        val stopAction = if (hasRegisteredBridgeReceiver(appCtx, ACTION_DOCK_STOP)) {
            ACTION_DOCK_STOP
        } else {
            ACTION_DOCK_TOGGLE
        }
        synchronized(lock) {
            recoveryAppContext = appCtx
            recoveryTracker.arm(PendingCompanionAction.STOP_HOLD, targetSessionId)
        }
        val sent = dispatchBridgeBroadcast(appCtx, stopAction, targetSessionId) { delivered ->
            handleToggleStopAck(appCtx, targetSessionId, delivered)
        }
        if (!sent) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, targetSessionId)
            return false
        }
        return true
    }

    fun cancelActiveSession(context: Context, retryTargetSessionId: Long? = null): Boolean {
        val appCtx = context.applicationContext
        val verified = isVerifiedCompanionInstalled(appCtx)
        val (sessionId, companionOwned, alreadySuperseded) = synchronized(lock) {
            val activeCompanion = tracker.hasCompanionOwnedSession() ||
                (!tracker.isLocallyOwned() && tracker.state != DictationState.Idle)
            if (retryTargetSessionId != null && retryTargetSessionId > 0L) {
                // Deferred retry MUST only cancel the exact active session (local or external)
                // it was armed for; never allocate a higher ID or cancel a newer session.
                val stillSameSession = tracker.currentActiveSessionId() == retryTargetSessionId &&
                    tracker.state != DictationState.Idle
                if (!stillSameSession) {
                    recoveryTracker.clearOnConfirmedSuccess()
                    cancelRecoveryTimerLocked()
                    Triple(retryTargetSessionId, false, true)
                } else {
                    Triple(retryTargetSessionId, activeCompanion, false)
                }
            } else {
                val boundId = tracker.currentActiveSessionId().takeIf { it > 0L }
                    ?: tracker.nextCancelSessionId()
                Triple(boundId, activeCompanion, false)
            }
        }
        if (alreadySuperseded) {
            return true
        }
        if (companionOwned && !verified) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.CANCEL_SESSION, sessionId)
            return false
        }
        if (verified) {
            synchronized(lock) {
                recoveryAppContext = appCtx
                recoveryTracker.arm(PendingCompanionAction.CANCEL_SESSION, sessionId)
            }
            val sent = dispatchBridgeBroadcast(appCtx, ACTION_DOCK_CANCEL, sessionId) { delivered ->
                handleCancelAck(appCtx, sessionId, delivered)
            }
            if (!sent) {
                armAndScheduleRecovery(appCtx, PendingCompanionAction.CANCEL_SESSION, sessionId)
                return false
            }
            return true
        }
        // Standalone cancel (no verified companion): commit immediately.
        synchronized(lock) {
            recoveryTracker.clearOnConfirmedSuccess()
            cancelRecoveryTimerLocked()
            tracker.commitCancel(sessionId)
        }
        _dictationState.value = DictationState.Idle
        return true
    }

    private fun handleStartAck(sessionId: Long, delivered: Boolean) {
        var stateChanged = false
        synchronized(lock) {
            if (delivered) {
                tracker.markSessionExternallyConfirmed(sessionId)
            } else if (tracker.rollbackUnacknowledgedStart(sessionId)) {
                if (recoveryTracker.targetSessionId == sessionId) {
                    recoveryTracker.clearOnConfirmedSuccess()
                    cancelRecoveryTimerLocked()
                }
                stateChanged = true
            }
        }
        if (stateChanged) {
            _dictationState.value = tracker.state
        }
    }

    private fun handleHoldStopAck(appCtx: Context, sessionId: Long, delivered: Boolean) {
        var needsRetry = false
        synchronized(lock) {
            val holdStillMatches = tracker.activeHoldSessionIdOrNull() == sessionId
            if (delivered) {
                tracker.markSessionExternallyConfirmed(sessionId)
                if (holdStillMatches) {
                    tracker.endHold()
                }
                if (recoveryTracker.targetSessionId == sessionId &&
                    recoveryTracker.pendingAction == PendingCompanionAction.STOP_HOLD
                ) {
                    recoveryTracker.clearOnConfirmedSuccess()
                    cancelRecoveryTimerLocked()
                }
            } else if (holdStillMatches && tracker.state == DictationState.Recording) {
                needsRetry = true
            } else if (recoveryTracker.targetSessionId == sessionId &&
                recoveryTracker.pendingAction == PendingCompanionAction.STOP_HOLD
            ) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
            }
        }
        _dictationState.value = tracker.state
        if (needsRetry) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, sessionId)
        }
    }

    private fun handleToggleStopAck(appCtx: Context, sessionId: Long, delivered: Boolean) {
        var needsRetry = false
        synchronized(lock) {
            val stillRecording = tracker.currentActiveSessionId() == sessionId &&
                tracker.state == DictationState.Recording
            if (delivered) {
                tracker.markSessionExternallyConfirmed(sessionId)
                if (stillRecording) {
                    tracker.markCompanionToggleStopped(sessionId)
                }
                if (recoveryTracker.targetSessionId == sessionId &&
                    recoveryTracker.pendingAction == PendingCompanionAction.STOP_HOLD
                ) {
                    recoveryTracker.clearOnConfirmedSuccess()
                    cancelRecoveryTimerLocked()
                }
            } else if (stillRecording) {
                needsRetry = true
            } else if (recoveryTracker.targetSessionId == sessionId &&
                recoveryTracker.pendingAction == PendingCompanionAction.STOP_HOLD
            ) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
            }
        }
        _dictationState.value = tracker.state
        if (needsRetry) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, sessionId)
        }
    }

    private fun handleCancelAck(appCtx: Context, sessionId: Long, delivered: Boolean) {
        var needsRetry = false
        synchronized(lock) {
            val stillSameActive = tracker.currentActiveSessionId() == sessionId &&
                tracker.state != DictationState.Idle
            if (delivered) {
                tracker.markSessionExternallyConfirmed(sessionId)
                if (stillSameActive) {
                    tracker.commitCancel(sessionId)
                }
                if (recoveryTracker.targetSessionId == sessionId &&
                    recoveryTracker.pendingAction == PendingCompanionAction.CANCEL_SESSION
                ) {
                    recoveryTracker.clearOnConfirmedSuccess()
                    cancelRecoveryTimerLocked()
                }
            } else if (stillSameActive) {
                needsRetry = true
            } else if (recoveryTracker.targetSessionId == sessionId &&
                recoveryTracker.pendingAction == PendingCompanionAction.CANCEL_SESSION
            ) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
            }
        }
        _dictationState.value = tracker.state
        if (needsRetry) {
            armAndScheduleRecovery(appCtx, PendingCompanionAction.CANCEL_SESSION, sessionId)
        }
    }

    /**
     * Process-scoped teardown handoff surviving DockOverlayService.onDestroy(): attempts immediate
     * STOP/CANCEL and keeps retrying via applicationContext + recoveryHandler if dispatch fails.
     */
    fun onOverlayTeardown(context: Context, hadPendingDeferredStop: Boolean) {
        val appCtx = context.applicationContext
        val (actionToRun, targetId, alreadyInFlight) = synchronized(lock) {
            recoveryAppContext = appCtx
            val boundSessionId = recoveryTracker.targetSessionId.takeIf { it > 0L }
                ?: tracker.currentActiveSessionId()
            if (hadPendingDeferredStop || recoveryTracker.pendingAction == PendingCompanionAction.STOP_HOLD) {
                if (tracker.hasActiveHold() ||
                    ((tracker.hasCompanionOwnedSession() || !tracker.isLocallyOwned()) && tracker.state == DictationState.Recording)
                ) {
                    recoveryTracker.arm(PendingCompanionAction.STOP_HOLD, boundSessionId)
                    recoveryTracker.resetAutoRetryBudget()
                }
            } else if (tracker.hasActiveHold() ||
                tracker.hasCompanionOwnedSession() ||
                recoveryTracker.pendingAction == PendingCompanionAction.CANCEL_SESSION
            ) {
                recoveryTracker.arm(PendingCompanionAction.CANCEL_SESSION, boundSessionId)
                recoveryTracker.resetAutoRetryBudget()
            }
            val act = recoveryTracker.pendingAction
            val tid = recoveryTracker.targetSessionId
            val inFlight = act != PendingCompanionAction.NONE &&
                inFlightAckAction == act &&
                inFlightAckSessionId == tid
            Triple(act, tid, inFlight)
        }
        if (alreadyInFlight) {
            // Ordered-broadcast delivery ACK receiver is already pending on process-scoped recoveryHandler.
            return
        }
        when (actionToRun) {
            PendingCompanionAction.STOP_HOLD -> {
                val ok = if (hasActiveHold()) {
                    stopDictationForHold(appCtx, retryTargetSessionId = targetId)
                } else {
                    stopCompanionToggleSession(appCtx, targetId)
                }
                if (!ok && (hasActiveHold() || hasCompanionOwnedSession() || hasPendingRecovery())) {
                    armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD, targetId, resetBudget = false)
                }
            }
            PendingCompanionAction.CANCEL_SESSION -> {
                val ok = cancelActiveSession(appCtx, retryTargetSessionId = targetId)
                if (!ok && (hasActiveHold() || hasCompanionOwnedSession() || hasPendingRecovery())) {
                    armAndScheduleRecovery(appCtx, PendingCompanionAction.CANCEL_SESSION, targetId, resetBudget = false)
                }
            }
            PendingCompanionAction.NONE -> Unit
        }
    }

    fun flushPendingRecovery(context: Context) {
        val appCtx = context.applicationContext
        val (action, targetId) = synchronized(lock) {
            recoveryAppContext = appCtx
            recoveryTracker.pendingAction to recoveryTracker.targetSessionId
        }
        if (action == PendingCompanionAction.NONE) return
        if (!isAnyOpenLessPackageInstalled(appCtx)) {
            synchronized(lock) {
                recoveryTracker.clearOnConfirmedSuccess()
                cancelRecoveryTimerLocked()
                tracker.forceState(DictationState.Idle)
            }
            _dictationState.value = DictationState.Idle
            return
        }
        when (action) {
            PendingCompanionAction.STOP_HOLD -> {
                if (hasActiveHold()) {
                    stopDictationForHold(appCtx, retryTargetSessionId = targetId)
                } else if (targetId > 0L) {
                    stopCompanionToggleSession(appCtx, targetId)
                } else {
                    synchronized(lock) {
                        recoveryTracker.clearOnConfirmedSuccess()
                        cancelRecoveryTimerLocked()
                    }
                }
            }
            PendingCompanionAction.CANCEL_SESSION -> {
                cancelActiveSession(appCtx, retryTargetSessionId = targetId)
            }
            PendingCompanionAction.NONE -> Unit
        }
    }

    private fun armAndScheduleRecovery(
        appCtx: Context,
        action: PendingCompanionAction,
        targetSessionId: Long,
        resetBudget: Boolean = false,
    ) {
        val delayMs = synchronized(lock) {
            recoveryAppContext = appCtx
            recoveryTracker.arm(action, targetSessionId)
            if (resetBudget) {
                recoveryTracker.resetAutoRetryBudget()
            }
            if (recoveryRunnableScheduled) {
                null
            } else {
                val next = recoveryTracker.nextRetryDelayMs()
                if (next != null) {
                    recoveryRunnableScheduled = true
                }
                next
            }
        }
        if (delayMs != null) {
            runCatching { recoveryHandler.postDelayed(recoveryRunnable, delayMs) }
        }
    }

    private fun runScheduledRecoveryTick() {
        val appCtx = synchronized(lock) {
            recoveryRunnableScheduled = false
            recoveryAppContext
        } ?: return
        flushPendingRecovery(appCtx)
    }

    private fun cancelRecoveryTimerLocked() {
        if (recoveryRunnableScheduled) {
            recoveryRunnableScheduled = false
            runCatching { recoveryHandler.removeCallbacks(recoveryRunnable) }
        }
    }

    fun triggerSelectionPolish(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        if (verified) {
            return dispatchBridgeBroadcast(context, ACTION_DOCK_POLISH, sessionId = 0L)
        }
        return false
    }

    fun onExternalStateUpdate(rawState: String?, sessionId: Long = 0L): Boolean {
        var accepted = false
        var appCtxToFlush: Context? = null
        synchronized(lock) {
            accepted = tracker.applyExternalState(rawState, sessionId)
            if (accepted) {
                val nextState = tracker.state
                val isExternal = !tracker.isLocallyOwned()
                if (recoveryTracker.clearIfSupersededBySession(sessionId, isExternal)) {
                    // Newer companion session superseded old recovery — never cancel replacement session.
                    cancelRecoveryTimerLocked()
                } else if (recoveryTracker.clearIfExternalStateSatisfies(nextState, sessionId)) {
                    if (nextState == DictationState.Processing && tracker.hasActiveHold()) {
                        tracker.endHold()
                    }
                    cancelRecoveryTimerLocked()
                } else if (recoveryTracker.hasPending()) {
                    val alreadyInFlight = inFlightAckAction == recoveryTracker.pendingAction &&
                        inFlightAckSessionId == recoveryTracker.targetSessionId
                    if (!alreadyInFlight) {
                        appCtxToFlush = recoveryAppContext
                    }
                }
            }
        }
        if (accepted) {
            _dictationState.value = tracker.state
        }
        if (appCtxToFlush != null) {
            flushPendingRecovery(appCtxToFlush!!)
        }
        return accepted
    }

    fun onOfficialInteropStateHint(context: Context, state: DictationState) {
        if (detectLinkMode(context) != CompanionLinkMode.OfficialInterop) return
        synchronized(lock) { tracker.forceState(state) }
        _dictationState.value = state
    }

    fun setStateInternal(state: DictationState) {
        synchronized(lock) { tracker.forceState(state) }
        _dictationState.value = state
    }

    private fun dispatchBridgeBroadcast(
        context: Context,
        action: String,
        sessionId: Long,
        onDeliveryAck: ((Boolean) -> Unit)? = null,
    ): Boolean {
        if (!hasRegisteredBridgeReceiver(context, action)) {
            return false
        }
        val intent = Intent(action).apply {
            setPackage(OPENLESS_PACKAGE)
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        val trackedAction = when (action) {
            ACTION_DOCK_STOP -> PendingCompanionAction.STOP_HOLD
            ACTION_DOCK_CANCEL -> PendingCompanionAction.CANCEL_SESSION
            else -> PendingCompanionAction.NONE
        }
        return runCatching {
            val resultReceiver = onDeliveryAck?.let { callback ->
                if (trackedAction != PendingCompanionAction.NONE) {
                    synchronized(lock) {
                        inFlightAckAction = trackedAction
                        inFlightAckSessionId = sessionId
                    }
                }
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (trackedAction != PendingCompanionAction.NONE) {
                            synchronized(lock) {
                                if (inFlightAckAction == trackedAction && inFlightAckSessionId == sessionId) {
                                    inFlightAckAction = PendingCompanionAction.NONE
                                    inFlightAckSessionId = 0L
                                }
                            }
                        }
                        callback(resultCode == Activity.RESULT_OK)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                context.sendOrderedBroadcast(
                    intent,
                    PERMISSION_DOCK_BRIDGE,
                    options,
                    resultReceiver,
                    recoveryHandler,
                    Activity.RESULT_CANCELED,
                    null,
                    null,
                )
            } else {
                context.sendOrderedBroadcast(
                    intent,
                    PERMISSION_DOCK_BRIDGE,
                    resultReceiver,
                    recoveryHandler,
                    Activity.RESULT_CANCELED,
                    null,
                    null,
                )
            }
            true
        }.getOrElse {
            if (trackedAction != PendingCompanionAction.NONE) {
                synchronized(lock) {
                    if (inFlightAckAction == trackedAction && inFlightAckSessionId == sessionId) {
                        inFlightAckAction = PendingCompanionAction.NONE
                        inFlightAckSessionId = 0L
                    }
                }
            }
            false
        }
    }
}
