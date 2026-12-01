package com.pereiranord.book.core.media

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ImportMode { COPY, MOVE }

data class ImportSource(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val dateTaken: Long? = null,
)

enum class ImportStatus { RUNNING, FINISHED, CANCELLED }

/** Uma transferência para dentro do cofre (arquivos ou extração de ZIP), com o mesmo cartão de progresso. */
interface TransferJob {
    val id: String
    val mode: ImportMode
    val progress: StateFlow<ImportProgress>
    /** Os originais (modo mover) já foram tratados; evita pedir para apagar duas vezes. */
    var originalsHandled: Boolean
    var originalsResult: String?
    fun pause()
    fun resume()
    fun cancel()
    /** Senha do ZIP (null = desistir). Só usado pela extração de ZIP. */
    fun providePassword(password: CharArray?) {}
    fun title(p: ImportProgress): String
}

data class ImportProgress(
    val total: Int,
    val done: Int = 0,
    val failed: Int = 0,
    val currentName: String = "",
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val paused: Boolean = false,
    val status: ImportStatus = ImportStatus.RUNNING,
    val mode: ImportMode = ImportMode.COPY,
    /** Originais que já estão seguros no cofre (para apagar no modo "mover"). */
    val imported: List<ImportSource> = emptyList(),
    val errors: List<String> = emptyList(),
    /** Originais já apagados durante a transferência (modo mover progressivo). */
    val deletedAlready: Int = 0,
    /** Total desconhecido (ZIP lido em fluxo): mostra só quantos já foram. */
    val unknownTotal: Boolean = false,
    /** ZIP protegido: aguardando a senha. */
    val needsPassword: Boolean = false,
    val wrongPassword: Boolean = false,
    /** Por que o original foi mantido (ex.: extração incompleta). */
    val keptOriginalReason: String? = null,
    val errorMessage: String? = null,
) {
    val fraction: Float get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else if (total > 0) done.toFloat() / total else 0f
}

internal class ImportCancelled : Exception()

/**
 * Copia arquivos para dentro do cofre, criptografando enquanto lê (nenhuma cópia em claro
 * é gravada). Pode ser pausada, retomada e cancelada a qualquer momento: o arquivo que estava
 * sendo copiado no cancelamento é descartado; os já concluídos ficam no cofre.
 */
class ImportJob(
    private val context: Context,
    private val vault: Vault,
    private val sources: List<ImportSource>,
    override val mode: ImportMode,
    private val albumId: String?,
) : TransferJob {
    override val id: String = Rand.hex(6)

    @Volatile override var originalsHandled = false
    @Volatile override var originalsResult: String? = null
    private val _progress = MutableStateFlow(
        ImportProgress(total = sources.size, bytesTotal = sources.sumOf { it.size.coerceAtLeast(0) }, mode = mode),
    )
    override val progress: StateFlow<ImportProgress> = _progress.asStateFlow()

    override fun title(p: ImportProgress): String = when (p.status) {
        ImportStatus.RUNNING -> if (mode == ImportMode.MOVE) "Movendo para o cofre…" else "Copiando para o cofre…"
        ImportStatus.FINISHED -> "${p.done} ${if (p.done == 1) "arquivo guardado" else "arquivos guardados"} com segurança"
        ImportStatus.CANCELLED -> "Transferência cancelada · ${p.done} guardado(s)"
    }
    private val paused = MutableStateFlow(false)
    @Volatile private var cancelled = false
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch(Dispatchers.IO) { run() }
    }

    override fun pause() { paused.value = true; _progress.update { it.copy(paused = true) } }
    override fun resume() { paused.value = false; _progress.update { it.copy(paused = false) } }
    override fun cancel() { cancelled = true; paused.value = false }

    private suspend fun checkpoint() {
        if (cancelled) throw ImportCancelled()
        if (paused.value) paused.first { !it }
        if (cancelled) throw ImportCancelled()
    }

    private suspend fun run() {
        val resolver = context.contentResolver
        val buffer = ByteArray(128 * 1024)
        var bytesDone = 0L
        try {
            for (src in sources) {
                checkpoint()
                _progress.update { it.copy(currentName = src.name) }
                val itemId = Rand.hex(16)
                var copied = 0L
                try {
                    // Fotos/vídeos da galeria: lê o original completo (com GPS) quando a permissão foi dada,
                    // para a cópia no cofre ser fiel; o GPS pode ser removido ao exportar.
                    val kindGuess = ItemKind.fromMime(src.mime, src.name)
                    val readUri = if (kindGuess == ItemKind.PHOTO || kindGuess == ItemKind.VIDEO) ThumbnailMaker.originalUri(context, src.uri) else src.uri
                    val input = runCatching { resolver.openInputStream(readUri) }.getOrNull()
                        ?: resolver.openInputStream(src.uri) ?: error("Não foi possível abrir")
                    input.use { ins ->
                        vault.openBlobWriter(itemId).use { out ->
                            var lastUpdate = 0L
                            while (true) {
                                checkpoint()
                                val n = ins.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                copied += n
                                if (copied - lastUpdate > 512 * 1024) {
                                    lastUpdate = copied
                                    val bd = bytesDone + copied
                                    _progress.update { it.copy(bytesDone = bd) }
                                }
                            }
                        }
                    }
                    buffer.fill(0)
                    vault.commitBlob(itemId)

                    val kind = ItemKind.fromMime(src.mime, src.name)
                    val meta = when (kind) {
                        ItemKind.PHOTO -> ThumbnailMaker.forImage(context, src.uri)
                        ItemKind.VIDEO -> ThumbnailMaker.forVideo(context, src.uri)
                        ItemKind.AUDIO -> ThumbnailMaker.forAudio(context, src.uri)
                        ItemKind.DOCUMENT -> if (com.pereiranord.book.core.docs.DocTypes.of(src.mime, src.name) == com.pereiranord.book.core.docs.DocKind.PDF) ThumbnailMaker.forPdf(context, src.uri) else MediaMeta(null)
                        else -> MediaMeta(null)
                    }
                    meta.thumb?.let { vault.writeThumb(itemId, it) }
                    val item = VaultItem(
                        id = itemId,
                        name = src.name,
                        mime = src.mime,
                        kind = kind,
                        size = copied,
                        addedAt = System.currentTimeMillis(),
                        takenAt = meta.takenAt ?: src.dateTaken,
                        width = meta.width,
                        height = meta.height,
                        durationMs = meta.durationMs,
                        albumId = albumId,
                        hasThumb = meta.thumb != null,
                        exif = meta.exif,
                    )
                    vault.update { it.copy(items = it.items + item) }
                    bytesDone += src.size.coerceAtLeast(copied)
                    // Modo mover: assim que o arquivo está seguro no cofre, apaga o original
                    // (quando o Android permite sem confirmação). O resto é apagado no fim.
                    val deletedNow = mode == ImportMode.MOVE && OriginalDeleter.deleteNow(context, src.uri)
                    _progress.update {
                        it.copy(
                            done = it.done + 1, bytesDone = bytesDone,
                            imported = if (deletedNow) it.imported else it.imported + src,
                            deletedAlready = it.deletedAlready + if (deletedNow) 1 else 0,
                        )
                    }
                } catch (e: ImportCancelled) {
                    vault.discardBlob(itemId)
                    throw e
                } catch (e: CancellationException) {
                    vault.discardBlob(itemId)
                    throw e
                } catch (e: Exception) {
                    vault.discardBlob(itemId)
                    bytesDone += src.size.coerceAtLeast(0)
                    _progress.update { it.copy(failed = it.failed + 1, bytesDone = bytesDone, errors = it.errors + src.name) }
                }
            }
            _progress.update { it.copy(status = ImportStatus.FINISHED, currentName = "", paused = false) }
        } catch (_: ImportCancelled) {
            _progress.update { it.copy(status = ImportStatus.CANCELLED, currentName = "", paused = false) }
        } finally {
            VaultRegistry.release(vault)
        }
    }

    companion object {
        /** Lê nome/tipo/tamanho de uma URI sem abrir o conteúdo. */
        fun describe(context: Context, uri: Uri, fallbackMime: String? = null): ImportSource {
            var name: String? = null
            var size = -1L
            var taken: Long? = null
            runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                        c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { if (!c.isNull(it)) size = c.getLong(it) }
                        c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN).takeIf { it >= 0 }?.let { if (!c.isNull(it)) taken = c.getLong(it).takeIf { v -> v > 0 } }
                    }
                }
            }
            val mime = context.contentResolver.getType(uri) ?: fallbackMime ?: "application/octet-stream"
            return ImportSource(uri, name ?: uri.lastPathSegment ?: "arquivo", mime, size, taken)
        }
    }
}

/** Uma importação por vez, visível em todas as telas do cofre. */
object ImportManager {
    private val _current = MutableStateFlow<TransferJob?>(null)
    val current: StateFlow<TransferJob?> = _current.asStateFlow()

    private fun busy() = _current.value?.progress?.value?.status == ImportStatus.RUNNING

    fun startZip(context: Context, scope: CoroutineScope, vault: Vault, source: ZipSource, mode: ImportMode, albumId: String?): ZipExtractJob? {
        if (busy()) return null
        if (!VaultRegistry.retain(vault)) return null
        val job = ZipExtractJob(context.applicationContext, vault, source, mode, albumId)
        _current.value = job
        job.start(scope)
        return job
    }

    fun startDownload(context: Context, scope: CoroutineScope, vault: Vault, req: com.pereiranord.book.core.browser.DownloadRequest): com.pereiranord.book.core.browser.DownloadJob? {
        if (busy()) return null
        if (!VaultRegistry.retain(vault)) return null
        val job = com.pereiranord.book.core.browser.DownloadJob(context.applicationContext, vault, req)
        _current.value = job
        job.start(scope)
        return job
    }

    fun start(context: Context, scope: CoroutineScope, vault: Vault, sources: List<ImportSource>, mode: ImportMode, albumId: String?): ImportJob? {
        if (busy()) return null
        if (sources.isEmpty()) return null
        // A importação mantém sua própria referência ao cofre: se a tela trancar no meio,
        // ela termina com segurança e depois as chaves são zeradas.
        if (!VaultRegistry.retain(vault)) return null
        val job = ImportJob(context.applicationContext, vault, sources, mode, albumId)
        _current.value = job
        job.start(scope)
        return job
    }

    fun dismiss() {
        val j = _current.value ?: return
        if (j.progress.value.status != ImportStatus.RUNNING) _current.value = null
    }
}
