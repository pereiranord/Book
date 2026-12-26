package com.pereiranord.book

import com.pereiranord.book.core.security.A11yGuard
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Resume
import com.pereiranord.book.core.vault.DeletePlan
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.ui.vault.DragSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DragSelectionTest {
    private val order = (0 until 10).map { "i$it" }
    private val idx = order.withIndex().associate { it.value to it.index }

    @Test fun dragAddsRangeOnTopOfWhatWasSelected() {
        val base = setOf("i8")
        val r = DragSelection.apply(base, order, idx, "i2", "i5", deselect = false)
        assertEquals(setOf("i2", "i3", "i4", "i5", "i8"), r)
    }

    @Test fun draggingBackRestoresItemsThatLeftTheRange() {
        // i4 estava marcado antes: ao encolher o intervalo, ele continua marcado.
        val base = setOf("i4")
        val far = DragSelection.apply(base, order, idx, "i1", "i6", deselect = false)
        assertEquals(setOf("i1", "i2", "i3", "i4", "i5", "i6"), far)
        val back = DragSelection.apply(base, order, idx, "i1", "i2", deselect = false)
        assertEquals(setOf("i1", "i2", "i4"), back)
    }

    @Test fun dragUpwardsWorks() {
        val r = DragSelection.apply(emptySet(), order, idx, "i7", "i5", deselect = false)
        assertEquals(setOf("i5", "i6", "i7"), r)
    }

    @Test fun startingOnSelectedItemDeselects() {
        val base = order.toSet()
        val r = DragSelection.apply(base, order, idx, "i3", "i6", deselect = true)
        assertEquals(order.toSet() - setOf("i3", "i4", "i5", "i6"), r)
    }
}

class DeletePlanTest {
    private fun item(id: String, fav: Boolean) = VaultItem(id, "$id.jpg", "image/jpeg", ItemKind.PHOTO, 10, 1L, favorite = fav)

    @Test fun favoritesStayUnlessBoxIsChecked() {
        val sel = listOf(item("a", false), item("b", true), item("c", false), item("d", true))
        assertEquals(2, DeletePlan.favorites(sel))
        assertEquals(setOf("a", "c"), DeletePlan.ids(sel, includeFavorites = false))
        assertEquals(setOf("a", "b", "c", "d"), DeletePlan.ids(sel, includeFavorites = true))
    }

    @Test fun onlyFavoritesSelectedDeletesNothingWithoutTheBox() {
        val sel = listOf(item("b", true))
        assertTrue(DeletePlan.ids(sel, includeFavorites = false).isEmpty())
    }
}

class ResumeTest {
    @After fun tearDown() = Resume.clear()

    private val stack = listOf("home", "items/kind-VIDEO", "viewer/kind-VIDEO/v1")

    @Test fun backgroundLockThenSameVaultWithinWindowRestores() {
        Resume.trackViewer("v2") // passou para o lado no visualizador
        Resume.trackMedia(Resume.Media("v2", 61_000, playing = false))
        Resume.trackScroll("items/kind-VIDEO", 40, 12)
        Resume.capture("real", stack, LockReason.BACKGROUND, 5 * 60_000L, now = 1_000)
        val routes = Resume.onOpen("real", now = 1_000 + 4 * 60_000L)
        assertEquals(listOf("home", "items/kind-VIDEO", "viewer/kind-VIDEO/v2"), routes)
        assertEquals(Resume.Media("v2", 61_000, playing = false), Resume.takeMedia("v2"))
        assertNull("só uma vez", Resume.takeMedia("v2"))
        assertEquals(40 to 12, Resume.takeScroll("items/kind-VIDEO"))
    }

    @Test fun afterWindowNothingIsRestored() {
        Resume.capture("real", stack, LockReason.SESSION_EXPIRED, 5 * 60_000L, now = 0)
        assertNull(Resume.onOpen("real", now = 5 * 60_000L + 1))
    }

    @Test fun otherVaultNeverSeesItAndItIsDiscarded() {
        Resume.trackMedia(Resume.Media("v1", 5_000, playing = true))
        Resume.capture("real", stack, LockReason.BACKGROUND, 5 * 60_000L, now = 0)
        assertNull(Resume.onOpen("decoy", now = 10))
        assertNull(Resume.takeMedia("v1"))
        // Descartada: abrir o verdadeiro depois também não volta.
        assertNull(Resume.onOpen("real", now = 20))
    }

    @Test fun manualLockAndWipeStartFresh() {
        Resume.capture("real", stack, LockReason.MANUAL, 5 * 60_000L, now = 0)
        assertNull(Resume.onOpen("real", now = 10))
        Resume.capture("real", stack, LockReason.WIPED, 5 * 60_000L, now = 0)
        assertNull(Resume.onOpen("real", now = 10))
    }

    @Test fun disabledSettingKeepsNothing() {
        Resume.capture("real", stack, LockReason.BACKGROUND, 0, now = 0)
        assertFalse(Resume.hasPending())
    }

    @Test fun sensitiveScreensAreNeverReopened() {
        val r = Resume.plan(listOf("home", "settings", "new-recovery", "x"), null)
        assertEquals(listOf("home", "settings"), r)
        assertEquals(listOf("home"), Resume.plan(listOf("home", "camera"), null))
        assertEquals(listOf("home"), Resume.plan(listOf("home", "change-credential"), null))
    }

    @Test fun playerClosingRightAfterLockUpdatesExactPosition() {
        Resume.trackMedia(Resume.Media("v1", 30_000, playing = true))
        Resume.capture("real", stack, LockReason.SESSION_EXPIRED, 5 * 60_000L, now = 0)
        // o player fecha depois da anotação, com a posição exata
        Resume.trackMedia(Resume.Media("v1", 30_700, playing = true))
        Resume.onOpen("real", now = 1)
        assertEquals(Resume.Media("v1", 30_700, playing = true), Resume.takeMedia("v1"))
    }

    @Test fun mediaOfAnotherItemIsIgnored() {
        Resume.trackMedia(Resume.Media("old", 9_000, playing = true))
        Resume.capture("real", stack, LockReason.BACKGROUND, 5 * 60_000L, now = 0)
        Resume.onOpen("real", now = 1)
        assertNull(Resume.takeMedia("v1"))
        assertNull(Resume.takeMedia("old"))
    }

    @Test fun onlyHomeOpenMeansNothingToRestore() {
        Resume.capture("real", listOf("home"), LockReason.BACKGROUND, 5 * 60_000L, now = 0)
        assertFalse(Resume.hasPending())
    }

    @Test fun expireTimerDropsTheSnapshot() {
        Resume.capture("real", stack, LockReason.BACKGROUND, 60_000L, now = 0)
        assertTrue(Resume.hasPending())
        Resume.expire(now = 60_000L)
        assertFalse(Resume.hasPending())
    }
}

class A11yGuardTest {
    @Test fun unknownAppOnOldAndroidCanReadBook() {
        // Android 13 ou anterior: qualquer app de fora com acessibilidade lê a tela.
        assertTrue(A11yGuard.canReadBook(systemApp = false, declaresTool = false, sdk = 30))
        assertTrue(A11yGuard.canReadBook(systemApp = false, declaresTool = true, sdk = 33))
    }

    @Test fun systemScreenReadersAreTrusted() {
        assertFalse(A11yGuard.canReadBook(systemApp = true, declaresTool = true, sdk = 30))
        assertFalse(A11yGuard.canReadBook(systemApp = true, declaresTool = false, sdk = 35))
    }

    @Test fun android14HidesBookFromNonTools() {
        // No 14+, o Book é "sensível": só quem se declara ferramenta enxerga.
        assertFalse(A11yGuard.canReadBook(systemApp = false, declaresTool = false, sdk = 34))
        assertTrue(A11yGuard.canReadBook(systemApp = false, declaresTool = true, sdk = 34))
    }

    @Test fun warningNames() {
        assertEquals("“A”", A11yGuard.names(listOf(A11yGuard.Watcher("a", "A"))))
        assertEquals("“A”, “B” e “C”", A11yGuard.names(listOf(A11yGuard.Watcher("a", "A"), A11yGuard.Watcher("b", "B"), A11yGuard.Watcher("c", "C"))))
    }
}
