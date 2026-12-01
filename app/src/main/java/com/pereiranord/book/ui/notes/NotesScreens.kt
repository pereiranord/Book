package com.pereiranord.book.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.docs.DocKind
import com.pereiranord.book.core.docs.DocTypes
import com.pereiranord.book.core.notes.NoteLine
import com.pereiranord.book.core.notes.NoteText
import com.pereiranord.book.core.vault.Note
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.EmptyState
import com.pereiranord.book.ui.vault.ItemThumb
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import com.pereiranord.book.ui.vault.isViewable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val NOTE_COLORS = listOf(
    BookColors.Surface, Color(0xFF1E3A5F), Color(0xFF1F4D3A), Color(0xFF5C4B16),
    Color(0xFF5C2626), Color(0xFF3E2C5C), Color(0xFF164D4D), Color(0xFF5C3A16),
)

fun noteColor(i: Int) = NOTE_COLORS.getOrElse(i) { NOTE_COLORS[0] }

suspend fun createNote(vault: Vault): String {
    val now = System.currentTimeMillis()
    val note = Note(id = Rand.hex(8), createdAt = now, updatedAt = now)
    vault.notes.update { it.copy(notes = it.notes + note) }
    return note.id
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotesScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val data by vault.notes.value.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val notes = remember(data, query) {
        val q = query.trim().lowercase()
        data.notes
            .filter { q.isEmpty() || it.title.lowercase().contains(q) || NoteText.plain(it.body).lowercase().contains(q) }
            .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updatedAt })
    }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    if (searching) PrivateTextField(query, { query = it }, "Buscar nas notas…", Modifier.fillMaxWidth().padding(end = 8.dp))
                    else Text("Notas")
                },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                        Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "Fechar busca" else "Buscar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { scope.launch { nav.navigate(Routes.note(createNote(vault))) } },
                containerColor = BookColors.Blue, contentColor = Color.White, modifier = Modifier.padding(bottom = 64.dp),
            ) { Icon(Icons.Outlined.Add, "Nova nota") }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (notes.isEmpty()) {
                EmptyState(if (query.isBlank()) "Nenhuma nota" else "Nada encontrado", "Notas ficam criptografadas dentro do cofre.")
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 140.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(notes, key = { it.id }) { n -> NoteCard(n) { nav.navigate(Routes.note(n.id)) } }
                }
            }
        }
    }
}

@Composable
private fun NoteCard(n: Note, onClick: () -> Unit) {
    val (done, total) = remember(n.body) { NoteText.taskProgress(n.body) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(noteColor(n.color))
            .border(1.dp, BookColors.Outline.copy(alpha = if (n.color == 0) 1f else 0.3f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(n.title.ifBlank { "Sem título" }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                color = if (n.title.isBlank()) BookColors.TextMuted else BookColors.Text)
            if (n.pinned) Icon(Icons.Filled.PushPin, "Fixada", tint = BookColors.BlueSoft, modifier = Modifier.size(16.dp))
        }
        val preview = remember(n.body) { NoteText.plain(n.body).trim() }
        if (preview.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(preview, style = MaterialTheme.typography.bodySmall, color = BookColors.Text.copy(alpha = 0.85f), maxLines = 8, overflow = TextOverflow.Ellipsis)
        }
        if (total > 0 || n.attachments.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (total > 0) {
                    Icon(Icons.Outlined.CheckBox, null, tint = BookColors.TextMuted, modifier = Modifier.size(14.dp))
                    Text(" $done/$total  ", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
                }
                if (n.attachments.isNotEmpty()) {
                    Icon(Icons.Outlined.AttachFile, null, tint = BookColors.TextMuted, modifier = Modifier.size(14.dp))
                    Text(" ${n.attachments.size}", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(Fmt.dateTime(n.updatedAt), style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NoteEditorScreen(nav: NavHostController, noteId: String) {
    val vault = LocalVault.current
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    val data by vault.notes.value.collectAsState()
    val index by vault.index.collectAsState()
    val note = data.notes.firstOrNull { it.id == noteId }
    if (note == null) {
        LaunchedEffect(Unit) { nav.popBackStack() }
        return
    }
    var title by remember(noteId) { mutableStateOf(note.title) }
    var body by remember(noteId) { mutableStateOf(note.body) }
    var editing by remember(noteId) { mutableStateOf(note.body.isBlank()) }
    var colorMenu by remember { mutableStateOf(false) }
    var attachDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var removeAttachment by remember { mutableStateOf<String?>(null) }
    val editorState = remember { MarkdownEditorState() }

    fun save(t: String = title, b: String = body) {
        val cur = vault.notes.value.value.notes.firstOrNull { it.id == noteId } ?: return
        if (cur.title == t && cur.body == b) return
        app.appScope.launch(Dispatchers.IO) {
            runCatching { vault.notes.update { d -> d.copy(notes = d.notes.map { if (it.id == noteId) it.copy(title = t, body = b, updatedAt = System.currentTimeMillis()) else it }) } }
        }
    }
    fun updateNote(f: (Note) -> Note) {
        scope.launch { runCatching { vault.notes.update { d -> d.copy(notes = d.notes.map { if (it.id == noteId) f(it) else it }) } } }
    }

    // Salva sozinho enquanto digita.
    LaunchedEffect(title, body) { delay(700); save() }
    DisposableEffect(noteId) {
        onDispose {
            val cur = vault.notes.value.value.notes.firstOrNull { it.id == noteId }
            if (cur != null && title.isBlank() && body.isBlank() && cur.attachments.isEmpty()) {
                // Nota vazia: não guarda.
                app.appScope.launch(Dispatchers.IO) { runCatching { vault.notes.update { d -> d.copy(notes = d.notes.filterNot { it.id == noteId }) } } }
            } else save()
        }
    }
    BackHandler(enabled = editing && body.isNotBlank()) { editing = false }

    Scaffold(
        containerColor = noteColor(note.color),
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    IconButton(onClick = { editing = !editing; if (editing) editorState.focus() }) {
                        Icon(if (editing) Icons.Outlined.Visibility else Icons.Outlined.Edit, if (editing) "Ver" else "Editar")
                    }
                    IconButton(onClick = { updateNote { it.copy(pinned = !it.pinned) } }) {
                        Icon(if (note.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (note.pinned) "Desafixar" else "Fixar")
                    }
                    Box {
                        IconButton(onClick = { colorMenu = true }) { Icon(Icons.Outlined.Palette, "Cor") }
                        DropdownMenu(colorMenu, onDismissRequest = { colorMenu = false }) {
                            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NOTE_COLORS.forEachIndexed { i, c ->
                                    Box(
                                        Modifier.size(32.dp).clip(CircleShape).background(c)
                                            .border(if (i == note.color) 2.dp else 1.dp, if (i == note.color) BookColors.Blue else BookColors.Outline, CircleShape)
                                            .clickable { colorMenu = false; updateNote { it.copy(color = i) } },
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = { attachDialog = true }) { Icon(Icons.Outlined.AttachFile, "Anexar do cofre") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Apagar nota") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = noteColor(note.color)),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            PrivateTextField(title, { title = it }, "Título", Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            val atts = note.attachments.mapNotNull { id -> index.items.firstOrNull { it.id == id && it.trashedAt == null } }
            if (atts.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(12.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(atts, key = { it.id }) { item ->
                        ItemThumb(
                            vault.id, item,
                            Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).combinedClickable(
                                onClick = {
                                    when {
                                        isViewable(item) -> nav.navigate(Routes.viewer("all", item.id))
                                        DocTypes.of(item) != DocKind.NONE -> nav.navigate(Routes.doc(item.id))
                                    }
                                },
                                onLongClick = { removeAttachment = item.id },
                            ),
                            iconSize = 26,
                        )
                    }
                }
            }
            if (editing) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    IconButton(onClick = { editorState.wrap("**") }) { Icon(Icons.Outlined.FormatBold, "Negrito") }
                    IconButton(onClick = { editorState.wrap("*") }) { Icon(Icons.Outlined.FormatItalic, "Itálico") }
                    IconButton(onClick = { editorState.prefix("# ") }) { Icon(Icons.Outlined.Title, "Título") }
                    IconButton(onClick = { editorState.prefix("- ") }) { Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, "Lista") }
                    IconButton(onClick = { editorState.prefix("- [ ] ") }) { Icon(Icons.Outlined.CheckBox, "Tarefa") }
                }
                MarkdownEditor(body, { body = it }, editorState, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp))
            } else {
                NotePreview(body, Modifier.weight(1f).fillMaxWidth(), onToggle = { line -> body = NoteText.toggleTask(body, line) }, onEdit = { editing = true })
            }
            Text(
                "Criptografada no cofre · editada ${Fmt.dateTime(note.updatedAt)}",
                style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted,
                modifier = Modifier.padding(12.dp),
            )
        }
    }

    if (attachDialog) {
        AttachPickerDialog(vault, note.attachments.toSet(), onDismiss = { attachDialog = false }) { ids ->
            attachDialog = false
            updateNote { it.copy(attachments = (it.attachments + ids).distinct(), updatedAt = System.currentTimeMillis()) }
        }
    }
    removeAttachment?.let { id ->
        ConfirmDialog("Remover anexo?", "O arquivo continua no cofre; só sai desta nota.", "Remover",
            onConfirm = { updateNote { it.copy(attachments = it.attachments - id) } }, onDismiss = { removeAttachment = null })
    }
    if (confirmDelete) {
        ConfirmDialog("Apagar nota?", "A nota será apagada para sempre. Os anexos continuam no cofre.", "Apagar", danger = true,
            onConfirm = {
                title = ""; body = ""
                scope.launch {
                    runCatching { vault.notes.update { d -> d.copy(notes = d.notes.filterNot { it.id == noteId }) } }
                    nav.popBackStack()
                }
            },
            onDismiss = { confirmDelete = false })
    }
}

@Composable
private fun NotePreview(body: String, modifier: Modifier, onToggle: (Int) -> Unit, onEdit: () -> Unit) {
    val lines = remember(body) { NoteText.lines(body) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (body.isBlank()) {
            Text("Toque para escrever…", color = BookColors.TextMuted, modifier = Modifier.clickable(onClick = onEdit))
        }
        lines.forEach { l ->
            when (l) {
                is NoteLine.Heading -> InlineText(l.text, when (l.level) { 1 -> MaterialTheme.typography.headlineSmall; 2 -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.titleMedium }, Modifier.padding(vertical = 4.dp))
                is NoteLine.Task -> Row(Modifier.fillMaxWidth().clickable { onToggle(l.index) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (l.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, if (l.done) "Feita" else "Pendente", tint = BookColors.BlueSoft)
                    Spacer(Modifier.width(8.dp))
                    InlineText(l.text, MaterialTheme.typography.bodyLarge, strike = l.done)
                }
                is NoteLine.Bullet -> Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•  ", color = BookColors.BlueSoft, style = MaterialTheme.typography.bodyLarge)
                    InlineText(l.text, MaterialTheme.typography.bodyLarge)
                }
                is NoteLine.Para -> if (l.text.isBlank()) Spacer(Modifier.height(10.dp)) else InlineText(l.text, MaterialTheme.typography.bodyLarge, Modifier.clickable(onClick = onEdit).padding(vertical = 2.dp))
            }
        }
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun InlineText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, strike: Boolean = false) {
    val s = remember(text, strike) {
        buildAnnotatedString {
            NoteText.inline(text).forEach { r ->
                withStyle(SpanStyle(
                    fontWeight = if (r.bold) FontWeight.Bold else null,
                    fontStyle = if (r.italic) FontStyle.Italic else null,
                    textDecoration = if (strike) TextDecoration.LineThrough else null,
                    color = if (strike) BookColors.TextMuted else Color.Unspecified,
                )) { append(r.text) }
            }
        }
    }
    Text(s, style = style, modifier = modifier)
}

/** Escolher arquivos do cofre para anexar à nota. */
@Composable
fun AttachPickerDialog(vault: Vault, already: Set<String>, onDismiss: () -> Unit, onPick: (List<String>) -> Unit) {
    val index by vault.index.collectAsState()
    var selected by remember { mutableStateOf(setOf<String>()) }
    val items = remember(index) { index.live.filter { it.id !in already }.sortedByDescending { it.addedAt } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Anexar do cofre") },
        text = {
            if (items.isEmpty()) Text("Não há arquivos no cofre para anexar.", color = BookColors.TextMuted)
            else LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 420.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(items, key = { it.id }) { item ->
                    val sel = item.id in selected
                    Box(
                        Modifier.size(84.dp).clip(RoundedCornerShape(10.dp))
                            .border(if (sel) 3.dp else 0.dp, if (sel) BookColors.Blue else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { selected = if (sel) selected - item.id else selected + item.id },
                    ) {
                        ItemThumb(vault.id, item, Modifier.fillMaxSize(), iconSize = 24)
                        if (!item.hasThumb) Text(item.name, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.5f)).padding(2.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = selected.isNotEmpty(), onClick = { onPick(selected.toList()) }) { Text("Anexar (${selected.size})") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

