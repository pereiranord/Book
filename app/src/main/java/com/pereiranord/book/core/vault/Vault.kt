package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.AesGcm
import com.pereiranord.book.core.crypto.Kdf
import com.pereiranord.book.core.crypto.StreamCipher
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.crypto.wipe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.SeekableByteChannel
import java.util.concurrent.atomic.AtomicInteger

/**
 * Um cofre aberto. Mantém a chave mestra em memória somente enquanto alguém o usa
 * (sessão principal ou uma importação em andamento). Ao fechar, as chaves são zeradas.
 *
 * Arquivos no disco (todos criptografados):
 *   index.bin    → lista de itens/álbuns (AES-256-GCM)
 *   f/<id>       → conteúdo (AES-GCM-HKDF streaming)
 *   t/<id>       → miniatura (AES-256-GCM)
 */
class Vault internal constructor(
    val id: String,
    val dir: File,
    masterKey: ByteArray,
    /** Aberto com a senha do cofre falso: esconde tudo que poderia revelar o verdadeiro. */
    val isDecoy: Boolean = false,
) {
    private val mk = masterKey.copyOf()
    private val metaKey = Kdf.hkdf(mk, "book.meta.v1")
    private val thumbKey = Kdf.hkdf(mk, "book.thumb.v1")
    private val contentKey = Kdf.hkdf(mk, "book.content.v1")

    /** Notas, senhas, navegador e pasta segura: cada um num arquivo criptografado com chave própria. */
    val notes = SecureDoc(File(dir, "notes.bin"), Kdf.hkdf(mk, "book.notes.v1"), "book.notes.v1".toByteArray(), NotesData.serializer(), NotesData())
    val passwords = SecureDoc(File(dir, "passwords.bin"), Kdf.hkdf(mk, "book.passwords.v1"), "book.passwords.v1".toByteArray(), PasswordsData.serializer(), PasswordsData())
    val browser = SecureDoc(File(dir, "browser.bin"), Kdf.hkdf(mk, "book.browser.v1"), "book.browser.v1".toByteArray(), BrowserData.serializer(), BrowserData())
    val folder = SecureDoc(File(dir, "folder.bin"), Kdf.hkdf(mk, "book.folder.v1"), "book.folder.v1".toByteArray(), FolderData.serializer(), FolderData())
    val security = SecureDoc(File(dir, "security.bin"), Kdf.hkdf(mk, "book.security.v1"), "book.security.v1".toByteArray(), SecurityData.serializer(), SecurityData())
    private val stream = StreamCipher(contentKey)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()
    private val refs = AtomicInteger(0)
    @Volatile
    var isClosed = false
        private set

    private val filesDir = File(dir, "f")
    private val thumbsDir = File(dir, "t")
    private val indexFile = File(dir, "index.bin")
    private val indexBak = File(dir, "index.bak")

    private val _index = MutableStateFlow(VaultIndex())
    val index: StateFlow<VaultIndex> = _index.asStateFlow()

    init {
        filesDir.mkdirs(); thumbsDir.mkdirs()
    }

    internal fun retain() = refs.incrementAndGet()
    internal fun release() = refs.decrementAndGet()

    /** Cópia da chave mestra para regravar slots (troca de senha, biometria). Zere após o uso. */
    fun masterKeyCopy(): ByteArray {
        check(!isClosed) { "Cofre trancado" }
        return mk.copyOf()
    }

    fun matchesMasterKey(other: String): Boolean = other.unb64().contentEquals(mk)

    internal fun load() {
        dir.mkdirs()
        notes.load(); passwords.load(); browser.load(); folder.load(); security.load()
        val loaded = readIndex(indexFile) ?: readIndex(indexBak) ?: VaultIndex()
        _index.value = loaded
    }

    private fun readIndex(f: File): VaultIndex? = try {
        if (!f.exists()) null else {
            val plain = AesGcm.decrypt(metaKey, f.readBytes(), INDEX_AAD)
            json.decodeFromString<VaultIndex>(String(plain, Charsets.UTF_8)).also { plain.wipe() }
        }
    } catch (_: Exception) {
        null
    }

    private fun writeIndex(idx: VaultIndex) {
        val bytes = json.encodeToString(idx).toByteArray(Charsets.UTF_8)
        val blob = AesGcm.encrypt(metaKey, bytes, INDEX_AAD)
        bytes.wipe()
        val tmp = File(dir, "index.tmp")
        FileOutputStream(tmp).use { it.write(blob); it.fd.sync() }
        if (indexFile.exists()) {
            indexBak.delete()
            indexFile.renameTo(indexBak)
        }
        if (!tmp.renameTo(indexFile)) error("Falha ao salvar índice")
    }

    suspend fun update(transform: (VaultIndex) -> VaultIndex): VaultIndex = mutex.withLock {
        check(!isClosed) { "Cofre trancado" }
        val next = transform(_index.value)
        writeIndex(next)
        _index.value = next
        next
    }

    fun item(itemId: String): VaultItem? = _index.value.items.firstOrNull { it.id == itemId }

    // ---- Conteúdo ----

    private fun blobAad(itemId: String) = "book.blob.v1.$itemId".toByteArray()
    private fun thumbAad(itemId: String) = "book.thumb.v1.$itemId".toByteArray()

    fun blobFile(itemId: String) = File(filesDir, itemId)
    private fun partFile(itemId: String) = File(filesDir, "$itemId.part")

    /** Abre um fluxo que criptografa enquanto grava. Chame [commitBlob] ao final. */
    fun openBlobWriter(itemId: String): OutputStream {
        check(!isClosed) { "Cofre trancado" }
        return stream.encrypting(FileOutputStream(partFile(itemId)), blobAad(itemId))
    }

    fun commitBlob(itemId: String) {
        if (!partFile(itemId).renameTo(blobFile(itemId))) error("Falha ao gravar arquivo")
    }

    fun discardBlob(itemId: String) {
        partFile(itemId).delete()
    }

    fun openBlobStream(itemId: String): InputStream {
        check(!isClosed) { "Cofre trancado" }
        return stream.decrypting(blobFile(itemId).inputStream().buffered(256 * 1024), blobAad(itemId))
    }

    fun openBlobSeekable(itemId: String): SeekableByteChannel {
        check(!isClosed) { "Cofre trancado" }
        val ch = RandomAccessFile(blobFile(itemId), "r").channel
        return stream.seekable(ch, blobAad(itemId))
    }

    fun writeThumb(itemId: String, jpeg: ByteArray) {
        File(thumbsDir, itemId).writeBytes(AesGcm.encrypt(thumbKey, jpeg, thumbAad(itemId)))
    }

    fun readThumb(itemId: String): ByteArray? = try {
        val f = File(thumbsDir, itemId)
        if (!f.exists()) null else AesGcm.decrypt(thumbKey, f.readBytes(), thumbAad(itemId))
    } catch (_: Exception) {
        null
    }

    fun deleteItemFiles(itemId: String) {
        blobFile(itemId).delete()
        partFile(itemId).delete()
        File(thumbsDir, itemId).delete()
    }

    /** Remove arquivos .part que sobraram de importações interrompidas. */
    fun cleanupParts() {
        filesDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun stats(): StorageStats {
        val idx = _index.value
        val byKind = ItemKind.entries.associateWith { k -> idx.live.filter { it.kind == k }.sumOf { it.size } }
        val trash = idx.trash.sumOf { it.size }
        val total = (filesDir.listFiles()?.sumOf { it.length() } ?: 0L) + (thumbsDir.listFiles()?.sumOf { it.length() } ?: 0L) +
            idx.live.filter(DecoyFacade::isFacade).sumOf { it.size }
        return StorageStats(byKind, trash, total, dir.usableSpace)
    }

    internal fun close() {
        isClosed = true
        mk.wipe(); metaKey.wipe(); thumbKey.wipe(); contentKey.wipe()
        notes.close(); passwords.close(); browser.close(); folder.close(); security.close()
        _index.value = VaultIndex()
    }

    companion object {
        private val INDEX_AAD = "book.index.v1".toByteArray()
    }
}
