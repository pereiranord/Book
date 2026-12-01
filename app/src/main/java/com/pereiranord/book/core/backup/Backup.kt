package com.pereiranord.book.core.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pereiranord.book.BuildConfig
import com.pereiranord.book.core.crypto.Argon2Hasher
import com.pereiranord.book.core.crypto.KdfParams
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.StreamCipher
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.crypto.wipe
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.core.settings.SortOrder
import com.pereiranord.book.core.vault.Album
import com.pereiranord.book.core.vault.BrowserData
import com.pereiranord.book.core.vault.NotesData
import com.pereiranord.book.core.vault.PasswordsData
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup criptografado do cofre num arquivo único (.bookbackup).
 *
 * Formato:
 *   "BOOKBK01" | tamanho do cabeçalho (4 bytes) | cabeçalho JSON (sal + parâmetros, sem segredo)
 *   | AES-256-GCM em blocos de 256 KB (chave = Argon2id(senha do backup, sal); o cabeçalho é AAD)
 *     → dentro: um ZIP com manifest.json, notas/senhas/favoritos e os arquivos.
 *
 * A senha do backup nunca é gravada. Sem ela não dá para ler nem saber o que há dentro
 * (só o tamanho total). Qualquer alteração no arquivo é detectada.
 */
object Backup {
    private val MAGIC = "BOOKBK01".toByteArray()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Header(val v: Int = 1, val salt: String, val kdf: KdfParams, val createdAt: Long, val app: String)

    @Serializable
    data class Manifest(
        val v: Int = 1,
        val createdAt: Long,
        val items: List<VaultItem>,
        val albums: List<Album>,
        val settings: Map<String, String> = emptyMap(),
    )

    sealed interface State {
        data object Idle : State
        data class Running(val restoring: Boolean, val done: Long, val total: Long, val label: String) : State
        data class Done(val ok: Boolean, val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile private var cancel = false

    fun reset() { if (_state.value is State.Done) _state.value = State.Idle }
    fun cancel() { cancel = true }
    private fun checkCancel() { if (cancel) throw BackupCancelled() }
    private class BackupCancelled : Exception()

    /** Senha do backup: pelo menos 8 caracteres. */
    fun passwordProblem(p: String): String? = when {
        p.length < 8 -> "Use pelo menos 8 caracteres"
        p.isBlank() -> "A senha não pode ser só espaços"
        else -> null
    }

    /** Argon2id no app; os testes trocam por uma derivação rápida. */
    internal var hasher: com.pereiranord.book.core.crypto.PasswordHasher = Argon2Hasher()
    internal var kdfParams = KdfParams()

    private fun deriveKey(password: CharArray, salt: ByteArray, kdf: KdfParams): ByteArray {
        val bytes = String(password).toByteArray(Charsets.UTF_8)
        try { return hasher.derive(bytes, salt, kdf) } finally { bytes.wipe() }
    }

    // ===================== Exportar =====================

    fun export(context: Context, scope: CoroutineScope, vault: Vault, password: CharArray, target: Uri, settings: AppSettings) {
        if (_state.value is State.Running) return
        if (!VaultRegistry.retain(vault)) { password.fill(' '); return }
        cancel = false
        _state.value = State.Running(false, 0, 1, "Preparando…")
        scope.launch(Dispatchers.IO) {
            val result = runCatching { writeBackup(context, vault, password, target, settings) }
            password.fill(' ')
            VaultRegistry.release(vault)
            _state.value = result.fold(
                { n -> State.Done(true, "Backup criado com $n arquivo(s). Guarde o arquivo e a senha em lugares diferentes.") },
                { e ->
                    runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) }
                    State.Done(false, if (e is BackupCancelled) "Backup cancelado." else "Falha no backup: ${e.message ?: e.javaClass.simpleName}")
                },
            )
        }
    }

    private fun writeBackup(context: Context, vault: Vault, password: CharArray, target: Uri, settings: AppSettings): Int {
        val s = settings.value
        val settingsMap = mapOf(
            "sessionMinutes" to s.sessionMinutes.toString(), "autoLockSeconds" to s.autoLockSeconds.toString(),
            "trashDays" to s.trashDays.toString(), "gridColumns" to s.gridColumns.toString(),
            "listView" to s.listView.toString(), "sort" to s.sort.name,
        )
        val raw = context.contentResolver.openOutputStream(target, "w") ?: error("Não foi possível criar o arquivo")
        return raw.use { encode(it, vault, password, settingsMap) }
    }

    /** Escreve o backup completo em [out] (formato descrito no topo). */
    internal fun encode(out0: OutputStream, vault: Vault, password: CharArray, settingsMap: Map<String, String>): Int {
        val idx = vault.index.value
        val items = idx.live.filterNot(com.pereiranord.book.core.vault.DecoyFacade::isFacade)
        val total = items.sumOf { it.size }.coerceAtLeast(1)
        val salt = Rand.bytes(16)
        val kdf = kdfParams
        val header = json.encodeToString(Header(salt = salt.b64(), kdf = kdf, createdAt = System.currentTimeMillis(), app = BuildConfig.VERSION_NAME)).toByteArray()
        _state.value = State.Running(false, 0, total, "Protegendo a senha…")
        val key = deriveKey(password, salt, kdf)
        run {
            val out = BufferedOutputStream(out0, 256 * 1024)
            DataOutputStream(out).apply { write(MAGIC); writeInt(header.size); write(header); flush() }
            val enc = StreamCipher(key).encrypting(NonClosing(out), header)
            key.wipe()
            ZipOutputStream(enc).use { zip ->
                fun putText(name: String, text: String) {
                    zip.setLevel(Deflater.DEFAULT_COMPRESSION)
                    zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                }
                putText("manifest.json", json.encodeToString(Manifest(createdAt = System.currentTimeMillis(), items = items, albums = idx.albums, settings = settingsMap)))
                putText("docs/notes.json", json.encodeToString(vault.notes.value.value))
                putText("docs/passwords.json", json.encodeToString(vault.passwords.value.value))
                val b = vault.browser.value.value
                // Histórico e logins só entram se você escolheu guardá-los.
                putText("docs/browser.json", json.encodeToString(if (b.keepData) b else b.copy(history = emptyList(), cookies = emptyMap())))
                var done = 0L
                zip.setLevel(Deflater.NO_COMPRESSION) // fotos e vídeos já são comprimidos
                for (item in items) {
                    checkCancel()
                    _state.value = State.Running(false, done, total, item.name)
                    zip.putNextEntry(ZipEntry("f/${item.id}"))
                    vault.openBlobStream(item.id).use { input ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            checkCancel()
                            val n = input.read(buf); if (n < 0) break
                            zip.write(buf, 0, n); done += n
                            _state.value = State.Running(false, done, total, item.name)
                        }
                    }
                    zip.closeEntry()
                    vault.readThumb(item.id)?.let { t -> zip.putNextEntry(ZipEntry("t/${item.id}")); zip.write(t); zip.closeEntry() }
                }
            }
            out.flush()
        }
        return items.size
    }

    // ===================== Restaurar =====================

    /**
     * Restaura um backup DENTRO do cofre aberto (soma ao que já existe; nada é apagado).
     * Se a senha estiver errada ou o arquivo tiver sido alterado, nada é gravado.
     */
    fun restore(context: Context, scope: CoroutineScope, vault: Vault, password: CharArray, source: Uri, settings: AppSettings) {
        if (_state.value is State.Running) return
        if (!VaultRegistry.retain(vault)) { password.fill(' '); return }
        cancel = false
        _state.value = State.Running(true, 0, 1, "Lendo o backup…")
        scope.launch(Dispatchers.IO) {
            val result = runCatching { readBackup(context, vault, password, source, settings) }
            password.fill(' ')
            VaultRegistry.release(vault)
            _state.value = result.fold(
                { n -> State.Done(true, "Backup restaurado: $n arquivo(s) adicionados ao cofre.") },
                { e ->
                    State.Done(false, when (e) {
                        is BackupCancelled -> "Restauração cancelada. Nada foi alterado."
                        is WrongPassword -> "Senha incorreta ou arquivo alterado. Nada foi alterado."
                        is NotABackup -> "Este arquivo não é um backup do Book."
                        else -> "Falha ao restaurar (${e.message ?: e.javaClass.simpleName}). Nada foi alterado."
                    })
                },
            )
        }
    }

    internal class WrongPassword : Exception()
    internal class NotABackup : Exception()

    private fun sizeOf(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
    }.getOrDefault(0L)

    private fun readBackup(context: Context, vault: Vault, password: CharArray, source: Uri, settings: AppSettings): Int {
        val total = sizeOf(context, source).coerceAtLeast(1)
        val raw = context.contentResolver.openInputStream(source) ?: error("Não foi possível abrir o arquivo")
        val (count, settingsMap) = raw.use { decode(it, total, vault, password) }
        applySettings(settings, settingsMap)
        return count
    }

    /**
     * Lê e restaura um backup de [r0] dentro de [vault]. Devolve quantos arquivos entraram e as
     * configurações guardadas. Em qualquer erro, apaga o que já tinha gravado (nada muda).
     */
    internal fun decode(r0: InputStream, total: Long, vault: Vault, password: CharArray): Pair<Int, Map<String, String>> {
        val written = mutableListOf<String>()
        try {
            run {
                val counting = Counting(BufferedInputStream(r0, 256 * 1024))
                val din = DataInputStream(counting)
                val magic = ByteArray(MAGIC.size)
                runCatching { din.readFully(magic) }.onFailure { throw NotABackup() }
                if (!magic.contentEquals(MAGIC)) throw NotABackup()
                val hlen = din.readInt()
                if (hlen !in 1..65_536) throw NotABackup()
                val headerBytes = ByteArray(hlen).also { din.readFully(it) }
                val header = runCatching { json.decodeFromString<Header>(String(headerBytes)) }.getOrElse { throw NotABackup() }
                _state.value = State.Running(true, 0, total, "Conferindo a senha…")
                val key = deriveKey(password, header.salt.unb64(), header.kdf)
                val dec = StreamCipher(key).decrypting(counting, headerBytes)
                key.wipe()
                val zip = ZipInputStream(dec)
                val first = try { zip.nextEntry } catch (e: Exception) { if (e.isAuthFailure()) throw WrongPassword() else throw e }
                if (first?.name != "manifest.json") throw NotABackup()
                val manifest = json.decodeFromString<Manifest>(zip.readBytes().decodeToString())
                val ids = manifest.items.associate { it.id to Rand.hex(16) }
                var notes: NotesData? = null
                var passwords: PasswordsData? = null
                var browser: BrowserData? = null
                val restored = HashSet<String>()
                while (true) {
                    checkCancel()
                    val e = zip.nextEntry ?: break
                    _state.value = State.Running(true, counting.count, total, e.name.substringAfterLast('/'))
                    when {
                        e.name == "docs/notes.json" -> notes = json.decodeFromString(zip.readBytes().decodeToString())
                        e.name == "docs/passwords.json" -> passwords = json.decodeFromString(zip.readBytes().decodeToString())
                        e.name == "docs/browser.json" -> browser = json.decodeFromString(zip.readBytes().decodeToString())
                        e.name.startsWith("f/") -> {
                            val newId = ids[e.name.removePrefix("f/")] ?: continue
                            written += newId
                            vault.openBlobWriter(newId).use { out ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    checkCancel()
                                    val n = zip.read(buf); if (n < 0) break
                                    out.write(buf, 0, n)
                                    _state.value = State.Running(true, counting.count, total, e.name)
                                }
                            }
                            vault.commitBlob(newId)
                            restored += newId
                        }
                        e.name.startsWith("t/") -> {
                            val newId = ids[e.name.removePrefix("t/")] ?: continue
                            vault.writeThumb(newId, zip.readBytes())
                        }
                    }
                }
                // Tudo lido e autenticado: agora sim grava no cofre.
                val newItems = manifest.items.mapNotNull { it0 -> ids[it0.id]?.takeIf { it in restored }?.let { nid -> it0.copy(id = nid, trashedAt = null) } }
                kotlinx.coroutines.runBlocking {
                    vault.update { idx ->
                        val albums = idx.albums + manifest.albums.filter { a -> idx.albums.none { it.id == a.id } }
                        idx.copy(items = idx.items + newItems, albums = albums)
                    }
                    notes?.let { n -> vault.notes.update { cur -> cur.copy(notes = cur.notes + n.notes.filter { a -> cur.notes.none { it.id == a.id } }) } }
                    passwords?.let { p -> vault.passwords.update { cur -> cur.copy(entries = cur.entries + p.entries.filter { a -> cur.entries.none { it.id == a.id } }) } }
                    browser?.let { b ->
                        vault.browser.update { cur ->
                            cur.copy(
                                bookmarks = cur.bookmarks + b.bookmarks.filter { a -> cur.bookmarks.none { it.url == a.url } },
                                history = if (cur.keepData) (cur.history + b.history).sortedBy { it.at }.takeLast(500) else cur.history,
                            )
                        }
                    }
                }
                return newItems.size to manifest.settings
            }
        } catch (e: Throwable) {
            // Falhou no meio: apaga o que já tinha sido gravado (o cofre fica como estava).
            written.forEach { vault.deleteItemFiles(it) }
            if (e.isAuthFailure()) throw WrongPassword()
            throw e
        }
    }

    private fun applySettings(settings: AppSettings, m: Map<String, String>) {
        if (m.isEmpty()) return
        settings.update { s ->
            s.copy(
                sessionMinutes = m["sessionMinutes"]?.toIntOrNull()?.takeIf { it in AppSettings.SESSION_OPTIONS } ?: s.sessionMinutes,
                autoLockSeconds = m["autoLockSeconds"]?.toIntOrNull()?.takeIf { it in AppSettings.AUTOLOCK_OPTIONS } ?: s.autoLockSeconds,
                trashDays = m["trashDays"]?.toIntOrNull()?.takeIf { it in AppSettings.TRASH_OPTIONS } ?: s.trashDays,
                gridColumns = m["gridColumns"]?.toIntOrNull()?.coerceIn(2, 5) ?: s.gridColumns,
                listView = m["listView"]?.toBooleanStrictOrNull() ?: s.listView,
                sort = m["sort"]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() } ?: s.sort,
            )
        }
    }

    private fun Throwable.isAuthFailure(): Boolean {
        var t: Throwable? = this
        while (t != null) {
            if (t is GeneralSecurityException || t is WrongPassword) return true
            if (t is java.io.IOException && t.message?.contains("decrypt", true) == true) return true
            t = t.cause
        }
        return false
    }

    private class Counting(input: InputStream) : FilterInputStream(input) {
        @Volatile var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }

    /** O fluxo criptografado fecha por cima sem fechar o arquivo (fechado pelo `use` de fora). */
    private class NonClosing(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun flush() = out.flush()
        override fun close() = out.flush()
    }
}
