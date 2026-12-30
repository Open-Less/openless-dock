package com.openless.dock.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.openless.dock.BuildConfig
import com.openless.dock.data.ConfigStore
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.platform.DockOverlayService

/**
 * CLI/IPC parity receiver for OpenLess Android state broadcasts and adb/automation verification:
 *   adb shell am broadcast -n com.openless.dock/.bridge.DockCommandReceiver \
 *       -a com.openless.dock.action.COMMAND --es cmd "collapse"
 */
class DockCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            OpenLessAndroidBridge.ACTION_STATE_CHANGED -> {
                val state = intent.getStringExtra(OpenLessAndroidBridge.EXTRA_STATE)
                OpenLessAndroidBridge.onExternalStateUpdate(state)
                DockOverlayService.requestRefresh(context)
            }

            ACTION_COMMAND -> {
                val cmd = intent.getStringExtra(EXTRA_CMD)?.trim()?.lowercase().orEmpty()
                when (cmd) {
                    "show" -> {
                        ConfigStore.update(context) { it.copy(enabled = true) }
                        DockOverlayService.startOrUpdate(context)
                    }
                    "hide" -> {
                        ConfigStore.update(context) { it.copy(enabled = false) }
                        DockOverlayService.stop(context)
                    }
                    "toggle" -> {
                        val next = ConfigStore.update(context) { it.copy(enabled = !it.enabled) }
                        if (next.enabled) DockOverlayService.startOrUpdate(context) else DockOverlayService.stop(context)
                    }
                    "collapse" -> {
                        ConfigStore.update(context) { it.copy(enabled = true, collapsed = true) }
                        DockOverlayService.startOrUpdate(context)
                    }
                    "expand" -> {
                        ConfigStore.update(context) { it.copy(enabled = true, collapsed = false) }
                        DockOverlayService.startOrUpdate(context)
                    }
                    "mode_hold" -> {
                        ConfigStore.update(context) { it.copy(voiceTriggerMode = "hold") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "mode_toggle" -> {
                        ConfigStore.update(context) { it.copy(voiceTriggerMode = "toggle") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "display_auto" -> {
                        ConfigStore.update(context) { it.copy(displayMode = "auto") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "display_always" -> {
                        ConfigStore.update(context) { it.copy(displayMode = "always") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "lang_en" -> {
                        ConfigStore.update(context) { it.copy(language = "en") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "lang_zh" -> {
                        ConfigStore.update(context) { it.copy(language = "zh-CN") }
                        DockOverlayService.requestRefresh(context)
                    }
                    "enable_all_buttons" -> {
                        ConfigStore.update(context) {
                            it.copy(
                                enabled = true,
                                showVoice = true,
                                showBackspace = true,
                                showEnter = true,
                                showUndo = true,
                                showEdit = true,
                                showSettingsButton = true,
                            )
                        }
                        DockOverlayService.startOrUpdate(context)
                    }
                    "set_runtime_polish_key" -> {
                        // Debug-only volatile memory test hook — never persisted or logged
                        if (BuildConfig.DEBUG) {
                            DeepSeekPolishClient.setRuntimeApiKey(intent.getStringExtra("apiKey"))
                        }
                    }
                    "clear_runtime_polish_key" -> {
                        DeepSeekPolishClient.clearRuntimeApiKey()
                    }
                    "dump_state" -> {
                        if (BuildConfig.DEBUG) {
                            DockOverlayService.requestDumpState(context)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_COMMAND = "com.openless.dock.action.COMMAND"
        const val EXTRA_CMD = "cmd"
    }
}
