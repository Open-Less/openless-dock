package com.openless.dock.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.openless.dock.BuildConfig
import com.openless.dock.data.ConfigStore
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.platform.DockAccessibilityService
import com.openless.dock.platform.DockOverlayService

/**
 * Pure sender-authentication policy independent of self-defined manifest permissions (immune to
 * first-definer-wins permission squatting).
 */
object BridgeSenderAuth {
    fun isAuthorizedCommandSender(
        isDebugBuild: Boolean,
        sentFromUid: Int,
        myUid: Int,
    ): Boolean {
        if (!isDebugBuild) return false
        return sentFromUid == myUid || sentFromUid == Process.SHELL_UID || sentFromUid == Process.ROOT_UID
    }

    fun isAuthorizedStateSender(
        isDebugBuild: Boolean,
        sentFromUid: Int,
        sentFromPackage: String?,
        myUid: Int,
        companionSignatureMatched: Boolean,
    ): Boolean {
        if (sentFromUid == myUid) return true
        if (isDebugBuild && (sentFromUid == Process.SHELL_UID || sentFromUid == Process.ROOT_UID)) {
            return true
        }
        return companionSignatureMatched && sentFromPackage == OpenLessAndroidBridge.OPENLESS_PACKAGE
    }
}

/**
 * Authenticated broadcast receiver verifying kernel-reported sender UID/package & signing
 * certificates (API 34+ getSentFromUid/getSentFromPackage + PackageManager.checkSignatures) in
 * addition to the manifest signature permission, defeating permission-squatting attacks.
 */
class DockCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        val myUid = Process.myUid()
        val (senderUid, senderPkg) = resolveVerifiedSender()
        val companionMatched = OpenLessAndroidBridge.isVerifiedCompanionInstalled(context)

        when (action) {
            OpenLessAndroidBridge.ACTION_STATE_CHANGED -> {
                if (senderUid < 0) {
                    // Pre-API 34 lacks kernel getSentFromUid; require BOTH verified same-signature
                    // companion AND non-squatted signature ownership of DOCK_BRIDGE permission.
                    if (!companionMatched || !isBridgePermissionSignatureOwned(context)) return
                } else if (!BridgeSenderAuth.isAuthorizedStateSender(
                        isDebugBuild = BuildConfig.DEBUG,
                        sentFromUid = senderUid,
                        sentFromPackage = senderPkg,
                        myUid = myUid,
                        companionSignatureMatched = companionMatched,
                    )
                ) {
                    return
                }
                val state = intent.getStringExtra(OpenLessAndroidBridge.EXTRA_STATE)
                val sessionId = intent.getLongExtra(OpenLessAndroidBridge.EXTRA_SESSION_ID, 0L)
                if (OpenLessAndroidBridge.onExternalStateUpdate(state, sessionId)) {
                    DockOverlayService.requestRefresh(context)
                }
            }

            ACTION_COMMAND -> {
                handleDebugCommand(
                    context = context,
                    intent = intent,
                    senderUid = senderUid,
                    viaDumpPermission = false,
                )
            }
        }
    }

    private fun resolveVerifiedSender(): Pair<Int, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return runCatching { sentFromUid to sentFromPackage }.getOrElse { -1 to null }
        }
        return -1 to null
    }

    private fun isBridgePermissionSignatureOwned(context: Context): Boolean =
        isBridgePermissionSignatureOwnedStatic(context)

    companion object {
        const val ACTION_COMMAND = "com.openless.dock.action.COMMAND"
        const val EXTRA_CMD = "cmd"

        internal fun handleDebugCommand(
            context: Context,
            intent: Intent,
            senderUid: Int,
            viaDumpPermission: Boolean,
        ) {
            if (!BuildConfig.DEBUG) return
            val myUid = Process.myUid()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (viaDumpPermission) {
                    // `adb shell am broadcast` on API 34+ does not set shareIdentityEnabled=true
                    // (sentFromUid == -1), while AMS already enforced OS-owned android.permission.DUMP.
                    if (senderUid >= 0) {
                        if (!BridgeSenderAuth.isAuthorizedCommandSender(
                                isDebugBuild = BuildConfig.DEBUG,
                                sentFromUid = senderUid,
                                myUid = myUid,
                            )
                        ) {
                            return
                        }
                    } else if (!isSystemDumpPermissionOwned(context)) {
                        return
                    }
                } else {
                    // On API 34+, DockCommandReceiver strictly requires kernel-reported senderUid.
                    if (senderUid < 0 || !BridgeSenderAuth.isAuthorizedCommandSender(
                            isDebugBuild = BuildConfig.DEBUG,
                            sentFromUid = senderUid,
                            myUid = myUid,
                        )
                    ) {
                        return
                    }
                }
            } else {
                // Pre-API 34 lacks getSentFromUid: verify the gating permission is genuinely owned
                // by the OS ("android" for DUMP) or our own app (signature DOCK_BRIDGE).
                val permissionTrusted = if (viaDumpPermission) {
                    isSystemDumpPermissionOwned(context)
                } else {
                    isBridgePermissionSignatureOwnedStatic(context)
                }
                if (!permissionTrusted) return
            }

            val cmd = intent.getStringExtra(EXTRA_CMD)?.trim()?.lowercase().orEmpty()
            when (cmd) {
                "show" -> {
                    ConfigStore.update(context) { it.copy(enabled = true) }
                    DockOverlayService.startOrUpdate(context)
                }
                "hide" -> {
                    ConfigStore.update(context) { it.copy(enabled = false) }
                    DockOverlayService.stop(context)
                    DockAccessibilityService.syncSoftKeyboardPolicy()
                }
                "toggle" -> {
                    val next = ConfigStore.update(context) { it.copy(enabled = !it.enabled) }
                    if (next.enabled) DockOverlayService.startOrUpdate(context) else DockOverlayService.stop(context)
                    DockAccessibilityService.syncSoftKeyboardPolicy()
                }
                "kbd_hide" -> {
                    ConfigStore.update(context) { it.copy(suppressSoftKeyboard = true) }
                    DockOverlayService.requestRefresh(context)
                    DockAccessibilityService.syncSoftKeyboardPolicy()
                }
                "kbd_auto" -> {
                    ConfigStore.update(context) { it.copy(suppressSoftKeyboard = false) }
                    DockOverlayService.requestRefresh(context)
                    DockAccessibilityService.syncSoftKeyboardPolicy()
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
                "ori_h" -> {
                    ConfigStore.update(context) { it.copy(orientation = "horizontal", collapsed = false) }
                    DockOverlayService.startOrUpdate(context)
                }
                "ori_v" -> {
                    ConfigStore.update(context) { it.copy(orientation = "vertical", collapsed = false) }
                    DockOverlayService.startOrUpdate(context)
                }
                "size_compact" -> {
                    ConfigStore.update(context) { it.copy(sizePreset = "compact", collapsed = false) }
                    DockOverlayService.startOrUpdate(context)
                }
                "size_medium" -> {
                    ConfigStore.update(context) { it.copy(sizePreset = "medium", collapsed = false) }
                    DockOverlayService.startOrUpdate(context)
                }
                "size_large" -> {
                    ConfigStore.update(context) { it.copy(sizePreset = "large", collapsed = false) }
                    DockOverlayService.startOrUpdate(context)
                }
                "reset_pos" -> {
                    ConfigStore.update(context) {
                        it.copy(
                            anchorEdge = "right",
                            anchorYRatio = 0.60,
                            freeXRatio = 0.96,
                            collapsed = false,
                            hasCustomPosition = false,
                        )
                    }
                    DockOverlayService.startOrUpdate(context)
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
                    DeepSeekPolishClient.setRuntimeApiKey(intent.getStringExtra("apiKey"))
                }
                "clear_runtime_polish_key" -> {
                    DeepSeekPolishClient.clearRuntimeApiKey()
                }
                "dump_state" -> {
                    DockOverlayService.requestDumpState(context)
                }
            }
        }

        private fun isBridgePermissionSignatureOwnedStatic(context: Context): Boolean = runCatching {
            val info = context.packageManager.getPermissionInfo(
                OpenLessAndroidBridge.PERMISSION_DOCK_BRIDGE,
                0,
            )
            @Suppress("DEPRECATION")
            val baseProtection = info.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE
            val trustedOwner = info.packageName == context.packageName ||
                (info.packageName == OpenLessAndroidBridge.OPENLESS_PACKAGE &&
                    OpenLessAndroidBridge.isVerifiedCompanionInstalled(context))
            trustedOwner &&
                baseProtection == android.content.pm.PermissionInfo.PROTECTION_SIGNATURE
        }.getOrDefault(false)

        private fun isSystemDumpPermissionOwned(context: Context): Boolean = runCatching {
            val info = context.packageManager.getPermissionInfo(android.Manifest.permission.DUMP, 0)
            @Suppress("DEPRECATION")
            val baseProtection = info.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE
            info.packageName == "android" &&
                baseProtection == android.content.pm.PermissionInfo.PROTECTION_SIGNATURE
        }.getOrDefault(false)
    }
}

/**
 * Debug-only receiver registered exclusively in src/debug/AndroidManifest.xml with
 * android.permission.DUMP so ordinary non-root `adb shell` (SHELL_UID) can deliver
 * debug CLI commands while DockCommandReceiver stays strictly DOCK_BRIDGE signature-gated.
 */
class DockDebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        if (intent?.action != DockCommandReceiver.ACTION_COMMAND) return
        val senderUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { sentFromUid }.getOrDefault(-1)
        } else {
            -1
        }
        DockCommandReceiver.handleDebugCommand(
            context = context,
            intent = intent,
            senderUid = senderUid,
            viaDumpPermission = true,
        )
    }
}
