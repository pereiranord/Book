package com.pereiranord.book.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.security.RootDetector
import com.pereiranord.book.core.recorder.AudioRecorderEngine
import com.pereiranord.book.core.recorder.RecStatus
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.StorageStats
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.Pill
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val actions = LocalVaultActions.current
    val app = BookApp.instance
    val context = LocalContext.current
    val index by vault.index.collectAsState()
    val recoveryOk by app.settings.recoveryConfirmedFlow.collectAsState()
    var stats by remember { mutableStateOf<StorageStats?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    val rooted = remember { RootDetector.isProbablyRooted(context) }
    val a11yRisk = com.pereiranord.book.ui.components.a11ySpiesPresent()
    val recState by AudioRecorderEngine.state.collectAsState()

    LaunchedEffect(index) { stats = withContext(Dispatchers.IO) { runCatching { vault.stats() }.getOrNull() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Book") },
                actions = {
                    IconButton(onClick = { nav.navigate(Routes.SEARCH) }) { Icon(Icons.Outlined.Search, "Buscar") }
                    IconButton(onClick = { Session.lock(LockReason.MANUAL) }) { Icon(Icons.Outlined.Lock, "Trancar agora") }
                    IconButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Icon(Icons.Outlined.Settings, "Configurações") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Outlined.Add, null) },
                text = { Text("Adicionar") },
                containerColor = BookColors.Blue,
                contentColor = Color.White,
                modifier = Modifier.padding(bottom = 64.dp),
            )
        },
        containerColor = BookColors.Background,
    ) { pad ->
        val live = index.live
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 180.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rooted) item {
                InfoBanner("Este aparelho parece ter ROOT. Apps com root podem capturar a tela ou a senha. Use o Book com cuidado.", warning = true)
            }
            if (a11yRisk) item { com.pereiranord.book.ui.components.A11yWarning() }
            if (recState.status != RecStatus.IDLE) item {
                InfoBanner(
                    when (recState.status) {
                        RecStatus.PAUSED -> "Gravação pausada · ${Fmt.duration(recState.elapsedMs)}"
                        RecStatus.SAVING -> "Salvando gravação…"
                        else -> "Gravando áudio · ${Fmt.duration(recState.elapsedMs)}"
                    },
                ) { TextButton(onClick = { nav.navigate(Routes.RECORDER) }) { Text("Abrir") } }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuickAction("Câmera", Icons.Outlined.PhotoCamera, Modifier.weight(1f)) { nav.navigate(Routes.CAMERA) }
                    QuickAction("Gravar", Icons.Outlined.Mic, Modifier.weight(1f)) { nav.navigate(Routes.RECORDER) }
                    QuickAction("Importar", Icons.Outlined.Add, Modifier.weight(1f)) { showAdd = true }
                }
            }
            if (!recoveryOk) item {
                InfoBanner("Você ainda não confirmou o código de recuperação.", warning = true) {
                    TextButton(onClick = { nav.navigate(Routes.NEW_RECOVERY) }) { Text("Gerar") }
                }
            }
            item {
                val cats = listOf(
                    Cat("Fotos", Icons.Outlined.Photo, BookColors.KindPhoto, live.count { it.kind == ItemKind.PHOTO }) { nav.navigate(Routes.items(Filters.kind(ItemKind.PHOTO))) },
                    Cat("Vídeos", Icons.Outlined.Movie, BookColors.KindVideo, live.count { it.kind == ItemKind.VIDEO }) { nav.navigate(Routes.items(Filters.kind(ItemKind.VIDEO))) },
                    Cat("Documentos", Icons.Outlined.Description, BookColors.KindDoc, live.count { it.kind == ItemKind.DOCUMENT }) { nav.navigate(Routes.items(Filters.kind(ItemKind.DOCUMENT))) },
                    Cat("Áudios", Icons.Outlined.AudioFile, BookColors.KindAudio, live.count { it.kind == ItemKind.AUDIO }) { nav.navigate(Routes.items(Filters.kind(ItemKind.AUDIO))) },
                    Cat("Álbuns", Icons.Outlined.Collections, BookColors.BlueSoft, index.albums.size) { nav.navigate(Routes.ALBUMS) },
                    Cat("Outros", Icons.AutoMirrored.Outlined.InsertDriveFile, BookColors.KindOther, live.count { it.kind == ItemKind.OTHER }) { nav.navigate(Routes.items(Filters.kind(ItemKind.OTHER))) },
                    Cat("Favoritos", Icons.Outlined.FavoriteBorder, BookColors.Danger, live.count { it.favorite }) { nav.navigate(Routes.items("fav")) },
                    Cat("Lixeira", Icons.Outlined.Delete, BookColors.TextMuted, index.trash.size) { nav.navigate(Routes.items("trash")) },
                )
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cats.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { c -> CategoryCard(c, Modifier.weight(1f)) }
                        }
                    }
                }
            }
            item {
                Text("Cofre de dados", style = MaterialTheme.typography.titleSmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip("Notas", Icons.AutoMirrored.Outlined.StickyNote2, Modifier.weight(1f)) { nav.navigate(Routes.NOTES) }
                    ToolChip("Senhas", Icons.Outlined.Key, Modifier.weight(1f)) { nav.navigate(Routes.PASSWORDS) }
                    ToolChip("Navegador", Icons.Outlined.Language, Modifier.weight(1f)) { nav.navigate(Routes.BROWSER) }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(if (vault.isDecoy) "Apps" else "Cofre de apps", Icons.Outlined.Apps, Modifier.weight(1f)) { nav.navigate(Routes.APPS) }
                    ToolChip("Arquivos", Icons.Outlined.FolderOpen, Modifier.weight(1f)) { nav.navigate(Routes.FILES) }
                }
            }
            val recent = live.sortedByDescending { it.addedAt }.take(12)
            if (recent.isNotEmpty()) item {
                Text("Adicionados recentemente", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recent, key = { it.id }) { item ->
                        Box(Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).clickable {
                            if (item.kind == ItemKind.PHOTO || item.kind == ItemKind.VIDEO || item.kind == ItemKind.AUDIO) nav.navigate(Routes.viewer("all", item.id))
                            else nav.navigate(Routes.items(Filters.kind(item.kind)))
                        }) {
                            ItemThumb(vault.id, item, Modifier.fillMaxSize())
                            FavoriteDecor(item.favorite, small = true)
                        }
                    }
                }
            }
            item { stats?.let { StorageCard(it) } }
        }
    }

    if (showAdd) {
        ModalBottomSheet(onDismissRequest = { showAdd = false }, containerColor = BookColors.SurfaceHigh) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Text("Adicionar ao cofre", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 12.dp))
                AddOption(Icons.Outlined.PhotoCamera, "Câmera do Book", "Fotos e vídeos direto no cofre, sem passar pela galeria") {
                    showAdd = false; nav.navigate(Routes.CAMERA)
                }
                AddOption(Icons.Outlined.Mic, "Gravar áudio", "Gravação criptografada enquanto grava") {
                    showAdd = false; nav.navigate(Routes.RECORDER)
                }
                AddOption(Icons.Outlined.PhotoLibrary, "Fotos e vídeos da galeria", "Escolha várias de uma vez") {
                    showAdd = false; nav.navigate(Routes.PICKER)
                }
                AddOption(Icons.Outlined.FolderOpen, "Arquivos", "Documentos, PDFs, áudios, qualquer arquivo") {
                    showAdd = false; actions.openDocuments(null)
                }
                AddOption(Icons.Outlined.FolderZip, "Extrair ZIP", "Extrai um .zip do celular direto para o cofre (aceita ZIP com senha)") {
                    showAdd = false; actions.openZip()
                }
                Spacer(Modifier.height(8.dp))
                Text("Dica: em qualquer app, use Compartilhar → Book.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
            }
        }
    }
}

private data class Cat(val title: String, val icon: ImageVector, val color: Color, val count: Int, val onClick: () -> Unit)

@Composable
private fun CategoryCard(c: Cat, modifier: Modifier) {
    Row(
        modifier
            .background(BookColors.Surface, CardShape)
            .border(1.dp, BookColors.Outline, CardShape)
            .clip(CardShape)
            .clickable(onClick = c.onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(c.color.copy(alpha = 0.15f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(c.icon, null, tint = c.color)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${c.count}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        }
    }
}

@Composable
private fun QuickAction(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(BookColors.BlueDeep.copy(alpha = 0.45f)).clickable(onClick = onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = BookColors.BlueSoft)
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ToolChip(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(BookColors.Surface).border(1.dp, BookColors.Outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = BookColors.BlueSoft)
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun AddOption(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(BookColors.BlueDeep, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = BookColors.BlueSoft)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        }
    }
}

@Composable
fun StorageCard(stats: StorageStats) {
    val used = stats.byKind.values.sum()
    Column(
        Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).border(1.dp, BookColors.Outline, CardShape).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Espaço usado", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Pill("${Fmt.bytes(stats.totalBytes)} no disco")
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(BookColors.SurfaceHighest)) {
            if (used > 0) {
                ItemKind.entries.forEach { k ->
                    val v = stats.byKind[k] ?: 0L
                    if (v > 0) Box(Modifier.weight(v.toFloat() / used).fillMaxHeight().background(kindColor(k)))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        ItemKind.entries.forEach { k ->
            val v = stats.byKind[k] ?: 0L
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(kindColor(k), RoundedCornerShape(3.dp)))
                Spacer(Modifier.width(8.dp))
                Text(Filters.kindTitle(k), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(Fmt.bytes(v), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
            }
        }
        if (stats.trashBytes > 0) {
            Text("Na lixeira: ${Fmt.bytes(stats.trashBytes)}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
        }
        Text("Livre no aparelho: ${Fmt.bytes(stats.freeBytes)}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
    }
}
