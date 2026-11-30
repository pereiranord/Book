package com.pereiranord.book.core.media

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** De onde vem o ZIP: do aparelho (pasta original) ou de um .zip que já está no cofre. */
sealed interface ZipSource {
    val name: String
    val size: Long

    data class Device(val uri: Uri, override val name: String, override val size: Long) : ZipSource
    data class InVault(val itemId: String, override val name: String, override val size: Long) : ZipSource
}

/** Regras puras dos nomes dentro do ZIP (testáveis). */
object ZipNames {
    private val JUNK = setOf(".ds_store", "thumbs.db", "desktop.ini")

    fun isJunk(path: String): Boolean {
        val p = path.replace('\\', '/')
        val n = p.trimEnd('/').substringAfterLast('/')
        return p.startsWith("__MACOSX/") || p.contains("/__MACOSX/") || n.lowercase() in JUNK || n.startsWith("._")
    }

    /** Só o nome do arquivo, sem pastas, sem caracteres de controle. Null se não sobrar nome. */
    fun displayName(path: String): String? {
        val p = path.replace('\\', '/')
        if (p.endsWith("/")) return null // é uma pasta
        val n = p.substringAfterLast('/')
            .filter { !it.isISOControl() }
            .trim()
            .take(200)
        return n.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    fun albumName(zipName: String): String =
        zipName.replace(Regex("(?i)\\.zip$"), "").trim().ifBlank { "ZIP" }

    private val EXT = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "mov" to "video/quicktime", "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/wav", "flac" to "audio/flac", "amr" to "audio/amr",
        "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "md" to "text/markdown", "json" to "application/json",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "zip" to "application/zip",
    )

    fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return EXT[ext] ?: runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull() ?: "application/octet-stream"
    }
}

private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile var count = 0L
    override fun read(): Int = super.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    override fun skip(n: Long): Long = super.skip(n).also { count += it }
}

private class NoSpaceException : IOException("Sem espaço livre no aparelho")

/**
 * Extrai um ZIP direto para o cofre, em fluxo: cada arquivo de dentro do ZIP é criptografado
 * enquanto é descompactado — nada é extraído em claro para o disco.
 * - Suporta ZIP com senha (AES e ZipCrypto): a senha é pedida quando necessária.
 * - Pausar, retomar e cancelar; os arquivos já extraídos ficam no cofre.
 * - Modo "mover": o ZIP original só é apagado depois que TODOS os arquivos estão no cofre
 *   (um ZIP não permite remover arquivos de dentro dele um a um sem reescrevê-lo inteiro).
 */
class ZipExtractJob(
    private val context: Context,
    private val vault: Vault,
    private val source: ZipSource,
    override val mode: ImportMode,
    private val albumId: String?,
) : TransferJob {
    override val id: String = Rand.hex(6)
    @Volatile override var originalsHandled = false
    @Volatile override var originalsResult: String? = null

    private val _progress = MutableStateFlow(ImportProgress(total = 0, bytesTotal = source.size.coerceAtLeast(0), mode = mode, unknownTotal = true))
    override val progress: StateFlow<ImportProgress> = _progress.asStateFlow()
    private val paused = MutableStateFlow(false)
    @Volatile private var cancelled = false
    @Volatile private var passwordRequest: CompletableDeferred<CharArray?>? = null

    override fun title(p: ImportProgress): String = when {
        p.status == ImportStatus.RUNNING && p.needsPassword -> "\"${source.name}\" tem senha"
        p.status == ImportStatus.RUNNING -> "Extraindo \"${source.name}\"…"
        p.status == ImportStatus.FINISHED -> "${p.done} ${if (p.done == 1) "arquivo extraído" else "arquivos extraídos"} para o cofre"
        else -> "Extração cancelada · ${p.done} extraído(s)"
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) { run() }
    }

    override fun pause() { paused.value = true; _progress.update { it.copy(paused = true) } }
    override fun resume() { paused.value = false; _progress.update { it.copy(paused = false) } }
    override fun cancel() {
        cancelled = true; paused.value = false
        passwordRequest?.complete(null)
    }

    override fun providePassword(password: CharArray?) {
        passwordRequest?.complete(password)
    }

    private suspend fun checkpoint() {
        if (cancelled) throw ImportCancelled()
        if (paused.value) paused.first { !it }
        if (cancelled) throw ImportCancelled()
    }

    private fun open(): InputStream = when (source) {
        is ZipSource.Device -> context.contentResolver.openInputStream(source.uri) ?: throw IOException("Não foi possível abrir o ZIP")
        is ZipSource.InVault -> vault.openBlobStream(source.itemId)
    }

    private suspend fun run() {
        var processed = 0
        var password: CharArray? = null
        try {
            while (true) {
                try {
                    open().use { raw ->
                        val counting = CountingInputStream(raw.buffered(256 * 1024))
                        ZipInputStream(counting, password).use { zin ->
                            var index = 0
                            while (true) {
                                checkpoint()
                                val h = zin.nextEntry ?: break
                                val thisIndex = index++
                                if (thisIndex < processed) continue // já tratado antes de pedir a senha
                                val path = h.fileName.orEmpty()
                                val display = ZipNames.displayName(path)
                                if (h.isDirectory || display == null || ZipNames.isJunk(path)) { processed++; continue }
                                _progress.update { it.copy(currentName = display) }
                                try {
                                    extractEntry(zin, display, h.lastModifiedTimeEpoch.takeIf { it > 0 }, counting)
                                } catch (e: ZipException) {
                                    if (e.type != ZipException.Type.CHECKSUM_MISMATCH) throw e
                                    _progress.update { it.copy(failed = it.failed + 1, errors = it.errors + "$display (corrompido)") }
                                }
                                processed++
                            }
                        }
                    }
                    break
                } catch (e: ZipException) {
                    if (e.type != ZipException.Type.WRONG_PASSWORD) throw e
                    _progress.update { it.copy(needsPassword = true, wrongPassword = password != null) }
                    password?.fill('\u0000')
                    val req = CompletableDeferred<CharArray?>().also { passwordRequest = it }
                    password = req.await() ?: throw ImportCancelled()
                    passwordRequest = null
                    _progress.update { it.copy(needsPassword = false) }
                }
            }
            finishClean()
        } catch (_: ImportCancelled) {
            _progress.update {
                it.copy(status = ImportStatus.CANCELLED, currentName = "", paused = false, needsPassword = false,
                    keptOriginalReason = if (mode == ImportMode.MOVE) "O ZIP foi mantido porque a extração não terminou." else null)
            }
        } catch (e: Exception) {
            val msg = when (e) {
                is NoSpaceException -> "Parou: acabou o espaço livre no aparelho."
                is ZipException -> when (e.type) {
                    ZipException.Type.UNSUPPORTED_ENCRYPTION -> "Este ZIP usa uma criptografia não suportada."
                    ZipException.Type.UNKNOWN_COMPRESSION_METHOD -> "Este ZIP usa um tipo de compressão não suportado."
                    else -> "ZIP corrompido ou incompleto."
                }
                else -> "Não foi possível ler o ZIP (${e.javaClass.simpleName})."
            }
            _progress.update {
                it.copy(status = ImportStatus.FINISHED, currentName = "", paused = false, needsPassword = false, errorMessage = msg,
                    keptOriginalReason = if (mode == ImportMode.MOVE) "O ZIP foi mantido porque a extração não terminou." else null)
            }
        } finally {
            password?.fill('\u0000')
            VaultRegistry.release(vault)
        }
    }

    private suspend fun finishClean() {
        val p = _progress.value
        var deleted = 0
        var pending = emptyList<ImportSource>()
        var kept: String? = null
        if (mode == ImportMode.MOVE) {
            if (p.failed == 0) {
                when (source) {
                    is ZipSource.Device -> {
                        if (OriginalDeleter.deleteNow(context, source.uri)) deleted = 1
                        else pending = listOf(ImportSource(source.uri, source.name, "application/zip", source.size))
                    }
                    is ZipSource.InVault -> { VaultOps.deleteForever(vault, setOf(source.itemId)); deleted = 1 }
                }
            } else {
                kept = "O ZIP foi mantido porque ${p.failed} arquivo(s) não puderam ser extraídos."
            }
        }
        _progress.update {
            it.copy(status = ImportStatus.FINISHED, currentName = "", paused = false, bytesDone = it.bytesTotal,
                deletedAlready = deleted, imported = pending, keptOriginalReason = kept)
        }
    }

    private suspend fun extractEntry(zin: ZipInputStream, name: String, modified: Long?, counting: CountingInputStream) {
        val itemId = Rand.hex(16)
        val buffer = ByteArray(128 * 1024)
        var copied = 0L
        try {
            vault.openBlobWriter(itemId).use { out ->
                var sinceCheck = 0L
                var lastUi = 0L
                while (true) {
                    checkpoint()
                    val n = zin.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    copied += n; sinceCheck += n
                    if (sinceCheck > 8L * 1024 * 1024) {
                        sinceCheck = 0
                        if (vault.dir.usableSpace < MIN_FREE) throw NoSpaceException()
                    }
                    if (counting.count - lastUi > 256 * 1024) {
                        lastUi = counting.count
                        _progress.update { it.copy(bytesDone = counting.count) }
                    }
                }
            }
            buffer.fill(0)
            vault.commitBlob(itemId)
        } catch (e: Exception) {
            vault.discardBlob(itemId)
            throw e
        }
        try {
            val mime = ZipNames.mimeFor(name)
            val kind = ItemKind.fromMime(mime, name)
            val meta = VaultMeta.generate(context, vault, itemId, kind, mime, name)
            meta.thumb?.let { vault.writeThumb(itemId, it) }
            val item = VaultItem(
                id = itemId, name = name, mime = mime, kind = kind, size = copied,
                addedAt = System.currentTimeMillis(), takenAt = meta.takenAt ?: modified,
                width = meta.width, height = meta.height, durationMs = meta.durationMs,
                albumId = albumId, hasThumb = meta.thumb != null, exif = meta.exif,
            )
            vault.update { it.copy(items = it.items + item) }
            _progress.update { it.copy(done = it.done + 1, bytesDone = counting.count) }
        } catch (e: Exception) {
            vault.deleteItemFiles(itemId)
            throw e
        }
    }

    companion object {
        private const val MIN_FREE = 200L * 1024 * 1024
        fun looksLikeZip(name: String, mime: String?): Boolean =
            name.endsWith(".zip", true) || mime == "application/zip" || mime == "application/x-zip-compressed" || mime == "application/x-zip"
    }
}
