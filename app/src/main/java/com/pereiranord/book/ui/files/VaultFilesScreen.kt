package com.pereiranord.book.ui.files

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
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.files.MatchKind
import com.pereiranord.book.core.files.VaultDupGroup
import com.pereiranord.book.core.files.VaultScanner
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.Filters
import com.pereiranord.book.ui.vault.ItemThumb
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import com.pereiranord.book.ui.vault.isViewable
import kotlinx.coroutines.launch

private enum class VTab(val label: String) { DUPLICATES("Duplicados"), FILES("Arquivos") }
private enum class VSort(val label: String) { SIZE("Maiores"), NAME("Nome"), DATE("Mais recentes") }

/**
 * Gerenciador de arquivos do COFRE (galeria trancada): categorias, pesquisa, espaço ocupado e
 * arquivos repetidos. Tudo acontece dentro do cofre, sem descriptografar nada para o disco.
 * "Excluir" manda para a lixeira do cofre (recuperável) ou apaga de vez — sempre com confirmação,
 * e a cópia principal de cada grupo nunca é apagada.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultFilesScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    val state by VaultScanner.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(VTab.DUPLICATES) }
    var kind by remember { mutableStateOf<ItemKind?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(VSort.SIZE) }
    val selected = remember { mutableStateMapOf<String, VaultItem>() }
    val keep = remember { mutableStateMapOf<String, String>() } // hash → id da cópia principal
    var confirmDelete by remember { mutableStateOf(false) }
    var matchFilter by remember { mutableStateOf<MatchKind?>(null) }

    LaunchedEffect(vault.id) { VaultScanner.reset(vault.id) }
    val ready = (state as? VaultScanner.State.Ready)?.takeIf { it.vaultId == vault.id }
    LaunchedEffect(ready?.at) { ready?.groups?.forEach { g -> if (keep[g.hash] == null) keep[g.hash] = VaultScanner.suggestKeep(g, index.albums).id } }

    val albums = remember(index.albums) { index.albums.associate { it.id to it.name } }
    fun place(item: VaultItem) = item.albumId?.let { albums[it] }?.let { "Álbum $it" } ?: "Sem álbum"
    fun matches(i: VaultItem) = (kind == null || i.kind == kind) &&
        (query.isBlank() || i.name.contains(query, true) || place(i).contains(query, true))

    // Com a lista mudando (itens apagados em outra tela), os grupos acompanham.
    val liveIds = remember(index) { index.live.map { it.id }.toSet() }
    val allGroups = remember(ready, liveIds) {
        ready?.groups.orEmpty().mapNotNull { g -> g.items.filter { it.id in liveIds }.takeIf { it.size > 1 }?.let { g.copy(items = it) } }
    }
    val groups = remember(allGroups, kind, query, matchFilter) {
        allGroups.filter { g -> (matchFilter == null || g.kind == matchFilter) && g.items.any(::matches) }
    }
    val files = remember(index, kind, query, sort) {
        index.live.filter(::matches).let { l ->
            when (sort) { VSort.SIZE -> l.sortedByDescending { it.size }; VSort.NAME -> l.sortedBy { it.name.lowercase() }; VSort.DATE -> l.sortedByDescending { it.sortDate } }
        }
    }
    val selectedSize = selected.values.sumOf { it.size }

    var facade by remember { mutableStateOf<VaultItem?>(null) }
    fun open(item: VaultItem, group: List<VaultItem>?) {
        when {
            com.pereiranord.book.core.vault.DecoyFacade.isFacade(item) -> facade = item
            isViewable(item) -> nav.navigate(Routes.viewer(group?.filter(::isViewable)?.joinToString(",", prefix = "ids-") { it.id } ?: "all", item.id))
            DocTypes.of(item) != DocKind.NONE -> nav.navigate(Routes.doc(item.id))
            else -> scope.launch { snackbar.showSnackbar("Sem pré-visualização para este tipo de arquivo") }
        }
    }

    /** Seleciona as cópias (nunca a principal). [onlyExact]: só os idênticos. */
    fun selectDuplicates(onlyExact: Boolean) {
        selected.clear()
        val principals = allGroups.mapNotNull { keep[it.hash] }.toSet() // um arquivo pode estar em 2 grupos
        groups.filter { !onlyExact || it.kind == MatchKind.EXACT }.forEach { g -> g.items.filter { it.id !in principals }.forEach { selected[it.id] = it } }
    }

    fun rescan() { selected.clear(); keep.clear(); VaultScanner.scan(app.appScope, vault) }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Gerenciador de arquivos") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    if (state !is VaultScanner.State.Hashing && ready != null) {
                        IconButton(onClick = { rescan() }) { Icon(Icons.Outlined.Refresh, "Analisar de novo") }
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
                        Text(Fmt.bytes(selectedSize), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    }
                    TextButton(onClick = { selected.clear() }) { Text("Limpar") }
                    Button(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Excluir") }
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ---- Espaço ocupado no cofre ----
            item {
                Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                    val live = index.live
                    Text("Galeria trancada", style = MaterialTheme.typography.titleSmall)
                    Text("${live.size} arquivo(s) · ${Fmt.bytes(live.sumOf { it.size })}" +
                        (if (index.trash.isNotEmpty()) " · lixeira: ${Fmt.bytes(index.trash.sumOf { it.size })}" else ""),
                        style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    Spacer(Modifier.height(8.dp))
                    ItemKind.entries.forEach { k ->
                        val list = live.filter { it.kind == k }
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(Filters.kindTitle(k), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text("${list.size} · ${Fmt.bytes(list.sumOf { it.size })}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        }
                    }
                }
            }
            item {
                TabRow(selectedTabIndex = tab.ordinal, containerColor = BookColors.Background) {
                    VTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.label) }) }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text("Todos") })
                    ItemKind.entries.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = if (kind == k) null else k }, label = { Text(Filters.kindTitle(k)) }) }
                }
            }
            item { PrivateTextField(query, { query = it }, "Pesquisar por nome ou álbum", Modifier.fillMaxWidth()) }

            if (tab == VTab.DUPLICATES) {
                when (val s = state) {
                    is VaultScanner.State.Hashing -> item {
                        Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                            Text("Etapa ${s.step} de ${s.steps}: ${s.phase}", style = MaterialTheme.typography.titleSmall)
                            Text(if (s.step == 1) "Lendo ${Fmt.bytes(s.done)} de ${Fmt.bytes(s.total)} (só os arquivos de tamanho igual precisam ser lidos inteiros)"
                                else if (s.step == 2) "${s.done} de ${s.total} fotos e vídeos" else "Comparando nomes…",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            Text(s.current, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { (s.done.toFloat() / s.total.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = { VaultScanner.cancel() }) { Text("Cancelar") }
                        }
                    }
                    else -> if (ready == null) item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (s is VaultScanner.State.Failed) { InfoBanner("A análise falhou: ${s.message}", warning = true); Spacer(Modifier.height(8.dp)) }
                            Text("Passa por TODOS os arquivos do cofre e procura: arquivos idênticos (mesmo conteúdo, SHA-256), fotos e vídeos parecidos " +
                                "(a mesma imagem em outra qualidade ou compressão) e arquivos com o mesmo nome e tamanho quase igual. " +
                                "Tudo é lido descriptografando só na memória.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { VaultScanner.scan(app.appScope, vault) }) { Text("Procurar duplicados no cofre") }
                        }
                    }
                }
                if (ready != null && state !is VaultScanner.State.Hashing) {
                    val wasted = groups.sumOf { it.wasted }
                    item {
                        Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp)) {
                            Text(if (allGroups.isEmpty()) "Nenhum arquivo repetido no cofre" else "${allGroups.size} grupo(s) de arquivos repetidos", style = MaterialTheme.typography.titleSmall)
                            Text("Analisados: todos os ${ready.scanned} arquivos (${Fmt.bytes(ready.scannedBytes)}). Lidos por inteiro nesta análise: ${Fmt.bytes(ready.readFully)} — " +
                                "o resto foi comparado por tamanho, miniatura e nome (o que já tinha sido lido antes fica guardado).",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            MatchKind.entries.forEach { mk ->
                                val list = allGroups.filter { it.kind == mk }
                                if (list.isNotEmpty()) Text("• ${mk.label}: ${list.size} grupo(s) · ${Fmt.bytes(list.sumOf { it.wasted })}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (groups.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text("${Fmt.bytes(wasted)} podem ser liberados mantendo uma cópia de cada", style = MaterialTheme.typography.bodySmall, color = BookColors.BlueSoft)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { selectDuplicates(onlyExact = true) }, modifier = Modifier.fillMaxWidth()) { Text("Selecionar só os idênticos") }
                                OutlinedButton(onClick = { selectDuplicates(onlyExact = false) }, modifier = Modifier.fillMaxWidth()) { Text("Selecionar todos (inclui parecidos)") }
                            }
                            OutlinedButton(onClick = { rescan() }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Analisar de novo")
                            }
                        }
                    }
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = matchFilter == null, onClick = { matchFilter = null }, label = { Text("Todos os tipos") })
                            MatchKind.entries.forEach { mk -> FilterChip(selected = matchFilter == mk, onClick = { matchFilter = if (matchFilter == mk) null else mk }, label = { Text(mk.label) }) }
                        }
                    }
                    items(groups, key = { it.hash }) { g ->
                        VaultGroupCard(vault.id, g, keep[g.hash], selected, ::place,
                            onKeep = { id -> keep[g.hash] = id; selected.remove(id) }, onOpen = { open(it, g.items) })
                    }
                }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${files.size} arquivo(s) · ${Fmt.bytes(files.sumOf { it.size })}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.weight(1f))
                        VSort.entries.forEach { o -> TextButton(onClick = { sort = o }) { Text(o.label, color = if (sort == o) BookColors.BlueSoft else BookColors.TextMuted) } }
                    }
                }
                items(files, key = { "v" + it.id }) { item ->
                    VaultFileRow(vault.id, item, place(item), checked = selected.containsKey(item.id), enabled = true, principal = false,
                        onCheck = { on -> if (on) selected[item.id] = item else selected.remove(item.id) }, onClick = { open(item, null) })
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { nav.navigate(Routes.FILES_PHONE) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Analisar também o armazenamento do celular")
                }
            }
        }
    }

    facade?.let { f -> com.pereiranord.book.ui.vault.FacadeCrashDialog(f.name) { facade = null } }
    if (confirmDelete) {
        // A cópia principal de um grupo nunca é apagada.
        val principals = allGroups.mapNotNull { keep[it.hash] }.toSet()
        val safe = selected.values.filter { it.id !in principals }
        val ids = safe.map { it.id }.toSet()
        fun finish(msg: String) {
            ids.forEach { selected.remove(it) }
            VaultScanner.removed(ids)
            scope.launch { snackbar.showSnackbar(msg) }
        }
        AlertDialog(
            onDismissRequest = { confirmDelete = false }, containerColor = BookColors.SurfaceHigh,
            title = { Text("Excluir ${safe.size} arquivo(s) do cofre?", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
            text = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Na lixeira dá para recuperar depois (o espaço é liberado quando ela esvaziar). Apagar de vez libera ${Fmt.bytes(safe.sumOf { it.size })} agora e não pode ser desfeito.",
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = {
                        confirmDelete = false
                        scope.launch { VaultOps.trash(vault, ids); finish("${ids.size} arquivo(s) na lixeira do cofre") }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Mover para a lixeira") }
                    OutlinedButton(onClick = {
                        confirmDelete = false
                        scope.launch { VaultOps.deleteForever(vault, ids); finish("${ids.size} arquivo(s) apagados · ${Fmt.bytes(safe.sumOf { it.size })} liberados") }
                    }, modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, BookColors.Danger)) {
                        Text("Apagar de vez", color = BookColors.Danger)
                    }
                    TextButton(onClick = { confirmDelete = false }, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun VaultGroupCard(
    vaultId: String, g: VaultDupGroup, keepId: String?, selected: MutableMap<String, VaultItem>,
    place: (VaultItem) -> String, onKeep: (String) -> Unit, onOpen: (VaultItem) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).border(1.dp, BookColors.Outline, CardShape).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val color = when (g.kind) { MatchKind.EXACT -> BookColors.Blue; MatchKind.SIMILAR -> BookColors.Warning; MatchKind.NAME -> BookColors.TextMuted }
            Text(g.kind.label, style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (g.kind == MatchKind.EXACT) "${g.items.size} cópias · ${Fmt.bytes(g.size)} cada" else "${g.items.size} arquivos",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${Fmt.bytes(g.wasted)} a liberar", style = MaterialTheme.typography.labelMedium, color = BookColors.BlueSoft)
        }
        val first = g.items.first()
        Text("${Filters.kindTitle(first.kind)} · ${formatOf(first)} · ${g.kind.explain}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        Spacer(Modifier.height(6.dp))
        g.items.forEach { item ->
            val principal = item.id == keepId
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    VaultFileRow(vaultId, item, place(item), checked = selected.containsKey(item.id), enabled = !principal, principal = principal,
                        onCheck = { on -> if (on) selected[item.id] = item else selected.remove(item.id) }, onClick = { onOpen(item) })
                }
                IconButton(onClick = { onKeep(item.id) }) {
                    Icon(if (principal) Icons.Outlined.Star else Icons.Outlined.StarBorder, if (principal) "Cópia principal" else "Manter esta como principal",
                        tint = if (principal) BookColors.Warning else BookColors.TextMuted)
                }
            }
        }
    }
}

private fun formatOf(item: VaultItem): String =
    item.name.substringAfterLast('.', "").uppercase().ifEmpty { item.mime.substringAfter('/').uppercase() }

@Composable
private fun VaultFileRow(vaultId: String, item: VaultItem, place: String, checked: Boolean, enabled: Boolean, principal: Boolean, onCheck: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onCheck)
        ItemThumb(vaultId, item, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), iconSize = 22)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text("$place · ${formatOf(item)}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
            Text((if (principal) "Principal · " else "") + "${Fmt.bytes(item.size)} · ${Fmt.dateTime(item.sortDate)}" + if (item.favorite) " · favorito" else "",
                style = MaterialTheme.typography.labelSmall, color = if (principal) BookColors.Warning else BookColors.TextMuted)
        }
    }
}
