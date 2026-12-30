package com.openless.dock.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.openless.dock.model.DictationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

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
    private var sessionPhaseRank: Int = 0 // 0=init, 1=recording, 2=processing, 3=idle/done

    @Volatile
    var state: DictationState = DictationState.Idle
        private set

    fun currentIssuedSessionId(): Long = seq.get()

    fun beginHold(): Long? {
        if (activeHoldSessionId != 0L) return null
        val id = seq.incrementAndGet()
        latestLocalSessionId = id
        ownerIsLocal = true
        activeHoldSessionId = id
        sessionPhaseRank = 1
        state = DictationState.Recording
        return id
    }

    fun endHold(): Long? {
        val id = activeHoldSessionId
        if (id == 0L) return null
        activeHoldSessionId = 0L
        // If the companion already confirmed terminal Idle for this exact session, retain Idle.
        if (ownerIsLocal && latestLocalSessionId == id && sessionPhaseRank >= 3) {
            state = DictationState.Idle
            return null
        }
        if (ownerIsLocal && latestLocalSessionId == id && sessionPhaseRank < 2) {
            sessionPhaseRank = 2
        }
        state = DictationState.Processing
        return id
    }

    fun toggle(): Pair<Long, DictationState> {
        activeHoldSessionId = 0L
        val id = seq.incrementAndGet()
        latestLocalSessionId = id
        ownerIsLocal = true
        val next = when (state) {
            DictationState.Idle -> DictationState.Recording
            DictationState.Recording -> DictationState.Processing
            DictationState.Processing -> DictationState.Idle
        }
        sessionPhaseRank = phaseRankOf(next)
        state = next
        return id to next
    }

    fun cancel(): Long {
        activeHoldSessionId = 0L
        val id = seq.incrementAndGet()
        latestLocalSessionId = id
        ownerIsLocal = true
        sessionPhaseRank = 3
        state = DictationState.Idle
        return id
    }

    fun applyExternalState(rawState: String?, incomingSessionId: Long = 0L): Boolean {
        val parsed = when (rawState?.trim()?.lowercase()) {
            "recording" -> DictationState.Recording
            "processing" -> DictationState.Processing
            else -> DictationState.Idle
        }
        if (incomingSessionId < 0L || incomingSessionId == Long.MAX_VALUE) {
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
            return true
        }

        // Unversioned broadcast (sessionId == 0): advance current active session monotonically only;
        // never reopen a completed/idle session.
        if (incomingSessionId == 0L) {
            if (state == DictationState.Idle && parsed != DictationState.Idle) {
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
            return true
        }

        // Reject stale older locally-issued session IDs
        if (ownerIsLocal && incomingSessionId < latestLocalSessionId) {
            return false
        }

        // Companion-initiated session (started directly in OpenLess app, even when local seq == 0):
        // enforce separate external monotonic watermark without corrupting local seq.
        if (!ownerIsLocal && incomingSessionId < latestExternalSessionId) {
            return false
        }
        if (!ownerIsLocal && incomingSessionId == latestExternalSessionId && incomingRank < sessionPhaseRank) {
            return false
        }
        if (ownerIsLocal && state != DictationState.Idle && incomingSessionId <= latestExternalSessionId) {
            return false
        }
        if (incomingSessionId > latestExternalSessionId) {
            latestExternalSessionId = incomingSessionId
        }
        ownerIsLocal = false
        sessionPhaseRank = incomingRank
        state = parsed
        return true
    }

    fun forceState(next: DictationState) {
        if (next == DictationState.Idle) {
            activeHoldSessionId = 0L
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
 * Verifies matching signing certificates via PackageManager.checkSignatures before trusting or
 * routing companion broadcasts so an impostor/incompatible package cannot spoof or suppress fallback.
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

    private val _dictationState = MutableStateFlow(DictationState.Idle)
    val dictationState: StateFlow<DictationState> = _dictationState.asStateFlow()

    fun isOpenLessInstalled(context: Context): Boolean = isVerifiedCompanionInstalled(context)

    fun isVerifiedCompanionInstalled(context: Context): Boolean = try {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(OPENLESS_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(OPENLESS_PACKAGE, 0)
        }
        @Suppress("DEPRECATION")
        pm.checkSignatures(context.packageName, OPENLESS_PACKAGE) == PackageManager.SIGNATURE_MATCH
    } catch (_: Throwable) {
        false
    }

    fun hasActiveHold(): Boolean = synchronized(lock) { tracker.hasActiveHold() }

    fun openOpenLessApp(context: Context): Boolean {
        if (!isVerifiedCompanionInstalled(context)) return false
        val launch = context.packageManager.getLaunchIntentForPackage(OPENLESS_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    fun toggleDictation(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        val (sessionId, next) = synchronized(lock) { tracker.toggle() }
        if (verified) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_TOGGLE, sessionId)
        }
        _dictationState.value = next
        return verified
    }

    fun startDictationForHold(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        val sessionId = synchronized(lock) { tracker.beginHold() } ?: return verified
        if (verified) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_START, sessionId)
        }
        _dictationState.value = DictationState.Recording
        return verified
    }

    fun stopDictationForHold(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        val sessionId = synchronized(lock) { tracker.endHold() } ?: return verified
        if (verified) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_STOP, sessionId)
        }
        _dictationState.value = DictationState.Processing
        return verified
    }

    fun cancelActiveSession(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        val sessionId = synchronized(lock) { tracker.cancel() }
        if (verified) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_CANCEL, sessionId)
        }
        _dictationState.value = DictationState.Idle
        return verified
    }

    fun triggerSelectionPolish(context: Context): Boolean {
        val verified = isVerifiedCompanionInstalled(context)
        if (verified) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_POLISH, sessionId = 0L)
        }
        return verified
    }

    fun onExternalStateUpdate(rawState: String?, sessionId: Long = 0L): Boolean {
        val accepted = synchronized(lock) { tracker.applyExternalState(rawState, sessionId) }
        if (accepted) {
            _dictationState.value = tracker.state
        }
        return accepted
    }

    fun setStateInternal(state: DictationState) {
        synchronized(lock) { tracker.forceState(state) }
        _dictationState.value = state
    }

    private fun dispatchBridgeBroadcast(context: Context, action: String, sessionId: Long) {
        val intent = Intent(action).apply {
            setPackage(OPENLESS_PACKAGE)
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        runCatching { context.sendBroadcast(intent, PERMISSION_DOCK_BRIDGE) }
    }
}
