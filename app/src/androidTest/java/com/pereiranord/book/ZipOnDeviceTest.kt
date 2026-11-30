package com.pereiranord.book

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.media.ImportMode
import com.pereiranord.book.core.media.ImportStatus
import com.pereiranord.book.core.media.ZipExtractJob
import com.pereiranord.book.core.media.ZipSource
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class ZipOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun buildZip(password: String?): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos, password?.toCharArray()).use { z ->
            fun put(name: String, data: ByteArray, encrypt: Boolean = false) {
                z.putNextEntry(ZipParameters().apply {
                    fileNameInZip = name
                    if (encrypt) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES }
                })
                z.write(data); z.closeEntry()
            }
            put("viagem/", ByteArray(0))
            put("viagem/notas.txt", "conteúdo secreto".toByteArray())
            put("__MACOSX/viagem/._notas.txt", "lixo".toByteArray())
            put("viagem/.DS_Store", "lixo".toByteArray())
            put("dados.csv", "a;b\n1;2\n".toByteArray(), encrypt = password != null)
        }
        return bos.toByteArray()
    }

    private fun newVault(): Pair<Vault, File> {
        val dir = File(ctx.cacheDir, "z-" + Rand.hex(4))
        val v = Vault("z", dir, Rand.bytes(32)).apply { load(); retain(); retain() }
        return v to dir
    }

    private fun storeZip(v: Vault, bytes: ByteArray): VaultItem = runBlocking {
        v.openBlobWriter("zip1").use { it.write(bytes) }
        v.commitBlob("zip1")
        val item = VaultItem("zip1", "Viagem.zip", "application/zip", ItemKind.OTHER, bytes.size.toLong(), 1L)
        v.update { it.copy(items = it.items + item) }
        item
    }

    @Test fun extractsWithPasswordAndMovesZip() = runBlocking {
        val (v, dir) = newVault()
        try {
            val zip = storeZip(v, buildZip("segredo"))
            val job = ZipExtractJob(ctx, v, ZipSource.InVault(zip.id, zip.name, zip.size), ImportMode.MOVE, null)
            job.start(CoroutineScope(Dispatchers.IO))
            withTimeout(60_000) { job.progress.first { it.needsPassword } }
            job.providePassword("errada".toCharArray())
            withTimeout(60_000) { job.progress.first { it.needsPassword && it.wrongPassword } }
            job.providePassword("segredo".toCharArray())
            val end = withTimeout(60_000) { job.progress.first { it.status != ImportStatus.RUNNING } }
            assertEquals(ImportStatus.FINISHED, end.status)
            assertEquals(2, end.done)
            assertEquals(0, end.failed)
            val names = v.index.value.items.map { it.name }.sorted()
            assertEquals(listOf("dados.csv", "notas.txt"), names) // lixo ignorado e o .zip apagado (mover)
            val notas = v.index.value.items.first { it.name == "notas.txt" }
            assertEquals("conteúdo secreto", String(v.openBlobStream(notas.id).readBytes()))
            assertNull(v.index.value.items.firstOrNull { it.id == zip.id })
            assertFalse(v.blobFile(zip.id).exists())
        } finally { v.close(); dir.deleteRecursively() }
    }

    @Test fun cancelWhileAskingPasswordKeepsZip() = runBlocking {
        val (v, dir) = newVault()
        try {
            val zip = storeZip(v, buildZip("segredo"))
            val job = ZipExtractJob(ctx, v, ZipSource.InVault(zip.id, zip.name, zip.size), ImportMode.MOVE, null)
            job.start(CoroutineScope(Dispatchers.IO))
            withTimeout(60_000) { job.progress.first { it.needsPassword } }
            job.cancel()
            val end = withTimeout(60_000) { job.progress.first { it.status != ImportStatus.RUNNING } }
            assertEquals(ImportStatus.CANCELLED, end.status)
            assertTrue(end.keptOriginalReason != null)
            assertTrue(v.index.value.items.any { it.id == zip.id }) // o ZIP continua
            assertTrue(v.blobFile(zip.id).exists())
        } finally { v.close(); dir.deleteRecursively() }
    }

    @Test fun plainZipCopyKeepsZip() = runBlocking {
        val (v, dir) = newVault()
        try {
            val zip = storeZip(v, buildZip(null))
            val job = ZipExtractJob(ctx, v, ZipSource.InVault(zip.id, zip.name, zip.size), ImportMode.COPY, null)
            job.start(CoroutineScope(Dispatchers.IO))
            val end = withTimeout(60_000) { job.progress.first { it.status != ImportStatus.RUNNING } }
            assertEquals(2, end.done)
            assertEquals(3, v.index.value.items.size) // zip + 2 extraídos
        } finally { v.close(); dir.deleteRecursively() }
    }
}
