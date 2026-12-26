package com.pereiranord.book.ui.passwords

import com.pereiranord.book.ui.components.hiddenFromA11y
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.passwords.GeneratorOptions
import com.pereiranord.book.core.passwords.PasswordTools
import com.pereiranord.book.core.passwords.Strength
import com.pereiranord.book.core.vault.PasswordEntry
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.lock.copySensitive
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.EmptyState
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import kotlinx.coroutines.launch

private val AVATAR = listOf(Color(0xFF3D8BFF), Color(0xFF9B7BFF), Color(0xFF4CD08A), Color(0xFFFFB547), Color(0xFFFF6B6B), Color(0xFF39C5CF))

private const val CLEAR_MS = 30_000L

fun strengthColor(s: Strength) = when (s) {
    Strength.WEAK -> BookColors.Danger
    Strength.MEDIUM -> BookColors.Warning
    Strength.STRONG -> BookColors.Success
    Strength.VERY_STRONG -> BookColors.Blue
}

@Composable
private fun Avatar(title: String) {
    val c = AVATAR[(title.lowercase().hashCode() and 0x7fffffff) % AVATAR.size]
    Box(Modifier.size(42.dp).clip(CircleShape).background(c.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
        Text(title.trim().take(1).uppercase().ifEmpty { "?" }, color = c, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordsScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val data by vault.passwords.value.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<PasswordEntry?>(null) }
    var generator by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val list = remember(data, query) {
        val q = query.trim().lowercase()
        data.entries.filter { q.isEmpty() || it.title.lowercase().contains(q) || it.username.lowercase().contains(q) || it.url.lowercase().contains(q) }
            .sortedWith(compareByDescending<PasswordEntry> { it.favorite }.thenBy { it.title.lowercase() })
    }

    fun copy(label: String, value: String) {
        copySensitive(context, label, value, CLEAR_MS)
        scope.launch { snackbar.showSnackbar("$label copiado · apaga em 30 s") }
    }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { if (searching) PrivateTextField(query, { query = it }, "Buscar…", Modifier.fillMaxWidth().padding(end = 8.dp)) else Text("Senhas") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, "Buscar") }
                    IconButton(onClick = { generator = true }) { Icon(Icons.Outlined.AutoAwesome, "Gerador de senhas") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { nav.navigate(Routes.passwordEdit("new")) }, containerColor = BookColors.Blue, contentColor = Color.White, modifier = Modifier.padding(bottom = 64.dp)) {
                Icon(Icons.Outlined.Add, "Nova senha")
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (list.isEmpty()) EmptyState(if (query.isBlank()) "Nenhuma senha guardada" else "Nada encontrado", "Logins ficam criptografados dentro do cofre.")
            else LazyColumn(contentPadding = PaddingValues(bottom = 140.dp)) {
                items(list, key = { it.id }) { e ->
                    Row(Modifier.fillMaxWidth().clickable { detail = e }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(e.title)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (e.username.isNotBlank()) Text(e.username, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (e.favorite) Icon(Icons.Filled.Star, "Favorita", tint = BookColors.Warning, modifier = Modifier.size(18.dp))
                        if (e.password.isNotEmpty()) IconButton(onClick = { copy("Senha", e.password) }) { Icon(Icons.Outlined.ContentCopy, "Copiar senha", tint = BookColors.BlueSoft) }
                    }
                }
            }
        }
    }

    detail?.let { d ->
        val current = data.entries.firstOrNull { it.id == d.id } ?: d
        PasswordDetailSheet(current, onDismiss = { detail = null }, onCopy = ::copy,
            onEdit = { detail = null; nav.navigate(Routes.passwordEdit(current.id)) },
            onFavorite = { scope.launch { vault.passwords.update { p -> p.copy(entries = p.entries.map { if (it.id == current.id) it.copy(favorite = !it.favorite) else it }) } } },
            onDelete = { detail = null; scope.launch { vault.passwords.update { p -> p.copy(entries = p.entries.filterNot { it.id == current.id }) } } },
        )
    }
    if (generator) GeneratorDialog(onDismiss = { generator = false }, onUse = null, onCopy = { copy("Senha gerada", it) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasswordDetailSheet(
    e: PasswordEntry, onDismiss: () -> Unit, onCopy: (String, String) -> Unit,
    onEdit: () -> Unit, onFavorite: () -> Unit, onDelete: () -> Unit,
) {
    var reveal by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = BookColors.SurfaceHigh) {
        DisableSelection {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).hiddenFromA11y(com.pereiranord.book.ui.components.a11ySpiesPresent())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(e.title); Spacer(Modifier.width(12.dp))
                    Text(e.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = onFavorite) { Icon(if (e.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favorita", tint = if (e.favorite) BookColors.Warning else BookColors.TextMuted) }
                }
                Spacer(Modifier.height(12.dp))
                if (e.username.isNotBlank()) Field("Usuário / e-mail", e.username) { onCopy("Usuário", e.username) }
                if (e.password.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Senha", style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted)
                            Text(if (reveal) e.password else "•".repeat(minOf(e.password.length, 16)), fontFamily = FontFamily.Monospace, fontSize = 17.sp)
                            val st = PasswordTools.strength(e.password)
                            Text(st.label, color = strengthColor(st), style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { reveal = !reveal }) { Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Ocultar" else "Mostrar") }
                        IconButton(onClick = { onCopy("Senha", e.password) }) { Icon(Icons.Outlined.ContentCopy, "Copiar senha") }
                    }
                }
                if (e.url.isNotBlank()) Field("Site", e.url) { onCopy("Site", e.url) }
                if (e.notes.isNotBlank()) {
                    Text("Observações", style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted, modifier = Modifier.padding(top = 6.dp))
                    Text(e.notes, style = MaterialTheme.typography.bodyMedium)
                }
                Text("Atualizada em ${Fmt.dateTime(e.updatedAt)}", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onEdit, modifier = Modifier.weight(1f)) { Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Editar") }
                    TextButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, null, tint = BookColors.Danger); Spacer(Modifier.width(6.dp)); Text("Apagar", color = BookColors.Danger) }
                }
            }
        }
    }
    if (confirmDelete) ConfirmDialog("Apagar \"${e.title}\"?", "Esse login será apagado para sempre.", "Apagar", danger = true, onConfirm = onDelete, onDismiss = { confirmDelete = false })
}

@Composable
private fun Field(label: String, value: String, onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted)
            Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, "Copiar $label") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordEditScreen(nav: NavHostController, id: String) {
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val existing = remember(id) { vault.passwords.value.value.entries.firstOrNull { it.id == id } }
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var user by remember { mutableStateOf(existing?.username.orEmpty()) }
    var pw by remember { mutableStateOf(existing?.password.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var reveal by remember { mutableStateOf(existing == null) }
    var generator by remember { mutableStateOf(false) }

    fun save() {
        scope.launch {
            val now = System.currentTimeMillis()
            vault.passwords.update { d ->
                if (existing == null) d.copy(entries = d.entries + PasswordEntry(Rand.hex(8), title.trim(), user.trim(), pw, url.trim(), notes, now, now))
                else d.copy(entries = d.entries.map { if (it.id == id) it.copy(title = title.trim(), username = user.trim(), password = pw, url = url.trim(), notes = notes, updatedAt = now) else it })
            }
            nav.popBackStack()
        }
    }

    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Nova senha" else "Editar senha") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                actions = { TextButton(enabled = title.isNotBlank(), onClick = ::save) { Text("Salvar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Nome (site ou app)"); PrivateTextField(title, { title = it }, "Ex.: Banco, Instagram", Modifier.fillMaxWidth())
            Label("Usuário ou e-mail"); PrivateTextField(user, { user = it }, "usuario@exemplo.com", Modifier.fillMaxWidth())
            Label("Senha")
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrivateTextField(pw, { pw = it }, "Senha", Modifier.weight(1f), password = true, reveal = reveal)
                IconButton(onClick = { reveal = !reveal }) { Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Ocultar" else "Mostrar") }
                IconButton(onClick = { generator = true }) { Icon(Icons.Outlined.AutoAwesome, "Gerar senha", tint = BookColors.Blue) }
            }
            if (pw.isNotEmpty()) StrengthBar(pw)
            Label("Site (opcional)"); PrivateTextField(url, { url = it }, "https://", Modifier.fillMaxWidth())
            Label("Observações (opcional)"); PrivateTextField(notes, { notes = it }, "PIN, perguntas de segurança…", Modifier.fillMaxWidth().height(120.dp), singleLine = false)
            Text("Tudo é guardado criptografado no cofre. Os campos usam teclado em modo incógnito.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        }
    }
    if (generator) GeneratorDialog(onDismiss = { generator = false }, onUse = { pw = it; reveal = true; generator = false }, onCopy = null)
}

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted)

@Composable
fun StrengthBar(pw: String) {
    val st = PasswordTools.strength(pw)
    val frac = (PasswordTools.entropyBits(pw) / 100.0).toFloat().coerceIn(0.05f, 1f)
    Column {
        LinearProgressIndicator(progress = { frac }, color = strengthColor(st), trackColor = BookColors.Outline, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        Text("${st.label} · ~${PasswordTools.entropyBits(pw).toInt()} bits", style = MaterialTheme.typography.labelSmall, color = strengthColor(st), modifier = Modifier.padding(top = 2.dp))
    }
}

/** Gerador de senhas: tamanho e tipos de caractere; [onUse] preenche o campo, [onCopy] copia. */
@Composable
fun GeneratorDialog(onDismiss: () -> Unit, onUse: ((String) -> Unit)?, onCopy: ((String) -> Unit)?) {
    var length by remember { mutableFloatStateOf(20f) }
    var upper by remember { mutableStateOf(true) }
    var lower by remember { mutableStateOf(true) }
    var digits by remember { mutableStateOf(true) }
    var symbols by remember { mutableStateOf(true) }
    var avoid by remember { mutableStateOf(true) }
    var value by remember { mutableStateOf("") }
    fun regen() { value = PasswordTools.generate(GeneratorOptions(length.toInt(), upper, lower, digits, symbols, avoid)) }
    LaunchedEffect(length.toInt(), upper, lower, digits, symbols, avoid) { regen() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        icon = { Icon(Icons.Outlined.Key, null) },
        title = { Text("Gerador de senhas") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth().background(BookColors.Surface, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(value, fontFamily = FontFamily.Monospace, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = ::regen) { Icon(Icons.Outlined.Refresh, "Gerar outra") }
                }
                Spacer(Modifier.height(6.dp))
                StrengthBar(value)
                Spacer(Modifier.height(10.dp))
                Text("Tamanho: ${length.toInt()}", style = MaterialTheme.typography.labelLarge)
                Slider(value = length, onValueChange = { length = it }, valueRange = 8f..64f, steps = 55)
                Opt("Maiúsculas (A-Z)", upper) { upper = it }
                Opt("Minúsculas (a-z)", lower) { lower = it }
                Opt("Números (0-9)", digits) { digits = it }
                Opt("Símbolos (!@#…)", symbols) { symbols = it }
                Opt("Evitar parecidos (l, 1, O, 0)", avoid) { avoid = it }
            }
        },
        confirmButton = {
            if (onUse != null) TextButton(onClick = { onUse(value) }) { Text("Usar esta") }
            else if (onCopy != null) TextButton(onClick = { onCopy(value) }) { Text("Copiar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
private fun Opt(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
