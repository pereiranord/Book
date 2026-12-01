package com.pereiranord.book.core.files

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.webkit.MimeTypeMap
import com.pereiranord.book.core.media.ThumbnailMaker
import com.pereiranord.book.core.vault.ItemKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

enum class FileCategory(val label: String) { IMAGE("Imagens"), VIDEO("Vídeos"), AUDIO("Áudios"), DOCUMENT("Documentos"), OTHER("Outros") }

data class FoundFile(val path: String, val name: String, val size: Long, val modified: Long, val category: FileCategory, val ext: String) {
    val folder: String get() = path.substringBeforeLast('/')
    val mime: String? get() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
}

/** Arquivos repetidos do celular. [hash] é a chave do grupo; [kind] diz como foram considerados repetidos. */
data class DupGroup(val hash: String, val kind: MatchKind, val files: List<FoundFile>) {
    val category: FileCategory get() = files.first().category
    /** Tamanho do maior arquivo do grupo (nos idênticos, todos têm o mesmo). */
    val size: Long get() = files.maxOf { it.size }
    /** Espaço liberado mantendo só uma cópia (a maior, nos parecidos). */
    val wasted: Long get() = files.sumOf { it.size } - size
}

data class StorageInfo(val total: Long, val free: Long) { val used: Long get() = total - free }

/**
 * Motor do gerenciador de arquivos do CELULAR (o do cofre é o [VaultScanner]).
 * 1. Lista os arquivos do armazenamento (precisa de "acesso a todos os arquivos").
 * 2. Procura repetidos em 3 etapas, como no cofre:
 *    - idênticos: mesmo tamanho → resumo rápido (começo + fim) → SHA-256 completo;
 *    - fotos e vídeos parecidos: mesma impressão visual da miniatura (ver [VaultScanner.signature]);
 *    - mesmo nome ("foto (1).jpg") com tamanho quase igual.
 * As impressões visuais ficam só na memória (não grava a lista de arquivos do celular em lugar nenhum).
 * Nada é apagado sem você selecionar e confirmar.
 */
object FileScanner {
    sealed interface State {
        data object Idle : State
        data class Listing(val files: Int) : State
        data class Hashing(val step: Int, val steps: Int, val phase: String, val done: Long, val total: Long, val current: String) : State
        data class Ready(val files: List<FoundFile>, val groups: List<DupGroup>, val duplicatesSearched: Boolean, val readFully: Long, val at: Long) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun root(): File = Environment.getExternalStorageDirectory()

    fun hasAccess(c: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun storage(): StorageInfo = runCatching { StatFs(root().path).let { StorageInfo(it.totalBytes, it.availableBytes) } }.getOrDefault(StorageInfo(0, 0))

    fun categoryOf(name: String): FileCategory {
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        return when (ItemKind.fromMime(mime, name)) {
            ItemKind.PHOTO -> FileCategory.IMAGE
            ItemKind.VIDEO -> FileCategory.VIDEO
            ItemKind.AUDIO -> FileCategory.AUDIO
            ItemKind.DOCUMENT -> FileCategory.DOCUMENT
            ItemKind.OTHER -> FileCategory.OTHER
        }
    }

    fun cancel() { job?.cancel(); job = null; if (_state.value !is State.Ready) _state.value = State.Idle }

    /** Lista tudo e (se [findDuplicates]) procura repetidos. */
    fun scan(scope: CoroutineScope, findDuplicates: Boolean) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            runCatching {
                val files = listAll()
                val r = if (findDuplicates) findAll(files) else Found(emptyList(), 0)
                if (isActive) _state.value = State.Ready(files, r.groups, findDuplicates, r.readFully, System.currentTimeMillis())
            }.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) _state.value = State.Failed(e.message ?: e.javaClass.simpleName) }
        }
    }

    private suspend fun listAll(): List<FoundFile> {
        val out = ArrayList<FoundFile>(4096)
        val stack = ArrayDeque<File>()
        stack.addLast(root())
        val skip = setOf("${root().path}/Android/data", "${root().path}/Android/obb")
        while (stack.isNotEmpty()) {
            if (!coroutineContext.isActive) return out
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (f in children) {
                // Pastas ocultas (.thumbnails, .trash…) são caches do sistema e de apps.
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) { if (f.path !in skip) stack.addLast(f); continue }
                val size = f.length()
                out += FoundFile(f.path, f.name, size, f.lastModified(), categoryOf(f.name), f.name.substringAfterLast('.', "").lowercase())
                if (out.size % 250 == 0) _state.value = State.Listing(out.size)
            }
        }
        _state.value = State.Listing(out.size)
        return out
    }

    internal class Found(val groups: List<DupGroup>, val readFully: Long)

    /** As 3 etapas sobre uma lista de arquivos (separado da listagem para poder testar). */
    internal suspend fun findAll(files: List<FoundFile>, progress: (State.Hashing) -> Unit = { _state.value = it }): Found {
        var readFully = 0L
        val exact = exactGroups(files, progress) { readFully += it }
        val inExact = exact.flatMap { g -> g.files.map { it.path } }.toSet()
        val sigs = HashMap<String, String?>()
        // A cópia principal de cada grupo de idênticos também entra nos parecidos (ex.: foto com cópia
        // exata E cópia do WhatsApp).
        val reps = exact.map { suggestKeep(it).path }.toSet()
        val similar = if (coroutineContext.isActive) similarGroups(files.filter { it.path !in inExact || it.path in reps }, sigs, progress) else emptyList()
        val used = inExact + similar.flatMap { g -> g.files.map { it.path } }
        progress(State.Hashing(3, 3, "Nomes repetidos", 0, 1, ""))
        val byName = VaultScanner.nameClusters(files.filter { it.path !in used && it.size >= 1024 }, { it.name }, { it.size }, { sigs[it.path] })
            .map { DupGroup("name:" + it.first().path, MatchKind.NAME, it) }
        val groups = (exact + similar + byName).sortedWith(compareBy<DupGroup> { it.kind.ordinal }.thenByDescending { it.wasted })
        return Found(groups, readFully)
    }

    private suspend fun exactGroups(files: List<FoundFile>, progress: (State.Hashing) -> Unit, readBytes: (Long) -> Unit): List<DupGroup> {
        // 1) Só arquivos com o mesmo tamanho podem ser iguais (ignora vazios e minúsculos).
        val bySize = files.filter { it.size >= 1024 }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { g -> g.sumOf { it.size } }.coerceAtLeast(1)
        var done = 0L
        val groups = ArrayList<DupGroup>()
        progress(State.Hashing(1, 3, "Arquivos idênticos", 0, total, ""))
        for (sameSize in bySize) {
            if (!coroutineContext.isActive) break
            // 2) Resumo rápido (64 KB do começo + 64 KB do fim) para descartar os diferentes.
            val byQuick = sameSize.groupBy { f -> runCatching { quickHash(f) }.getOrNull() }
            byQuick.forEach { (q, list) -> if (q == null || list.size < 2) done += list.sumOf { it.size } }
            for (q in byQuick.filterKeys { it != null }.values.filter { it.size > 1 }) {
                // 3) SHA-256 do arquivo inteiro.
                val byFull = HashMap<String, MutableList<FoundFile>>()
                for (f in q) {
                    if (!coroutineContext.isActive) break
                    progress(State.Hashing(1, 3, "Arquivos idênticos", done, total, f.name))
                    val h = runCatching { fullHash(f) { n -> done += n; readBytes(n); progress(State.Hashing(1, 3, "Arquivos idênticos", done, total, f.name)) } }.getOrNull() ?: continue
                    byFull.getOrPut(h) { mutableListOf() } += f
                }
                byFull.filterValues { it.size > 1 }.forEach { (h, list) -> groups += DupGroup(h, MatchKind.EXACT, list.sortedBy { it.modified }) }
            }
        }
        return groups
    }

    private suspend fun similarGroups(files: List<FoundFile>, sigs: HashMap<String, String?>, progress: (State.Hashing) -> Unit): List<DupGroup> {
        // Imagens minúsculas (ícones, figurinhas) não valem o tempo.
        val media = files.filter { (it.category == FileCategory.IMAGE || it.category == FileCategory.VIDEO) && it.size >= 8 * 1024 }
        val total = media.size.toLong().coerceAtLeast(1)
        val parsed = HashMap<String, LongArray>()
        val durations = HashMap<String, Long>()
        media.forEachIndexed { i, f ->
            if (!coroutineContext.isActive) return emptyList()
            if (i % 5 == 0) progress(State.Hashing(2, 3, "Fotos e vídeos parecidos", i.toLong(), total, f.name))
            val (s, d) = visual(f)
            sigs[f.path] = s
            durations[f.path] = d
            VaultScanner.parseSig(s)?.let { parsed[f.path] = it }
        }
        val groups = ArrayList<DupGroup>()
        val ctx = coroutineContext
        for (cat in listOf(FileCategory.IMAGE, FileCategory.VIDEO)) {
            val list = media.filter { it.category == cat && parsed.containsKey(it.path) }.sortedByDescending { it.size }
            val hs = LongArray(list.size) { parsed.getValue(list[it].path)[0] }
            val vs = LongArray(list.size) { parsed.getValue(list[it].path)[1] }
            val ds = LongArray(list.size) { durations[list[it].path] ?: 0L }
            VaultScanner.similarClusters(hs, vs, ds, photo = cat == FileCategory.IMAGE) { a ->
                progress(State.Hashing(2, 3, "Fotos e vídeos parecidos", total, total, "Comparando ${a + 1} de ${list.size}")); ctx.isActive
            }.forEach { idx ->
                val members = idx.map { list[it] }
                groups += DupGroup("sim:" + members.first().path, MatchKind.SIMILAR, members)
            }
        }
        return groups
    }

    /** Caminho|tamanho|data → (impressão visual, duração). Só na memória, enquanto o app está aberto. */
    private val visualCache = HashMap<String, Pair<String?, Long>>()

    /** Mesma miniatura que o cofre gera (480 px, já girada) → mesma impressão visual calibrada. */
    private fun visual(f: FoundFile): Pair<String?, Long> {
        val key = "${f.path}|${f.size}|${f.modified}"
        synchronized(visualCache) { visualCache[key]?.let { return it } }
        val r = runCatching {
            val meta = if (f.category == FileCategory.IMAGE) ThumbnailMaker.forImageStreams(open = { File(f.path).inputStream() })
            else ThumbnailMaker.forVideoRetriever { it.setDataSource(f.path) }
            (meta.thumb?.let { VaultScanner.signatureOf(it) }) to meta.durationMs
        }.getOrDefault(null to 0L)
        synchronized(visualCache) { visualCache[key] = r }
        return r
    }

    private fun quickHash(f: FoundFile): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(f.path, "r").use { raf ->
            val buf = ByteArray(64 * 1024)
            val n1 = raf.read(buf); if (n1 > 0) md.update(buf, 0, n1)
            if (f.size > buf.size * 2) {
                raf.seek(f.size - buf.size)
                val n2 = raf.read(buf); if (n2 > 0) md.update(buf, 0, n2)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fullHash(f: FoundFile, progress: (Long) -> Unit): String {
        val md = MessageDigest.getInstance("SHA-256")
        File(f.path).inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
                val n = input.read(buf); if (n < 0) break
                md.update(buf, 0, n); progress(n.toLong())
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Apaga os arquivos escolhidos (só chamado depois da confirmação). Devolve os que foram
     * apagados e atualiza a galeria do sistema.
     */
    fun delete(c: Context, targets: Collection<FoundFile>): List<FoundFile> {
        val deleted = targets.filter { f -> runCatching { File(f.path).delete() }.getOrDefault(false) }
        if (deleted.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(c, deleted.map { it.path }.toTypedArray(), null, null) }
        val gone = deleted.map { it.path }.toSet()
        (_state.value as? State.Ready)?.let { r ->
            val groups = r.groups.mapNotNull { g -> g.files.filter { it.path !in gone }.takeIf { it.size > 1 }?.let { g.copy(files = it) } }
            _state.value = r.copy(files = r.files.filter { it.path !in gone }, groups = groups)
        }
        return deleted
    }

    /**
     * Sugestão de qual cópia manter em cada grupo. Idênticos: a da câmera (DCIM) se houver, senão a
     * mais antiga (provavelmente a original). Parecidos e mesmo nome: a MAIOR (melhor qualidade).
     */
    fun suggestKeep(g: DupGroup): FoundFile = when (g.kind) {
        MatchKind.EXACT -> g.files.firstOrNull { it.path.contains("/DCIM/") } ?: g.files.minBy { it.modified }
        else -> g.files.maxWith(compareBy<FoundFile> { it.size }.thenBy { it.path.contains("/DCIM/") }.thenBy { -it.modified })
    }
}
