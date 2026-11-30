package com.pereiranord.book.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Camada externa das chaves: uma chave que nunca sai do chip de segurança do aparelho. */
interface DeviceWrapper {
    fun wrap(data: ByteArray): ByteArray
    /** Retorna null se não for possível abrir (chave apagada ou dados adulterados). */
    fun unwrap(blob: ByteArray): ByteArray?
    fun destroy()
}

private const val PROVIDER = "AndroidKeyStore"

private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

/**
 * Chave AES-256-GCM no Android Keystore (TEE, ou StrongBox quando o aparelho tem).
 * Ela não pode ser exportada: copiar os arquivos do Book para outro lugar não permite
 * tentar senhas fora deste celular.
 */
class AndroidDeviceWrapper(private val alias: String = "book.device.v1") : DeviceWrapper {

    private fun key(): SecretKey {
        val ks = keyStore()
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return generate(strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setIsStrongBoxBacked(true)
        return try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
                init(builder.build())
                generateKey()
            }
        } catch (e: Exception) {
            if (strongBox && (e is StrongBoxUnavailableException || e.cause is StrongBoxUnavailableException || e is java.security.ProviderException)) {
                generate(strongBox = false)
            } else throw e
        }
    }

    override fun wrap(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(data)
    }

    override fun unwrap(blob: ByteArray): ByteArray? = try {
        val ivLen = blob[0].toInt()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val ks = keyStore()
        val k = ks.getKey(alias, null) as? SecretKey ?: return null
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, blob, 1, ivLen))
        cipher.doFinal(blob, 1 + ivLen, blob.size - 1 - ivLen)
    } catch (_: Exception) {
        null
    }

    override fun destroy() {
        runCatching { keyStore().deleteEntry(alias) }
    }
}

/**
 * Chave que só funciona depois de uma biometria forte (classe 3) e é invalidada
 * automaticamente se uma nova digital/rosto for cadastrado no aparelho.
 */
object BiometricKeys {
    const val ALIAS = "book.bio.v1"

    private fun create(): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(builder.build())
            generateKey()
        }
    }

    /** Cifra para gravar a chave mestra (ativação da biometria). Sempre cria uma chave nova. */
    fun encryptCipher(): Cipher {
        delete()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, create())
        return cipher
    }

    /** Cifra para abrir com biometria. Null se a chave foi invalidada ou não existe. */
    fun decryptCipher(iv: ByteArray): Cipher? = try {
        val key = keyStore().getKey(ALIAS, null) as? SecretKey ?: return null
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
    } catch (_: KeyPermanentlyInvalidatedException) {
        delete()
        null
    } catch (_: Exception) {
        null
    }

    fun delete() {
        runCatching { keyStore().deleteEntry(ALIAS) }
    }
}
