package com.openless.dock

import android.os.Process
import com.openless.dock.bridge.BridgeSenderAuth
import com.openless.dock.bridge.DictationSessionTracker
import com.openless.dock.bridge.OfficialInteropStateParser
import com.openless.dock.bridge.OpenLessAndroidBridge
import com.openless.dock.bridge.PendingCompanionAction
import com.openless.dock.bridge.PendingTerminationTracker
import com.openless.dock.data.ConfigStore
import com.openless.dock.data.DeepSeekPolishClient
import com.openless.dock.model.DictationState
import com.openless.dock.model.DockConfig
import com.openless.dock.model.DockGeometry
import com.openless.dock.model.PolishApplyGuard
import com.openless.dock.model.RuntimePolishPolicy
import com.openless.dock.model.SoftKeyboardPolicy
import com.openless.dock.platform.OfficialHoldRecoveryGuard
import com.openless.dock.platform.PendingLogicalCursor
import com.openless.dock.platform.VerifiedUndoStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityAndConcurrencyRegressionTest {

    @Test
    fun bridgeSenderAuthDefeatsPermissionSquattingAndSpoofedPackages() {
        val myUid = 10192
        val attackerUid = 10255

        // Commands allowed ONLY in debug from self/shell/root — unknown UID (-1) is ALWAYS rejected
        assertFalse(BridgeSenderAuth.isAuthorizedCommandSender(isDebugBuild = false, sentFromUid = myUid, myUid = myUid))
        assertFalse(BridgeSenderAuth.isAuthorizedCommandSender(isDebugBuild = true, sentFromUid = attackerUid, myUid = myUid))
        assertFalse(BridgeSenderAuth.isAuthorizedCommandSender(isDebugBuild = true, sentFromUid = -1, myUid = myUid))
        assertTrue(BridgeSenderAuth.isAuthorizedCommandSender(isDebugBuild = true, sentFromUid = Process.SHELL_UID, myUid = myUid))

        // State updates reject attacker UID even if package name is missing or signature mismatched
        assertFalse(
            BridgeSenderAuth.isAuthorizedStateSender(
                isDebugBuild = false,
                sentFromUid = attackerUid,
                sentFromPackage = "com.evil.squatter",
                myUid = myUid,
                companionSignatureMatched = true,
            ),
        )
        assertFalse(
            BridgeSenderAuth.isAuthorizedStateSender(
                isDebugBuild = false,
                sentFromUid = attackerUid,
                sentFromPackage = OpenLessAndroidBridge.OPENLESS_PACKAGE,
                myUid = myUid,
                companionSignatureMatched = false,
            ),
        )
        assertTrue(
            BridgeSenderAuth.isAuthorizedStateSender(
                isDebugBuild = false,
                sentFromUid = attackerUid,
                sentFromPackage = OpenLessAndroidBridge.OPENLESS_PACKAGE,
                myUid = myUid,
                companionSignatureMatched = true,
            ),
        )
    }

    @Test
    fun staleBroadcastAndLongMaxPoisoningCannotSuppressHoldStopOrRegressSession() {
        val tracker = DictationSessionTracker()
        val s1 = tracker.beginHold()
        assertNotNull(s1)
        assertEquals(DictationState.Recording, tracker.state)

        // Spoofed/forged Long.MAX_VALUE sessionId is rejected cleanly
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = Long.MAX_VALUE))
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 0L))
        assertFalse(tracker.applyExternalState("processing", incomingSessionId = 0L))
        assertEquals(DictationState.Recording, tracker.state)

        // Releasing hold must emit STOP and move to Processing
        val stoppedId = tracker.endHold()
        assertEquals(s1, stoppedId)
        assertEquals(DictationState.Processing, tracker.state)

        // Delayed same-session "recording" echo after endHold must NEVER reverse Processing -> Recording
        assertFalse(tracker.applyExternalState("recording", incomingSessionId = s1!!))
        assertFalse(tracker.applyExternalState("recording", incomingSessionId = 0L))
        assertEquals(DictationState.Processing, tracker.state)

        // Final "idle" for same session is accepted
        assertTrue(tracker.applyExternalState("idle", incomingSessionId = s1))
        assertEquals(DictationState.Idle, tracker.state)

        // Delayed unversioned "recording" echo after Idle must NOT reopen completed session
        assertFalse(tracker.applyExternalState("recording", incomingSessionId = 0L))
        assertEquals(DictationState.Idle, tracker.state)
        assertNull(tracker.endHold())

        // Exact-session malformed/null state during an active hold MUST be rejected (cannot suppress STOP)
        val s2 = tracker.beginHold()
        assertNotNull(s2)
        assertFalse(tracker.applyExternalState(null, incomingSessionId = s2!!))
        assertFalse(tracker.applyExternalState("bogus_state", incomingSessionId = s2))
        assertEquals(DictationState.Recording, tracker.state)

        // Exact-session terminal Idle during an active hold must NOT be reversed back to Processing by endHold
        assertTrue(tracker.applyExternalState("idle", incomingSessionId = s2))
        assertEquals(DictationState.Idle, tracker.state)
        assertNull(tracker.endHold())
        assertEquals(DictationState.Idle, tracker.state)

        // Companion-initiated dictation on a fresh install (local seq == 0) is reflected cleanly
        val fresh = DictationSessionTracker()
        assertTrue(fresh.applyExternalState("recording", incomingSessionId = 42L))
        assertEquals(DictationState.Recording, fresh.state)
        assertTrue(fresh.applyExternalState("processing", incomingSessionId = 42L))
        assertFalse(fresh.applyExternalState("recording", incomingSessionId = 42L))
        assertTrue(fresh.applyExternalState("idle", incomingSessionId = 42L))
        assertEquals(DictationState.Idle, fresh.state)
        // Replaying the same completed external session after a local session is rejected
        fresh.toggle()
        fresh.cancel()
        assertFalse(fresh.applyExternalState("recording", incomingSessionId = 42L))
        assertEquals(DictationState.Idle, fresh.state)
    }

    @Test
    fun verifiedUndoStackNeverClobbersInterveningNativeUserEdits() {
        val stack = VerifiedUndoStack()
        stack.pushCommittedEdit(beforeText = "Hello World", beforeCursor = 11, afterText = "Hello Worl")

        // If user typed natively ("Hello Worl!"), Undo MUST abort instead of overwriting user typing
        assertNull(stack.popIfMatchesCurrent("Hello Worl!"))

        // Clean committed edit with unchanged post-edit text restores accurately
        stack.pushCommittedEdit(beforeText = "OpenLessAB", beforeCursor = 10, afterText = "OpenLessA")
        assertEquals("OpenLessAB" to 10, stack.popIfMatchesCurrent("OpenLessA"))
    }

    @Test
    fun pendingLogicalCursorPreservesMidTextPositionAcrossRapidEdits() {
        val pending = PendingLogicalCursor(
            editorIdentity = "win1|pkg|EditText||0,0,500,200",
            expectedText = "Helo World",
            logicalCursor = 3,
            expiresAtMs = 1000L,
        )
        // Follow-up edit within 60ms sees logical cursor 3 even though EditText reported end (10)
        assertEquals(
            3 to 3,
            pending.resolveSelection(
                editorIdentity = "win1|pkg|EditText||0,0,500,200",
                currentText = "Helo World",
                reportedStart = 10,
                reportedEnd = 10,
                nowMs = 800L,
            ),
        )
        // Expired or different field falls back to reported selection
        assertEquals(
            10 to 10,
            pending.resolveSelection(
                editorIdentity = "win2|other|EditText||0,0,500,200",
                currentText = "Helo World",
                reportedStart = 10,
                reportedEnd = 10,
                nowMs = 800L,
            ),
        )
    }

    @Test
    fun deepSeekClientRejectsNonHttpsOrUntrustedHostAndTruncatedFinishReason() {
        try {
            DeepSeekPolishClient.validateEndpoint("http://api.deepseek.com/chat/completions")
            fail("Expected HTTP endpoint rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            DeepSeekPolishClient.validateEndpoint("https://evil.example.com/chat/completions")
            fail("Expected untrusted host rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertEquals(
            "api.deepseek.com",
            DeepSeekPolishClient.validateEndpoint("https://api.deepseek.com/chat/completions").host,
        )

        val truncated = """
            {
              "choices": [
                {
                  "index": 0,
                  "finish_reason": "length",
                  "message": { "role": "assistant", "content": "Truncated half senten" }
                }
              ]
            }
        """.trimIndent()
        try {
            DeepSeekPolishClient.parsePolishedResponse(truncated)
            fail("Expected finish_reason=length rejection")
        } catch (_: IllegalStateException) {
            // expected
        }

        val missingFinishReason = """
            {
              "choices": [
                {
                  "index": 0,
                  "message": { "role": "assistant", "content": "Partial without finish reason" }
                }
              ]
            }
        """.trimIndent()
        try {
            DeepSeekPolishClient.parsePolishedResponse(missingFinishReason)
            fail("Expected missing finish_reason rejection")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun asyncPolishGuardAndRuntimePolishPolicyEnforceBoundaries() {
        assertTrue(
            PolishApplyGuard.canApply(
                snapshotEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                liveEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                snapshotText = "um hello",
                liveText = "um hello",
                snapshotRevision = 5L,
                liveRevision = 5L,
            ),
        )
        assertFalse(
            PolishApplyGuard.canApply(
                snapshotEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                liveEditorId = "win2|com.other.chat|EditText||84,758,996,1157",
                snapshotText = "um hello",
                liveText = "um hello",
                snapshotRevision = 5L,
                liveRevision = 5L,
            ),
        )
        assertFalse(
            RuntimePolishPolicy.isAllowed(
                isDebugBuild = false,
                targetPackage = "com.openless.dock",
                ownPackage = "com.openless.dock",
                hasExplicitSelection = true,
            ),
        )
        assertFalse(
            RuntimePolishPolicy.isAllowed(
                isDebugBuild = true,
                targetPackage = "com.private.mail",
                ownPackage = "com.openless.dock",
                hasExplicitSelection = false,
            ),
        )
    }

    @Test
    fun atomicConfigWriteReplacesCleanlyAndPreservesExistingOnFailure() {
        val dir = Files.createTempDirectory("openless-dock-cfg-test").toFile()
        try {
            val target = File(dir, "config.json")
            assertTrue(ConfigStore.writeAtomicFile(target, """{"schemaVersion":4,"opacity":90}"""))
            assertTrue(ConfigStore.writeAtomicFile(target, """{"schemaVersion":4,"opacity":75}"""))
            assertEquals("""{"schemaVersion":4,"opacity":75}""", target.readText(Charsets.UTF_8))

            val invalidTarget = File(target, "impossible.json")
            assertFalse(ConfigStore.writeAtomicFile(invalidTarget, """{"opacity":50}"""))
            assertEquals("""{"schemaVersion":4,"opacity":75}""", target.readText(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun officialInteropParserRecognizesOpenLessImeAndNotificationStates() {
        assertEquals(DictationState.Idle, OfficialInteropStateParser.parseImeVoiceContentDescription("Start dictation"))
        assertEquals(DictationState.Idle, OfficialInteropStateParser.parseImeVoiceContentDescription("开始听写"))
        assertEquals(DictationState.Recording, OfficialInteropStateParser.parseImeVoiceContentDescription("Finish dictation"))
        assertEquals(DictationState.Recording, OfficialInteropStateParser.parseImeVoiceContentDescription("结束听写"))
        assertEquals(DictationState.Processing, OfficialInteropStateParser.parseImeVoiceContentDescription("Processing dictation"))
        assertEquals(DictationState.Processing, OfficialInteropStateParser.parseImeVoiceContentDescription("正在处理听写"))
        assertNull(OfficialInteropStateParser.parseImeVoiceContentDescription("Unrelated button"))

        assertTrue(OfficialInteropStateParser.isImeCancelButtonDescription("Cancel dictation"))
        assertTrue(OfficialInteropStateParser.isImeCancelButtonDescription("取消听写"))
        assertFalse(OfficialInteropStateParser.isImeCancelButtonDescription("Start dictation"))

        assertEquals(DictationState.Recording, OfficialInteropStateParser.parseNotificationOrToastText("OpenLess 录音中"))
        assertEquals(DictationState.Processing, OfficialInteropStateParser.parseNotificationOrToastText("正在转写"))
        assertEquals(DictationState.Idle, OfficialInteropStateParser.parseNotificationOrToastText("请先授予麦克风权限"))
        assertEquals(DictationState.Idle, OfficialInteropStateParser.parseNotificationOrToastText("语音转写失败"))
        assertEquals(DictationState.Idle, OfficialInteropStateParser.parseNotificationOrToastText("Volcengine credentials is not configured"))
        assertNull(OfficialInteropStateParser.parseNotificationOrToastText("Hello world"))
    }

    @Test
    fun horizontalDockAndNarrowScreenClampStayWithinScreenBounds() {
        val wideHorizontal = DockConfig(orientation = "horizontal", sizePreset = "large", edgeSnap = true, anchorEdge = "left")
        val (xNarrow, yNarrow) = DockGeometry.computeAnchoredPosition(
            config = wideHorizontal,
            dockWidth = 960,
            dockHeight = 152,
            screenWidth = 970,
            screenHeight = 2000,
            topInset = 80,
            bottomInset = 120,
            edgeMarginPx = 24,
        )
        // Left edge margin must clamp to maxX (10) instead of pushing dock off-screen
        assertEquals(10, xNarrow)
        assertTrue(yNarrow in 80..(2000 - 120 - 152))

        val (xRight, _) = DockGeometry.computeAnchoredPosition(
            config = wideHorizontal.copy(anchorEdge = "right"),
            dockWidth = 850,
            dockHeight = 152,
            screenWidth = 1080,
            screenHeight = 2400,
            topInset = 80,
            bottomInset = 120,
            edgeMarginPx = 21,
        )
        assertEquals(1080 - 850 - 21, xRight)
    }

    @Test
    fun softKeyboardSuppressionOnlyActivatesWhenDockIsExpandedPermittedAndRunning() {
        val activeOptIn = DockConfig(
            enabled = true,
            collapsed = false,
            suppressSoftKeyboard = true,
        )
        assertTrue(
            SoftKeyboardPolicy.shouldSuppressSoftKeyboard(
                config = activeOptIn,
                overlayServiceActive = true,
                overlayPermissionGranted = true,
            ),
        )
        // Must NEVER suppress by default or when collapsed, disabled, lacking buttons, stopped, or unpermitted
        assertFalse(SoftKeyboardPolicy.shouldSuppressSoftKeyboard(activeOptIn.copy(suppressSoftKeyboard = false), true, true))
        assertFalse(SoftKeyboardPolicy.shouldSuppressSoftKeyboard(activeOptIn.copy(collapsed = true), true, true))
        assertFalse(SoftKeyboardPolicy.shouldSuppressSoftKeyboard(activeOptIn.copy(enabled = false), true, true))
        assertFalse(
            SoftKeyboardPolicy.shouldSuppressSoftKeyboard(
                activeOptIn.copy(
                    showVoice = false,
                    showBackspace = false,
                    showEnter = false,
                    showUndo = false,
                    showEdit = false,
                ),
                true,
                true,
            ),
        )
        assertFalse(SoftKeyboardPolicy.shouldSuppressSoftKeyboard(activeOptIn, overlayServiceActive = false, overlayPermissionGranted = true))
        assertFalse(SoftKeyboardPolicy.shouldSuppressSoftKeyboard(activeOptIn, overlayServiceActive = true, overlayPermissionGranted = false))
    }

    @Test
    fun externalSessionIdsNeverCollideWithSubsequentLocalHoldOrToggleSessions() {
        val tracker = DictationSessionTracker()
        // Companion starts & finishes external session 1 before any local session
        assertTrue(tracker.applyExternalState("recording", incomingSessionId = 1L))
        assertTrue(tracker.applyExternalState("idle", incomingSessionId = 1L))

        // First local hold must allocate an ID strictly greater than external watermark (1)
        val localHoldId = tracker.beginHold()
        assertNotNull(localHoldId)
        assertTrue("Local hold ID ($localHoldId) must not collide with external session 1", localHoldId!! > 1L)

        // Replaying old external Idle(1) must be rejected so endHold still dispatches STOP
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 1L))
        assertEquals(DictationState.Recording, tracker.state)
        assertEquals(localHoldId, tracker.endHold())
        assertEquals(DictationState.Processing, tracker.state)

        // Stale unversioned Processing(0) or Idle(0) must NEVER terminate a locally-versioned Recording
        tracker.applyExternalState("idle", incomingSessionId = localHoldId)
        val (toggleBId, toggleState) = tracker.toggle()
        assertEquals(DictationState.Recording, toggleState)
        assertFalse(tracker.applyExternalState("processing", incomingSessionId = 0L))
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 0L))
        assertEquals(DictationState.Recording, tracker.state)
        assertTrue(tracker.applyExternalState("recording", incomingSessionId = toggleBId))
        assertTrue(tracker.applyExternalState("processing", incomingSessionId = toggleBId))
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 0L))
        assertTrue(tracker.applyExternalState("idle", incomingSessionId = toggleBId))
        assertEquals(DictationState.Idle, tracker.state)

        // Peeking activeHoldSessionIdOrNull & companion-ownership flag does not drop ownership before STOP succeeds
        val holdC = tracker.beginHold(companionOwned = true)
        assertNotNull(holdC)
        assertEquals(holdC, tracker.activeHoldSessionIdOrNull())
        assertTrue(tracker.isActiveHoldCompanionOwned())
        assertTrue(tracker.hasActiveHold())
        assertEquals(holdC, tracker.endHold())
        assertNull(tracker.activeHoldSessionIdOrNull())
        assertFalse(tracker.isActiveHoldCompanionOwned())
        assertFalse(tracker.hasActiveHold())
    }

    @Test
    fun deepSeekResponseReaderEnforcesStrictByteCap() {
        val small = """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""
        assertEquals(
            small,
            DeepSeekPolishClient.readBoundedUtf8(small.byteInputStream(Charsets.UTF_8), maxResponseBytes = 1024),
        )
        val oversized = ByteArray(2048) { 'a'.code.toByte() }
        try {
            DeepSeekPolishClient.readBoundedUtf8(oversized.inputStream(), maxResponseBytes = 1024)
            fail("Expected oversized polish response rejection")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun pendingTerminationTrackerPreservesOwnershipAcrossRetriesAndTeardown() {
        val recovery = PendingTerminationTracker(maxAutoRetries = 3)
        assertFalse(recovery.hasPending())

        // Failed STOP arms STOP_HOLD bound to session 7 and schedules exponential backoff retries
        recovery.arm(PendingCompanionAction.STOP_HOLD, targetSessionId = 7L)
        assertTrue(recovery.hasPending())
        assertEquals(PendingCompanionAction.STOP_HOLD, recovery.pendingAction)
        assertEquals(7L, recovery.targetSessionId)
        assertEquals(300L, recovery.nextRetryDelayMs())
        assertEquals(600L, recovery.nextRetryDelayMs())
        assertEquals(1200L, recovery.nextRetryDelayMs())
        // Budget exhaustion pauses periodic timer WITHOUT discarding pending ownership
        assertNull(recovery.nextRetryDelayMs())
        assertTrue(recovery.hasPending())
        assertEquals(PendingCompanionAction.STOP_HOLD, recovery.pendingAction)

        // External Processing for exact session 7 satisfies STOP_HOLD cleanly
        assertTrue(recovery.clearIfExternalStateSatisfies(DictationState.Processing, incomingSessionId = 7L))
        assertFalse(recovery.hasPending())

        // CANCEL supersedes STOP for same session and is NEVER downgraded by STOP or satisfied by Processing alone
        recovery.arm(PendingCompanionAction.STOP_HOLD, targetSessionId = 9L)
        recovery.arm(PendingCompanionAction.CANCEL_SESSION, targetSessionId = 9L)
        assertEquals(PendingCompanionAction.CANCEL_SESSION, recovery.pendingAction)
        assertEquals(9L, recovery.targetSessionId)
        recovery.arm(PendingCompanionAction.STOP_HOLD, targetSessionId = 9L)
        assertEquals(PendingCompanionAction.CANCEL_SESSION, recovery.pendingAction)
        assertFalse(recovery.clearIfExternalStateSatisfies(DictationState.Processing, incomingSessionId = 9L))
        assertTrue(recovery.hasPending())
        assertTrue(recovery.clearIfExternalStateSatisfies(DictationState.Idle, incomingSessionId = 9L))
        assertFalse(recovery.hasPending())

        // A newer externally-initiated recording (session 12) supersedes a pending cancel for session 9
        // so stale deferred recovery can NEVER terminate the replacement companion session
        recovery.arm(PendingCompanionAction.CANCEL_SESSION, targetSessionId = 9L)
        assertTrue(recovery.clearIfSupersededBySession(incomingSessionId = 12L, isExternalOwner = true))
        assertFalse(recovery.hasPending())
        assertEquals(0L, recovery.targetSessionId)
    }

    @Test
    fun externalVersionedSessionRejectsUnversionedTerminationAndTargetsExactIdOnStop() {
        val tracker = DictationSessionTracker()
        assertTrue(tracker.applyExternalState("recording", incomingSessionId = 42L))
        assertEquals(42L, tracker.currentActiveSessionId())
        assertEquals(DictationState.Recording, tracker.state)

        // Delayed unversioned (session 0) Processing/Idle must NOT terminate active external session 42
        assertFalse(tracker.applyExternalState("processing", incomingSessionId = 0L))
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 0L))
        assertEquals(DictationState.Recording, tracker.state)

        // Stopping must match exact external session 42 and reject stale/zero IDs
        assertFalse(tracker.markCompanionToggleStopped(0L))
        assertFalse(tracker.markCompanionToggleStopped(1L))
        assertEquals(DictationState.Recording, tracker.state)
        assertTrue(tracker.markCompanionToggleStopped(42L))
        assertEquals(DictationState.Processing, tracker.state)

        // Exact external Idle(42) completes cleanly
        assertTrue(tracker.applyExternalState("idle", incomingSessionId = 42L))
        assertEquals(DictationState.Idle, tracker.state)
    }

    @Test
    fun unacknowledgedStartRollsBackUnlessExternallyConfirmed() {
        val tracker = DictationSessionTracker()
        val s1 = tracker.beginHold(companionOwned = true)!!
        assertEquals(DictationState.Recording, tracker.state)
        assertTrue(tracker.hasActiveHold())

        // Dropped START broadcast (no Activity.RESULT_OK ACK, no external state echo) rolls back cleanly
        assertTrue(tracker.rollbackUnacknowledgedStart(s1))
        assertEquals(DictationState.Idle, tracker.state)
        assertFalse(tracker.hasActiveHold())
        assertFalse(tracker.hasCompanionOwnedSession())

        // Once companion externally confirms session s2, a late NACK must NOT roll it back
        val s2 = tracker.beginHold(companionOwned = true)!!
        assertTrue(tracker.applyExternalState("recording", incomingSessionId = s2))
        assertTrue(tracker.hasExternalConfirmationFor(s2))
        assertFalse(tracker.rollbackUnacknowledgedStart(s2))
        assertEquals(DictationState.Recording, tracker.state)
        assertTrue(tracker.hasActiveHold())
    }

    @Test
    fun officialHoldRecoveryGuardNeverCancelsRecreatedOrExpiredImeWindow() {
        val guard = OfficialHoldRecoveryGuard(boundImeWindowId = 104, expiresAtUptimeMs = 15_000L)
        // Same IME window within grace TTL is authorized
        assertTrue(guard.canAutoActOnWindow(candidateWindowId = 104, nowUptimeMs = 12_500L))
        assertFalse(guard.isExpired(12_500L))

        // Different recreated IME window (new recording) is STRICTLY rejected
        assertFalse(guard.canAutoActOnWindow(candidateWindowId = 105, nowUptimeMs = 12_500L))

        // Expired TTL is STRICTLY rejected even for same windowId
        assertTrue(guard.isExpired(15_001L))
        assertFalse(guard.canAutoActOnWindow(candidateWindowId = 104, nowUptimeMs = 15_001L))
    }
}
