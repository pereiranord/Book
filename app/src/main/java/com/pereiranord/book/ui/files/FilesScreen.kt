package com.pereiranord.book.ui.files

import android.Manifest
import android.content.Intent
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.pereiranord.book.core.files.DupGroup
import com.pereiranord.book.core.files.FileCategory
import com.pereiranord.book.core.files.FileScanner
import com.pereiranord.book.core.files.FoundFile
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class Tab(val label: String) { DUPLICATES("Duplicados"), FILES("Arquivos") }
private enum class SortBy(val label: String) { SIZE("Maiores"), NAME("Nome"), DATE("Mais recentes") }

/**
 * Gerenciador de arquivos do celular, com foco em achar arquivos repetidos.
 * Nada é apagado sem você selecionar e confirmar; em cada grupo de duplicados uma cópia
 * (a "principal") é sempre mantida.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneFilesScreen(nav: NavHostController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = com.pereiranord.book.BookApp.instance
    val state by FileScanner.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var access by remember { mutableStateOf(FileScanner.hasAccess(context)) }
    var tab by remember { mutableStateOf(Tab.DUPLICATES) }
    var category by remember { mutableStateOf<FileCategory?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SortBy.SIZE) }
    val selected = remember { mutableStateMapOf<String, FoundFile>() }
    val keep = remember { mutableStateMapOf<String, String>() } // hash → caminho da cópia principal
    var preview by remember { mutableStateOf<FoundFile?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf(FileScanner.storage()) }

    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        Session.endExternal(); access = FileScanner.hasAccess(context)
    }
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Session.endExternal(); access = FileScanner.hasAccess(context)
    }
    fun askAccess() {
        Session.beginExternal(5 * 60_000L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { accessLauncher.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))) }
                .recoverCatching { accessLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                .onFailure { Session.endExternal() }
        } else {
            legacyLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    val ready = state as? FileScanner.State.Ready
    // Sugere a cópia principal de cada grupo novo.
    LaunchedEffect(ready?.at) { ready?.groups?.forEach { g -> if (keep[g.hash] == null) keep[g.hash] = FileScanner.suggestKeep(g).path } }

    fun matches(f: FoundFile) = (category == null || f.category == category) &&
        (query.isBlank() || f.name.contains(query, true) || f.folder.contains(query, true))

    val groups = remember(ready, category, query) { ready?.groups.orEmpty().filter { g -> g.files.any(::matches) && (category == null || g.category == category) } }
    val files = remember(ready, category, query, sort) {
        ready?.files.orEmpty().filter(::matches).let { l ->
            when (sort) { SortBy.SIZE -> l.sortedByDescending { it.size }; SortBy.NAME -> l.sortedBy { it.name.lowercase() }; SortBy.DATE -> l.sortedByDescending { it.modified } }
        }
    }
    val selectedSize = selected.values.sumOf { it.size }

    fun selectDuplicates() {
        selected.clear()
        groups.forEach { g -> val k = keep[g.hash]; g.files.filter { it.path != k }.forEach { selected[it.path] = it } }
    }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Arquivos do celular") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    if (access && state !is FileScanner.State.Listing && state !is FileScanner.State.Hashing) {
                        IconButton(onClick = { selected.clear(); keep.clear(); FileScanner.scan(app.appScope, findDuplicates = true) }) { Icon(Icons.Outlined.Refresh, "Analisar de novo") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        bottomBar = {
            if (selected.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().background(BookColors.Surface).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${selected.size} selecionado(s)", style = MaterialTheme.typography.bodyLarge)
                        Text("${Fmt.bytes(selectedSize)} serão liberados", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    }
                    TextButton(onClick = { selected.clear() }) { Text("Limpar") }
                    Button(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Excluir") }
                }
            }
        },
    ) { pad ->
        if (!access) {
            Column(Modifier.padding(pad).padding(20.dp)) {
                Text("Acesso aos arquivos do celular", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Para procurar arquivos repetidos em todas as pastas (fotos, vídeos, downloads, WhatsApp…), o Android exige a permissão \"Acesso a todos os arquivos\". " +
                    "O Book só lê para comparar e só apaga o que você escolher e confirmar. Nada sai do aparelho.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { askAccess() }) { Text("Permitir acesso") }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ---- Espaço ocupado ----
            item {
                Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                    Text("Armazenamento", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { if (storage.total > 0) storage.used.toFloat() / storage.total else 0f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                    Spacer(Modifier.height(6.dp))
                    Text("${Fmt.bytes(storage.used)} usados de ${Fmt.bytes(storage.total)} · ${Fmt.bytes(storage.free)} livres", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    ready?.let { r ->
                        Spacer(Modifier.height(10.dp))
                        FileCategory.entries.forEach { c ->
                            val list = r.files.filter { it.category == c }
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(c.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Text("${list.size} · ${Fmt.bytes(list.sumOf { it.size })}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            }
                        }
                    }
                }
            }

            // ---- Análise ----
            when (val s = state) {
                FileScanner.State.Idle, is FileScanner.State.Failed -> item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (s is FileScanner.State.Failed) { InfoBanner("A análise falhou: ${s.message}", warning = true); Spacer(Modifier.height(8.dp)) }
                        Text("Analisa todas as pastas, agrupa os arquivos por tipo e encontra os que têm conteúdo idêntico (SHA-256), mesmo com nomes diferentes.",
                            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { FileScanner.scan(app.appScope, findDuplicates = true) }) { Text("Analisar armazenamento") }
                    }
                }
                is FileScanner.State.Listing -> item { Progress("Listando arquivos… ${s.files}", null) { FileScanner.cancel() } }
                is FileScanner.State.Hashing -> item {
                    Progress("Comparando conteúdo… ${Fmt.bytes(s.done)} de ${Fmt.bytes(s.total)}", s.done.toFloat() / s.total.coerceAtLeast(1)) { FileScanner.cancel() }
                }
                is FileScanner.State.Ready -> {}
            }

            if (ready != null) {
                // ---- Filtros ----
                item {
                    TabRow(selectedTabIndex = tab.ordinal, containerColor = BookColors.Background) {
                        Tab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.label) }) }
                    }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = category == null, onClick = { category = null }, label = { Text("Todos") })
                        FileCategory.entries.forEach { c -> FilterChip(selected = category == c, onClick = { category = if (category == c) null else c }, label = { Text(c.label) }) }
                    }
                }
                item { PrivateTextField(query, { query = it }, "Pesquisar por nome ou pasta", Modifier.fillMaxWidth()) }

                if (tab == Tab.DUPLICATES) {
                    val wasted = groups.sumOf { it.wasted }
                    item {
                        Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                            Text(if (groups.isEmpty()) "Nenhum arquivo repetido encontrado" else "${groups.size} grupo(s) de arquivos idênticos",
                                style = MaterialTheme.typography.titleSmall)
                            if (groups.isNotEmpty()) {
                                Text("${Fmt.bytes(wasted)} podem ser liberados mantendo uma cópia de cada", style = MaterialTheme.typography.bodySmall, color = BookColors.BlueSoft)
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = { selectDuplicates() }) { Text("Selecionar duplicados (manter 1 de cada)") }
                            }
                            OutlinedButton(onClick = { selected.clear(); keep.clear(); FileScanner.scan(app.appScope, findDuplicates = true) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Analisar de novo")
                            }
                        }
                    }
                    items(groups, key = { it.hash }) { g ->
                        GroupCard(g, keep[g.hash], selected, onKeep = { path -> keep[g.hash] = path; selected.remove(path) }, onPreview = { preview = it })
                    }
                } else {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${files.size} arquivo(s) · ${Fmt.bytes(files.sumOf { it.size })}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.weight(1f))
                            SortBy.entries.forEach { o -> TextButton(onClick = { sort = o }) { Text(o.label, color = if (sort == o) BookColors.BlueSoft else BookColors.TextMuted) } }
                        }
                    }
                    items(files.take(2000), key = { "f" + it.path }) { f ->
                        FileRow(f, checked = selected.containsKey(f.path), enabled = true, principal = false,
                            onCheck = { on -> if (on) selected[f.path] = f else selected.remove(f.path) }, onClick = { preview = f })
                    }
                    if (files.size > 2000) item { Text("Mostrando os 2000 primeiros. Use a pesquisa ou os filtros.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted) }
                }
            }
        }
    }

    preview?.let { f -> PreviewDialog(f, onDismiss = { preview = null }) }

    if (confirmDelete) {
        // Garante que nenhum grupo fica sem cópia (a principal nunca é apagada).
        val safe = selected.values.filter { f -> ready?.groups?.firstOrNull { g -> g.files.any { it.path == f.path } }?.let { keep[it.hash] != f.path } ?: true }
        AlertDialog(
            onDismissRequest = { confirmDelete = false }, containerColor = BookColors.SurfaceHigh,
            title = { Text("Excluir ${safe.size} arquivo(s)?") },
            text = { Text("Os arquivos serão apagados do armazenamento do celular (não vão para a lixeira do Book) e ${Fmt.bytes(safe.sumOf { it.size })} serão liberados. Isso não pode ser desfeito.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val gone = withContext(Dispatchers.IO) { FileScanner.delete(context, safe) }
                        gone.forEach { selected.remove(it.path) }
                        storage = FileScanner.storage()
                        val failed = safe.size - gone.size
                        snackbar.showSnackbar("${gone.size} apagado(s) · ${Fmt.bytes(gone.sumOf { it.size })} liberados" + if (failed > 0) " · $failed não puderam ser apagados" else "")
                    }
                }) { Text("Excluir", color = BookColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Progress(text: String, fraction: Float?, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        if (fraction != null) LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        TextButton(onClick = onCancel) { Text("Cancelar") }
    }
}

@Composable
private fun GroupCard(g: DupGroup, keepPath: String?, selected: MutableMap<String, FoundFile>, onKeep: (String) -> Unit, onPreview: (FoundFile) -> Unit) {
    Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).border(1.dp, BookColors.Outline, CardShape).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${g.files.size} cópias · ${Fmt.bytes(g.size)} cada", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${Fmt.bytes(g.wasted)} a liberar", style = MaterialTheme.typography.labelMedium, color = BookColors.BlueSoft)
        }
        Text("${g.category.label} · ${g.files.first().ext.uppercase().ifEmpty { "sem extensão" }}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        Spacer(Modifier.height(6.dp))
        g.files.forEach { f ->
            val principal = f.path == keepPath
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    FileRow(f, checked = selected.containsKey(f.path), enabled = !principal, principal = principal,
                        onCheck = { on -> if (on) selected[f.path] = f else selected.remove(f.path) }, onClick = { onPreview(f) })
                }
                IconButton(onClick = { onKeep(f.path) }) {
                    Icon(if (principal) Icons.Outlined.Star else Icons.Outlined.StarBorder, if (principal) "Cópia principal" else "Manter esta como principal",
                        tint = if (principal) BookColors.Warning else BookColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun FileRow(f: FoundFile, checked: Boolean, enabled: Boolean, principal: Boolean, onCheck: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onCheck)
        Thumb(f, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(f.folder.removePrefix(FileScanner.root().path).ifEmpty { "/" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
            Text((if (principal) "Principal · " else "") + "${Fmt.bytes(f.size)} · ${Fmt.dateTime(f.modified)}", style = MaterialTheme.typography.labelSmall,
                color = if (principal) BookColors.Warning else BookColors.TextMuted)
        }
    }
}

@Composable
private fun Thumb(f: FoundFile, modifier: Modifier) {
    Box(modifier.background(BookColors.SurfaceHigh), contentAlignment = Alignment.Center) {
        when (f.category) {
            FileCategory.IMAGE -> AsyncImage(model = File(f.path), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            FileCategory.VIDEO -> {
                var bmp by remember(f.path) { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(f.path) { bmp = withContext(Dispatchers.IO) { videoThumb(f.path) } }
                bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Outlined.Movie, null, tint = BookColors.TextMuted)
            }
            else -> Icon(iconFor(f.category), null, tint = BookColors.TextMuted)
        }
    }
}

private fun iconFor(c: FileCategory): ImageVector = when (c) {
    FileCategory.AUDIO -> Icons.Outlined.AudioFile
    FileCategory.DOCUMENT -> Icons.Outlined.Description
    FileCategory.VIDEO -> Icons.Outlined.Movie
    else -> Icons.Outlined.InsertDriveFile
}

private fun videoThumb(path: String): ImageBitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ThumbnailUtils.createVideoThumbnail(File(path), Size(192, 192), null).asImageBitmap()
    else @Suppress("DEPRECATION") ThumbnailUtils.createVideoThumbnail(path, android.provider.MediaStore.Video.Thumbnails.MINI_KIND)?.asImageBitmap()
}.getOrNull()

/** Ver antes de decidir: imagem, vídeo/áudio (tocável) ou os detalhes do arquivo. */
@Composable
private fun PreviewDialog(f: FoundFile, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = BookColors.SurfaceHigh,
        title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                when (f.category) {
                    FileCategory.IMAGE -> AsyncImage(model = File(f.path), contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(12.dp)))
                    FileCategory.VIDEO, FileCategory.AUDIO -> MediaPreview(f)
                    else -> {}
                }
                Spacer(Modifier.height(10.dp))
                Detail("Tamanho", Fmt.bytes(f.size))
                Detail("Formato", f.ext.uppercase().ifEmpty { "—" } + (f.mime?.let { " ($it)" } ?: ""))
                Detail("Local", f.folder)
                Detail("Modificado", Fmt.dateTime(f.modified))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text("$label: ", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MediaPreview(f: FoundFile) {
    val context = LocalContext.current
    val player = remember(f.path) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(Uri.fromFile(File(f.path)))); prepare() } }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { PlayerView(it).apply { this.player = player; useController = true } },
        modifier = Modifier.fillMaxWidth().height(if (f.category == FileCategory.AUDIO) 120.dp else 260.dp).clip(RoundedCornerShape(12.dp)),
    )
}
