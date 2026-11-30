package com.pereiranord.book.core.crypto

import com.google.crypto.tink.subtle.Hkdf
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Gerador aleatório criptograficamente seguro compartilhado. */
object Rand {
    private val random = SecureRandom()
    fun bytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }
    fun hex(nBytes: Int): String = bytes(nBytes).joinToString("") { "%02x".format(it) }
    fun int(bound: Int): Int = random.nextInt(bound)
}

fun ByteArray.wipe() = fill(0)

fun ByteArray.b64(): String = Base64.getEncoder().encodeToString(this)
fun String.unb64(): ByteArray = Base64.getDecoder().decode(this)

/**
 * AES-256-GCM para blocos pequenos (índice, miniaturas, chaves).
 * Formato: nonce (12 bytes) || ciphertext || tag (16 bytes).
 */
object AesGcm {
    private const val NONCE = 12
    private const val TAG_BITS = 128

    fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == 32) { "AES-256 exige chave de 32 bytes" }
        val nonce = Rand.bytes(NONCE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return nonce + cipher.doFinal(plaintext)
    }

    /** Lança [javax.crypto.AEADBadTagException] se a chave, o AAD ou os dados estiverem errados. */
    fun decrypt(key: ByteArray, blob: ByteArray, aad: ByteArray): ByteArray {
        require(blob.size >= NONCE + 16) { "Bloco criptografado curto demais" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, blob, 0, NONCE),
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(blob, NONCE, blob.size - NONCE)
    }
}

/** HKDF-SHA256 para derivar subchaves independentes a partir da chave mestra. */
object Kdf {
    fun hkdf(ikm: ByteArray, info: String, length: Int = 32): ByteArray =
        Hkdf.computeHkdf("HMACSHA256", ikm, ByteArray(0), info.toByteArray(Charsets.UTF_8), length)
}

/** Deriva uma chave a partir da senha. Implementação real: Argon2id. */
fun interface PasswordHasher {
    fun derive(secret: ByteArray, salt: ByteArray, params: KdfParams): ByteArray
}

@kotlinx.serialization.Serializable
data class KdfParams(
    /** Iterações (custo de tempo). */
    val t: Int = 4,
    /** Memória em KiB (64 MiB). */
    val m: Int = 65536,
    /** Paralelismo. */
    val p: Int = 2,
)
