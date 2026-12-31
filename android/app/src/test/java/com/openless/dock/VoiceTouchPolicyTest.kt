package com.openless.dock

import com.openless.dock.model.DictationState
import com.openless.dock.model.DockButtonKind
import com.openless.dock.model.DockConfig
import com.openless.dock.model.DockGeometry
import com.openless.dock.model.HoldReleaseDecision
import com.openless.dock.model.VoiceTouchPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTouchPolicyTest {

    @Test
    fun holdModeDisablesDragOnlyOnVoiceButton() {
        assertFalse(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Voice, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Backspace, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Enter, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Undo, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Edit, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Collapse, "hold"))
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Settings, "hold"))
    }

    @Test
    fun toggleModeKeepsVoiceButtonDraggable() {
        assertTrue(VoiceTouchPolicy.canButtonDrag(DockButtonKind.Voice, "toggle"))
        assertFalse(VoiceTouchPolicy.shouldStartVoiceOnDown(DockButtonKind.Voice, "toggle", DictationState.Idle))
    }

    @Test
    fun holdModeStartsAtZeroMsOnPointerDown() {
        assertTrue(VoiceTouchPolicy.shouldStartVoiceOnDown(DockButtonKind.Voice, "hold", DictationState.Idle))
        assertFalse(VoiceTouchPolicy.shouldStartVoiceOnDown(DockButtonKind.Voice, "hold", DictationState.Recording))
        assertFalse(VoiceTouchPolicy.shouldStartVoiceOnDown(DockButtonKind.Backspace, "hold", DictationState.Idle))
    }

    @Test
    fun holdReleaseThresholdsMatchSpec() {
        assertEquals(HoldReleaseDecision.CancelStrayTap, VoiceTouchPolicy.classifyHoldRelease(0))
        assertEquals(HoldReleaseDecision.CancelStrayTap, VoiceTouchPolicy.classifyHoldRelease(179))
        assertEquals(HoldReleaseDecision.DeferredStop, VoiceTouchPolicy.classifyHoldRelease(180))
        assertEquals(HoldReleaseDecision.DeferredStop, VoiceTouchPolicy.classifyHoldRelease(379))
        assertEquals(HoldReleaseDecision.ImmediateStop, VoiceTouchPolicy.classifyHoldRelease(380))
        assertEquals(HoldReleaseDecision.ImmediateStop, VoiceTouchPolicy.classifyHoldRelease(1500))
        assertEquals(200L, VoiceTouchPolicy.deferredStopDelayMs(200))
        assertEquals(120L, VoiceTouchPolicy.deferredStopDelayMs(360))
    }

    @Test
    fun rotationReAnchorsWithinScreenBoundsAndBezelPushCollapses() {
        val cfg = DockConfig(anchorEdge = "right", anchorYRatio = 0.5, collapsed = false, edgeSnap = true)
        val (px, py) = DockGeometry.computeAnchoredPosition(
            config = cfg,
            dockWidth = 140,
            dockHeight = 420,
            screenWidth = 2400,
            screenHeight = 1080,
            topInset = 48,
            bottomInset = 48,
            edgeMarginPx = 20,
        )
        assertEquals(2400 - 140 - 20, px)
        assertTrue(py in 48..(1080 - 48 - 420))

        val collapsedCfg = cfg.copy(collapsed = true)
        val (earX, _) = DockGeometry.computeAnchoredPosition(
            config = collapsedCfg,
            dockWidth = 64,
            dockHeight = 150,
            screenWidth = 1080,
            screenHeight = 2400,
            topInset = 80,
            bottomInset = 120,
            edgeMarginPx = 20,
        )
        assertEquals(1080 - 64, earX) // Flush 0px against screen bezel

        val pushed = DockGeometry.resolveDropAnchor(
            dropX = 1080 - 140 + 70,
            dropY = 800,
            dockWidth = 140,
            dockHeight = 420,
            screenWidth = 1080,
            screenHeight = 2400,
            topInset = 80,
            bottomInset = 120,
            bezelPushThresholdPx = 50,
            currentlyCollapsed = false,
        )
        assertTrue(pushed.collapsedByBezelPush)
        assertEquals("right", pushed.edge)
    }
}
