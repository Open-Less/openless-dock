#!/usr/bin/env python3
"""
Deterministic Android platform-boundary invariant verifier for OpenLess Dock.
Supports `--suite bridge|a11y|overlay|all` for modular mutant-falsified regression suites.
"""
import argparse
import pathlib
import re
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
MAIN = ROOT / "app" / "src" / "main"
JAVA = MAIN / "java" / "com" / "openless" / "dock"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        raise AssertionError(f"Missing required source file: {path}")
    return path.read_text(encoding="utf-8")


def check_bridge_security() -> None:
    manifest = ET.fromstring(read(MAIN / "AndroidManifest.xml"))
    perms = {
        p.attrib.get(f"{ANDROID_NS}name"): p.attrib.get(f"{ANDROID_NS}protectionLevel")
        for p in manifest.findall("permission")
    }
    assert perms.get("com.openless.dock.permission.DOCK_BRIDGE") == "signature", (
        f"DOCK_BRIDGE must declare protectionLevel=signature, got {perms}"
    )

    app = manifest.find("application")
    assert app is not None, "Missing <application> in AndroidManifest.xml"
    receivers = app.findall("receiver")
    assert len(receivers) == 1, f"Expected 1 receiver, found {len(receivers)}"
    r = receivers[0]
    assert r.attrib.get(f"{ANDROID_NS}permission") == "com.openless.dock.permission.DOCK_BRIDGE", (
        "DockCommandReceiver must require DOCK_BRIDGE signature permission"
    )

    recv_src = read(JAVA / "bridge" / "DockCommandReceiver.kt")
    assert "sentFromUid" in recv_src and "sentFromPackage" in recv_src, (
        "DockCommandReceiver must verify kernel-reported sender UID/package on API 34+"
    )
    assert "isBridgePermissionSignatureOwned" in recv_src, (
        "DockCommandReceiver must verify permission signature ownership on pre-API 34"
    )
    assert "if (!companionMatched || !isBridgePermissionSignatureOwned(context)) return" in recv_src, (
        "Pre-API 34 state broadcast path must check BOTH verified companion signature and permission ownership"
    )
    assert "if (!BuildConfig.DEBUG) return" in recv_src, (
        "ACTION_COMMAND must be strictly disabled in release builds"
    )
    assert "if (senderUid < 0 || !BridgeSenderAuth.isAuthorizedCommandSender(" in recv_src, (
        "API 34+ ACTION_COMMAND must strictly reject unknown sender UID (-1)"
    )
    assert "class DockDebugCommandReceiver" in recv_src, (
        "Debug CLI must expose DockDebugCommandReceiver for non-root adb shell delivery"
    )
    debug_manifest = ET.fromstring(read(ROOT / "app" / "src" / "debug" / "AndroidManifest.xml"))
    debug_app = debug_manifest.find("application")
    assert debug_app is not None, "Missing <application> in src/debug/AndroidManifest.xml"
    debug_receivers = debug_app.findall("receiver")
    assert len(debug_receivers) == 1 and debug_receivers[0].attrib.get(f"{ANDROID_NS}permission") == "android.permission.DUMP", (
        "Debug manifest must declare DockDebugCommandReceiver guarded by android.permission.DUMP"
    )

    bridge_src = read(JAVA / "bridge" / "OpenLessAndroidBridge.kt")
    assert "checkSignatures(context.packageName, OPENLESS_PACKAGE) == PackageManager.SIGNATURE_MATCH" in bridge_src, (
        "OpenLessAndroidBridge must verify signing certificate match before trusting com.openless.app"
    )
    assert '"idle" -> DictationState.Idle' in bridge_src and "else -> return false" in bridge_src, (
        "applyExternalState must reject malformed/unknown state strings instead of defaulting to Idle"
    )
    assert "incomingSessionId != activeHoldSessionId" in bridge_src, (
        "Active hold session must ignore stale/unrelated external broadcasts"
    )
    assert "maxOf(seq.get(), latestExternalSessionId) + 1L" in bridge_src, (
        "Local session ID allocation must advance strictly past latestExternalSessionId to prevent ID collisions"
    )
    assert "if (ownerIsLocal && latestLocalSessionId > 0L && state != DictationState.Idle)" in bridge_src, (
        "Unversioned broadcasts must never advance or terminate an active locally-versioned session"
    )
    assert "if (!ownerIsLocal && latestExternalSessionId > 0L && state != DictationState.Idle)" in bridge_src, (
        "Unversioned broadcasts must never advance or terminate an active externally-versioned session"
    )
    assert "fun currentActiveSessionId(): Long" in bridge_src and "activeSessionId = tracker.currentActiveSessionId()" in bridge_src, (
        "Stopping or cancelling an active recording must target currentActiveSessionId() across both local and external sessions"
    )
    assert "hasRegisteredBridgeReceiver" in bridge_src and "queryBroadcastReceivers" in bridge_src and "checkPermission(PERMISSION_DOCK_BRIDGE, OPENLESS_PACKAGE) != PackageManager.PERMISSION_GRANTED" in bridge_src, (
        "SignedBridge verification and dispatch must confirm BOTH DOCK_BRIDGE permission grant and an enabled receiver in com.openless.app"
    )
    m_stop_hold = re.search(r"fun stopDictationForHold\(.*?\n    \}", bridge_src, re.S)
    assert m_stop_hold is not None and "activeHoldSessionIdOrNull()" in m_stop_hold.group(0) and "tracker.endHold()" in m_stop_hold.group(0), (
        "stopDictationForHold must retain hold ownership if STOP broadcast dispatch fails"
    )
    assert "isActiveHoldCompanionOwned()" in m_stop_hold.group(0) and "if (!verified)" in m_stop_hold.group(0), (
        "stopDictationForHold must retain companion-owned hold when verification fails transiently"
    )
    assert m_stop_hold.group(0).index("dispatchBridgeBroadcast") < m_stop_hold.group(0).index("tracker.endHold()"), (
        "stopDictationForHold must dispatch STOP before clearing hold ownership"
    )
    m_cancel_active = re.search(r"fun cancelActiveSession\(.*?\n    \}", bridge_src, re.S)
    assert m_cancel_active is not None and "if (!sent)" in m_cancel_active.group(0), (
        "cancelActiveSession must verify broadcast dispatch success before committing Idle"
    )
    assert "armAndScheduleRecovery" in m_cancel_active.group(0) and "PendingCompanionAction.CANCEL_SESSION" in m_cancel_active.group(0), (
        "cancelActiveSession must arm process-scoped recovery on verification or dispatch failure"
    )
    assert "fun onOverlayTeardown(" in bridge_src and "recoveryHandler" in bridge_src, (
        "OpenLessAndroidBridge must support process-scoped recovery surviving DockOverlayService teardown"
    )
    assert "fun clearIfSupersededBySession(" in bridge_src and "retryTargetSessionId" in bridge_src, (
        "Deferred recovery must bind to a targetSessionId and abort if superseded by a newer companion session"
    )
    m_start_hold = re.search(r"fun startDictationForHold\(.*?\n    \}", bridge_src, re.S)
    assert m_start_hold is not None and "tracker.hasActiveHold() || recoveryTracker.hasPending()" in m_start_hold.group(0) and "clearOnConfirmedSuccess()" not in m_start_hold.group(0), (
        "startDictationForHold must never wipe pending termination recovery before acquiring a hold"
    )
    m_toggle = re.search(r"fun toggleDictation\(.*?\n    \}", bridge_src, re.S)
    assert m_toggle is not None and "armAndScheduleRecovery(appCtx, PendingCompanionAction.STOP_HOLD" in m_toggle.group(0), (
        "toggleDictation must arm recovery when stopping an active companion recording fails"
    )
    assert "sendOrderedBroadcast(" in bridge_src and "resultCode == Activity.RESULT_OK" in bridge_src and "rollbackUnacknowledgedStart(" in bridge_src, (
        "SignedBridge commands must require ordered-broadcast Activity.RESULT_OK delivery ACK with rollback/recovery on drop"
    )
    assert "setShareIdentityEnabled(true)" in bridge_src, (
        "API 34+ SignedBridge broadcasts must opt into BroadcastOptions.setShareIdentityEnabled(true) so sentFromUid/sentFromPackage are kernel-populated"
    )
    android_readme = read(ROOT / "README.md")
    assert "optional `sessionId`" not in android_readme and "monotonic `sessionId > 0`" in android_readme, (
        "android/README.md must document sessionId > 0 as required for SignedBridge OPENLESS_STATE_CHANGED"
    )


def check_a11y_safety() -> None:
    a11y_src = read(JAVA / "platform" / "DockAccessibilityService.kt")
    assert "(win.isFocused || win.isActive)" in a11y_src, (
        "Window scan must restrict editing targets to focused or active windows only"
    )
    assert "PendingLogicalCursor" in a11y_src and "resolveEffectiveSelection" in a11y_src, (
        "Rapid mid-text edits must preserve logical cursor across deferred selection restoration"
    )
    assert "VerifiedUndoStack" in a11y_src and "peekIfMatchesCurrent" in a11y_src and "commitTopPop" in a11y_src, (
        "Undo must peek and only pop after ACTION_SET_TEXT succeeds without clobbering native edits"
    )
    assert "PolishApplyGuard.canApply" in a11y_src, (
        "Async polish completion must verify editor identity, text snapshot, and edit revision"
    )
    assert "bounds.right" not in a11y_src and "bounds.bottom" not in a11y_src, (
        "Editor identity must not depend on mutable right/bottom bounds"
    )
    m_exec = re.search(r"polishExecutor\.execute\s*\{(.*?)DeepSeekPolishClient\.polishBlocking", a11y_src, re.S)
    assert m_exec is not None and "activePolishOpId.get() != opId" in m_exec.group(1), (
        "Queued polish tasks must check cancellation before transmitting text over HTTPS"
    )
    assert "override fun onUnbind(" in a11y_src and "restoreSoftKeyboardIfOwned()" in a11y_src, (
        "DockAccessibilityService must restore SHOW_MODE_AUTO on unbind/destroy when soft-keyboard suppression was active"
    )
    assert "SHOW_MODE_AUTO" in a11y_src and "SoftKeyboardPolicy.shouldSuppressSoftKeyboard" in a11y_src, (
        "Soft-keyboard suppression must be governed by SoftKeyboardPolicy and restore SHOW_MODE_AUTO cleanly"
    )
    m_cancel_fn = re.search(r"fun executeCancelOfficialOpenLessVoice\(\).*?(?=\n    fun |\n    private fun )", a11y_src, re.S)
    assert m_cancel_fn is not None and "executeTriggerOfficialOpenLessVoice()" not in m_cancel_fn.group(0), (
        "executeCancelOfficialOpenLessVoice must never delegate to voice toggle trigger"
    )
    assert "fun executeStopOfficialOpenLessVoice()" in a11y_src and "OfficialVoiceTriggerResult.AlreadyStopped" in a11y_src, (
        "OfficialInterop hold release must verify Recording state before clicking so it never restarts dictation"
    )
    m_stop_official = re.search(r"fun executeStopOfficialOpenLessVoice\(\).*?(?=\n    fun |\n    private fun )", a11y_src, re.S)
    assert m_stop_official is not None and "findOfficialOpenLessOverlayNode()" not in m_stop_official.group(0), (
        "executeStopOfficialOpenLessVoice must strictly verify live OpenLess IME state and never click the stateless overlay bubble"
    )
    assert "officialHoldRecovery" in a11y_src and "flushPendingOfficialHoldActionIfReady" in a11y_src and "hasActiveOfficialImeHold" in a11y_src, (
        "DockAccessibilityService must retain official IME hold ownership and flush deferred STOP/CANCEL across overlay teardown"
    )
    assert "OfficialHoldRecoveryGuard" in a11y_src and "canAutoActOnWindow(" in a11y_src and "requiredWindowId" in a11y_src, (
        "Deferred OfficialInterop IME recovery must strictly bind to originating windowId and TTL so newer recordings are never cancelled"
    )
    assert "abortPendingPolishCompletion(" in a11y_src and "completePendingPolishOnce(" in a11y_src, (
        "DockAccessibilityService must notify pending runtime polish completion on teardown/unbind so overlay never strands in Processing"
    )
    assert "DockOverlayService.isOverlayAttachedLive" in a11y_src, (
        "Soft-keyboard suppression must require actual successful overlay attachment, not merely service active"
    )

    ds_src = read(JAVA / "data" / "DeepSeekPolishClient.kt")
    assert "validateEndpoint" in ds_src and "api.deepseek.com" in ds_src, (
        "DeepSeekPolishClient must strictly allowlist HTTPS api.deepseek.com"
    )
    assert 'finishReason.equals("stop", ignoreCase = true)' in ds_src, (
        "DeepSeekPolishClient must require finish_reason == stop"
    )
    assert "readBoundedUtf8" in ds_src and ".readText()" not in ds_src, (
        "DeepSeekPolishClient must bound response body reads instead of calling unbounded readText()"
    )


def check_overlay_lifecycle() -> None:
    overlay_src = read(JAVA / "platform" / "DockOverlayService.kt")
    m_destroy = re.search(r"override fun onDestroy\(\)\s*\{(.*?)super\.onDestroy\(\)", overlay_src, re.S)
    assert m_destroy is not None, "Could not locate DockOverlayService.onDestroy"
    destroy_body = m_destroy.group(1)
    assert "pendingDeferredHoldStop" in destroy_body and ("stopDictationForHold" in destroy_body or "stopVoiceHoldAcrossModes" in destroy_body), (
        "onDestroy must flush any pending deferred hold STOP before clearing callbacks"
    )
    assert "hasActiveHold()" in destroy_body and ("cancelActiveSession" in destroy_body or "cancelVoiceAcrossModes" in destroy_body), (
        "onDestroy must cancel owned active companion hold instead of abandoning recording"
    )
    assert "setStateInternal(DictationState.Idle)" in destroy_body, (
        "onDestroy must reset standalone non-idle state to Idle across restarts"
    )
    assert destroy_body.index("pendingDeferredHoldStop") < destroy_body.index("removeCallbacksAndMessages"), (
        "onDestroy must flush pending hold STOP before removeCallbacksAndMessages(null)"
    )
    assert "OpenLessAndroidBridge.onOverlayTeardown(" in destroy_body and "DockAccessibilityService.hasActiveOfficialImeHold()" in destroy_body, (
        "onDestroy must hand off surviving hold recovery to process-scoped OpenLessAndroidBridge and DockAccessibilityService trackers"
    )
    assert "if (stopVoiceHoldAcrossModes(fromTeardown = true))" in destroy_body, (
        "onDestroy must only clear pendingDeferredHoldStop after STOP succeeds, never preemptively"
    )
    assert "DockAccessibilityService.isRunning.collectLatest" in overlay_src, (
        "DockOverlayService must clear stranded inFlightPolishOpId if AccessibilityService stops"
    )
    assert "OpenLessAndroidBridge.stopDictationForHold(this)" in overlay_src and "OpenLessAndroidBridge.cancelActiveSession(this)" in overlay_src, (
        "Overlay lifecycle helpers must still delegate SignedBridge hold stop/cancel to OpenLessAndroidBridge"
    )

    m_down = re.search(r"MotionEvent\.ACTION_DOWN\s*->\s*\{(.*?)MotionEvent\.ACTION_MOVE", overlay_src, re.S)
    assert m_down is not None and "if (pendingDeferredHoldStop)" in m_down.group(1) and ("stopDictationForHold" in m_down.group(1) or "stopVoiceHoldAcrossModes" in m_down.group(1)), (
        "ACTION_DOWN must flush pendingDeferredHoldStop instead of silently discarding deferred STOP"
    )
    m_stop_modes = re.search(r"private fun stopVoiceHoldAcrossModes\(.*?\n    \}", overlay_src, re.S)
    assert m_stop_modes is not None and "stopOfficialOpenLessVoice()" in m_stop_modes.group(0) and "triggerOfficialOpenLessVoice()" not in m_stop_modes.group(0), (
        "stopVoiceHoldAcrossModes must call stopOfficialOpenLessVoice() instead of unconditional triggerOfficialOpenLessVoice()"
    )
    m_cancel_modes = re.search(r"private fun cancelVoiceAcrossModes\(.*?\n    \}", overlay_src, re.S)
    assert m_cancel_modes is not None and "stopOfficialOpenLessVoice()" not in m_cancel_modes.group(0) and "toast.openLessCancelNeedsIme" in m_cancel_modes.group(0), (
        "cancelVoiceAcrossModes must never invoke normal STOP/finish when IME cancel is absent"
    )


def check_zero_secrets() -> None:
    secret_re = re.compile(r"sk-[A-Za-z0-9]{16,}")
    for path in ROOT.rglob("*"):
        if not path.is_file():
            continue
        if any(part in {"build", ".gradle", ".kotlin"} for part in path.parts):
            continue
        if path.suffix in {".jar", ".png", ".apk"}:
            continue
        txt = path.read_text(encoding="utf-8", errors="ignore")
        assert not secret_re.search(txt), f"Potential secret leaked in {path}"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--suite", choices=["bridge", "a11y", "overlay", "all"], default="all")
    args = parser.parse_args()

    if args.suite in {"bridge", "all"}:
        check_bridge_security()
    if args.suite in {"a11y", "all"}:
        check_a11y_safety()
    if args.suite in {"overlay", "all"}:
        check_overlay_lifecycle()
    check_zero_secrets()
    print(f"ANDROID_PLATFORM_INVARIANTS_VERIFIED[{args.suite}]=TRUE")


if __name__ == "__main__":
    main()
