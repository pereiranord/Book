package com.pereiranord.book

import com.pereiranord.book.core.security.AttemptPolicy
import com.pereiranord.book.core.security.SessionPolicy
import com.pereiranord.book.core.update.GhAsset
import com.pereiranord.book.core.update.GhRelease
import com.pereiranord.book.core.update.UpdateLogic
import com.pereiranord.book.share.ShareGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPolicyTest {
    private val hour = 60 * 60_000L

    @Test fun biometricOnlyInsideTheHour() {
        assertTrue(SessionPolicy.biometricAllowed(1_000, 7, 1_000 + hour - 1, 7, hour))
        assertFalse(SessionPolicy.biometricAllowed(1_000, 7, 1_000 + hour, 7, hour))
    }

    @Test fun rebootAlwaysRequiresPassword() {
        assertFalse(SessionPolicy.biometricAllowed(1_000, 7, 2_000, 8, hour))
        assertFalse(SessionPolicy.biometricAllowed(1_000, -1, 2_000, -1, hour))
    }

    @Test fun neverEnteredPassword() {
        assertFalse(SessionPolicy.biometricAllowed(0, 7, 2_000, 7, hour))
    }

    @Test fun clockGoingBackwardsIsRejected() {
        assertFalse(SessionPolicy.biometricAllowed(5_000, 7, 1_000, 7, hour))
    }

    @Test fun deadlineIsOneHourAfterPassword() {
        assertEquals(1_000 + hour, SessionPolicy.deadline(1_000, hour))
    }

    @Test fun autoLockAfterBackground() {
        assertTrue(SessionPolicy.shouldLockAfterBackground(1_000, 1_000, 0))
        assertFalse(SessionPolicy.shouldLockAfterBackground(1_000, 20_000, 30_000))
        assertTrue(SessionPolicy.shouldLockAfterBackground(1_000, 31_000, 30_000))
        assertFalse(SessionPolicy.shouldLockAfterBackground(0, 31_000, 30_000))
    }
}

class AttemptPolicyTest {
    @Test fun escalatingDelays() {
        assertEquals(0, AttemptPolicy.lockoutMillisAfter(4))
        assertEquals(30_000, AttemptPolicy.lockoutMillisAfter(5))
        assertEquals(60_000, AttemptPolicy.lockoutMillisAfter(6))
        assertEquals(5 * 60_000, AttemptPolicy.lockoutMillisAfter(7))
        assertEquals(60 * 60_000, AttemptPolicy.lockoutMillisAfter(50))
    }

    @Test fun selfDestructThreshold() {
        assertFalse(AttemptPolicy.shouldSelfDestruct(9, true, 10))
        assertTrue(AttemptPolicy.shouldSelfDestruct(10, true, 10))
        assertFalse(AttemptPolicy.shouldSelfDestruct(100, false, 10))
        assertEquals(3, AttemptPolicy.remainingBeforeDestruct(7, true, 10))
        assertNull(AttemptPolicy.remainingBeforeDestruct(7, false, 10))
    }

    @Test fun lockoutCannotBeBypassedByChangingClockSameBoot() {
        // Mesmo boot: usa o relógio desde o boot, ignorando a hora do sistema.
        val r = AttemptPolicy.remainingLockout(untilElapsed = 100_000, untilWall = 5_000, lockBoot = 3, nowElapsed = 40_000, nowWall = 999_999_999, nowBoot = 3)
        assertEquals(60_000, r)
    }

    @Test fun lockoutSurvivesReboot() {
        val r = AttemptPolicy.remainingLockout(untilElapsed = 100_000, untilWall = 2_000_000, lockBoot = 3, nowElapsed = 10, nowWall = 1_970_000, nowBoot = 4)
        assertEquals(30_000, r)
    }
}

class ShareGateTest {
    @Test fun alwaysStartsLockedAndHidesContent() {
        val g = ShareGate()
        assertEquals(ShareGate.Stage.NEEDS_AUTH, g.stage)
        assertFalse(g.mayReadContent)
    }

    @Test fun cannotImportWithoutAuthentication() {
        val g = ShareGate()
        assertFalse(g.onImportStarted())
        assertEquals(ShareGate.Stage.NEEDS_AUTH, g.stage)
        assertFalse(g.mayReadContent)
    }

    @Test fun leavingBeforeAuthDiscards() {
        val g = ShareGate()
        g.onLeave()
        assertEquals(ShareGate.Stage.DISCARDED, g.stage)
        assertFalse(g.onAuthenticated())
        assertFalse(g.onImportStarted())
        assertFalse(g.mayReadContent)
    }

    @Test fun cancellingAfterAuthDiscards() {
        val g = ShareGate()
        assertTrue(g.onAuthenticated())
        assertTrue(g.mayReadContent)
        g.onCancel()
        assertFalse(g.mayReadContent)
        assertFalse(g.onImportStarted())
    }

    @Test fun normalFlow() {
        val g = ShareGate()
        assertTrue(g.onAuthenticated())
        assertFalse(g.onAuthenticated())
        assertTrue(g.onImportStarted())
        g.onLeave() // sair durante a importação não descarta o que já está sendo guardado
        assertEquals(ShareGate.Stage.IMPORTING, g.stage)
        g.onImportFinished()
        assertEquals(ShareGate.Stage.DONE, g.stage)
        assertFalse(g.mayReadContent)
    }
}

class UpdateLogicTest {
    @Test fun versionComparison() {
        assertTrue(UpdateLogic.isNewer("v0.3.0", "0.2.0"))
        assertTrue(UpdateLogic.isNewer("v1.0", "0.9.9"))
        assertTrue(UpdateLogic.isNewer("0.2.1", "0.2.0"))
        assertFalse(UpdateLogic.isNewer("v0.2.0", "0.2.0"))
        assertFalse(UpdateLogic.isNewer("v0.1.9", "0.2.0"))
        assertFalse(UpdateLogic.isNewer("lixo", "0.2.0"))
        assertFalse(UpdateLogic.isNewer("v0.3.0-debug", "0.3.0"))
    }

    @Test fun onlyGithubHosts() {
        assertTrue(UpdateLogic.isAllowedHost("github.com"))
        assertTrue(UpdateLogic.isAllowedHost("objects.githubusercontent.com"))
        assertFalse(UpdateLogic.isAllowedHost("github.com.evil.io"))
        assertFalse(UpdateLogic.isAllowedHost("evil.com"))
        assertFalse(UpdateLogic.isAllowedHost(null))
    }

    @Test fun checksumExtraction() {
        val h = "a".repeat(64)
        assertEquals(h, UpdateLogic.extractSha256("$h  Book-v0.3.0.apk"))
        assertEquals(h, UpdateLogic.extractSha256("Notas\nSHA-256: ${h.uppercase()}"))
        assertNull(UpdateLogic.extractSha256("sem hash"))
    }

    @Test fun picksApkAndChecksum() {
        val r = GhRelease("v0.3.0", assets = listOf(GhAsset("Book-v0.3.0.apk.sha256", "u1"), GhAsset("Book-v0.3.0.apk", "u2")))
        assertEquals("u2", UpdateLogic.pickApk(r)?.url)
        assertEquals("u1", UpdateLogic.pickChecksumAsset(r, UpdateLogic.pickApk(r)!!)?.url)
    }
}
