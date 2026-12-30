package com.openless.dock

import com.openless.dock.bridge.DictationSessionTracker
import com.openless.dock.data.ConfigStore
import com.openless.dock.model.DictationState
import com.openless.dock.model.PolishApplyGuard
import com.openless.dock.model.RuntimePolishPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityAndConcurrencyRegressionTest {

    @Test
    fun staleBroadcastCannotSuppressStopOnActiveHoldSession() {
        val tracker = DictationSessionTracker()
        val s1 = tracker.beginHold()
        assertNotNull(s1)
        assertEquals(DictationState.Recording, tracker.state)

        // Delayed unversioned or older "idle"/"processing" broadcast arrives mid-hold
        assertFalse(tracker.applyExternalState("idle", incomingSessionId = 0L))
        assertFalse(tracker.applyExternalState("processing", incomingSessionId = 0L))
        assertEquals(DictationState.Recording, tracker.state)
        assertTrue(tracker.hasActiveHold())

        // Releasing hold must still emit STOP for the active session
        val stoppedId = tracker.endHold()
        assertEquals(s1, stoppedId)
        assertEquals(DictationState.Processing, tracker.state)
        assertFalse(tracker.hasActiveHold())

        // A second release is a clean no-op
        assertNull(tracker.endHold())
    }

    @Test
    fun staleOlderSessionBroadcastIsRejectedAfterNewerSessionStarts() {
        val tracker = DictationSessionTracker()
        val (s1, _) = tracker.toggle() // Recording
        val (s2, _) = tracker.toggle() // Processing
        assertTrue(s2 > s1)

        assertFalse(tracker.applyExternalState("idle", incomingSessionId = s1))
        assertEquals(DictationState.Processing, tracker.state)

        assertTrue(tracker.applyExternalState("idle", incomingSessionId = s2))
        assertEquals(DictationState.Idle, tracker.state)
    }

    @Test
    fun asyncPolishGuardAbortsWhenFocusOrTextOrRevisionChangesInFlight() {
        // Unchanged target -> allowed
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

        // Focus switched to another app / Compose editor -> MUST abort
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

        // Intervening user edit -> MUST abort
        assertFalse(
            PolishApplyGuard.canApply(
                snapshotEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                liveEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                snapshotText = "um hello",
                liveText = "um hello world",
                snapshotRevision = 5L,
                liveRevision = 5L,
            ),
        )

        // Revision bumped by concurrent edit -> MUST abort
        assertFalse(
            PolishApplyGuard.canApply(
                snapshotEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                liveEditorId = "win1|com.openless.dock|EditText||84,758,996,1157",
                snapshotText = "um hello",
                liveText = "um hello",
                snapshotRevision = 5L,
                liveRevision = 6L,
            ),
        )
    }

    @Test
    fun runtimePolishPolicyBlocksReleaseAndUnselectedThirdPartyFields() {
        assertFalse(
            RuntimePolishPolicy.isAllowed(
                isDebugBuild = false,
                targetPackage = "com.openless.dock",
                ownPackage = "com.openless.dock",
                hasExplicitSelection = true,
            ),
        )
        assertTrue(
            RuntimePolishPolicy.isAllowed(
                isDebugBuild = true,
                targetPackage = "com.openless.dock",
                ownPackage = "com.openless.dock",
                hasExplicitSelection = false,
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
        assertTrue(
            RuntimePolishPolicy.isAllowed(
                isDebugBuild = true,
                targetPackage = "com.private.mail",
                ownPackage = "com.openless.dock",
                hasExplicitSelection = true,
            ),
        )
    }

    @Test
    fun atomicConfigWriteReplacesCleanlyAndPreservesExistingOnFailure() {
        val dir = Files.createTempDirectory("openless-dock-cfg-test").toFile()
        try {
            val target = File(dir, "config.json")
            assertTrue(ConfigStore.writeAtomicFile(target, """{"schemaVersion":4,"opacity":90}"""))
            assertEquals("""{"schemaVersion":4,"opacity":90}""", target.readText(Charsets.UTF_8))

            assertTrue(ConfigStore.writeAtomicFile(target, """{"schemaVersion":4,"opacity":75}"""))
            assertEquals("""{"schemaVersion":4,"opacity":75}""", target.readText(Charsets.UTF_8))

            // Attempting to write into a non-directory path fails cleanly without clobbering target
            val invalidTarget = File(target, "impossible.json")
            assertFalse(ConfigStore.writeAtomicFile(invalidTarget, """{"opacity":50}"""))
            assertEquals("""{"schemaVersion":4,"opacity":75}""", target.readText(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }
}
