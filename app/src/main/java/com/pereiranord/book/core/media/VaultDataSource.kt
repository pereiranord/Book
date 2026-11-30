package com.pereiranord.book.core.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.pereiranord.book.core.vault.Vault
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/**
 * Fonte de dados do player de vídeo/áudio que lê o arquivo criptografado e descriptografa
 * em blocos sob demanda, permitindo avançar/voltar sem nunca gravar o vídeo em claro.
 * URI no formato book://item/<id>.
 */
@UnstableApi
class VaultDataSource(private val vault: Vault) : BaseDataSource(false) {
    private var channel: SeekableByteChannel? = null
    private var uri: Uri? = null
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        val itemId = dataSpec.uri.lastPathSegment ?: throw IOException("URI inválida")
        transferInitializing(dataSpec)
        val ch = try {
            vault.openBlobSeekable(itemId)
        } catch (e: Exception) {
            throw IOException(e)
        }
        channel = ch
        uri = dataSpec.uri
        val size = ch.size()
        if (dataSpec.position > size) throw IOException("Posição fora do arquivo")
        ch.position(dataSpec.position)
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - dataSpec.position
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val ch = channel ?: throw IOException("Fechado")
        val toRead = minOf(length.toLong(), remaining).toInt()
        val bb = ByteBuffer.wrap(buffer, offset, toRead)
        val n = ch.read(bb)
        if (n <= 0) return C.RESULT_END_OF_INPUT
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            channel?.close()
        } finally {
            channel = null
            if (uri != null) {
                uri = null
                transferEnded()
            }
        }
    }

    class Factory(private val vault: Vault) : DataSource.Factory {
        override fun createDataSource(): DataSource = VaultDataSource(vault)
    }

    companion object {
        fun uriFor(itemId: String): Uri = Uri.parse("book://item/$itemId")
    }
}
