package com.openless.dock.model

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Cross-platform configuration contract (schemaVersion = 4) matching Windows/macOS OpenLess Dock.
 */
data class DockConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val language: String = "auto",
    val enabled: Boolean = true,
    val showVoice: Boolean = true,
    val showBackspace: Boolean = true,
    val showEnter: Boolean = true,
    val showUndo: Boolean = false,
    val showEdit: Boolean = false,
    val showSettingsButton: Boolean = true,
    val showTaskbarToggle: Boolean = false,
    val orientation: String = "vertical",
    val sizePreset: String = "medium",
    val displayMode: String = "always",
    val voiceTriggerMode: String = "toggle",
    val opacity: Int = 90,
    val edgeSnap: Boolean = true,
    val anchorEdge: String = "right",
    val anchorYRatio: Double = 0.60,
    val freeXRatio: Double = 0.96,
    val idleDimEnabled: Boolean = true,
    val idleOpacity: Int = 42,
    val idleSeconds: Int = 4,
    val suppressSoftKeyboard: Boolean = false,
    val collapsed: Boolean = false,
    val hasCustomPosition: Boolean = false,
    val x: Int = 0,
    val y: Int = 0,
) {
    fun normalized(): DockConfig {
        val normLang = DockStrings.normalizeLanguage(language)
        val normOrientation = if (orientation == "horizontal") "horizontal" else "vertical"
        val normSize = when (sizePreset) {
            "compact", "large" -> sizePreset
            else -> "medium"
        }
        val normDisplay = if (displayMode == "auto") "auto" else "always"
        val normVoiceTrigger = if (voiceTriggerMode == "hold") "hold" else "toggle"
        val normEdge = if (anchorEdge == "left") "left" else "right"
        val normOpacity = opacity.coerceIn(45, 100)
        val normIdleOpacity = idleOpacity.coerceIn(20, 85)
        val normIdleSeconds = idleSeconds.coerceIn(2, 15)
        val normY = if (anchorYRatio.isFinite()) anchorYRatio.coerceIn(0.0, 1.0) else 0.60
        val normFreeX = if (freeXRatio.isFinite()) {
            freeXRatio.coerceIn(0.0, 1.0)
        } else {
            if (normEdge == "left") 0.02 else 0.98
        }
        return copy(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            language = normLang,
            orientation = normOrientation,
            sizePreset = normSize,
            displayMode = normDisplay,
            voiceTriggerMode = normVoiceTrigger,
            opacity = normOpacity,
            anchorEdge = normEdge,
            anchorYRatio = normY,
            freeXRatio = normFreeX,
            idleOpacity = normIdleOpacity,
            idleSeconds = normIdleSeconds,
        )
    }

    fun effectiveIdleOpacity(): Int {
        val ceiling = max(22, opacity - 22)
        return min(idleOpacity, ceiling)
    }

    fun hasAnyActionButton(): Boolean =
        showVoice || showBackspace || showEnter || showUndo || showEdit

    fun buttonDip(): Int = when (sizePreset) {
        "compact" -> 36
        "large" -> 48
        else -> 42
    }

    fun toJsonString(): String {
        val c = normalized()
        val obj = JSONObject()
        obj.put("schemaVersion", c.schemaVersion)
        obj.put("language", c.language)
        obj.put("enabled", c.enabled)
        obj.put("showVoice", c.showVoice)
        obj.put("showBackspace", c.showBackspace)
        obj.put("showEnter", c.showEnter)
        obj.put("showUndo", c.showUndo)
        obj.put("showEdit", c.showEdit)
        obj.put("showSettingsButton", c.showSettingsButton)
        obj.put("showTaskbarToggle", c.showTaskbarToggle)
        obj.put("orientation", c.orientation)
        obj.put("sizePreset", c.sizePreset)
        obj.put("displayMode", c.displayMode)
        obj.put("voiceTriggerMode", c.voiceTriggerMode)
        obj.put("opacity", c.opacity)
        obj.put("edgeSnap", c.edgeSnap)
        obj.put("anchorEdge", c.anchorEdge)
        obj.put("anchorYRatio", c.anchorYRatio)
        obj.put("freeXRatio", c.freeXRatio)
        obj.put("idleDimEnabled", c.idleDimEnabled)
        obj.put("idleOpacity", c.idleOpacity)
        obj.put("idleSeconds", c.idleSeconds)
        obj.put("suppressSoftKeyboard", c.suppressSoftKeyboard)
        obj.put("collapsed", c.collapsed)
        obj.put("hasCustomPosition", c.hasCustomPosition)
        obj.put("x", c.x)
        obj.put("y", c.y)
        return obj.toString(2)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 4

        fun fromJsonString(raw: String): DockConfig {
            val base = DockConfig()
            return try {
                val obj = JSONObject(raw)
                DockConfig(
                    schemaVersion = obj.optInt("schemaVersion", CURRENT_SCHEMA_VERSION),
                    language = obj.optString("language", base.language),
                    enabled = obj.optBoolean("enabled", base.enabled),
                    showVoice = obj.optBoolean("showVoice", base.showVoice),
                    showBackspace = obj.optBoolean("showBackspace", base.showBackspace),
                    showEnter = obj.optBoolean("showEnter", base.showEnter),
                    showUndo = obj.optBoolean("showUndo", base.showUndo),
                    showEdit = obj.optBoolean("showEdit", base.showEdit),
                    showSettingsButton = obj.optBoolean("showSettingsButton", base.showSettingsButton),
                    showTaskbarToggle = obj.optBoolean("showTaskbarToggle", base.showTaskbarToggle),
                    orientation = obj.optString("orientation", base.orientation),
                    sizePreset = obj.optString("sizePreset", base.sizePreset),
                    displayMode = obj.optString("displayMode", base.displayMode),
                    voiceTriggerMode = obj.optString("voiceTriggerMode", base.voiceTriggerMode),
                    opacity = obj.optInt("opacity", base.opacity),
                    edgeSnap = obj.optBoolean("edgeSnap", base.edgeSnap),
                    anchorEdge = obj.optString("anchorEdge", base.anchorEdge),
                    anchorYRatio = obj.optDouble("anchorYRatio", base.anchorYRatio),
                    freeXRatio = obj.optDouble("freeXRatio", base.freeXRatio),
                    idleDimEnabled = obj.optBoolean("idleDimEnabled", base.idleDimEnabled),
                    idleOpacity = obj.optInt("idleOpacity", base.idleOpacity),
                    idleSeconds = obj.optInt("idleSeconds", base.idleSeconds),
                    suppressSoftKeyboard = obj.optBoolean("suppressSoftKeyboard", base.suppressSoftKeyboard),
                    collapsed = obj.optBoolean("collapsed", base.collapsed),
                    hasCustomPosition = obj.optBoolean("hasCustomPosition", base.hasCustomPosition),
                    x = obj.optInt("x", base.x),
                    y = obj.optInt("y", base.y),
                ).normalized()
            } catch (_: Throwable) {
                base
            }
        }
    }
}
