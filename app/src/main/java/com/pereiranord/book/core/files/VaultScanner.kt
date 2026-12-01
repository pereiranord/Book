package com.pereiranord.book.core.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pereiranord.book.core.vault.Album
import com.pereiranord.book.core.vault.DecoyFacade
import com.pereiranord.book.core.vault.ItemKind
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

/** Como os arquivos do grupo foram considerados repetidos. */
enum class MatchKind(val label: String, val explain: String) {
    EXACT("Idênticos", "Conteúdo exatamente igual (SHA-256), mesmo com nomes diferentes."),
    SIMILAR("Parecidos", "Mesma imagem ou vídeo em outra qualidade, tamanho ou compressão (ex.: cópia que passou pelo WhatsApp)."),
    NAME("Mesmo nome", "Mesmo nome (ou cópia como \"(1)\") e tamanho quase igual."),
}

/** Itens do cofre repetidos. [hash] é a chave do grupo. */
data class VaultDupGroup(val hash: String, val kind: MatchKind, val items: List<VaultItem>) {
    /** Tamanho do maior arquivo do grupo (nos idênticos, todos têm o mesmo). */
    val size: Long get() = items.maxOf { it.size }
    /** Espaço liberado mantendo só uma cópia (a maior, nos parecidos). */
    val wasted: Long get() = items.sumOf { it.size } - items.maxOf { it.size }
}

/**
 * Analisador de repetidos DENTRO do cofre (galeria trancada). Passa por TODOS os arquivos, em 3 etapas:
 * 1. Idênticos: mesmo tamanho → resumo rápido (64 KB do começo e do fim) → SHA-256 completo.
 *    (Arquivos de tamanhos diferentes não podem ser idênticos; por isso só os que empatam são lidos inteiros.)
 * 2. Parecidos: compara a "impressão visual" (dHash) da miniatura de cada foto e vídeo; vídeos também
 *    precisam ter quase a mesma duração. Pega cópias recomprimidas, redimensionadas ou em outro formato.
 * 3. Mesmo nome: "arquivo.pdf" e "arquivo (1).pdf" com tamanho quase igual (documentos, áudios e outros).
 * SHA-256 e dHash ficam guardados no índice (criptografado): as próximas análises são rápidas.
 * Nada é descriptografado para o disco.
 */
object VaultScanner {
    sealed interface State {
        data object Idle : State
        data class Hashing(val step: Int, val steps: Int, val phase: String, val done: Long, val total: Long, val current: String) : State
        data class Ready(val vaultId: String, val groups: List<VaultDupGroup>, val scanned: Int, val scannedBytes: Long, val readFully: Long, val at: Long) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun cancel() { job?.cancel(); job = null; if (_state.value !is State.Ready) _state.value = State.Idle }

    fun reset(vaultId: String) {
        val s = _state.value
        if (s is State.Ready && s.vaultId != vaultId) _state.value = State.Idle
    }

    fun scan(scope: CoroutineScope, vault: Vault) {
        if (job?.isActive == true) return
        if (!VaultRegistry.retain(vault)) return
        job = scope.launch(Dispatchers.IO) {
            try {
                val r = analyze(vault)
                if (isActive) _state.value = r
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                VaultRegistry.release(vault)
            }
        }
    }

    private suspend fun analyze(vault: Vault): State.Ready {
        val items = vault.index.value.live.filterNot(DecoyFacade::isFacade)
        val computedSha = HashMap<String, String>()
        val computedDhash = HashMap<String, Long>()
        val exact = exactGroups(vault, items, computedSha) { done, total, name -> _state.value = State.Hashing(1, 3, "Arquivos idênticos", done, total, name) }
        val inExact = exact.flatMap { g -> g.items.map { it.id } }.toSet()
        val similar = if (coroutineContext.isActive) similarGroups(vault, items.filter { it.id !in inExact }, computedDhash) { done, total, name ->
            _state.value = State.Hashing(2, 3, "Fotos e vídeos parecidos", done, total, name)
        } else emptyList()
        val used = inExact + similar.flatMap { g -> g.items.map { it.id } }
        _state.value = State.Hashing(3, 3, "Nomes repetidos", 0, 1, "")
        val byName = nameGroups(items.filter { it.id !in used })
        if ((computedSha.isNotEmpty() || computedDhash.isNotEmpty()) && !vault.isClosed) {
            runCatching {
                vault.update { idx ->
                    idx.copy(items = idx.items.map { it0 ->
                        var x = it0
                        computedSha[x.id]?.let { h -> x = x.copy(sha256 = h) }
                        computedDhash[x.id]?.let { h -> x = x.copy(dhash = h) }
                        x
                    })
                }
            }
        }
        val readFully = items.filter { computedSha.containsKey(it.id) }.sumOf { it.size }
        val groups = (exact + similar + byName).sortedWith(compareBy<VaultDupGroup> { it.kind.ordinal }.thenByDescending { it.wasted })
        return State.Ready(vault.id, groups, items.size, items.sumOf { it.size }, readFully, System.currentTimeMillis())
    }

    // ---------- 1. Idênticos ----------

    internal suspend fun findDuplicates(vault: Vault): List<VaultDupGroup> {
        val computed = HashMap<String, String>()
        val groups = exactGroups(vault, vault.index.value.live.filterNot(DecoyFacade::isFacade), computed) { _, _, _ -> }
        if (computed.isNotEmpty()) vault.update { idx -> idx.copy(items = idx.items.map { computed[it.id]?.let { h -> it.copy(sha256 = h) } ?: it }) }
        return groups
    }

    private suspend fun exactGroups(vault: Vault, items: List<VaultItem>, computed: HashMap<String, String>, progress: (Long, Long, String) -> Unit): List<VaultDupGroup> {
        val bySize = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { g -> g.filter { it.sha256 == null }.sumOf { it.size } }.coerceAtLeast(1)
        var done = 0L
        val groups = ArrayList<VaultDupGroup>()
        progress(0, total, "")
        for (sameSize in bySize) {
            if (!coroutineContext.isActive) break
            val quick = sameSize.associate { it.id to (runCatching { quickHash(vault, it) }.getOrNull() ?: it.id) }
            for (sub in sameSize.groupBy { quick[it.id] }.values.filter { it.size > 1 }) {
                for (item in sub) {
                    if (!coroutineContext.isActive) break
                    if (item.sha256 != null || computed.containsKey(item.id)) continue
                    progress(done, total, item.name)
                    val h = runCatching { fullHash(vault, item) { n -> done += n; progress(done, total, item.name) } }.getOrNull() ?: continue
                    computed[item.id] = h
                }
                sub.groupBy { computed[it.id] ?: it.sha256 }.forEach { (h, list) ->
                    if (h != null && list.size > 1) groups += VaultDupGroup(h, MatchKind.EXACT, list.sortedBy { it.addedAt })
                }
            }
        }
        return groups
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

    // ---------- 2. Parecidos (fotos e vídeos) ----------

    private const val PHOTO_THRESHOLD = 7
    private const val VIDEO_THRESHOLD = 8

    private suspend fun similarGroups(vault: Vault, items: List<VaultItem>, computed: HashMap<String, Long>, progress: (Long, Long, String) -> Unit): List<VaultDupGroup> {
        val media = items.filter { (it.kind == ItemKind.PHOTO || it.kind == ItemKind.VIDEO) && it.hasThumb }
        val total = media.size.toLong().coerceAtLeast(1)
        val hashes = HashMap<String, Long>()
        media.forEachIndexed { i, item ->
            if (!coroutineContext.isActive) return emptyList()
            if (i % 10 == 0) progress(i.toLong(), total, item.name)
            val h = item.dhash ?: computed[item.id] ?: vault.readThumb(item.id)?.let { dHash(it) }?.also { computed[item.id] = it }
            if (h != null && java.lang.Long.bitCount(h) in 4..60) hashes[item.id] = h // ignora imagens quase lisas (tela preta etc.)
        }
        progress(total, total, "")
        val groups = ArrayList<VaultDupGroup>()
        for (kind in listOf(ItemKind.PHOTO, ItemKind.VIDEO)) {
            val list = media.filter { it.kind == kind && hashes.containsKey(it.id) }
            val parent = IntArray(list.size) { it }
            fun find(x: Int): Int { var r = x; while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }; return r }
            for (a in list.indices) {
                if (a % 200 == 0 && !coroutineContext.isActive) return groups
                val ha = hashes.getValue(list[a].id)
                for (b in a + 1 until list.size) {
                    val dist = java.lang.Long.bitCount(ha xor hashes.getValue(list[b].id))
                    val ok = if (kind == ItemKind.PHOTO) dist <= PHOTO_THRESHOLD else {
                        val da = list[a].durationMs; val db = list[b].durationMs
                        dist <= VIDEO_THRESHOLD && kotlin.math.abs(da - db) <= maxOf(1500L, maxOf(da, db) / 33)
                    }
                    if (ok) { val ra = find(a); val rb = find(b); if (ra != rb) parent[ra] = rb }
                }
            }
            list.indices.groupBy { find(it) }.values.filter { it.size > 1 }.forEach { idxs ->
                val members = idxs.map { list[it] }.sortedByDescending { it.size }
                groups += VaultDupGroup("sim-" + members.joinToString("-") { it.id.take(6) }, MatchKind.SIMILAR, members)
            }
        }
        return groups
    }

    /** dHash 64 bits: compara o brilho de pixels vizinhos numa versão 9×8 da imagem. */
    internal fun dHash(jpeg: ByteArray): Long? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 32) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val small = Bitmap.createScaledBitmap(bmp, 9, 8, true)
        var h = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (lum(small.getPixel(x, y)) > lum(small.getPixel(x + 1, y))) h = h or (1L shl bit)
            bit++
        }
        if (small !== bmp) small.recycle()
        bmp.recycle()
        h
    }.getOrNull()

    private fun lum(c: Int): Int = ((c shr 16 and 0xff) * 299 + (c shr 8 and 0xff) * 587 + (c and 0xff) * 114) / 1000

    // ---------- 3. Mesmo nome ----------

    private val copySuffix = Regex("""(\s*\(\d+\)|\s*-\s*(c[oó]pia|copy)(\s*\(?\d+\)?)?|\s+(c[oó]pia|copy)(\s*\d+)?)$""", RegexOption.IGNORE_CASE)
    private val copyPrefix = Regex("""^(c[oó]pia de|copy of)\s+""", RegexOption.IGNORE_CASE)

    /** "Relatório (1).pdf", "Relatório - Cópia.pdf" e "relatório.pdf" viram a mesma chave. */
    internal fun nameKey(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        var base = name.substringBeforeLast('.', name).trim()
        base = copyPrefix.replace(base, "")
        repeat(2) { base = copySuffix.replace(base, "").trim() }
        return base.lowercase() + "." + ext
    }

    internal fun nameGroups(items: List<VaultItem>): List<VaultDupGroup> {
        val groups = ArrayList<VaultDupGroup>()
        items.filter { it.size > 0 }.groupBy { nameKey(it.name) }.values.filter { it.size > 1 }.forEach { same ->
            // Dentro do mesmo nome, só junta tamanhos com até 10% de diferença.
            val sorted = same.sortedBy { it.size }
            var cluster = mutableListOf(sorted.first())
            fun flush() { if (cluster.size > 1) groups += VaultDupGroup("name-" + cluster.joinToString("-") { it.id.take(6) }, MatchKind.NAME, cluster.sortedByDescending { it.size }) }
            for (i in 1 until sorted.size) {
                val prev = cluster.last(); val cur = sorted[i]
                if (cur.size - prev.size <= maxOf(4096L, cur.size / 10)) cluster.add(cur) else { flush(); cluster = mutableListOf(cur) }
            }
            flush()
        }
        return groups
    }

    /** Depois de mover itens para a lixeira: tira eles dos resultados. */
    fun removed(ids: Set<String>) {
        val r = _state.value as? State.Ready ?: return
        _state.value = r.copy(groups = r.groups.mapNotNull { g -> g.items.filter { it.id !in ids }.takeIf { it.size > 1 }?.let { g.copy(items = it) } })
    }

    /**
     * Cópia principal sugerida (nunca é apagada): a favorita; nos idênticos, a que está num álbum
     * ou a mais antiga; nos parecidos e de mesmo nome, a de MAIOR tamanho (melhor qualidade).
     */
    fun suggestKeep(g: VaultDupGroup, albums: List<Album>): VaultItem {
        g.items.firstOrNull { it.favorite }?.let { return it }
        return when (g.kind) {
            MatchKind.EXACT -> {
                val albumIds = albums.map { it.id }.toSet()
                g.items.firstOrNull { it.albumId in albumIds } ?: g.items.minBy { it.addedAt }
            }
            else -> g.items.maxWith(compareBy<VaultItem> { it.size }.thenBy { -it.addedAt })
        }
    }
}
