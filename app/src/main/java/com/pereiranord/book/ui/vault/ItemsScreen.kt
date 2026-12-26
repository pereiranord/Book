package com.pereiranord.book.ui.vault

import com.pereiranord.book.ui.components.hiddenFromA11y
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderZip
import com.pereiranord.book.core.media.ZipExtractJob
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Deselect
import com.pereiranord.book.core.vault.DeletePlan
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.media.Exporter
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.SortOrder
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.launch

fun isViewable(item: VaultItem) = item.kind == ItemKind.PHOTO || item.kind == ItemKind.VIDEO || item.kind == ItemKind.AUDIO

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemsScreen(nav: NavHostController, filter: String) {
    val vault = LocalVault.current
    val actions = LocalVaultActions.current
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    val settings by app.settings.state.collectAsState()
    val items = remember(index, filter, settings.sort) { Filters.apply(index, filter, settings.sort) }
    var selected by rememberSaveable { mutableStateOf(setOf<String>()) }
    val validSelected = selected.intersect(items.map { it.id }.toSet())
    val isTrash = filter == "trash"
    val albumId = filter.removePrefix("album-").takeIf { filter.startsWith("album-") }
    val snackbar = remember { SnackbarHostState() }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var moveDialog by remember { mutableStateOf(false) }
    var exportDialog by remember { mutableStateOf<List<VaultItem>?>(null) }
    var confirmForever by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var renameAlbum by remember { mutableStateOf(false) }
    var deleteAlbum by remember { mutableStateOf(false) }
    var infoItem by remember { mutableStateOf<VaultItem?>(null) }
    var facade by remember { mutableStateOf<VaultItem?>(null) }
    var audioMenu by remember { mutableStateOf(false) }
    var trashAsk by remember { mutableStateOf<List<VaultItem>?>(null) }

    BackHandler(enabled = validSelected.isNotEmpty()) { selected = emptySet() }

    fun selectedItems() = items.filter { it.id in validSelected }

    fun moveToTrash(ids: Set<String>, keptFavorites: Int) {
        scope.launch {
            VaultOps.trash(vault, ids); selected = emptySet()
            val r = snackbar.showSnackbar(deletedMessage(ids.size, keptFavorites, "movido(s) para a lixeira"), actionLabel = "Desfazer")
            if (r == SnackbarResult.ActionPerformed) VaultOps.restore(vault, ids)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = BookColors.Background,
        topBar = {
            if (validSelected.isNotEmpty()) {
                TopAppBar(
                    title = {
                        // Só o número e o tamanho: com 5 botões no topo, "16 selecionados" quebrava em 3 linhas.
                        val label = if (validSelected.size == 1) "1 selecionado" else "${validSelected.size} selecionados"
                        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = label }) {
                            Text("${validSelected.size}", maxLines = 1, style = MaterialTheme.typography.titleLarge)
                            Text(Fmt.bytes(selectedItems().sumOf { it.size }), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        }
                    },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Outlined.Close, "Limpar seleção") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.SurfaceHigh),
                    actions = {
                        val all = validSelected.size == items.size
                        IconButton(onClick = { selected = if (all) emptySet() else items.map { it.id }.toSet() }) {
                            Icon(if (all) Icons.Outlined.Deselect else Icons.Outlined.SelectAll, if (all) "Desmarcar tudo" else "Selecionar tudo")
                        }
                        if (isTrash) {
                            IconButton(onClick = {
                                val ids = validSelected
                                scope.launch { VaultOps.restore(vault, ids); selected = emptySet(); snackbar.showSnackbar("${ids.size} restaurado(s)") }
                            }) { Icon(Icons.Outlined.RestoreFromTrash, "Restaurar") }
                            IconButton(onClick = { confirmForever = true }) { Icon(Icons.Outlined.DeleteForever, "Apagar para sempre", tint = BookColors.Danger) }
                        } else {
                            val allFav = selectedItems().all { it.favorite }
                            IconButton(onClick = { val ids = validSelected; scope.launch { VaultOps.setFavorite(vault, ids, !allFav) } }) {
                                Icon(if (allFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Favoritar")
                            }
                            IconButton(onClick = { moveDialog = true }) { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, "Mover para álbum") }
                            IconButton(onClick = { exportDialog = selectedItems() }) { Icon(Icons.Outlined.SaveAlt, "Exportar") }
                            IconButton(onClick = {
                                // Com favoritos na seleção, pergunta antes (caixinha "excluir também os favoritos").
                                val sel = selectedItems()
                                if (DeletePlan.favorites(sel) > 0) trashAsk = sel else moveToTrash(sel.map { it.id }.toSet(), 0)
                            }) { Icon(Icons.Outlined.Delete, "Lixeira") }
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(Filters.title(filter, index), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
                    actions = {
                        IconButton(onClick = { app.settings.update { it.copy(listView = !it.listView) } }) {
                            Icon(if (settings.listView) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList, "Alternar grade/lista")
                        }
                        if (!isTrash) {
                            Box {
                                IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Outlined.Sort, "Ordenar") }
                                DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                                    SortOrder.entries.forEach { o ->
                                        DropdownMenuItem(
                                            text = { Text((if (o == settings.sort) "✓ " else "    ") + o.label) },
                                            onClick = { sortMenu = false; app.settings.update { it.copy(sort = o) } },
                                        )
                                    }
                                }
                            }
                        }
                        if (isTrash || albumId != null) {
                            Box {
                                IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, "Mais") }
                                DropdownMenu(moreMenu, onDismissRequest = { moreMenu = false }) {
                                    if (isTrash) DropdownMenuItem(text = { Text("Esvaziar lixeira") }, onClick = { moreMenu = false; confirmEmpty = true })
                                    if (albumId != null) {
                                        DropdownMenuItem(text = { Text("Renomear álbum") }, onClick = { moreMenu = false; renameAlbum = true })
                                        DropdownMenuItem(text = { Text("Apagar álbum") }, onClick = { moreMenu = false; deleteAlbum = true })
                                    }
                                }
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!isTrash && filter != "fav" && validSelected.isEmpty()) {
                FloatingActionButton(
                    onClick = {
                        val kindFilter = filter.removePrefix("kind-")
                        when {
                            kindFilter == "PHOTO" || kindFilter == "VIDEO" || filter == "media" -> nav.navigate(Routes.PICKER)
                            kindFilter == "AUDIO" -> audioMenu = true
                            else -> actions.openDocuments(albumId)
                        }
                    },
                    containerColor = BookColors.Blue, contentColor = Color.White,
                    modifier = Modifier.padding(bottom = 64.dp),
                ) { Icon(Icons.Outlined.Add, "Adicionar") }
                DropdownMenu(audioMenu, onDismissRequest = { audioMenu = false }) {
                    DropdownMenuItem(text = { Text("Gravar áudio") }, onClick = { audioMenu = false; nav.navigate(Routes.RECORDER) })
                    DropdownMenuItem(text = { Text("Importar arquivos de áudio") }, onClick = { audioMenu = false; actions.openDocuments(albumId) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (items.isEmpty()) {
                EmptyState(if (isTrash) "A lixeira está vazia" else "Nada aqui ainda", if (isTrash) "Itens apagados ficam aqui por ${if (settings.trashDays == 0) "tempo indeterminado" else "${settings.trashDays} dias"}." else "Toque em + para guardar arquivos.")
            } else {
                Column {
                    if (isTrash && settings.trashDays > 0) {
                        Text(
                            "Itens são apagados para sempre após ${settings.trashDays} dias.",
                            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    SelectableGrid(
                        items = items,
                        key = { it.id },
                        date = { it.sortDate },
                        columns = settings.gridColumns,
                        onColumnsChange = { c -> app.settings.update { it.copy(gridColumns = c) } },
                        selected = validSelected,
                        onSelectedChange = { selected = it },
                        onOpen = { item ->
                            when {
                                com.pereiranord.book.core.vault.DecoyFacade.isFacade(item) -> facade = item
                                isTrash -> infoItem = item
                                isViewable(item) -> nav.navigate(Routes.viewer(filter, item.id))
                                DocTypes.of(item) != DocKind.NONE -> nav.navigate(Routes.doc(item.id))
                                else -> infoItem = item
                            }
                        },
                        groupByDate = settings.sort == SortOrder.DATE_DESC || settings.sort == SortOrder.DATE_ASC,
                        listView = settings.listView,
                        resumeKey = Routes.items(filter),
                        cell = { item, sel, mode -> GridCell(vault, item, sel, mode, isTrash, settings.trashDays) },
                        row = { item, sel, mode -> ListRow(vault, item, sel, mode) },
                    )
                }
            }
        }
    }

    if (moveDialog) {
        AlbumPickerDialog(vault, onDismiss = { moveDialog = false }) { target ->
            val ids = validSelected
            moveDialog = false
            scope.launch {
                VaultOps.moveToAlbum(vault, ids, target); selected = emptySet()
                snackbar.showSnackbar(if (target == null) "Removido(s) do álbum" else "Movido(s) para o álbum")
            }
        }
    }
    exportDialog?.let { list ->
        ExportDialog(vault, list, onDismiss = { exportDialog = null }) { msg ->
            exportDialog = null; selected = emptySet()
            scope.launch { snackbar.showSnackbar(msg) }
        }
    }
    trashAsk?.let { list ->
        DeleteItemsDialog(
            items = list,
            title = { "Mover $it para a lixeira?" },
            explain = "Na lixeira dá para restaurar depois.",
            choices = listOf(DeleteChoice({ if (it == 1) "Mover 1 para a lixeira" else "Mover $it para a lixeira" }, danger = false) { ids, kept -> moveToTrash(ids, kept) }),
            onDismiss = { trashAsk = null },
        )
    }
    if (confirmForever) {
        DeleteItemsDialog(
            items = selectedItems(),
            title = { "Apagar $it para sempre?" },
            explain = "Os arquivos são destruídos. Isso não pode ser desfeito.",
            choices = listOf(DeleteChoice({ "Apagar $it para sempre" }, danger = true) { ids, kept ->
                scope.launch {
                    VaultOps.deleteForever(vault, ids); selected = emptySet()
                    snackbar.showSnackbar(deletedMessage(ids.size, kept, "apagado(s) para sempre"))
                }
            }),
            onDismiss = { confirmForever = false },
        )
    }
    if (confirmEmpty) {
        DeleteItemsDialog(
            items = index.trash,
            title = { "Esvaziar a lixeira?" },
            explain = "Os itens da lixeira são destruídos. Isso não pode ser desfeito.",
            choices = listOf(DeleteChoice({ "Apagar $it para sempre" }, danger = true) { ids, kept ->
                scope.launch {
                    VaultOps.deleteForever(vault, ids)
                    snackbar.showSnackbar(deletedMessage(ids.size, kept, "apagado(s) para sempre"))
                }
            }),
            onDismiss = { confirmEmpty = false },
        )
    }
    if (renameAlbum && albumId != null) {
        TextInputDialog("Renomear álbum", index.albums.firstOrNull { it.id == albumId }?.name.orEmpty(), onDismiss = { renameAlbum = false }) { name ->
            renameAlbum = false; scope.launch { VaultOps.renameAlbum(vault, albumId, name) }
        }
    }
    if (deleteAlbum && albumId != null) {
        ConfirmDialog(
            "Apagar álbum?", "Os arquivos NÃO são apagados: continuam no cofre, sem álbum.", "Apagar álbum", danger = true,
            onConfirm = { scope.launch { VaultOps.deleteAlbum(vault, albumId); nav.popBackStack() } },
            onDismiss = { deleteAlbum = false },
        )
    }
    facade?.let { f -> FacadeCrashDialog(f.name) { facade = null } }
    infoItem?.let { item ->
        FileInfoSheet(vault, item, isTrash, onDismiss = { infoItem = null }, onExport = { infoItem = null; exportDialog = listOf(item) }, snackbar = snackbar)
    }
}

@Composable
fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Image, null, tint = BookColors.Outline, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = BookColors.TextMuted)
    }
}

@Composable
private fun GridCell(vault: Vault, item: VaultItem, selected: Boolean, selectionMode: Boolean, isTrash: Boolean, trashDays: Int) {
    SelectableCell(selected, selectionMode) {
        ItemThumb(vault.id, item, Modifier.fillMaxSize())
        FavoriteDecor(item.favorite, badgeAt = if (isTrash) Alignment.BottomStart else Alignment.TopStart)
        if (item.kind != ItemKind.PHOTO && item.kind != ItemKind.VIDEO && !item.hasThumb) {
            Text(
                item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(4.dp),
            )
        }
        if (item.kind == ItemKind.VIDEO || item.kind == ItemKind.AUDIO) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.PlayCircle, null, tint = Color.White, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(3.dp))
                Text(Fmt.duration(item.durationMs), style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
        if (item.isGif) {
            Text("GIF", style = MaterialTheme.typography.labelSmall, color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp))
        }
        if (isTrash && trashDays > 0 && item.trashedAt != null) {
            val left = (trashDays - ((System.currentTimeMillis() - item.trashedAt) / 86_400_000L)).coerceAtLeast(0)
            Text("$left d", style = MaterialTheme.typography.labelSmall, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp))
        }
    }
}

@Composable
private fun ListRow(vault: Vault, item: VaultItem, selected: Boolean, selectionMode: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(if (selected) BookColors.BlueDeep.copy(alpha = 0.4f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp)) {
            ItemThumb(vault.id, item, Modifier.size(52.dp).background(BookColors.SurfaceHigh, RoundedCornerShape(10.dp)), iconSize = 24)
            if (item.favorite) Box(Modifier.matchParentSize().border(2.dp, FavoriteRed, RoundedCornerShape(10.dp)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(Fmt.bytes(item.size), Fmt.dateTime(item.sortDate), if (item.durationMs > 0) Fmt.duration(item.durationMs) else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 1,
            )
        }
        if (item.favorite) {
            Box(Modifier.size(26.dp).background(FavoriteRed, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Favorite, "Favorito", tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
        if (selectionMode) Checkbox(checked = selected, onCheckedChange = null)
    }
}

@Composable
fun AlbumPickerDialog(vault: Vault, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Mover para álbum") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Sem álbum", Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 12.dp))
                index.albums.forEach { a ->
                    Text(a.name, Modifier.fillMaxWidth().clickable { onPick(a.id) }.padding(vertical = 12.dp))
                }
                if (creating) {
                    PrivateTextField(name, { name = it }, "Nome do novo álbum", Modifier.fillMaxWidth())
                } else {
                    Text("+ Novo álbum", color = BookColors.Blue, modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = {
            if (creating) TextButton(enabled = name.isNotBlank(), onClick = { scope.launch { onPick(VaultOps.createAlbum(vault, name).id) } }) { Text("Criar e mover") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text(title) },
        text = { PrivateTextField(text, { text = it }, "Nome", Modifier.fillMaxWidth(), onDone = { if (text.isNotBlank()) onConfirm(text) }) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onConfirm(text) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Aviso antes de tirar algo do cofre + opção de remover a localização das fotos. */
@Composable
fun ExportDialog(vault: Vault, items: List<VaultItem>, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var strip by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(0) }
    val hasPhotos = items.any { it.kind == ItemKind.PHOTO }

    fun run() {
        busy = true
        scope.launch {
            var ok = 0
            for (it in items) {
                if (Exporter.export(context, vault, it, strip)) ok++
                done++
            }
            busy = false
            onDone(if (ok == items.size) "$ok exportado(s) para a pasta Book" else "$ok de ${items.size} exportados; alguns falharam")
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Session.endExternal()
        if (granted) run() else onDone("Permissão de armazenamento negada")
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Exportar ${items.size} item(ns)?") },
        text = {
            Column {
                Text("Uma cópia SEM criptografia vai para a galeria/Downloads (pasta \"Book\"). Lá, outros apps poderão vê-la.")
                if (hasPhotos) {
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.clickable { strip = !strip }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = strip, onCheckedChange = { strip = it })
                        Text("Remover localização (GPS) das fotos")
                    }
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    Text("Exportando $done de ${items.size}…", color = BookColors.TextMuted)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (Exporter.needsLegacyPermission() &&
                    context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    Session.beginExternal()
                    permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else run()
            }) { Text("Exportar") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileInfoSheet(vault: Vault, item: VaultItem, isTrash: Boolean, onDismiss: () -> Unit, onExport: () -> Unit, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val actions = LocalVaultActions.current
    var rename by remember { mutableStateOf(false) }
    var askFavorite by remember { mutableStateOf(false) }
    fun trashIt() {
        scope.launch {
            VaultOps.trash(vault, setOf(item.id))
            val r = snackbar.showSnackbar("Movido para a lixeira", actionLabel = "Desfazer")
            if (r == SnackbarResult.ActionPerformed) VaultOps.restore(vault, setOf(item.id))
        }
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = BookColors.SurfaceHigh) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).hiddenFromA11y(com.pereiranord.book.ui.components.a11ySpiesPresent())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemThumb(vault.id, item, Modifier.size(64.dp).background(BookColors.Surface, RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${Fmt.bytes(item.size)} · ${item.mime}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
            }
            Spacer(Modifier.height(16.dp))
            DetailsTable(item)
            if (!isViewable(item) && DocTypes.of(item) == DocKind.NONE) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Este tipo de arquivo fica guardado e criptografado, mas não tem visualizador interno. Exporte para abrir em outro app.",
                    style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (isTrash) {
                SheetAction(Icons.Outlined.RestoreFromTrash, "Restaurar") { scope.launch { VaultOps.restore(vault, setOf(item.id)) }; onDismiss() }
            } else {
                SheetAction(if (item.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (item.favorite) "Remover dos favoritos" else "Favoritar") {
                    scope.launch { VaultOps.setFavorite(vault, setOf(item.id), !item.favorite) }; onDismiss()
                }
                if (com.pereiranord.book.core.apps.ApkMime.isApk(item)) {
                    SheetAction(Icons.Outlined.FolderZip, "Instalar (celular ou pasta segura)") { onDismiss(); actions.openApps() }
                }
                if (ZipExtractJob.looksLikeZip(item.name, item.mime)) {
                    SheetAction(Icons.Outlined.FolderZip, "Extrair para o cofre") { onDismiss(); actions.extractVaultZip(item) }
                }
                SheetAction(Icons.Outlined.DriveFileRenameOutline, "Renomear") { rename = true }
                SheetAction(Icons.Outlined.SaveAlt, "Exportar") { onExport() }
                SheetAction(Icons.Outlined.Delete, "Mover para a lixeira") { if (item.favorite) askFavorite = true else trashIt() }
            }
        }
    }
    if (askFavorite) {
        DeleteItemsDialog(
            items = listOf(item), title = { "Mover para a lixeira?" }, explain = "Na lixeira dá para restaurar depois.",
            choices = listOf(DeleteChoice({ "Mover para a lixeira" }, danger = false) { _, _ -> trashIt() }),
            onDismiss = { askFavorite = false },
        )
    }
    if (rename) {
        TextInputDialog("Renomear", item.name, onDismiss = { rename = false }) { n ->
            rename = false; scope.launch { VaultOps.rename(vault, item.id, n) }; onDismiss()
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = BookColors.BlueSoft)
        Spacer(Modifier.width(16.dp))
        Text(text)
    }
}

@Composable
fun DetailsTable(item: VaultItem) {
    val rows = buildList {
        add("Tipo" to Filters.kindTitle(item.kind))
        add("Tamanho" to Fmt.bytes(item.size))
        item.takenAt?.let { add("Data" to Fmt.dateTime(it)) }
        add("Guardado em" to Fmt.dateTime(item.addedAt))
        if (item.width > 0) add("Resolução" to "${item.width} × ${item.height}")
        if (item.durationMs > 0) add("Duração" to Fmt.duration(item.durationMs))
        item.exif?.let { e ->
            listOfNotNull(e.make, e.model).joinToString(" ").takeIf { it.isNotBlank() }?.let { add("Câmera" to it) }
            e.iso?.let { add("ISO" to it) }
            e.exposure?.let { add("Exposição" to "$it s") }
            e.aperture?.let { add("Abertura" to "f/$it") }
            e.focal?.let { add("Distância focal" to it) }
            if (e.lat != null && e.lng != null) add("Localização (GPS)" to "%.5f, %.5f".format(e.lat, e.lng))
        }
    }
    Column(Modifier.fillMaxWidth().background(BookColors.Surface, RoundedCornerShape(14.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (k, v) ->
            Row {
                Text(k, color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(130.dp))
                Text(v, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
