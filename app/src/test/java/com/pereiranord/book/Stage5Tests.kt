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

class BackupRoundTripTest {
    private fun newVault(): com.pereiranord.book.core.vault.Vault {
        val dir = Files.createTempDirectory("book-bk").toFile().apply { deleteOnExit() }
        return com.pereiranord.book.core.vault.Vault(com.pereiranord.book.core.crypto.Rand.hex(8), dir, com.pereiranord.book.core.crypto.Rand.bytes(32)).also { it.load() }
    }

    private fun withItem(v: com.pereiranord.book.core.vault.Vault, content: ByteArray): String = kotlinx.coroutines.runBlocking {
        val id = com.pereiranord.book.core.crypto.Rand.hex(16)
        v.openBlobWriter(id).use { it.write(content) }
        v.commitBlob(id)
        v.writeThumb(id, byteArrayOf(1, 2, 3))
        v.update { it.copy(items = it.items + com.pereiranord.book.core.vault.VaultItem(id, "foto.jpg", "image/jpeg", com.pereiranord.book.core.vault.ItemKind.PHOTO, content.size.toLong(), 1L, hasThumb = true)) }
        v.notes.update { it.copy(notes = it.notes + com.pereiranord.book.core.vault.Note("n1", "Título", "corpo", 0, false, 1, 1)) }
        id
    }

    private fun setup() {
        com.pereiranord.book.core.backup.Backup.hasher = FastHasher()
        com.pereiranord.book.core.backup.Backup.kdfParams = KdfParams(1, 8, 1)
    }

    @Test fun exportThenRestoreIntoAnotherVault() {
        setup()
        val src = newVault()
        val content = ByteArray(700_000) { (it % 251).toByte() }
        withItem(src, content)
        val out = java.io.ByteArrayOutputStream()
        com.pereiranord.book.core.backup.Backup.encode(out, src, "senha-do-backup".toCharArray(), mapOf("gridColumns" to "4"))
        val bytes = out.toByteArray()
        // Nada do conteúdo aparece em claro no arquivo.
        assert(String(bytes, Charsets.ISO_8859_1).indexOf("manifest.json") < 0)

        val dst = newVault()
        val (n, settings) = com.pereiranord.book.core.backup.Backup.decode(java.io.ByteArrayInputStream(bytes), bytes.size.toLong(), dst, "senha-do-backup".toCharArray())
        assertEquals(1, n)
        assertEquals("4", settings["gridColumns"])
        val item = dst.index.value.items.single()
        assertEquals(content.toList(), dst.openBlobStream(item.id).readBytes().toList())
        assertEquals(listOf<Byte>(1, 2, 3), dst.readThumb(item.id)!!.toList())
        assertEquals("Título", dst.notes.value.value.notes.single().title)
    }

    @Test fun wrongPasswordOrTamperingChangesNothing() {
        setup()
        val src = newVault()
        withItem(src, ByteArray(300_000) { 7 })
        val out = java.io.ByteArrayOutputStream()
        com.pereiranord.book.core.backup.Backup.encode(out, src, "certa123".toCharArray(), emptyMap())
        val bytes = out.toByteArray()

        val dst = newVault()
        val wrong = runCatching { com.pereiranord.book.core.backup.Backup.decode(java.io.ByteArrayInputStream(bytes), bytes.size.toLong(), dst, "errada123".toCharArray()) }
        assert(wrong.exceptionOrNull() is com.pereiranord.book.core.backup.Backup.WrongPassword)
        assertEquals(0, dst.index.value.items.size)

        val tampered = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        val bad = runCatching { com.pereiranord.book.core.backup.Backup.decode(java.io.ByteArrayInputStream(tampered), tampered.size.toLong(), dst, "certa123".toCharArray()) }
        assert(bad.isFailure)
        assertEquals(0, dst.index.value.items.size)
        assertEquals(0, File(dst.dir, "f").listFiles()!!.size)
    }
}

class VaultDuplicatesTest {
    @Test fun findsIdenticalContentWithDifferentNames() = kotlinx.coroutines.runBlocking {
        val dir = Files.createTempDirectory("book-dup").toFile().apply { deleteOnExit() }
        val v = com.pereiranord.book.core.vault.Vault("v", dir, com.pereiranord.book.core.crypto.Rand.bytes(32)).also { it.load() }
        val same = ByteArray(400_000) { (it * 7 % 256).toByte() }
        val other = same.copyOf().also { it[200_000] = (it[200_000] + 1).toByte() } // mesmo tamanho, meio diferente
        val ids = listOf("foto.jpg" to same, "IMG_copia.jpg" to same, "outra.jpg" to other).map { (name, data) ->
            val id = com.pereiranord.book.core.crypto.Rand.hex(16)
            v.openBlobWriter(id).use { it.write(data) }; v.commitBlob(id)
            v.update { it.copy(items = it.items + com.pereiranord.book.core.vault.VaultItem(id, name, "image/jpeg", com.pereiranord.book.core.vault.ItemKind.PHOTO, data.size.toLong(), 1L)) }
            id
        }
        val groups = com.pereiranord.book.core.files.VaultScanner.findDuplicates(v)
        assertEquals(1, groups.size)
        assertEquals(setOf(ids[0], ids[1]), groups.single().items.map { it.id }.toSet())
        assertEquals(400_000L, groups.single().wasted)
        // O SHA-256 fica guardado no índice: a segunda análise usa o que já foi calculado.
        assertNotNull(v.index.value.items.first { it.id == ids[0] }.sha256)
        assertEquals(1, com.pereiranord.book.core.files.VaultScanner.findDuplicates(v).size)
    }
}

class ReleaseNotesTest {
    @Test fun latestReleaseMatchesAppVersion() {
        val latest = com.pereiranord.book.core.releases.ReleaseNotes.latest
        assertEquals(BuildConfig.VERSION_NAME.removeSuffix("-debug"), latest.version)
        assertEquals(BuildConfig.VERSION_CODE, latest.code)
        val codes = com.pereiranord.book.core.releases.ReleaseNotes.all.map { it.code }
        assertEquals(codes.sortedDescending(), codes) // mais nova primeiro, sem repetir
        assertEquals(codes.size, codes.toSet().size)
    }
}

class NameDuplicatesTest {
    private fun item(name: String, size: Long) = com.pereiranord.book.core.vault.VaultItem(
        com.pereiranord.book.core.crypto.Rand.hex(8), name, "application/pdf", com.pereiranord.book.core.vault.ItemKind.DOCUMENT, size, 1L)

    @Test fun copyMarkersAreIgnored() {
        val k = com.pereiranord.book.core.files.VaultScanner.nameKey("Relatório.pdf")
        assertEquals(k, com.pereiranord.book.core.files.VaultScanner.nameKey("Relatório (1).pdf"))
        assertEquals(k, com.pereiranord.book.core.files.VaultScanner.nameKey("relatório - Cópia.pdf"))
        assertEquals(k, com.pereiranord.book.core.files.VaultScanner.nameKey("Cópia de Relatório.pdf"))
        assertNotEquals(com.pereiranord.book.core.files.VaultScanner.nameKey("IMG_1234.jpg"), com.pereiranord.book.core.files.VaultScanner.nameKey("IMG_1235.jpg"))
    }

    @Test fun sameNameNeedsSimilarSize() {
        val groups = com.pereiranord.book.core.files.VaultScanner.nameGroups(listOf(
            item("contrato.pdf", 100_000), item("contrato (1).pdf", 102_000), item("contrato (2).pdf", 900_000), item("outro.pdf", 100_000),
        ))
        assertEquals(1, groups.size)
        assertEquals(2, groups.single().items.size)
        assertEquals(com.pereiranord.book.core.files.MatchKind.NAME, groups.single().kind)
    }
}
