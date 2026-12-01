package com.pereiranord.book.core.security

import android.content.Context
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.hybrid.HybridConfig
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.vault.Vault
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer

/**
 * Registro de intrusos: depois de tentativas erradas, o Book tira uma foto com a câmera frontal
 * e anota data, hora e quantos erros seguidos houve.
 *
 * Como o cofre está trancado nessa hora, o registro é criptografado com uma CHAVE PÚBLICA
 * (ECIES P-256 + AES-GCM, Tink). A chave privada, a única que abre os registros, fica dentro do
 * cofre verdadeiro. Ninguém com o celular na mão consegue ver ou trocar as fotos sem a senha,
 * e o cofre falso não enxerga nada disso.
 */
object Intruders {
    private val json = Json { ignoreUnknownKeys = true }
    private val CONTEXT = "book.intruder.v1".toByteArray()

    @Serializable
    data class Meta(val at: Long, val failures: Int, val rotation: Int, val source: String, val hasPhoto: Boolean)

    data class Event(val id: String, val meta: Meta, val jpeg: ByteArray?)

    init { HybridConfig.register() }

    private fun dir(c: Context) = File(c.filesDir, "intr").apply { mkdirs() }
    private fun pubFile(c: Context) = File(dir(c), "pub.bin")

    /** Ativado = existe a chave pública (registros podem ser gravados). */
    fun isArmed(c: Context): Boolean = pubFile(c).exists()

    /** Liga o registro: cria o par de chaves; a privada vai para dentro do cofre. */
    suspend fun arm(c: Context, vault: Vault) {
        check(!vault.isDecoy)
        val existing = vault.security.value.value.intruderKey
        if (existing != null && pubFile(c).exists()) return
        val priv = if (existing != null) {
            TinkProtoKeysetFormat.parseKeyset(existing.unb64(), InsecureSecretKeyAccess.get())
        } else {
            KeysetHandle.generateNew(KeyTemplates.get("ECIES_P256_HKDF_HMAC_SHA256_AES128_GCM"))
        }
        if (existing == null) {
            val bytes = TinkProtoKeysetFormat.serializeKeyset(priv, InsecureSecretKeyAccess.get())
            vault.security.update { it.copy(intruderKey = bytes.b64()) }
        }
        val pub = TinkProtoKeysetFormat.serializeKeysetWithoutSecret(priv.publicKeysetHandle)
        val tmp = File(dir(c), "pub.tmp")
        tmp.writeBytes(pub)
        tmp.renameTo(pubFile(c))
    }

    /** Desliga: novas tentativas não são mais registradas (os registros antigos ficam até apagar). */
    fun disarm(c: Context) { pubFile(c).delete() }

    /** Grava um registro (chamado na tela de bloqueio, com o cofre trancado). */
    fun record(c: Context, jpeg: ByteArray?, rotation: Int, failures: Int, source: String) {
        val pubBytes = runCatching { pubFile(c).readBytes() }.getOrNull() ?: return
        runCatching {
            val handle = TinkProtoKeysetFormat.parseKeysetWithoutSecret(pubBytes)
            @Suppress("DEPRECATION")
            val enc = handle.getPrimitive(HybridEncrypt::class.java)
            val meta = json.encodeToString(Meta(System.currentTimeMillis(), failures, rotation, source, jpeg != null)).toByteArray()
            val body = jpeg ?: ByteArray(0)
            val plain = ByteBuffer.allocate(4 + meta.size + body.size).putInt(meta.size).put(meta).put(body).array()
            val f = File(dir(c), "e_" + Rand.hex(12) + ".bin")
            f.writeBytes(enc.encrypt(plain, CONTEXT))
        }
    }

    /** Lista os registros (mais recentes primeiro). Só funciona com o cofre verdadeiro aberto. */
    fun list(c: Context, vault: Vault): List<Event> {
        val key = vault.security.value.value.intruderKey ?: return emptyList()
        @Suppress("DEPRECATION")
        val dec = runCatching {
            TinkProtoKeysetFormat.parseKeyset(key.unb64(), InsecureSecretKeyAccess.get()).getPrimitive(HybridDecrypt::class.java)
        }.getOrNull() ?: return emptyList()
        return dir(c).listFiles { f -> f.name.startsWith("e_") }.orEmpty().mapNotNull { f ->
            runCatching {
                val plain = dec.decrypt(f.readBytes(), CONTEXT)
                val bb = ByteBuffer.wrap(plain)
                val mlen = bb.int
                val meta = json.decodeFromString<Meta>(String(plain, 4, mlen))
                val jpeg = if (plain.size > 4 + mlen) plain.copyOfRange(4 + mlen, plain.size) else null
                Event(f.name.removePrefix("e_").removeSuffix(".bin"), meta, jpeg)
            }.getOrNull()
        }.sortedByDescending { it.meta.at }
    }

    /**
     * Apaga registros mais antigos que [days] dias (0 = nunca). Usa a data do arquivo, então
     * funciona mesmo com o cofre trancado (não precisa abrir nada).
     */
    fun purge(c: Context, days: Int) {
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        dir(c).listFiles { f -> f.name.startsWith("e_") && f.lastModified() < limit }?.forEach { it.delete() }
    }

    /** Quantos registros novos (gravados depois de [since]). */
    fun newSince(c: Context, since: Long): Int = dir(c).listFiles { f -> f.name.startsWith("e_") && f.lastModified() > since }?.size ?: 0

    fun count(c: Context): Int = dir(c).listFiles { f -> f.name.startsWith("e_") }?.size ?: 0

    fun delete(c: Context, id: String) { File(dir(c), "e_$id.bin").delete() }

    fun deleteAll(c: Context) { dir(c).listFiles { f -> f.name.startsWith("e_") }?.forEach { it.delete() } }
}
