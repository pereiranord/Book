package com.pereiranord.book.ui.vault

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.media.DeviceThumb
import com.pereiranord.book.core.media.ImportSource
import com.pereiranord.book.core.media.MediaAccess
import com.pereiranord.book.core.media.MediaEntry
import com.pereiranord.book.core.media.MediaStoreBrowser
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.theme.BookColors

/** Galeria do aparelho para escolher o que guardar (seleção múltipla, arrastar para selecionar). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPickerScreen(nav: NavHostController) {
    val context = LocalContext.current
    val app = BookApp.instance
    val actions = LocalVaultActions.current
    val settings by app.settings.state.collectAsState()
    var access by remember { mutableStateOf(MediaStoreBrowser.access(context)) }
    var entries by remember { mutableStateOf<List<MediaEntry>?>(null) }
    var bucket by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(setOf<String>()) }
    var reload by remember { mutableStateOf(0) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Session.endExternal()
        access = MediaStoreBrowser.access(context)
        reload++
    }
    fun requestPermission() {
        Session.beginExternal()
        permLauncher.launch(MediaStoreBrowser.requiredPermissions())
    }

    LaunchedEffect(Unit) { if (access == MediaAccess.NONE) requestPermission() }
    LaunchedEffect(access, reload) {
        if (access != MediaAccess.NONE) entries = MediaStoreBrowser.query(context)
    }

    val all = entries.orEmpty()
    val buckets = remember(all) { all.groupBy { it.bucket }.map { it.key to it.value.size }.sortedByDescending { it.second } }
    val shown = remember(all, bucket) { if (bucket == null) all else all.filter { it.bucket == bucket } }
    val byKey = remember(all) { all.associateBy { it.uri.toString() } }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { Text(if (selected.isEmpty()) "Escolher da galeria" else "${selected.size} selecionado(s)") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.Outlined.Close, "Fechar") } },
                actions = {
                    if (shown.isNotEmpty()) IconButton(onClick = {
                        val keys = shown.map { it.uri.toString() }.toSet()
                        selected = if (selected.containsAll(keys)) selected - keys else selected + keys
                    }) { Icon(Icons.Outlined.SelectAll, "Selecionar tudo") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        bottomBar = {
            if (selected.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    Button(
                        onClick = {
                            val sources = selected.mapNotNull { byKey[it] }.map { e ->
                                ImportSource(e.uri, e.name, e.mime, e.size, e.dateTaken)
                            }
                            actions.requestImport(sources, null)
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        val bytes = selected.mapNotNull { byKey[it]?.size }.sum()
                        Text("Guardar ${selected.size} no cofre · ${Fmt.bytes(bytes)}")
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when {
                access == MediaAccess.NONE -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.PhotoLibrary, null, tint = BookColors.BlueSoft)
                    Spacer(Modifier.height(12.dp))
                    Text("O Book precisa acessar a galeria para você escolher o que guardar.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    Text("O acesso é só de leitura e nada sai do aparelho.", color = BookColors.TextMuted)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { requestPermission() }) { Text("Permitir acesso") }
                    TextButton(onClick = { nav.popBackStack(); actions.openDocuments(null) }) { Text("Usar o seletor de arquivos") }
                }
                entries == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    if (access == MediaAccess.PARTIAL) {
                        InfoBanner("Você deu acesso só a algumas fotos.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            TextButton(onClick = { requestPermission() }) { Text("Escolher mais") }
                        }
                    }
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = bucket == null, onClick = { bucket = null }, label = { Text("Todas (${all.size})") }) }
                        items(buckets, key = { it.first }) { (name, count) ->
                            FilterChip(selected = bucket == name, onClick = { bucket = name }, label = { Text("$name ($count)") })
                        }
                    }
                    Text(
                        "Toque para marcar · segure e arraste para marcar vários",
                        style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    SelectableGrid(
                        items = shown,
                        key = { it.uri.toString() },
                        date = { it.dateTaken },
                        columns = settings.gridColumns.coerceAtLeast(3),
                        onColumnsChange = { c -> app.settings.update { it.copy(gridColumns = c) } },
                        selected = selected,
                        onSelectedChange = { selected = it },
                        onOpen = { e -> val k = e.uri.toString(); selected = if (k in selected) selected - k else selected + k },
                        groupByDate = true,
                        listView = false,
                        contentPadding = PaddingValues(bottom = 24.dp),
                        cell = { e, sel, _ ->
                            Box(Modifier.fillMaxSize().selectedFrame(sel)) {
                                AsyncImage(
                                    model = DeviceThumb(e.uri, e.id, e.isVideo),
                                    contentDescription = e.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (e.isVideo) {
                                    Text(
                                        Fmt.duration(e.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                            .then(Modifier.padding(horizontal = 2.dp)),
                                    )
                                }
                                SelectionBadge(sel, true, Modifier.align(Alignment.TopEnd))
                            }
                        },
                        row = { _, _, _ -> },
                    )
                }
            }
        }
    }
}
