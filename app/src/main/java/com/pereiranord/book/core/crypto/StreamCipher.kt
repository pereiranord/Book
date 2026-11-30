package com.pereiranord.book.core.crypto

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel

/**
 * Criptografia de arquivos grandes em blocos (Tink AES-GCM-HKDF streaming):
 * - cada arquivo recebe uma chave própria derivada por HKDF com sal aleatório;
 * - cada bloco de 256 KiB é autenticado (adulteração ou truncamento são detectados);
 * - permite ler a partir de qualquer posição (avançar vídeo sem descriptografar tudo).
 */
class StreamCipher(contentKey: ByteArray) {
    private val aead = AesGcmHkdfStreaming(contentKey, "HmacSha256", 32, SEGMENT_SIZE, 0)

    fun encrypting(out: OutputStream, aad: ByteArray): OutputStream = aead.newEncryptingStream(out, aad)

    fun decrypting(input: InputStream, aad: ByteArray): InputStream = aead.newDecryptingStream(input, aad)

    fun seekable(channel: SeekableByteChannel, aad: ByteArray): SeekableByteChannel =
        aead.newSeekableDecryptingChannel(channel, aad)

    companion object {
        const val SEGMENT_SIZE = 256 * 1024
    }
}
