package com.pereiranord.book.core.files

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
    SIMILAR("Parecidos", "Mesma imagem ou vídeo em outra qualidade, tamanho ou brilho, com pequeno corte ou barras (ex.: cópia do WhatsApp). Confira antes de apagar."),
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
 * 2. Parecidos: compara a "impressão visual" (dois hashes de brilho, horizontal e vertical) da miniatura
 *    de cada foto e vídeo, depois de cortar barras lisas das bordas; vídeos também precisam ter quase a
 *    mesma duração. Pega cópias recomprimidas, redimensionadas, com brilho/contraste mexido, pequeno corte
 *    ou barras pretas.
 * 3. Mesmo nome: "arquivo.pdf" e "arquivo (1).pdf" com tamanho quase igual (documentos, áudios e outros).
 * SHA-256 e impressão visual ficam guardados no índice (criptografado): as próximas análises são rápidas.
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
        val computedSig = HashMap<String, String>()
        val exact = exactGroups(vault, items, computedSha) { done, total, name -> _state.value = State.Hashing(1, 3, "Arquivos idênticos", done, total, name) }
        val inExact = exact.flatMap { g -> g.items.map { it.id } }.toSet()
        // A cópia principal de cada grupo de idênticos também entra nos parecidos: assim uma cópia do
        // WhatsApp de uma foto que tem cópia exata ainda é encontrada.
        val reps = exact.map { suggestKeep(it, vault.index.value.albums).id }.toSet()
        val similar = if (coroutineContext.isActive) similarGroups(vault, items.filter { it.id !in inExact || it.id in reps }, computedSig) { done, total, name ->
            _state.value = State.Hashing(2, 3, "Fotos e vídeos parecidos", done, total, name)
        } else emptyList()
        val used = inExact + similar.flatMap { g -> g.items.map { it.id } }
        _state.value = State.Hashing(3, 3, "Nomes repetidos", 0, 1, "")
        val byName = nameGroups(items.filter { it.id !in used }) { it.sig?.takeIf { s -> s.startsWith(SIG_VERSION) } ?: computedSig[it.id] }
        if ((computedSha.isNotEmpty() || computedSig.isNotEmpty()) && !vault.isClosed) {
            runCatching {
                vault.update { idx ->
                    idx.copy(items = idx.items.map { it0 ->
                        var x = it0
                        computedSha[x.id]?.let { h -> x = x.copy(sha256 = h) }
                        computedSig[x.id]?.let { s -> x = x.copy(sig = s) }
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

    /** Versão da impressão visual guardada no índice: se o cálculo mudar, as antigas são refeitas. */
    private const val SIG_VERSION = "2:"
    /** Imagem com pouco detalhe (página de texto, parede, tela escura): não entra nos parecidos. */
    internal const val NO_DETAIL = SIG_VERSION + "-"

    // Limites calibrados com fotos reais e sintéticas, documentos e prints de tela. Cópias pelo WhatsApp,
    // redimensionadas, recomprimidas, com brilho/contraste/saturação mexidos, corte de ~3% ou barras pretas
    // ficaram abaixo; fotos diferentes, acima (nenhum falso positivo em ~73 mil pares de fotos).
    internal const val PHOTO_MAX_DIST = 16
    internal const val VIDEO_MAX_DIST = 20
    private const val MIN_DETAIL = 10.0

    private suspend fun similarGroups(vault: Vault, items: List<VaultItem>, computed: HashMap<String, String>, progress: (Long, Long, String) -> Unit): List<VaultDupGroup> {
        val media = items.filter { (it.kind == ItemKind.PHOTO || it.kind == ItemKind.VIDEO) && it.hasThumb }
        val total = media.size.toLong().coerceAtLeast(1)
        val sigs = HashMap<String, LongArray>()
        media.forEachIndexed { i, item ->
            if (!coroutineContext.isActive) return emptyList()
            if (i % 10 == 0) progress(i.toLong(), total, item.name)
            val s = item.sig?.takeIf { it.startsWith(SIG_VERSION) } ?: computed[item.id]
                ?: vault.readThumb(item.id)?.let { signatureOf(it) }?.also { computed[item.id] = it }
            parseSig(s)?.let { sigs[item.id] = it }
        }
        progress(total, total, "")
        val groups = ArrayList<VaultDupGroup>()
        val ctx = coroutineContext
        for (kind in listOf(ItemKind.PHOTO, ItemKind.VIDEO)) {
            val list = media.filter { it.kind == kind && sigs.containsKey(it.id) }.sortedByDescending { it.size }
            val hs = LongArray(list.size) { sigs.getValue(list[it].id)[0] }
            val vs = LongArray(list.size) { sigs.getValue(list[it].id)[1] }
            val ds = LongArray(list.size) { list[it].durationMs }
            similarClusters(hs, vs, ds, photo = kind == ItemKind.PHOTO) { a ->
                progress(total, total, "Comparando ${a + 1} de ${list.size}"); ctx.isActive
            }.forEach { idx ->
                val group = idx.map { list[it] }
                groups += VaultDupGroup("sim-" + group.joinToString("-") { it.id.take(6) }, MatchKind.SIMILAR, group)
            }
        }
        return groups
    }

    /**
     * Agrupa por impressão visual ([hs]/[vs]: hashes; [ds]: durações, para vídeos). A lista vem do MAIOR
     * para o menor: o primeiro de cada grupo é a referência e só entra quem é parecido com ele. Assim
     * não há efeito cadeia (A parecido com B e B com C não junta A e C se A e C forem diferentes).
     * [tick] é chamado a cada 200 itens e devolve false para parar. Arrays simples: com dezenas de
     * milhares de fotos, a comparação par a par precisa ser rápida.
     */
    internal fun similarClusters(hs: LongArray, vs: LongArray, ds: LongArray, photo: Boolean, tick: (Int) -> Boolean = { true }): List<IntArray> {
        val n = hs.size
        val max = if (photo) PHOTO_MAX_DIST else VIDEO_MAX_DIST
        val taken = BooleanArray(n)
        val out = ArrayList<IntArray>()
        for (a in 0 until n) {
            if (a % 200 == 0 && !tick(a)) return out
            if (taken[a]) continue
            var members: ArrayList<Int>? = null
            val ha = hs[a]; val va = vs[a]
            for (b in a + 1 until n) {
                if (taken[b]) continue
                if (java.lang.Long.bitCount(ha xor hs[b]) + java.lang.Long.bitCount(va xor vs[b]) > max) continue
                if (!photo && kotlin.math.abs(ds[a] - ds[b]) > maxOf(1500L, maxOf(ds[a], ds[b]) / 33)) continue
                if (members == null) members = arrayListOf(a)
                members += b
                taken[b] = true
            }
            if (members != null) { taken[a] = true; out += members.toIntArray() }
        }
        return out
    }

    /** Impressão visual de uma miniatura JPEG (ou [NO_DETAIL]); null se não der para ler. */
    internal fun signatureOf(jpeg: ByteArray): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 128) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        signature(IntArray(px.size) { lum(px[it]) }, w, h)
    }.getOrNull()

    /**
     * Impressão visual de uma imagem em tons de cinza (0..255, [w]×[h], linha a linha):
     * 1. corta barras lisas nas bordas (foto com faixas pretas, print com fundo liso);
     * 2. tira a média do brilho em grades 9×8 e 8×9;
     * 3. cada bit diz se uma célula é mais clara que a vizinha (64 bits na horizontal + 64 na vertical).
     * Imagens quase sem detalhe na horizontal viram [NO_DETAIL]: nelas os bits são ruído e páginas de
     * texto diferentes pareceriam iguais.
     */
    internal fun signature(lum: IntArray, w: Int, h: Int): String {
        val box = trimBox(lum, w, h)
        val gh = grid(lum, w, box, 9, 8)
        val gv = grid(lum, w, box, 8, 9)
        var detail = 0.0
        var hb = 0L
        var vb = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            val a = gh[y * 9 + x]; val b = gh[y * 9 + x + 1]
            detail += kotlin.math.abs(a - b)
            if (a > b) hb = hb or (1L shl bit)
            if (gv[y * 8 + x] > gv[(y + 1) * 8 + x]) vb = vb or (1L shl bit)
            bit++
        }
        if (detail / 64 < MIN_DETAIL) return NO_DETAIL
        return SIG_VERSION + java.lang.Long.toHexString(hb) + ":" + java.lang.Long.toHexString(vb)
    }

    /** Diferença entre duas impressões (bits diferentes, 0..128), ou null se alguma não serve. */
    internal fun distance(a: String?, b: String?): Int? {
        val x = parseSig(a) ?: return null
        val y = parseSig(b) ?: return null
        return java.lang.Long.bitCount(x[0] xor y[0]) + java.lang.Long.bitCount(x[1] xor y[1])
    }

    internal fun parseSig(s: String?): LongArray? {
        if (s == null || !s.startsWith(SIG_VERSION) || s == NO_DETAIL) return null
        val parts = s.substring(SIG_VERSION.length).split(':')
        if (parts.size != 2) return null
        return runCatching { longArrayOf(java.lang.Long.parseUnsignedLong(parts[0], 16), java.lang.Long.parseUnsignedLong(parts[1], 16)) }.getOrNull()
    }

    /** Retângulo [esq, topo, dir, base) sem as faixas lisas das bordas (no máximo 1/3 de cada lado). */
    private fun trimBox(lum: IntArray, w: Int, h: Int): IntArray {
        val border = IntArray(2 * w + 2 * h)
        var k = 0
        for (x in 0 until w) { border[k++] = lum[x]; border[k++] = lum[(h - 1) * w + x] }
        for (y in 0 until h) { border[k++] = lum[y * w]; border[k++] = lum[y * w + w - 1] }
        border.sort()
        val ref = border[border.size / 2]
        fun flat(x0: Int, x1: Int, y0: Int, y1: Int): Boolean {
            var n = 0; var s = 0.0; var s2 = 0.0
            for (y in y0 until y1) for (x in x0 until x1) { val v = lum[y * w + x].toDouble(); s += v; s2 += v * v; n++ }
            if (n == 0) return false
            val mean = s / n
            return s2 / n - mean * mean < 36.0 && kotlin.math.abs(mean - ref) < 18
        }
        var t = 0; var b = h; var l = 0; var r = w
        while (t < h / 3 && flat(l, r, t, t + 1)) t++
        while (b > h - h / 3 && flat(l, r, b - 1, b)) b--
        while (l < w / 3 && flat(l, l + 1, t, b)) l++
        while (r > w - w / 3 && flat(r - 1, r, t, b)) r--
        return if ((b - t).toLong() * (r - l) * 4 < w.toLong() * h) intArrayOf(0, 0, w, h) else intArrayOf(l, t, r, b)
    }

    /** Média do brilho em [gw]×[gh] células dentro de [box]. */
    private fun grid(lum: IntArray, w: Int, box: IntArray, gw: Int, gh: Int): DoubleArray {
        val l = box[0]; val t = box[1]; val cw = box[2] - l; val ch = box[3] - t
        val out = DoubleArray(gw * gh)
        for (cy in 0 until gh) {
            val y0 = t + cy * ch / gh
            val y1 = maxOf(t + (cy + 1) * ch / gh, y0 + 1)
            for (cx in 0 until gw) {
                val x0 = l + cx * cw / gw
                val x1 = maxOf(l + (cx + 1) * cw / gw, x0 + 1)
                var sum = 0L
                for (y in y0 until y1) { val row = y * w; for (x in x0 until x1) sum += lum[row + x] }
                out[cy * gw + cx] = sum.toDouble() / ((y1 - y0) * (x1 - x0))
            }
        }
        return out
    }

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

    /** Até quantos bits (de 128) fotos de mesmo nome podem diferir na impressão visual. */
    private const val NAME_VISUAL_MAX = 32

    /**
     * Grupos de mesmo nome (sem as marcas de cópia) com tamanhos até 10% diferentes. Fotos e vídeos com
     * impressão visual ([sig]) também precisam se parecer um pouco com o maior do grupo: assim dois
     * "image.jpg" diferentes não viram repetidos só pelo nome.
     */
    internal fun <T> nameClusters(items: List<T>, name: (T) -> String, size: (T) -> Long, sig: (T) -> String? = { null }): List<List<T>> {
        val out = ArrayList<List<T>>()
        fun flush(cluster: List<T>) {
            if (cluster.size < 2) return
            val bySize = cluster.sortedByDescending(size)
            val ref = sig(bySize.first())
            val kept = bySize.filterIndexed { i, x -> i == 0 || (distance(ref, sig(x)) ?: 0) <= NAME_VISUAL_MAX }
            if (kept.size > 1) out += kept
        }
        items.filter { size(it) > 0 }.groupBy { nameKey(name(it)) }.values.filter { it.size > 1 }.forEach { same ->
            val sorted = same.sortedBy(size)
            var cluster = mutableListOf(sorted.first())
            for (i in 1 until sorted.size) {
                val cur = sorted[i]
                if (size(cur) - size(cluster.last()) <= maxOf(4096L, size(cur) / 10)) cluster.add(cur) else { flush(cluster); cluster = mutableListOf(cur) }
            }
            flush(cluster)
        }
        return out
    }

    internal fun nameGroups(items: List<VaultItem>, sig: (VaultItem) -> String? = { null }): List<VaultDupGroup> =
        nameClusters(items, { it.name }, { it.size }, sig).map { c ->
            VaultDupGroup("name-" + c.joinToString("-") { it.id.take(6) }, MatchKind.NAME, c)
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
