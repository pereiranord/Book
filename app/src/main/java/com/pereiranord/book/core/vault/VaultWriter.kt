package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.Rand
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Grava um item novo dentro do cofre (conteúdo criptografado enquanto é escrito). */
object VaultWriter {
    fun newId(): String = Rand.hex(16)

    fun timestampName(prefix: String, ext: String, at: Long = System.currentTimeMillis()): String =
        prefix + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(at)) + "." + ext

    /**
     * Escreve o conteúdo com [write] (que devolve o número de bytes escritos) e registra o item no índice.
     * Se algo falhar, o arquivo parcial é descartado.
     */
    suspend fun store(
        vault: Vault,
        itemId: String = newId(),
        build: (id: String, size: Long) -> VaultItem,
        thumb: ByteArray? = null,
        write: (OutputStream) -> Long,
    ): VaultItem {
        try {
            val size = vault.openBlobWriter(itemId).use { write(it) }
            vault.commitBlob(itemId)
            thumb?.let { vault.writeThumb(itemId, it) }
            val item = build(itemId, size).copy(hasThumb = thumb != null)
            vault.update { it.copy(items = it.items + item) }
            return item
        } catch (e: Exception) {
            vault.discardBlob(itemId)
            vault.deleteItemFiles(itemId)
            throw e
        }
    }
}
