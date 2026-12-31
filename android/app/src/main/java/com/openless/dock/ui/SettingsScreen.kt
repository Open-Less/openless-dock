package com.openless.dock.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openless.dock.bridge.CompanionLinkMode
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.DictationState
import com.openless.dock.model.DockButtonKind
import com.openless.dock.model.DockConfig
import com.openless.dock.model.DockStrings
import com.openless.dock.platform.PermissionSnapshot
import com.openless.dock.ui.theme.DockTokens
import kotlin.math.roundToInt

enum class DockTab {
    Settings,
    Sandbox,
}

@Composable
fun DockSettingsRoot(
    config: DockConfig,
    permissions: PermissionSnapshot,
    dictationState: DictationState,
    hasEditableFocus: Boolean,
    selectedTab: DockTab,
    onSelectTab: (DockTab) -> Unit,
    onUpdateConfig: ((DockConfig) -> DockConfig) -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantAccessibility: () -> Unit,
    onOpenOpenLess: () -> Unit,
    onResetPosition: () -> Unit,
) {
    val lang = config.language
    fun tr(key: String) = DockStrings.t(key, lang)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DockTokens.Canvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Editorial top header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DockTokens.Surface)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val headerOrbColor = when {
                        !config.enabled || !permissions.canDrawOverlays -> DockTokens.InkMuted
                        dictationState == DictationState.Recording -> DockTokens.Danger
                        dictationState == DictationState.Processing -> DockTokens.Warning
                        else -> DockTokens.Accent
                    }
                    Surface(
                        color = DockTokens.Canvas,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, DockTokens.Border),
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize().padding(3.dp),
                        ) {
                            OpenLessDockBrandMark(
                                orbColor = headerOrbColor,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = tr("app.headerTitle"),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DockTokens.InkPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = DockTokens.SurfaceSubtle,
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = "v0.1.0",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = DockTokens.InkSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                // Quick Collapse / Expand pill
                Surface(
                    color = DockTokens.SurfaceSubtle,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onUpdateConfig { it.copy(collapsed = !it.collapsed) }
                        },
                ) {
                    Text(
                        text = if (config.collapsed) tr("act.expand") else tr("act.collapse"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = DockTokens.InkPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Two-tab segmented switcher
            SegmentedControl(
                options = listOf(
                    DockTab.Settings to tr("tab.settings"),
                    DockTab.Sandbox to tr("tab.sandbox"),
                ),
                selected = selectedTab,
                onSelected = onSelectTab,
            )
        }

        HorizontalDivider(color = DockTokens.Border, thickness = 1.dp)

        when (selectedTab) {
            DockTab.Settings -> SettingsTabContent(
                config = config,
                permissions = permissions,
                onUpdateConfig = onUpdateConfig,
                onGrantOverlay = onGrantOverlay,
                onGrantAccessibility = onGrantAccessibility,
                onOpenOpenLess = onOpenOpenLess,
                onResetPosition = onResetPosition,
            )

            DockTab.Sandbox -> SandboxTabContent(
                config = config,
                permissions = permissions,
                dictationState = dictationState,
                hasEditableFocus = hasEditableFocus,
            )
        }
    }
}

@Composable
private fun SettingsTabContent(
    config: DockConfig,
    permissions: PermissionSnapshot,
    onUpdateConfig: ((DockConfig) -> DockConfig) -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantAccessibility: () -> Unit,
    onOpenOpenLess: () -> Unit,
    onResetPosition: () -> Unit,
) {
    val lang = config.language
    fun tr(key: String) = DockStrings.t(key, lang)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Card 1: Permissions & Companion Bridge
        SectionCard(title = tr("sec.permissions")) {
            PermissionStatusRow(
                ok = permissions.canDrawOverlays,
                label = if (permissions.canDrawOverlays) tr("status.overlayOk") else tr("status.overlayMissing"),
                actionLabel = if (permissions.canDrawOverlays) null else tr("act.grantOverlay"),
                onAction = onGrantOverlay,
            )
            CardDivider()
            PermissionStatusRow(
                ok = permissions.accessibilityEnabled,
                label = if (permissions.accessibilityEnabled) tr("status.a11yOk") else tr("status.a11yMissing"),
                actionLabel = if (permissions.accessibilityEnabled) null else tr("act.grantA11y"),
                onAction = onGrantAccessibility,
            )
            CardDivider()
            PermissionStatusRow(
                ok = permissions.linkMode != CompanionLinkMode.Standalone,
                neutralWhenMissing = true,
                label = when (permissions.linkMode) {
                    CompanionLinkMode.SignedBridge -> tr("status.olInstalled")
                    CompanionLinkMode.OfficialInterop -> tr("status.olOfficialInterop")
                    CompanionLinkMode.Standalone -> tr("status.olMissing")
                },
                actionLabel = if (permissions.linkMode != CompanionLinkMode.Standalone) tr("act.openOpenLess") else null,
                onAction = onOpenOpenLess,
            )
        }

        // Card 2: Dock Buttons
        SectionCard(
            title = tr("sec.buttons"),
            subtitle = if (config.voiceTriggerMode == "hold") tr("sec.buttonsHintHold") else tr("sec.buttonsHint"),
        ) {
            ToggleRow(
                title = tr("lbl.enabled"),
                subtitle = null,
                checked = config.enabled,
                onCheckedChange = { v -> onUpdateConfig { it.copy(enabled = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.voice.title"),
                subtitle = if (config.voiceTriggerMode == "hold") tr("btn.voice.subHold") else tr("btn.voice.subToggle"),
                checked = config.showVoice,
                iconKind = DockButtonKind.Voice,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showVoice = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.backspace.title"),
                subtitle = tr("btn.backspace.sub"),
                checked = config.showBackspace,
                iconKind = DockButtonKind.Backspace,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showBackspace = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.enter.title"),
                subtitle = tr("btn.enter.sub"),
                checked = config.showEnter,
                iconKind = DockButtonKind.Enter,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showEnter = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.undo.title"),
                subtitle = tr("btn.undo.sub"),
                checked = config.showUndo,
                iconKind = DockButtonKind.Undo,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showUndo = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.edit.title"),
                subtitle = tr("btn.edit.sub"),
                checked = config.showEdit,
                iconKind = DockButtonKind.Edit,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showEdit = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("btn.handle.title"),
                subtitle = tr("btn.handle.sub"),
                checked = config.showSettingsButton,
                iconKind = DockButtonKind.Settings,
                onCheckedChange = { v -> onUpdateConfig { it.copy(showSettingsButton = v) } },
            )
        }

        // Card 3: Layout & Display
        SectionCard(
            title = tr("sec.layout"),
            subtitle = tr("sec.layoutHint"),
        ) {
            LabeledSegmentRow(
                label = tr("lbl.voiceTrigger"),
                options = listOf(
                    "toggle" to tr("seg.voiceToggle"),
                    "hold" to tr("seg.voiceHold"),
                ),
                selected = config.voiceTriggerMode,
                onSelected = { mode -> onUpdateConfig { it.copy(voiceTriggerMode = mode) } },
            )
            Spacer(Modifier.height(12.dp))
            LabeledSegmentRow(
                label = tr("lbl.display"),
                options = listOf(
                    "always" to tr("seg.always"),
                    "auto" to tr("seg.autoFocus"),
                ),
                selected = config.displayMode,
                onSelected = { mode -> onUpdateConfig { it.copy(displayMode = mode) } },
            )
            Spacer(Modifier.height(12.dp))
            LabeledSegmentRow(
                label = tr("lbl.orientation"),
                options = listOf(
                    "vertical" to tr("seg.vertical"),
                    "horizontal" to tr("seg.horizontal"),
                ),
                selected = config.orientation,
                onSelected = { ori -> onUpdateConfig { it.copy(orientation = ori) } },
            )
            Spacer(Modifier.height(12.dp))
            LabeledSegmentRow(
                label = tr("lbl.size"),
                options = listOf(
                    "compact" to tr("seg.compact"),
                    "medium" to tr("seg.medium"),
                    "large" to tr("seg.large"),
                ),
                selected = config.sizePreset,
                onSelected = { preset -> onUpdateConfig { it.copy(sizePreset = preset) } },
            )
            Spacer(Modifier.height(12.dp))
            LabeledSegmentRow(
                label = tr("lbl.language"),
                options = listOf(
                    "auto" to tr("seg.langAuto"),
                    "zh-CN" to tr("seg.langZh"),
                    "en" to tr("seg.langEn"),
                ),
                selected = config.language,
                onSelected = { newLang -> onUpdateConfig { it.copy(language = newLang) } },
            )

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tr("lbl.opacity"),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = DockTokens.InkPrimary,
                )
                Text(
                    text = "${config.opacity}%",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = DockTokens.Accent,
                )
            }
            Slider(
                value = config.opacity.toFloat(),
                onValueChange = { v -> onUpdateConfig { it.copy(opacity = v.roundToInt()) } },
                valueRange = 45f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = DockTokens.Accent,
                    activeTrackColor = DockTokens.Accent,
                    inactiveTrackColor = DockTokens.Border,
                ),
            )

            CardDivider()
            ToggleRow(
                title = tr("lbl.suppressIme"),
                subtitle = if (permissions.accessibilityEnabled) tr("hint.suppressIme") else tr("hint.suppressImeNoA11y"),
                checked = config.suppressSoftKeyboard,
                onCheckedChange = { v -> onUpdateConfig { it.copy(suppressSoftKeyboard = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("lbl.edgeSnap"),
                subtitle = tr("hint.edgeSnap"),
                checked = config.edgeSnap,
                onCheckedChange = { v -> onUpdateConfig { it.copy(edgeSnap = v) } },
            )
            CardDivider()
            ToggleRow(
                title = tr("lbl.idleDim"),
                subtitle = tr("hint.idleDim"),
                checked = config.idleDimEnabled,
                onCheckedChange = { v -> onUpdateConfig { it.copy(idleDimEnabled = v) } },
            )

            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onResetPosition,
                border = BorderStroke(1.dp, DockTokens.Border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = tr("act.reset"),
                    color = DockTokens.InkPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SandboxTabContent(
    config: DockConfig,
    permissions: PermissionSnapshot,
    dictationState: DictationState,
    hasEditableFocus: Boolean,
) {
    val lang = config.language
    fun tr(key: String) = DockStrings.t(key, lang)
    val focusManager = LocalFocusManager.current

    var editorState by remember {
        mutableStateOf(TextFieldValue(text = "", selection = TextRange(0)))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(
            title = tr("sandbox.title"),
            subtitle = tr("sandbox.hint"),
        ) {
            OutlinedTextField(
                value = editorState,
                onValueChange = { editorState = it },
                placeholder = {
                    Text(
                        text = tr("sandbox.placeholder"),
                        fontSize = 14.sp,
                        color = DockTokens.InkMuted,
                    )
                },
                minLines = 5,
                maxLines = 8,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = DockTokens.Accent,
                    unfocusedBorderColor = DockTokens.Border,
                    focusedContainerColor = DockTokens.Canvas,
                    unfocusedContainerColor = DockTokens.Canvas,
                    focusedTextColor = DockTokens.InkPrimary,
                    unfocusedTextColor = DockTokens.InkPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "dock_sandbox_input" },
            )

            Spacer(Modifier.height(12.dp))

            OutlinedButton(
                onClick = { focusManager.clearFocus(force = true) },
                border = BorderStroke(1.dp, DockTokens.Border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "dock_sandbox_clear_focus" },
            ) {
                Text(
                    text = tr("sandbox.clearFocus"),
                    color = DockTokens.InkPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Compact live telemetry card
        SectionCard(title = tr("sandbox.runtimeTitle")) {
            StatusPillRow(
                label = tr("lbl.display"),
                value = if (config.displayMode == "auto") tr("seg.autoFocus") else tr("seg.always"),
            )
            CardDivider()
            StatusPillRow(
                label = tr("sandbox.editableFocus"),
                value = if (hasEditableFocus) tr("sandbox.focusActive") else tr("sandbox.focusNone"),
                highlight = hasEditableFocus,
            )
            CardDivider()
            StatusPillRow(
                label = tr("lbl.voiceTrigger"),
                value = if (config.voiceTriggerMode == "hold") tr("seg.voiceHold") else tr("seg.voiceToggle"),
            )
            CardDivider()
            StatusPillRow(
                label = tr("sandbox.dictation"),
                value = when (dictationState) {
                    DictationState.Idle -> tr("sandbox.stateIdle")
                    DictationState.Recording -> tr("sandbox.stateRecording")
                    DictationState.Processing -> tr("sandbox.stateProcessing")
                },
                highlight = dictationState != DictationState.Idle,
            )
            CardDivider()
            val polishLabel = when {
                permissions.linkMode == CompanionLinkMode.SignedBridge -> tr("sandbox.polishOpenLess")
                permissions.linkMode == CompanionLinkMode.OfficialInterop -> tr("sandbox.polishOfficial")
                DeepSeekPolishClient.hasRuntimeApiKey() -> tr("sandbox.polishReady")
                else -> tr("toast.polishNoKey")
            }
            Text(
                text = "${tr("sandbox.polishStatus")} $polishLabel",
                fontSize = 12.sp,
                color = DockTokens.InkSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        color = DockTokens.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, DockTokens.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = DockTokens.InkPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = DockTokens.InkSecondary,
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun PermissionStatusRow(
    ok: Boolean,
    label: String,
    actionLabel: String?,
    neutralWhenMissing: Boolean = false,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            ok -> DockTokens.Success
                            neutralWhenMissing -> DockTokens.InkMuted
                            else -> DockTokens.Warning
                        },
                    ),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                color = DockTokens.InkPrimary,
            )
        }
        if (actionLabel != null) {
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DockTokens.Accent,
                    contentColor = Color.White,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(text = actionLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    iconKind: DockButtonKind? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (iconKind != null) {
            val isActiveVoice = iconKind == DockButtonKind.Voice && checked
            val badgeBg = if (isActiveVoice) DockTokens.AccentSoft else DockTokens.SurfaceSubtle
            val glyphTint = when {
                isActiveVoice -> DockTokens.Accent
                checked -> DockTokens.InkPrimary
                else -> DockTokens.InkMuted
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeBg),
            ) {
                DockGlyphIcon(
                    kind = iconKind,
                    tint = glyphTint,
                    strokeDp = 1.55.dp,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = DockTokens.InkPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = DockTokens.InkSecondary,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = DockTokens.Accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = DockTokens.Border,
                uncheckedBorderColor = DockTokens.Border,
            ),
        )
    }
}

@Composable
private fun <T> LabeledSegmentRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = DockTokens.InkSecondary,
        )
        Spacer(Modifier.height(6.dp))
        SegmentedControl(
            options = options,
            selected = selected,
            onSelected = onSelected,
        )
    }
}

@Composable
private fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DockTokens.SurfaceSubtle)
            .border(1.dp, DockTokens.Border, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((value, text) in options) {
            val isSelected = value == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) DockTokens.Surface else Color.Transparent)
                    .clickable { onSelected(value) }
                    .padding(vertical = 8.dp, horizontal = 6.dp),
            ) {
                Text(
                    text = text,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) DockTokens.Accent else DockTokens.InkSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StatusPillRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, fontSize = 13.sp, color = DockTokens.InkSecondary)
        Surface(
            color = if (highlight) DockTokens.AccentSoft else DockTokens.SurfaceSubtle,
            shape = RoundedCornerShape(6.dp),
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (highlight) DockTokens.Accent else DockTokens.InkPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun CardDivider() {
    HorizontalDivider(
        color = DockTokens.Border.copy(alpha = 0.7f),
        thickness = 0.75.dp,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}
