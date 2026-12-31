package com.openless.dock.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.openless.dock.bridge.OpenLessAndroidBridge
import com.openless.dock.data.ConfigStore
import com.openless.dock.platform.DockAccessibilityService
import com.openless.dock.platform.DockOverlayService
import com.openless.dock.platform.PermissionMonitor
import com.openless.dock.platform.PermissionSnapshot
import com.openless.dock.ui.theme.OpenLessDockTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val permissionsFlow = MutableStateFlow(
        PermissionSnapshot(
            canDrawOverlays = false,
            accessibilityEnabled = false,
            openLessInstalled = false,
        ),
    )
    private val selectedTabFlow = MutableStateFlow(DockTab.Settings)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        syncOverlayService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConfigStore.load(this)
        applyIntentTab(intent)
        requestNotificationPermissionIfNeeded()

        setContent {
            OpenLessDockTheme {
                val config by ConfigStore.configFlow.collectAsState()
                val permissions by permissionsFlow.collectAsState()
                val dictation by OpenLessAndroidBridge.dictationState.collectAsState()
                val editableFocus by DockAccessibilityService.hasEditableInputFocus.collectAsState()
                val tab by selectedTabFlow.collectAsState()

                DockSettingsRoot(
                    config = config,
                    permissions = permissions,
                    dictationState = dictation,
                    hasEditableFocus = editableFocus,
                    selectedTab = tab,
                    onSelectTab = { selectedTabFlow.value = it },
                    onUpdateConfig = { transform ->
                        val next = ConfigStore.update(this, transform)
                        if (next.enabled && permissionsFlow.value.canDrawOverlays) {
                            DockOverlayService.startOrUpdate(this)
                        } else if (!next.enabled) {
                            DockOverlayService.stop(this)
                        }
                        DockAccessibilityService.syncSoftKeyboardPolicy()
                    },
                    onGrantOverlay = { PermissionMonitor.openOverlayPermissionSettings(this) },
                    onGrantAccessibility = { PermissionMonitor.openAccessibilitySettings(this) },
                    onOpenOpenLess = { OpenLessAndroidBridge.openOpenLessApp(this) },
                    onResetPosition = {
                        ConfigStore.update(this) {
                            it.copy(
                                anchorEdge = "right",
                                anchorYRatio = 0.60,
                                freeXRatio = 0.96,
                                collapsed = false,
                                hasCustomPosition = false,
                            )
                        }
                        syncOverlayService()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentTab(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsAndOverlay()
    }

    private fun applyIntentTab(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_TAB)?.trim()?.lowercase()) {
            "sandbox" -> selectedTabFlow.value = DockTab.Sandbox
            "settings" -> selectedTabFlow.value = DockTab.Settings
        }
    }

    private fun refreshPermissionsAndOverlay() {
        val snapshot = PermissionMonitor.check(this)
        permissionsFlow.value = snapshot
        DockAccessibilityService.forceRefreshFocus()
        syncOverlayService()
    }

    private fun syncOverlayService() {
        val cfg = ConfigStore.current(this)
        val snapshot = PermissionMonitor.check(this)
        permissionsFlow.value = snapshot
        if (cfg.enabled && snapshot.canDrawOverlays) {
            DockOverlayService.startOrUpdate(this)
        } else if (!cfg.enabled) {
            DockOverlayService.stop(this)
        }
        DockAccessibilityService.syncSoftKeyboardPolicy()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
    }
}
