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

class SimilarSignatureTest {
    private val scanner = com.pereiranord.book.core.files.VaultScanner

    /** "Foto" sintética: ondas suaves em várias escalas + luz lateral + manchas, como textura natural. */
    private fun photo(seed: Long, w: Int = 120, h: Int = 90): IntArray {
        val r = java.util.Random(seed)
        val waves = List(6) { DoubleArray(5) { r.nextDouble() } }
        val gx = r.nextDouble() - 0.5; val gy = r.nextDouble() - 0.5
        val blobs = List(3) { DoubleArray(4) { r.nextDouble() } }
        return IntArray(w * h) { i ->
            val x = (i % w).toDouble() / w; val y = (i / w).toDouble() / h
            var v = 128.0 + 120 * (gx * (x - .5) + gy * (y - .5))
            waves.forEachIndexed { k, p -> v += 40.0 / (k + 1) * kotlin.math.sin((p[0] * 6 + 1) * (k + 1) * x * 3 + (p[1] * 6 + 1) * (k + 1) * y * 3 + p[2] * 6.28) }
            blobs.forEach { b -> if ((x - b[0]) * (x - b[0]) + (y - b[1]) * (y - b[1]) < 0.02 + b[2] * 0.03) v = v * 0.4 + b[3] * 255 * 0.6 }
            v.toInt().coerceIn(0, 255)
        }
    }

    private fun halve(src: IntArray, w: Int, h: Int) = IntArray((w / 2) * (h / 2)) { i ->
        val x = (i % (w / 2)) * 2; val y = (i / (w / 2)) * 2
        (src[y * w + x] + src[y * w + x + 1] + src[(y + 1) * w + x] + src[(y + 1) * w + x + 1]) / 4
    }

    private fun letterbox(src: IntArray, w: Int, h: Int, bar: Int): IntArray {
        val out = IntArray(w * (h + 2 * bar)) // barras pretas em cima e embaixo (foto vista num print)
        for (y in 0 until h) System.arraycopy(src, y * w, out, (y + bar) * w, w)
        return out
    }

    @Test fun copiesStayCloseAndDifferentPhotosStayFar() {
        val max = com.pereiranord.book.core.files.VaultScanner.PHOTO_MAX_DIST
        val sigs = (1L..40L).map { scanner.signature(photo(it), 120, 90) }
        sigs.forEach { assertNotEquals(com.pereiranord.book.core.files.VaultScanner.NO_DETAIL, it) }
        for (i in 0 until 10) {
            val img = photo(i + 1L)
            val base = sigs[i]
            assert(scanner.distance(base, scanner.signature(halve(img, 120, 90), 60, 45))!! <= max) { "metade do tamanho" }
            assert(scanner.distance(base, scanner.signature(letterbox(img, 120, 90, 30), 120, 150))!! <= max) { "com barras pretas" }
            assert(scanner.distance(base, scanner.signature(IntArray(img.size) { (img[it] * 115 / 100).coerceAtMost(255) }, 120, 90))!! <= max) { "mais clara" }
        }
        var tooClose = 0
        for (a in sigs.indices) for (b in a + 1 until sigs.size) if (scanner.distance(sigs[a], sigs[b])!! <= max) tooClose++
        assertEquals(0, tooClose)
    }

    @Test fun flatImagesAndTextPagesAreLeftOut() {
        val r = java.util.Random(5)
        assertEquals(com.pereiranord.book.core.files.VaultScanner.NO_DETAIL, scanner.signature(IntArray(100 * 80) { 30 + r.nextInt(3) }, 100, 80))
        // Página de texto: margens brancas e linhas escuras finas com final irregular.
        val w = 90; val h = 127
        val lineEnd = IntArray(h) { w - 12 - r.nextInt(6) }
        val page = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if (y in 12 until h - 12 && y % 3 == 0 && x in 10 until lineEnd[y]) 50 else 245
        }
        assertEquals(com.pereiranord.book.core.files.VaultScanner.NO_DETAIL, scanner.signature(page, w, h))
        assertNull(scanner.distance(com.pereiranord.book.core.files.VaultScanner.NO_DETAIL, scanner.signature(photo(1), 120, 90)))
    }
}

class ClusterTest {
    private val scanner = com.pereiranord.book.core.files.VaultScanner
    private fun sig(h: Long, v: Long = 0L) = "2:" + java.lang.Long.toHexString(h) + ":" + java.lang.Long.toHexString(v)
    private fun bits(n: Int): Long = if (n >= 64) -1L else (1L shl n) - 1

    @Test fun groupsByReferenceWithoutChainEffect() {
        // a~b (10 bits) e b~c (10 bits), mas a e c diferem 20 bits: c não entra no grupo de a.
        val hs = longArrayOf(0L, bits(10), bits(20))
        val groups = scanner.similarClusters(hs, LongArray(3), LongArray(3), photo = true)
        assertEquals(listOf(listOf(0, 1)), groups.map { it.toList() })
    }

    @Test fun videosAlsoNeedTheSameDuration() {
        val hs = longArrayOf(0L, 0L, 0L)
        val groups = scanner.similarClusters(hs, LongArray(3), longArrayOf(60_000, 60_900, 95_000), photo = false)
        assertEquals(listOf(listOf(0, 1)), groups.map { it.toList() })
    }

    @Test fun sameNameNeedsSimilarLookWhenBothHaveAFingerprint() {
        data class F(val name: String, val size: Long, val sig: String?)
        val parecida = listOf(F("image.jpg", 100_000, sig(0)), F("image (1).jpg", 101_000, sig(bits(10))))
        val diferente = listOf(F("image.jpg", 100_000, sig(0)), F("image (1).jpg", 101_000, sig(bits(60))))
        val semImpressao = listOf(F("boleto.jpg", 100_000, com.pereiranord.book.core.files.VaultScanner.NO_DETAIL), F("boleto (1).jpg", 101_000, sig(bits(60))))
        fun groups(l: List<F>) = scanner.nameClusters(l, { it.name }, { it.size }, { it.sig })
        assertEquals(1, groups(parecida).size)
        assertEquals(0, groups(diferente).size)
        assertEquals(1, groups(semImpressao).size)
    }
}
