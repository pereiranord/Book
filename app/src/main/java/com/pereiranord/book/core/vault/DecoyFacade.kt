package com.pereiranord.book.core.vault

import android.content.Context
import com.pereiranord.book.core.crypto.Rand
import java.io.File

/**
 * Arquivo de fachada do cofre falso.
 *
 * Quem olha Configurações → Apps → Book vê quanto espaço o app ocupa (o cofre verdadeiro). Para o
 * cofre falso não parecer "vazio demais", ele mostra um arquivo com nome de algo grande (ex.:
 * "18 aplicativos.zip") e exatamente esse tamanho. O arquivo não existe de verdade (não ocupa
 * nada); ao tentar abrir, o app mostra um erro de arquivo corrompido e fecha.
 *
 * O nome fica guardado no próprio cofre falso (criptografado com a chave dele). Se alguém apagar
 * o arquivo, ele volta na próxima vez que o cofre falso abrir.
 */
object DecoyFacade {
    private const val MARK = "facade"
    const val DEFAULT_NAME = "18 aplicativos.zip"

    fun isFacade(item: VaultItem) = item.extra[MARK] == "1"

    /** Liga/desliga ou renomeia a fachada a partir do cofre VERDADEIRO (que conhece a chave do falso). */
    suspend fun configure(context: Context, real: Vault, name: String?) {
        check(!real.isDecoy)
        val refs = real.index.value.slots ?: return
        val key = refs.decoyKey ?: return
        val dv = VaultRegistry.acquire(SlotPayload(refs.decoyId ?: Rand.hex(16), key, SlotPayload.ROLE_DECOY, refs.decoy ?: -1))
        try {
            dv.security.update { it.copy(facadeName = name?.trim()?.takeIf { n -> n.isNotEmpty() }) }
            refresh(context, dv)
        } finally {
            VaultRegistry.release(dv)
        }
    }

    /** Nome atual da fachada (lido do cofre falso pelo verdadeiro), ou null se desligada. */
    fun currentName(real: Vault): String? {
        val refs = real.index.value.slots ?: return null
        val key = refs.decoyKey ?: return null
        val dv = VaultRegistry.acquire(SlotPayload(refs.decoyId ?: Rand.hex(16), key, SlotPayload.ROLE_DECOY, refs.decoy ?: -1))
        return try { dv.security.value.value.facadeName } finally { VaultRegistry.release(dv) }
    }

    /** Ao abrir o cofre falso: cria/atualiza a fachada com o tamanho que o Book ocupa agora. */
    suspend fun refresh(context: Context, decoy: Vault) {
        if (!decoy.isDecoy) return
        val name = decoy.security.value.value.facadeName
        val idx = decoy.index.value
        val current = idx.items.filter(::isFacade)
        if (name == null) {
            if (current.isNotEmpty()) decoy.update { i -> i.copy(items = i.items.filterNot(::isFacade)) }
            return
        }
        val ownBytes = idx.items.filterNot(::isFacade).sumOf { it.size }
        val size = (appDataBytes(context) - ownBytes).coerceAtLeast(64L * 1024 * 1024)
        val existing = current.firstOrNull()
        val item = (existing ?: VaultItem(
            id = Rand.hex(16), name = name, mime = "application/zip", kind = ItemKind.OTHER, size = size,
            addedAt = System.currentTimeMillis() - 1000L * 60 * 60 * 24 * (20 + Rand.int(60)), extra = mapOf(MARK to "1"),
        )).copy(name = name, size = size, trashedAt = null)
        if (existing == item && current.size == 1) return
        decoy.update { i -> i.copy(items = i.items.filterNot(::isFacade) + item) }
    }

    /** Quanto o Book ocupa no celular (o que aparece em Configurações → Apps → Book). */
    fun appDataBytes(context: Context): Long {
        val roots = listOfNotNull(context.dataDir, context.externalCacheDir) + context.getExternalFilesDirs(null).filterNotNull()
        return roots.distinct().sumOf { dirSize(it) }
    }

    private fun dirSize(f: File): Long {
        var total = 0L
        val stack = ArrayDeque<File>().apply { add(f) }
        while (stack.isNotEmpty()) {
            val d = stack.removeLast()
            val children = d.listFiles() ?: continue
            for (c in children) if (c.isDirectory) stack.add(c) else total += c.length()
        }
        return total
    }
}
