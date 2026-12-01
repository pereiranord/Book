package com.pereiranord.book.core.files

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.webkit.MimeTypeMap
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

/** Arquivos com conteúdo idêntico (mesmo SHA-256), mesmo com nomes diferentes. */
data class DupGroup(val hash: String, val size: Long, val files: List<FoundFile>) {
    val category: FileCategory get() = files.first().category
    /** Espaço liberado mantendo só uma cópia. */
    val wasted: Long get() = size * (files.size - 1)
}

data class StorageInfo(val total: Long, val free: Long) { val used: Long get() = total - free }

/**
 * Motor do gerenciador de arquivos.
 * 1. Lista os arquivos do armazenamento do celular (precisa de "acesso a todos os arquivos").
 * 2. Duplicados: agrupa por tamanho; nos candidatos, compara um "resumo" (início + fim do
 *    arquivo) e só então calcula o SHA-256 completo. Arquivos iguais = mesmo hash.
 * Nada é apagado sem você selecionar e confirmar.
 */
object FileScanner {
    sealed interface State {
        data object Idle : State
        data class Listing(val files: Int) : State
        data class Hashing(val done: Long, val total: Long, val current: String) : State
        data class Ready(val files: List<FoundFile>, val groups: List<DupGroup>, val duplicatesSearched: Boolean, val at: Long) : State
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

    /** Lista tudo e (se [findDuplicates]) procura duplicados. */
    fun scan(scope: CoroutineScope, findDuplicates: Boolean) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            runCatching {
                val files = listAll()
                val groups = if (findDuplicates) duplicates(files) else emptyList()
                if (isActive) _state.value = State.Ready(files, groups, findDuplicates, System.currentTimeMillis())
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

    private suspend fun duplicates(files: List<FoundFile>): List<DupGroup> {
        // 1) Só arquivos com o mesmo tamanho podem ser iguais (ignora vazios e minúsculos).
        val bySize = files.filter { it.size >= 1024 }.groupBy { it.size }.values.filter { it.size > 1 }
        val candidates = bySize.flatten()
        val total = candidates.sumOf { it.size }
        var done = 0L
        val groups = ArrayList<DupGroup>()
        for (sameSize in bySize) {
            if (!coroutineContext.isActive) break
            // 2) Resumo rápido (64 KB do começo + 64 KB do fim) para descartar os diferentes.
            val byQuick = sameSize.groupBy { f -> runCatching { quickHash(f) }.getOrNull() }.filterKeys { it != null }.values.filter { it.size > 1 }
            for (q in byQuick) {
                // 3) SHA-256 do arquivo inteiro.
                val byFull = HashMap<String, MutableList<FoundFile>>()
                for (f in q) {
                    if (!coroutineContext.isActive) break
                    _state.value = State.Hashing(done, total, f.name)
                    val h = runCatching { fullHash(f) { n -> done += n; _state.value = State.Hashing(done, total, f.name) } }.getOrNull() ?: continue
                    byFull.getOrPut(h) { mutableListOf() } += f
                }
                byFull.filterValues { it.size > 1 }.forEach { (h, list) -> groups += DupGroup(h, list.first().size, list.sortedBy { it.modified }) }
            }
            done = done.coerceAtLeast(0)
        }
        return groups.sortedByDescending { it.wasted }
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
     * Sugestão de qual cópia manter em cada grupo: a da câmera (DCIM) se houver, senão a mais
     * antiga (provavelmente a original). As outras ficam pré-selecionadas para apagar.
     */
    fun suggestKeep(g: DupGroup): FoundFile =
        g.files.firstOrNull { it.path.contains("/DCIM/") } ?: g.files.minBy { it.modified }
}
