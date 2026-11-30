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
) {
    val fraction: Float get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else if (total > 0) done.toFloat() / total else 0f
}

private class ImportCancelled : Exception()

/**
 * Copia arquivos para dentro do cofre, criptografando enquanto lê (nenhuma cópia em claro
 * é gravada). Pode ser pausada, retomada e cancelada a qualquer momento: o arquivo que estava
 * sendo copiado no cancelamento é descartado; os já concluídos ficam no cofre.
 */
class ImportJob(
    private val context: Context,
    private val vault: Vault,
    private val sources: List<ImportSource>,
    val mode: ImportMode,
    private val albumId: String?,
) {
    val id: String = Rand.hex(6)

    /** Os originais (modo mover) já foram tratados; evita pedir para apagar duas vezes. */
    @Volatile var originalsHandled = false
    @Volatile var originalsResult: String? = null
    private val _progress = MutableStateFlow(
        ImportProgress(total = sources.size, bytesTotal = sources.sumOf { it.size.coerceAtLeast(0) }, mode = mode),
    )
    val progress: StateFlow<ImportProgress> = _progress.asStateFlow()
    private val paused = MutableStateFlow(false)
    @Volatile private var cancelled = false
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch(Dispatchers.IO) { run() }
    }

    fun pause() { paused.value = true; _progress.update { it.copy(paused = true) } }
    fun resume() { paused.value = false; _progress.update { it.copy(paused = false) } }
    fun cancel() { cancelled = true; paused.value = false }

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
                    _progress.update { it.copy(done = it.done + 1, bytesDone = bytesDone, imported = it.imported + src) }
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
    private val _current = MutableStateFlow<ImportJob?>(null)
    val current: StateFlow<ImportJob?> = _current.asStateFlow()

    fun start(context: Context, scope: CoroutineScope, vault: Vault, sources: List<ImportSource>, mode: ImportMode, albumId: String?): ImportJob? {
        val running = _current.value
        if (running != null && running.progress.value.status == ImportStatus.RUNNING) return null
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
