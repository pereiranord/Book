package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.AesGcm
import com.pereiranord.book.core.crypto.wipe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * Um documento JSON criptografado (AES-256-GCM) dentro do cofre: notas, senhas, dados do navegador.
 * Cada tipo tem sua própria chave derivada da chave mestra e seu próprio AAD.
 */
class SecureDoc<T>(
    private val file: File,
    private val key: ByteArray,
    private val aad: ByteArray,
    private val serializer: KSerializer<T>,
    private val empty: T,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()
    private val _value = MutableStateFlow(empty)
    val value: StateFlow<T> = _value.asStateFlow()
    @Volatile private var closed = false

    internal fun load() {
        _value.value = read(file) ?: read(File(file.path + ".bak")) ?: empty
    }

    private fun read(f: File): T? = try {
        if (!f.exists()) null else {
            val plain = AesGcm.decrypt(key, f.readBytes(), aad)
            json.decodeFromString(serializer, String(plain, Charsets.UTF_8)).also { plain.wipe() }
        }
    } catch (_: Exception) {
        null
    }

    suspend fun update(transform: (T) -> T): T = mutex.withLock {
        check(!closed) { "Cofre trancado" }
        val next = transform(_value.value)
        val bytes = json.encodeToString(serializer, next).toByteArray(Charsets.UTF_8)
        val blob = AesGcm.encrypt(key, bytes, aad)
        bytes.wipe()
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { it.write(blob); it.fd.sync() }
        val bak = File(file.path + ".bak")
        if (file.exists()) { bak.delete(); file.renameTo(bak) }
        if (!tmp.renameTo(file)) error("Falha ao salvar")
        _value.value = next
        next
    }

    internal fun close() {
        closed = true
        key.wipe()
        _value.value = empty
    }
}
