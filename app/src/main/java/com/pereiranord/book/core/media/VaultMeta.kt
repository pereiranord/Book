package com.pereiranord.book.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.docs.PdfDoc
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Lê o conteúdo criptografado do cofre por posição (para o MediaMetadataRetriever), sem arquivo em claro. */
class VaultMediaDataSource(vault: Vault, itemId: String) : MediaDataSource() {
    private val channel = vault.openBlobSeekable(itemId)

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position >= channel.size()) return -1
        channel.position(position)
        val bb = ByteBuffer.wrap(buffer, offset, size)
        var total = 0
        while (bb.hasRemaining()) {
            val n = channel.read(bb)
            if (n <= 0) break
            total += n
        }
        return if (total == 0) -1 else total
    }

    override fun getSize(): Long = channel.size()

    override fun close() = channel.close()
}

/** Miniatura e metadados gerados a partir do que JÁ está criptografado no cofre. */
object VaultMeta {
    suspend fun generate(context: Context, vault: Vault, itemId: String, kind: ItemKind, mime: String, name: String): MediaMeta = runCatching {
        when (kind) {
            ItemKind.PHOTO -> ThumbnailMaker.forImageStreams(open = { vault.openBlobStream(itemId) })
            ItemKind.VIDEO -> VaultMediaDataSource(vault, itemId).use { src -> ThumbnailMaker.forVideoRetriever { it.setDataSource(src) } }
            ItemKind.AUDIO -> VaultMediaDataSource(vault, itemId).use { src -> ThumbnailMaker.forAudioRetriever { it.setDataSource(src) } }
            ItemKind.DOCUMENT -> if (DocTypes.of(mime, name) == DocKind.PDF) pdfThumb(context, vault, itemId) else MediaMeta(null)
            ItemKind.OTHER -> MediaMeta(null)
        }
    }.getOrDefault(MediaMeta(null))

    private suspend fun pdfThumb(context: Context, vault: Vault, itemId: String): MediaMeta =
        PdfDoc.open(context, vault, itemId).use { doc ->
            if (doc.pageCount == 0) return MediaMeta(null)
            val bmp = doc.render(0, 480) ?: return MediaMeta(null)
            MediaMeta(ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it); it.toByteArray() })
        }
}
