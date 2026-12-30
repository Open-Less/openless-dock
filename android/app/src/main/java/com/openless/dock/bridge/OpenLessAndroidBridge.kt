package com.openless.dock.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.openless.dock.model.DictationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Route A companion bridge between standalone OpenLess Dock and OpenLess Android (com.openless.app).
 *
 * Companion Intent contract (to be exposed by OpenLess Android fork/bridge receiver):
 *   - com.openless.app.action.DOCK_TOGGLE_DICTATION
 *   - com.openless.app.action.DOCK_START_DICTATION
 *   - com.openless.app.action.DOCK_STOP_DICTATION
 *   - com.openless.app.action.DOCK_CANCEL_DICTATION
 *   - com.openless.app.action.DOCK_VOICE_POLISH
 *
 * Status broadcast returned by OpenLess Android:
 *   - Action: com.openless.dock.action.OPENLESS_STATE_CHANGED
 *   - Extra "state": "idle" | "recording" | "processing"
 */
object OpenLessAndroidBridge {
    const val OPENLESS_PACKAGE = "com.openless.app"

    const val ACTION_DOCK_TOGGLE = "com.openless.app.action.DOCK_TOGGLE_DICTATION"
    const val ACTION_DOCK_START = "com.openless.app.action.DOCK_START_DICTATION"
    const val ACTION_DOCK_STOP = "com.openless.app.action.DOCK_STOP_DICTATION"
    const val ACTION_DOCK_CANCEL = "com.openless.app.action.DOCK_CANCEL_DICTATION"
    const val ACTION_DOCK_POLISH = "com.openless.app.action.DOCK_VOICE_POLISH"

    const val ACTION_STATE_CHANGED = "com.openless.dock.action.OPENLESS_STATE_CHANGED"
    const val EXTRA_STATE = "state"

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
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_TOGGLE)
        }
        val next = when (_dictationState.value) {
            DictationState.Idle -> DictationState.Recording
            DictationState.Recording -> DictationState.Processing
            DictationState.Processing -> DictationState.Idle
        }
        _dictationState.value = next
        return installed
    }

    fun startDictationForHold(context: Context): Boolean {
        if (_dictationState.value == DictationState.Recording) return isOpenLessInstalled(context)
        val installed = isOpenLessInstalled(context)
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_START)
        }
        _dictationState.value = DictationState.Recording
        return installed
    }

    fun stopDictationForHold(context: Context): Boolean {
        if (_dictationState.value != DictationState.Recording) return isOpenLessInstalled(context)
        val installed = isOpenLessInstalled(context)
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_STOP)
        }
        _dictationState.value = DictationState.Processing
        return installed
    }

    fun cancelActiveSession(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_CANCEL)
        }
        _dictationState.value = DictationState.Idle
        return installed
    }

    fun triggerSelectionPolish(context: Context): Boolean {
        val installed = isOpenLessInstalled(context)
        if (installed) {
            dispatchBridgeBroadcast(context, ACTION_DOCK_POLISH)
        }
        return installed
    }

    fun onExternalStateUpdate(rawState: String?) {
        _dictationState.value = when (rawState?.trim()?.lowercase()) {
            "recording" -> DictationState.Recording
            "processing" -> DictationState.Processing
            else -> DictationState.Idle
        }
    }

    fun setStateInternal(state: DictationState) {
        _dictationState.value = state
    }

    private fun dispatchBridgeBroadcast(context: Context, action: String) {
        val intent = Intent(action).apply {
            setPackage(OPENLESS_PACKAGE)
            putExtra("callerPackage", context.packageName)
        }
        runCatching { context.sendBroadcast(intent) }
    }
}
