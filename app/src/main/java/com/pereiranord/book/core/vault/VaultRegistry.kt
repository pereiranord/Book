package com.pereiranord.book.core.vault

import com.pereiranord.book.core.crypto.Kdf
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.crypto.wipe
import java.io.File

/**
 * Mantém no máximo uma instância aberta por cofre, compartilhada entre a sessão principal
 * e importações. Cada uso faz acquire/release; quando ninguém mais usa, as chaves são zeradas.
 */
object VaultRegistry {
    private val open = HashMap<String, Vault>()
    private lateinit var root: File

    fun init(rootDir: File) {
        root = rootDir
    }

    fun vaultsRoot(): File = File(root, "v")

    /** Nome da pasta de um cofre (derivado da chave; não revela nada sem ela). */
    fun dirNameFor(mk: ByteArray): String = Kdf.hkdf(mk, "book.dir.v1", 8).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun acquire(payload: SlotPayload): Vault {
        open[payload.vaultId]?.let { v ->
            if (!v.isClosed) {
                v.retain(); return v
            }
        }
        val mk = payload.mk.unb64()
        val v = Vault(payload.vaultId, File(vaultsRoot(), dirNameFor(mk)), mk, isDecoy = payload.role == SlotPayload.ROLE_DECOY)
        mk.wipe()
        v.load()
        v.cleanupParts()
        v.retain()
        open[payload.vaultId] = v
        return v
    }

    /** Obtém mais uma referência para um cofre já aberto (ex.: importação que continua após trancar a tela). */
    @Synchronized
    fun retain(v: Vault): Boolean {
        if (v.isClosed) return false
        v.retain(); return true
    }

    @Synchronized
    fun release(v: Vault) {
        if (v.release() <= 0) {
            open.remove(v.id)
            v.close()
        }
    }

    @Synchronized
    fun get(vaultId: String): Vault? = open[vaultId]?.takeIf { !it.isClosed }

    /** Fecha tudo imediatamente (autodestruição). */
    @Synchronized
    fun closeAll() {
        open.values.forEach { it.close() }
        open.clear()
    }
}
