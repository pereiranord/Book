package com.pereiranord.book.core.files

import com.pereiranord.book.core.vault.Album
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Itens do cofre com conteúdo idêntico (mesmo SHA-256), mesmo com nomes diferentes. */
data class VaultDupGroup(val hash: String, val size: Long, val items: List<VaultItem>) {
    /** Espaço liberado mantendo só uma cópia. */
    val wasted: Long get() = size * (items.size - 1)
}

/**
 * Analisador de duplicados DENTRO do cofre (galeria trancada).
 * 1. Só itens com o mesmo tamanho podem ser iguais.
 * 2. Compara um resumo rápido (64 KB do começo + 64 KB do fim, descriptografados na memória).
 * 3. Nos que empatam, calcula o SHA-256 do conteúdo inteiro, descriptografando em fluxo.
 * O SHA-256 fica guardado no índice (que é criptografado), então as próximas análises são rápidas.
 * Nada é descriptografado para o disco.
 */
object VaultScanner {
    sealed interface State {
        data object Idle : State
        data class Hashing(val done: Long, val total: Long, val current: String) : State
        data class Ready(val vaultId: String, val groups: List<VaultDupGroup>, val scanned: Int, val at: Long) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun cancel() { job?.cancel(); job = null; if (_state.value !is State.Ready) _state.value = State.Idle }

    fun reset(vaultId: String) {
        // Resultado de outro cofre (ex.: cofre falso) nunca aparece aqui.
        val s = _state.value
        if (s is State.Ready && s.vaultId != vaultId) _state.value = State.Idle
    }

    fun scan(scope: CoroutineScope, vault: Vault) {
        if (job?.isActive == true) return
        if (!VaultRegistry.retain(vault)) return
        job = scope.launch(Dispatchers.IO) {
            try {
                val groups = findDuplicates(vault)
                if (isActive) _state.value = State.Ready(vault.id, groups, vault.index.value.live.size, System.currentTimeMillis())
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                VaultRegistry.release(vault)
            }
        }
    }

    internal suspend fun findDuplicates(vault: Vault): List<VaultDupGroup> {
        val items = vault.index.value.live.filterNot(com.pereiranord.book.core.vault.DecoyFacade::isFacade)
        val bySize = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { g -> g.filter { it.sha256 == null }.sumOf { it.size } }.coerceAtLeast(1)
        var done = 0L
        val computed = HashMap<String, String>()
        val groups = ArrayList<VaultDupGroup>()
        for (sameSize in bySize) {
            if (!coroutineContext.isActive) break
            // Resumo rápido de todos do mesmo tamanho; só quem empata segue para o SHA-256 completo.
            val quick = sameSize.associate { it.id to (runCatching { quickHash(vault, it) }.getOrNull() ?: it.id) }
            for (sub in sameSize.groupBy { quick[it.id] }.values.filter { it.size > 1 }) {
                for (item in sub) {
                    if (!coroutineContext.isActive) break
                    if (item.sha256 != null || computed.containsKey(item.id)) continue
                    _state.value = State.Hashing(done, total, item.name)
                    val h = runCatching { fullHash(vault, item) { n -> done += n; _state.value = State.Hashing(done, total, item.name) } }.getOrNull() ?: continue
                    computed[item.id] = h
                }
                sub.groupBy { computed[it.id] ?: it.sha256 }.forEach { (h, list) ->
                    if (h != null && list.size > 1) groups += VaultDupGroup(h, list.first().size, list.sortedBy { it.addedAt })
                }
            }
        }
        if (computed.isNotEmpty() && !vault.isClosed) {
            runCatching { vault.update { idx -> idx.copy(items = idx.items.map { computed[it.id]?.let { h -> it.copy(sha256 = h) } ?: it }) } }
        }
        return groups.sortedByDescending { it.wasted }
    }

    private fun quickHash(vault: Vault, item: VaultItem): String {
        val md = MessageDigest.getInstance("SHA-256")
        vault.openBlobSeekable(item.id).use { ch ->
            val buf = ByteBuffer.allocate(64 * 1024)
            fun readAt(pos: Long) {
                buf.clear(); ch.position(pos)
                while (buf.hasRemaining()) { if (ch.read(buf) <= 0) break }
                buf.flip(); md.update(buf)
            }
            readAt(0)
            if (item.size > 128 * 1024) readAt(item.size - 64 * 1024)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fullHash(vault: Vault, item: VaultItem, progress: (Long) -> Unit): String {
        val md = MessageDigest.getInstance("SHA-256")
        vault.openBlobStream(item.id).use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
                val n = input.read(buf); if (n < 0) break
                md.update(buf, 0, n); progress(n.toLong())
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Depois de mover itens para a lixeira: tira eles dos resultados. */
    fun removed(ids: Set<String>) {
        val r = _state.value as? State.Ready ?: return
        _state.value = r.copy(groups = r.groups.mapNotNull { g -> g.items.filter { it.id !in ids }.takeIf { it.size > 1 }?.let { g.copy(items = it) } })
    }

    /**
     * Sugestão de cópia principal: a favorita; senão a que está num álbum; senão a mais antiga
     * no cofre (provavelmente a original). As outras ficam pré-selecionadas.
     */
    fun suggestKeep(g: VaultDupGroup, albums: List<Album>): VaultItem {
        val albumIds = albums.map { it.id }.toSet()
        return g.items.firstOrNull { it.favorite } ?: g.items.firstOrNull { it.albumId in albumIds } ?: g.items.minBy { it.addedAt }
    }
}
