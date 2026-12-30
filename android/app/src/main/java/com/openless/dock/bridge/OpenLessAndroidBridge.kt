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
 * Pure session-monotonic state tracker separating hold-session ownership from stale external
 * broadcasts so delayed updates from an earlier utterance can never suppress STOP on hold release.
 */
class DictationSessionTracker {
    private val seq = AtomicLong(0L)

    @Volatile
    private var latestSessionId: Long = 0L

    @Volatile
    private var activeHoldSessionId: Long = 0L

    @Volatile
    var state: DictationState = DictationState.Idle
        private set

    fun beginHold(): Long? {
        if (activeHoldSessionId != 0L) return null
        val id = seq.incrementAndGet()
        latestSessionId = id
        activeHoldSessionId = id
        state = DictationState.Recording
        return id
    }

    /**
     * Always dispatches STOP when a hold session is active, even if an earlier/stale external
     * broadcast temporarily altered [state] between press and release.
     */
    fun endHold(): Long? {
        val id = activeHoldSessionId
        if (id == 0L) return null
        activeHoldSessionId = 0L
        state = DictationState.Processing
        return id
    }

    fun toggle(): Pair<Long, DictationState> {
        activeHoldSessionId = 0L
        val id = seq.incrementAndGet()
        latestSessionId = id
        val next = when (state) {
            DictationState.Idle -> DictationState.Recording
            DictationState.Recording -> DictationState.Processing
            DictationState.Processing -> DictationState.Idle
        }
        state = next
        return id to next
    }

    fun cancel(): Long {
        activeHoldSessionId = 0L
        val id = seq.incrementAndGet()
        latestSessionId = id
        state = DictationState.Idle
        return id
    }

    fun applyExternalState(rawState: String?, incomingSessionId: Long = 0L): Boolean {
        val parsed = when (rawState?.trim()?.lowercase()) {
            "recording" -> DictationState.Recording
            "processing" -> DictationState.Processing
            else -> DictationState.Idle
        }
        // Reject stale session updates from superseded utterances
        if (incomingSessionId > 0L && incomingSessionId < latestSessionId) {
            return false
        }
        // While a hold gesture is actively depressed, ignore unversioned or older non-recording echoes
        if (activeHoldSessionId != 0L && parsed != DictationState.Recording &&
            (incomingSessionId <= 0L || incomingSessionId < activeHoldSessionId)
        ) {
            return false
        }
        if (incomingSessionId > latestSessionId) {
            latestSessionId = incomingSessionId
        }
        state = parsed
        return true
    }

    fun forceState(next: DictationState) {
        if (next == DictationState.Idle) {
            activeHoldSessionId = 0L
        }
        state = next
    }

    fun hasActiveHold(): Boolean = activeHoldSessionId != 0L
}

/**
 * Route A companion bridge between standalone OpenLess Dock and OpenLess Android (com.openless.app).
 *
 * Companion Intent contract (signature-permission guarded via [PERMISSION_DOCK_BRIDGE]):
 *   - com.openless.app.action.DOCK_TOGGLE_DICTATION
 *   - com.openless.app.action.DOCK_START_DICTATION
 *   - com.openless.app.action.DOCK_STOP_DICTATION
 *   - com.openless.app.action.DOCK_CANCEL_DICTATION
 *   - com.openless.app.action.DOCK_VOICE_POLISH
 *
 * Status broadcast returned by OpenLess Android:
 *   - Action: com.openless.dock.action.OPENLESS_STATE_CHANGED
 *   - Extras: "state" ("idle" | "recording" | "processing"), optional "sessionId" (Long)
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

    fun isOpenLessInstalled(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                OPENLESS_PACKAGE,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(OPENLESS_PACKAGE, 0)
        }
        true
    } catch (_: Throwable) {
        false
    }

    fun openOpenLessApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(OPENLESS_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    fun toggleDictation(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        val (sessionId, next) = synchronized(lock) { tracker.toggle() }
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_TOGGLE, sessionId)
        }
        _dictationState.value = next
        return installed
    }

    fun startDictationForHold(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        val sessionId = synchronized(lock) { tracker.beginHold() } ?: return installed
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_START, sessionId)
        }
        _dictationState.value = DictationState.Recording
        return installed
    }

    fun stopDictationForHold(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        val sessionId = synchronized(lock) { tracker.endHold() } ?: return installed
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_STOP, sessionId)
        }
        _dictationState.value = DictationState.Processing
        return installed
    }

    fun cancelActiveSession(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        val sessionId = synchronized(lock) { tracker.cancel() }
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_CANCEL, sessionId)
        }
        _dictationState.value = DictationState.Idle
        return installed
    }

    fun triggerSelectionPolish(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_POLISH, sessionId = 0L)
        }
        return installed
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
