package com.pereiranord.book

import com.pereiranord.book.core.crypto.AesGcm
import com.pereiranord.book.core.crypto.DeviceWrapper
import com.pereiranord.book.core.crypto.Kdf
import com.pereiranord.book.core.crypto.KdfParams
import com.pereiranord.book.core.crypto.PasswordHasher
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.StreamCipher
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.vault.CredentialStore
import com.pereiranord.book.core.vault.LockType
import com.pereiranord.book.core.vault.RecoveryCode
import com.pereiranord.book.core.vault.Secrets
import com.pereiranord.book.core.vault.SlotPayload
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.ItemKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

/** Simula o Keystore com uma chave AES em memória. */
class FakeDevice : DeviceWrapper {
    private var key: ByteArray? = Rand.bytes(32)
    override fun wrap(data: ByteArray) = AesGcm.encrypt(key!!, data, "dev".toByteArray())
    override fun unwrap(blob: ByteArray): ByteArray? = key?.let { k -> runCatching { AesGcm.decrypt(k, blob, "dev".toByteArray()) }.getOrNull() }
    override fun destroy() { key = null }
}

/** Derivação rápida para testes (o app usa Argon2id). */
class FastHasher : PasswordHasher {
    override fun derive(secret: ByteArray, salt: ByteArray, params: KdfParams) = Kdf.hkdf(secret + salt, "test")
}

private fun tempDir(): File = Files.createTempDirectory("book-test").toFile().apply { deleteOnExit() }

class AesGcmTest {
    @Test fun roundTrip() {
        val k = Rand.bytes(32)
        val ct = AesGcm.encrypt(k, "olá".toByteArray(), "aad".toByteArray())
        assertEquals("olá", String(AesGcm.decrypt(k, ct, "aad".toByteArray())))
    }

    @Test fun wrongAadOrKeyFails() {
        val k = Rand.bytes(32)
        val ct = AesGcm.encrypt(k, "x".toByteArray(), "a".toByteArray())
        assertTrue(runCatching { AesGcm.decrypt(k, ct, "b".toByteArray()) }.isFailure)
        assertTrue(runCatching { AesGcm.decrypt(Rand.bytes(32), ct, "a".toByteArray()) }.isFailure)
    }

    @Test fun nonceIsRandom() {
        val k = Rand.bytes(32)
        assertFalse(AesGcm.encrypt(k, "x".toByteArray(), ByteArray(0)).contentEquals(AesGcm.encrypt(k, "x".toByteArray(), ByteArray(0))))
    }
}

class StreamCipherTest {
    private val data = Rand.bytes(StreamCipher.SEGMENT_SIZE * 3 + 12345)
    private val key = Rand.bytes(32)
    private val aad = "book.blob.v1.item".toByteArray()

    private fun encrypt(): ByteArray {
        val out = ByteArrayOutputStream()
        StreamCipher(key).encrypting(out, aad).use { it.write(data) }
        return out.toByteArray()
    }

    @Test fun roundTrip() {
        val ct = encrypt()
        val back = StreamCipher(key).decrypting(ByteArrayInputStream(ct), aad).readBytes()
        assertArrayEquals(data, back)
    }

    @Test fun seekableRandomAccess() {
        val f = File(tempDir(), "blob").apply { writeBytes(encrypt()) }
        java.io.RandomAccessFile(f, "r").channel.use { raw ->
            val ch = StreamCipher(key).seekable(raw, aad)
            assertEquals(data.size.toLong(), ch.size())
            for (pos in listOf(0L, 1L, StreamCipher.SEGMENT_SIZE - 5L, 2L * StreamCipher.SEGMENT_SIZE + 77, data.size - 10L)) {
                ch.position(pos)
                val buf = ByteBuffer.allocate(10)
                while (buf.hasRemaining() && ch.read(buf) > 0) { /* lê */ }
                assertArrayEquals(data.copyOfRange(pos.toInt(), pos.toInt() + 10), buf.array())
            }
        }
    }

    @Test fun tamperingIsDetected() {
        val ct = encrypt()
        ct[ct.size / 2] = (ct[ct.size / 2].toInt() xor 1).toByte()
        assertTrue(runCatching { StreamCipher(key).decrypting(ByteArrayInputStream(ct), aad).readBytes() }.isFailure)
    }

    @Test fun truncationIsDetected() {
        val ct = encrypt()
        val cut = ct.copyOf(ct.size - StreamCipher.SEGMENT_SIZE)
        assertTrue(runCatching { StreamCipher(key).decrypting(ByteArrayInputStream(cut), aad).readBytes() }.isFailure)
    }

    @Test fun fileSwapIsDetected() {
        val ct = encrypt()
        assertTrue(runCatching { StreamCipher(key).decrypting(ByteArrayInputStream(ct), "book.blob.v1.outro".toByteArray()).readBytes() }.isFailure)
    }
}

class CredentialStoreTest {
    private fun store(device: DeviceWrapper = FakeDevice(), dir: File = tempDir()) = CredentialStore(File(dir, "k.json"), device, FastHasher())

    @Test fun unlockWithRightSecretOnly() {
        val s = store()
        val setup = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val ok = s.unlock(Secrets.pin("482915"))
        assertNotNull(ok)
        assertEquals(SlotPayload.ROLE_PRIMARY, ok!!.role)
        assertEquals(setup.payload.vaultId, ok.vaultId)
        assertNull(s.unlock(Secrets.pin("482916")))
        assertNull(s.unlock(Secrets.password("482915")))
    }

    @Test fun recoveryCodeOpensSameVault() {
        val s = store()
        val setup = s.createInitial(LockType.PASSWORD, Secrets.password("minha senha"))
        val rec = s.unlock(Secrets.recovery(setup.recoveryCode.lowercase().replace("-", " ")))
        assertNotNull(rec)
        assertEquals(SlotPayload.ROLE_RECOVERY, rec!!.role)
        assertEquals(setup.payload.mk, rec.mk)
    }

    @Test fun slotsAreUniformAndPadded() {
        val s = store()
        s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val kf = s.read()!!
        assertEquals(CredentialStore.SLOT_COUNT, kf.slots.size)
        assertEquals(1, kf.slots.map { it.unb64().size }.toSet().size)
    }

    @Test fun changeCredentialKeepsMasterKey() {
        val s = store()
        val setup = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        s.replaceSlot(setup.primarySlot, setup.payload, Secrets.pattern(listOf(0, 1, 2, 5, 8)), LockType.PATTERN)
        assertNull(s.unlock(Secrets.pin("482915")))
        val p = s.unlock(Secrets.pattern(listOf(0, 1, 2, 5, 8)))
        assertEquals(setup.payload.mk, p!!.mk)
        assertEquals(LockType.PATTERN, s.lockType())
        assertNotNull(s.unlock(Secrets.recovery(setup.recoveryCode)))
    }

    @Test fun destroyingDeviceKeyMakesEverythingUnreadable() {
        val dev = FakeDevice()
        val s = store(dev)
        val setup = s.createInitial(LockType.PIN, Secrets.pin("482915"))
        dev.destroy()
        assertNull(s.unlock(Secrets.pin("482915")))
        assertNull(s.unlock(Secrets.recovery(setup.recoveryCode)))
    }

    @Test fun copyingFilesToAnotherDeviceDoesNotHelp() {
        val dir = tempDir()
        val s = store(FakeDevice(), dir)
        s.createInitial(LockType.PIN, Secrets.pin("482915"))
        val other = CredentialStore(File(dir, "k.json"), FakeDevice(), FastHasher())
        assertNull(other.unlock(Secrets.pin("482915")))
    }

    @Test fun recoveryCodeFormat() {
        val c = RecoveryCode.generate()
        assertEquals(29, c.length)
        assertTrue(RecoveryCode.looksValid(c))
        assertEquals(RecoveryCode.normalize(c), RecoveryCode.normalize(c.lowercase().replace("-", "")))
    }
}

class VaultTest {
    @Test fun indexAndBlobsAreEncryptedAndPersist() = runBlocking {
        val dir = tempDir()
        val mk = Rand.bytes(32)
        val v = Vault("id", dir, mk)
        v.load()
        val content = "conteúdo secreto".repeat(1000).toByteArray()
        v.openBlobWriter("a1").use { it.write(content) }
        v.commitBlob("a1")
        v.writeThumb("a1", byteArrayOf(1, 2, 3))
        v.update { it.copy(items = it.items + VaultItem("a1", "foto-secreta.jpg", "image/jpeg", ItemKind.PHOTO, content.size.toLong(), 1L)) }

        // Nada em claro no disco
        dir.walk().filter { it.isFile }.forEach { f ->
            val raw = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse("vazou em ${f.name}", raw.contains("secreto") || raw.contains("foto-secreta"))
        }

        val reopened = Vault("id", dir, mk).apply { load() }
        assertEquals(1, reopened.index.value.items.size)
        assertArrayEquals(content, reopened.openBlobStream("a1").readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), reopened.readThumb("a1"))

        val wrong = Vault("id", dir, Rand.bytes(32)).apply { load() }
        assertTrue(wrong.index.value.items.isEmpty())
        assertNull(wrong.readThumb("a1"))
        try {
            wrong.openBlobStream("a1").readBytes(); fail("deveria falhar")
        } catch (_: Exception) { }
    }

    @Test fun closedVaultRefusesAccess() {
        val v = Vault("id", tempDir(), Rand.bytes(32))
        v.load()
        v.close()
        assertTrue(v.isClosed)
        assertTrue(runCatching { v.openBlobWriter("x") }.isFailure)
        assertTrue(runCatching { v.masterKeyCopy() }.isFailure)
    }
}
