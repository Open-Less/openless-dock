package com.openless.dock.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.openless.dock.bridge.CompanionLinkMode
import com.openless.dock.bridge.OpenLessAndroidBridge

data class PermissionSnapshot(
    val canDrawOverlays: Boolean,
    val accessibilityEnabled: Boolean,
    val openLessInstalled: Boolean,
    val linkMode: CompanionLinkMode = if (openLessInstalled) CompanionLinkMode.SignedBridge else CompanionLinkMode.Standalone,
)

/**
 * Platform adapter inspecting Overlay, AccessibilityService, and OpenLess companion availability.
 */
object PermissionMonitor {
    fun check(context: Context): PermissionSnapshot {
        val overlayOk = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        val a11yOk = DockAccessibilityService.isRunning.value || isAccessibilityEnabledInSettings(context)
        val linkMode = OpenLessAndroidBridge.detectLinkMode(context)
        return PermissionSnapshot(
            canDrawOverlays = overlayOk,
            accessibilityEnabled = a11yOk,
            openLessInstalled = linkMode != CompanionLinkMode.Standalone,
            linkMode = linkMode,
        )
    }

    fun isAccessibilityEnabledInSettings(context: Context): Boolean = runCatching {
        val enabled = Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0,
        )
        if (enabled != 1) return false

        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false

        val expected = ComponentName(context, DockAccessibilityService::class.java)
        val fullName = expected.flattenToString()
        val shortName = expected.flattenToShortString()
        enabledServices.split(':').any { entry ->
            entry.equals(fullName, ignoreCase = true) || entry.equals(shortName, ignoreCase = true)
        }
    }.getOrDefault(false)

    fun openOverlayPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
