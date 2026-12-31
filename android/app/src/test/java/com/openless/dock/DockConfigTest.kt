package com.openless.dock

import com.openless.dock.model.DockConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockConfigTest {

    @Test
    fun defaultsMatchCrossPlatformSchemaV4() {
        val cfg = DockConfig()
        assertEquals(4, cfg.schemaVersion)
        assertEquals("auto", cfg.language)
        assertTrue(cfg.enabled)
        assertTrue(cfg.showVoice)
        assertTrue(cfg.showBackspace)
        assertTrue(cfg.showEnter)
        assertFalse(cfg.showUndo)
        assertFalse(cfg.showEdit)
        assertEquals("vertical", cfg.orientation)
        assertEquals("medium", cfg.sizePreset)
        assertEquals("always", cfg.displayMode)
        assertEquals("toggle", cfg.voiceTriggerMode)
        assertEquals(90, cfg.opacity)
        assertEquals("right", cfg.anchorEdge)
        assertEquals(42, cfg.buttonDip())
        assertFalse(cfg.suppressSoftKeyboard)
    }

    @Test
    fun jsonRoundTripPreservesAllFields() {
        val original = DockConfig(
            language = "zh-CN",
            enabled = true,
            showVoice = true,
            showBackspace = true,
            showEnter = false,
            showUndo = true,
            showEdit = true,
            orientation = "horizontal",
            sizePreset = "large",
            displayMode = "auto",
            voiceTriggerMode = "hold",
            opacity = 82,
            edgeSnap = false,
            anchorEdge = "left",
            anchorYRatio = 0.35,
            freeXRatio = 0.12,
            idleDimEnabled = true,
            idleOpacity = 35,
            idleSeconds = 6,
            suppressSoftKeyboard = true,
            collapsed = true,
            hasCustomPosition = true,
            x = 120,
            y = 480,
        )
        val restored = DockConfig.fromJsonString(original.toJsonString())
        assertEquals(original.normalized(), restored)
    }

    @Test
    fun normalizationClampsOutOfRangeAndInvalidValues() {
        val dirty = DockConfig(
            schemaVersion = 1,
            language = "fr-FR",
            orientation = "diagonal",
            sizePreset = "giant",
            displayMode = "magic",
            voiceTriggerMode = "shout",
            opacity = 200,
            anchorEdge = "top",
            anchorYRatio = Double.NaN,
            freeXRatio = -5.0,
            idleOpacity = 5,
            idleSeconds = 99,
        ).normalized()

        assertEquals(DockConfig.CURRENT_SCHEMA_VERSION, dirty.schemaVersion)
        assertEquals("auto", dirty.language)
        assertEquals("vertical", dirty.orientation)
        assertEquals("medium", dirty.sizePreset)
        assertEquals("always", dirty.displayMode)
        assertEquals("toggle", dirty.voiceTriggerMode)
        assertEquals(100, dirty.opacity)
        assertEquals("right", dirty.anchorEdge)
        assertEquals(0.60, dirty.anchorYRatio, 0.0001)
        assertEquals(0.0, dirty.freeXRatio, 0.0001)
        assertEquals(20, dirty.idleOpacity)
        assertEquals(15, dirty.idleSeconds)
    }

    @Test
    fun malformedJsonFallsBackToDefaultsSafely() {
        val fallback = DockConfig.fromJsonString("{broken json!!")
        assertEquals(DockConfig(), fallback)
    }

    @Test
    fun effectiveIdleOpacityStaysVisiblyBelowActiveOpacity() {
        val cfg = DockConfig(opacity = 50, idleOpacity = 45)
        assertEquals(28, cfg.effectiveIdleOpacity())
    }
}
