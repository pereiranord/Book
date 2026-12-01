package com.pereiranord.book.core.browser

import android.content.Context
import android.webkit.URLUtil
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.media.ImportCancelled
import com.pereiranord.book.core.media.ImportMode
import com.pereiranord.book.core.media.ImportProgress
import com.pereiranord.book.core.media.ImportStatus
import com.pereiranord.book.core.media.TransferJob
import com.pereiranord.book.core.media.VaultMeta
import com.pereiranord.book.core.media.ZipNames
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class DownloadRequest(
    val url: String,
    val userAgent: String?,
    val contentDisposition: String?,
    val mime: String?,
    val length: Long,
    val cookies: String?,
    val referer: String?,
)

/**
 * Download do navegador direto para o cofre: o arquivo é criptografado enquanto chega,
 * nunca é salvo em claro (nem na pasta Downloads do celular). Só HTTPS.
 */
class DownloadJob(
    private val context: Context,
    private val vault: Vault,
    private val req: DownloadRequest,
) : TransferJob {
    override val id: String = Rand.hex(6)
    override val mode: ImportMode = ImportMode.COPY
    @Volatile override var originalsHandled = true
    @Volatile override var originalsResult: String? = null
    private val name = URLUtil.guessFileName(req.url, req.contentDisposition, req.mime).ifBlank { "download" }
    private val _progress = MutableStateFlow(ImportProgress(total = 1, bytesTotal = req.length.coerceAtLeast(0), currentName = name))
    override val progress: StateFlow<ImportProgress> = _progress.asStateFlow()
    private val paused = MutableStateFlow(false)
    @Volatile private var cancelled = false

    override fun title(p: ImportProgress): String = when (p.status) {
        ImportStatus.RUNNING -> "Baixando para o cofre…"
        ImportStatus.FINISHED -> if (p.done == 1) "Download guardado no cofre" else "Download não concluído"
        ImportStatus.CANCELLED -> "Download cancelado"
    }

    fun start(scope: CoroutineScope) { scope.launch(Dispatchers.IO) { run() } }
    override fun pause() { paused.value = true; _progress.update { it.copy(paused = true) } }
    override fun resume() { paused.value = false; _progress.update { it.copy(paused = false) } }
    override fun cancel() { cancelled = true; paused.value = false }

    private suspend fun checkpoint() {
        if (cancelled) throw ImportCancelled()
        if (paused.value) paused.first { !it }
        if (cancelled) throw ImportCancelled()
    }

    private fun open(url: String): HttpsURLConnection {
        var current = URL(UrlInput.upgrade(url))
        repeat(8) {
            if (current.protocol != "https") throw IOException("O Book só baixa por HTTPS")
            val c = current.openConnection() as HttpsURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            req.userAgent?.let { c.setRequestProperty("User-Agent", it) }
            req.cookies?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("Cookie", it) }
            req.referer?.let { c.setRequestProperty("Referer", it) }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirecionamento inválido")
                c.disconnect(); current = URL(current, loc)
            } else if (code in 200..299) return c
            else { c.disconnect(); throw IOException("O servidor respondeu $code") }
        }
        throw IOException("Redirecionamentos demais")
    }

    private suspend fun run() {
        val itemId = Rand.hex(16)
        try {
            val c = open(req.url)
            val mime = (c.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: req.mime?.takeIf { it.isNotBlank() } ?: ZipNames.mimeFor(name))
            val total = c.contentLengthLong.takeIf { it > 0 } ?: req.length
            _progress.update { it.copy(bytesTotal = total.coerceAtLeast(0)) }
            var copied = 0L
            try {
                c.inputStream.use { input ->
                    vault.openBlobWriter(itemId).use { out ->
                        val buf = ByteArray(128 * 1024)
                        var last = 0L
                        while (true) {
                            checkpoint()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); copied += n
                            if (copied - last > 256 * 1024) { last = copied; _progress.update { it.copy(bytesDone = copied) } }
                        }
                    }
                }
                vault.commitBlob(itemId)
            } catch (e: Exception) {
                vault.discardBlob(itemId); throw e
            } finally { c.disconnect() }
            val kind = ItemKind.fromMime(mime, name)
            val meta = VaultMeta.generate(context, vault, itemId, kind, mime, name)
            meta.thumb?.let { vault.writeThumb(itemId, it) }
            val item = VaultItem(itemId, name, mime, kind, copied, System.currentTimeMillis(), meta.takenAt,
                meta.width, meta.height, meta.durationMs, hasThumb = meta.thumb != null, exif = meta.exif,
                extra = mapOf("source" to (UrlInput.hostOf(req.url) ?: "")))
            vault.update { it.copy(items = it.items + item) }
            _progress.update { it.copy(done = 1, bytesDone = copied, status = ImportStatus.FINISHED, currentName = name) }
        } catch (_: ImportCancelled) {
            _progress.update { it.copy(status = ImportStatus.CANCELLED) }
        } catch (e: Exception) {
            _progress.update { it.copy(status = ImportStatus.FINISHED, failed = 1, errorMessage = "Falha no download: ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            VaultRegistry.release(vault)
        }
    }
}
