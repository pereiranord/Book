package com.pereiranord.book

import com.pereiranord.book.core.crypto.KdfParams
import com.pereiranord.book.core.disguise.Disguise
import com.pereiranord.book.core.vault.CredentialStore
import com.pereiranord.book.core.vault.LockType
import com.pereiranord.book.core.vault.Secrets
import com.pereiranord.book.core.vault.SlotPayload
import com.pereiranord.book.disguise.CalcEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DecoySlotTest {
    private fun store(): CredentialStore {
        val dir = Files.createTempDirectory("book-decoy").toFile().apply { deleteOnExit() }
        return CredentialStore(File(dir, "k.json"), FakeDevice(), FastHasher(), KdfParams(1, 8, 1))
    }

    @Test fun decoyOpensItsOwnVaultAndRealStillOpens() {
        val s = store()
        val r = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val (slot, decoy) = s.writeDecoy(r.primarySlot, r.recoverySlot, null, null, Secrets.pin("111222"))
        assert(slot != r.primarySlot && slot != r.recoverySlot)
        val real = s.unlock(Secrets.pin("482915"))!!
        val fake = s.unlock(Secrets.pin("111222"))!!
        assertEquals(SlotPayload.ROLE_PRIMARY, real.role)
        assertEquals(SlotPayload.ROLE_DECOY, fake.role)
        assertNotEquals(real.vaultId, fake.vaultId)
        assertNotEquals(real.mk, fake.mk)
        assertEquals(decoy.vaultId, fake.vaultId)
        assertNull(s.unlock(Secrets.pin("000000")))
    }

    @Test fun slotCountNeverChanges() {
        val s = store()
        val r = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val before = s.read()!!.slots.size
        val (slot, _) = s.writeDecoy(r.primarySlot, r.recoverySlot, null, null, Secrets.pin("111222"))
        assertEquals(before, s.read()!!.slots.size)
        s.clearSlot(slot)
        assertEquals(before, s.read()!!.slots.size)
        assertNull(s.unlock(Secrets.pin("111222")))
        assertNotNull(s.unlock(Secrets.pin("482915")))
    }

    @Test fun changingDecoyPasswordKeepsSameVault() {
        val s = store()
        val r = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val (slot, first) = s.writeDecoy(r.primarySlot, r.recoverySlot, null, null, Secrets.pin("111222"))
        val (slot2, second) = s.writeDecoy(r.primarySlot, r.recoverySlot, slot, first, Secrets.pin("333444"))
        assertEquals(slot, slot2)
        assertEquals(first.mk, second.mk)
        assertNull(s.unlock(Secrets.pin("111222")))
        assertEquals(first.vaultId, s.unlock(Secrets.pin("333444"))!!.vaultId)
    }

    @Test fun recoveryStillWorksWithDecoy() {
        val s = store()
        val r = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        s.writeDecoy(r.primarySlot, r.recoverySlot, null, null, Secrets.pin("111222"))
        assertEquals(SlotPayload.ROLE_RECOVERY, s.unlock(Secrets.recovery(r.recoveryCode))!!.role)
    }
}

class CalculatorTest {
    @Test fun basics() {
        assertEquals("5", CalcEngine.evaluate("2+3"))
        assertEquals("14", CalcEngine.evaluate("2+3×4"))
        assertEquals("2,5", CalcEngine.evaluate("5÷2"))
        assertEquals("-1", CalcEngine.evaluate("2−3"))
        assertEquals("0,5", CalcEngine.evaluate("50%"))
        assertEquals("3,3", CalcEngine.evaluate("1,1×3"))
        assertEquals("123456", CalcEngine.evaluate("123456"))
    }

    @Test fun invalidReturnsNull() {
        assertNull(CalcEngine.evaluate("5÷0"))
        assertNull(CalcEngine.evaluate("+"))
        assertNull(CalcEngine.evaluate(""))
    }

    @Test fun codeRules() {
        assertNotNull(Disguise.codeProblem("12"))
        assertNotNull(Disguise.codeProblem("12a4"))
        assertNull(Disguise.codeProblem("2580"))
    }
}
