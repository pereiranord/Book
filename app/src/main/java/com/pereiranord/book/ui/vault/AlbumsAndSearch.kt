package com.pereiranord.book.ui.vault

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.vault.Album
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AlbumsScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    var create by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Album?>(null) }
    var renameFor by remember { mutableStateOf<Album?>(null) }
    var deleteFor by remember { mutableStateOf<Album?>(null) }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("Álbuns") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { create = true }, containerColor = BookColors.Blue, contentColor = Color.White, modifier = Modifier.padding(bottom = 64.dp)) {
                Icon(Icons.Outlined.CreateNewFolder, "Novo álbum")
            }
        },
    ) { pad ->
        if (index.albums.isEmpty()) {
            Box(Modifier.padding(pad)) { EmptyState("Nenhum álbum", "Crie álbuns para organizar fotos, vídeos e arquivos.") }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 140.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(pad),
            ) {
                items(index.albums.sortedBy { it.name.lowercase() }, key = { it.id }) { album ->
                    val content = index.live.filter { it.albumId == album.id }
                    val cover = content.firstOrNull { it.id == album.coverItemId } ?: content.maxByOrNull { it.sortDate }
                    Column(
                        Modifier.combinedClickable(
                            onClick = { nav.navigate(Routes.items(Filters.album(album.id))) },
                            onLongClick = { menuFor = album },
                        ),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(BookColors.Surface), contentAlignment = Alignment.Center) {
                            if (cover != null) ItemThumb(vault.id, cover, Modifier.fillMaxSize())
                            else Icon(Icons.Outlined.Collections, null, tint = BookColors.Outline, modifier = Modifier.size(48.dp))
                            DropdownMenu(menuFor?.id == album.id, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(text = { Text("Renomear") }, onClick = { menuFor = null; renameFor = album })
                                DropdownMenuItem(text = { Text("Apagar álbum") }, onClick = { menuFor = null; deleteFor = album })
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(album.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${content.size} item(ns)", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    }
                }
            }
        }
    }

    if (create) {
        TextInputDialog("Novo álbum", "", onDismiss = { create = false }) { name ->
            create = false; scope.launch { VaultOps.createAlbum(vault, name) }
        }
    }
    renameFor?.let { a ->
        TextInputDialog("Renomear álbum", a.name, onDismiss = { renameFor = null }) { n -> renameFor = null; scope.launch { VaultOps.renameAlbum(vault, a.id, n) } }
    }
    deleteFor?.let { a ->
        ConfirmDialog("Apagar \"${a.name}\"?", "Os arquivos continuam no cofre, sem álbum.", "Apagar álbum", danger = true,
            onConfirm = { scope.launch { VaultOps.deleteAlbum(vault, a.id) } }, onDismiss = { deleteFor = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val app = BookApp.instance
    val index by vault.index.collectAsState()
    val settings by app.settings.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<ItemKind?>(null) }
    val filter = Filters.search(query)
    val results = remember(index, query, kind, settings.sort) {
        if (query.isBlank() && kind == null) emptyList() else Filters.apply(index, filter, settings.sort, kind)
    }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { PrivateTextField(query, { query = it }, "Buscar pelo nome…", Modifier.fillMaxWidth().padding(end = 12.dp)) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ItemKind.entries) { k ->
                    FilterChip(selected = kind == k, onClick = { kind = if (kind == k) null else k }, label = { Text(Filters.kindTitle(k)) })
                }
            }
            if (results.isEmpty()) {
                EmptyState(if (query.isBlank() && kind == null) "Digite para buscar" else "Nada encontrado", "A busca acontece só dentro do aparelho.")
            } else {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text("${results.size} resultado(s)", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
                SelectableGrid(
                    items = results, key = { it.id }, date = { it.sortDate },
                    columns = settings.gridColumns, onColumnsChange = { c -> app.settings.update { it.copy(gridColumns = c) } },
                    selected = emptySet(), onSelectedChange = {}, selectable = false,
                    onOpen = { item ->
                        if (isViewable(item)) nav.navigate(Routes.viewer(if (query.isBlank() && kind != null) Filters.kind(kind!!) else filter, item.id))
                        else nav.navigate(Routes.items(Filters.kind(item.kind)))
                    },
                    groupByDate = false, listView = true,
                    cell = { item, _, _ -> Box(Modifier.fillMaxSize()) { ItemThumb(vault.id, item, Modifier.fillMaxSize()); FavoriteDecor(item.favorite) } },
                    row = { item, _, _ ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ItemThumb(vault.id, item, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), iconSize = 22)
                            Spacer(Modifier.size(12.dp))
                            Column {
                                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Filters.kindTitle(item.kind), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            }
                        }
                    },
                )
            }
        }
    }
}
