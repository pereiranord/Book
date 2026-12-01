package com.pereiranord.book.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NoPhotography
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.backup.Backup
import com.pereiranord.book.core.disguise.Disguise
import com.pereiranord.book.core.disguise.DisguiseOption
import com.pereiranord.book.core.security.Intruders
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.PrivateTextField
import com.pereiranord.book.ui.lock.CredentialSetupFlow
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.LocalVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =============================== Cofre falso ===============================

@Composable
fun DecoyScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    val refs = index.slots
    var verified by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    if (vault.isDecoy) { SettingsPage("Configurações", nav) {}; return }
    if (!verified) { ConfirmIdentity("Confirme que é você") { verified = true }; return }

    if (creating) {
        key(attempt) {
            CredentialSetupFlow(
                title = "Senha do cofre falso",
                initialType = app.auth.lockType(),
                onDone = { _, secret ->
                    scope.launch {
                        runCatching { app.auth.setupDecoy(vault, secret) }
                            .onSuccess { creating = false; message = "Pronto. Quem digitar essa senha verá o cofre falso, vazio até você colocar algo nele." }
                            .onFailure { message = it.message ?: "Não foi possível criar"; attempt++ }
                    }
                },
                onCancel = { creating = false },
            )
        }
        message?.let { m ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { message = null }, containerColor = BookColors.SurfaceHigh, text = { Text(m) },
                confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } })
        }
        return
    }

    SettingsPage("Cofre falso", nav) {
        Spacer(Modifier.height(12.dp))
        Text(
            "Uma segunda senha, do mesmo tipo da sua (${com.pereiranord.book.ui.components.lockTypeLabel(app.auth.lockType()).lowercase()}), que abre um cofre de fachada. " +
                "Ele funciona como um cofre normal, com fotos, notas e senhas próprias, e não mostra nada do verdadeiro: nem os arquivos, nem o cofre de apps, " +
                "nem as fotos de intrusos, nem estas configurações.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        InfoBanner("O arquivo de chaves do Book sempre tem espaços reservados preenchidos com dados aleatórios. Por isso, olhando o celular, não dá para saber se existe um cofre falso.")
        Spacer(Modifier.height(16.dp))
        message?.let { InfoBanner(it); Spacer(Modifier.height(12.dp)) }
        when {
            refs?.decoy != null -> {
                Text("Status: ativo", style = MaterialTheme.typography.titleSmall, color = BookColors.BlueSoft)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { message = null; creating = true }, modifier = Modifier.fillMaxWidth()) { Text("Trocar a senha do cofre falso") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { confirmRemove = true }) { Text("Remover cofre falso", color = BookColors.Danger) }
                Spacer(Modifier.height(12.dp))
                InfoBanner("Dica: para colocar coisas no cofre falso, tranque o Book e abra com a senha dele. Ao abrir o cofre falso, a biometria fica desligada até você digitar a senha verdadeira de novo.")
                FacadeSettings(vault)
            }
            refs?.decoyKey != null -> {
                InfoBanner("O cofre falso foi desativado porque você trocou o tipo de bloqueio. O conteúdo dele foi mantido: defina uma nova senha para reativar.", warning = true)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) { Text("Definir nova senha") }
                TextButton(onClick = { confirmRemove = true }) { Text("Apagar o cofre falso", color = BookColors.Danger) }
            }
            else -> Button(onClick = { message = null; creating = true }, modifier = Modifier.fillMaxWidth()) { Text("Criar cofre falso") }
        }
    }
    if (confirmRemove) ConfirmDialog(
        "Remover o cofre falso?", "A senha dele deixa de funcionar e tudo o que estiver nele é apagado. O cofre verdadeiro não é afetado.", "Remover", danger = true,
        onConfirm = { scope.launch { app.auth.removeDecoy(vault); message = "Cofre falso removido." } },
        onDismiss = { confirmRemove = false },
    )
}

/** Arquivo de fachada do cofre falso: nome de algo grande, com o tamanho que o Book ocupa. */
@Composable
private fun FacadeSettings(vault: com.pereiranord.book.core.vault.Vault) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(com.pereiranord.book.core.vault.DecoyFacade.DEFAULT_NAME) }
    var saved by remember { mutableStateOf<String?>(null) }
    var appBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        appBytes = withContext(Dispatchers.IO) { com.pereiranord.book.core.vault.DecoyFacade.appDataBytes(context) }
        val current = withContext(Dispatchers.IO) { runCatching { com.pereiranord.book.core.vault.DecoyFacade.currentName(vault) }.getOrNull() }
        enabled = current != null
        if (current != null) name = current
        loaded = true
    }
    if (!loaded) return
    fun apply(on: Boolean, n: String) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { com.pereiranord.book.core.vault.DecoyFacade.configure(context, vault, if (on) n else null) } }
            saved = if (r.isSuccess) (if (on) "Fachada salva: \"$n\" aparece no cofre falso." else "Fachada desligada.") else "Não foi possível salvar."
        }
    }
    Spacer(Modifier.height(20.dp))
    Text("Arquivo de fachada", style = MaterialTheme.typography.titleSmall, color = BookColors.BlueSoft)
    Spacer(Modifier.height(6.dp))
    Text("Quem olhar quanto o Book ocupa no celular (agora ${Fmt.bytes(appBytes)}) pode estranhar um cofre quase vazio. Com a fachada, o cofre falso mostra um arquivo " +
        "com nome de algo grande e exatamente esse tamanho. Ele não ocupa espaço de verdade: ao tentar abrir, aparece um erro de arquivo corrompido e o app fecha.",
        style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Mostrar arquivo de fachada", modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = { enabled = it; apply(it, name) })
    }
    if (enabled) {
        PrivateTextField(name, { name = it }, "Nome do arquivo", Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("18 aplicativos.zip", "Backup do celular 2025.zip", "Jogos e mods.zip", "Filmes da viagem.zip").forEach { s ->
                androidx.compose.material3.AssistChip(onClick = { name = s }, label = { Text(s) })
            }
        }
        OutlinedButton(onClick = { if (name.isNotBlank()) apply(true, name) }, modifier = Modifier.fillMaxWidth()) { Text("Salvar nome") }
    }
    saved?.let { Spacer(Modifier.height(8.dp)); InfoBanner(it) }
}

// =========================== Segurança e intrusos ===========================

@Composable
fun IntrudersScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var armed by remember { mutableStateOf(Intruders.isArmed(context)) }
    var after by remember { mutableIntStateOf(app.settings.intruderAfter) }
    var dialog by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var viewing by remember { mutableStateOf<Intruders.Event?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var camMsg by remember { mutableStateOf<String?>(null) }
    var events by remember { mutableStateOf(emptyList<Intruders.Event>()) }
    var keepDays by remember { mutableIntStateOf(app.settings.intruderKeepDays) }
    var keepDialog by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        events = withContext(Dispatchers.IO) {
            runCatching { Intruders.purge(context, app.settings.intruderKeepDays) }
            Intruders.list(context, vault)
        }
    }
    // Abriu esta tela: os registros contam como vistos (o aviso ao abrir o cofre some).
    LaunchedEffect(Unit) { if (!vault.isDecoy) runCatching { vault.security.update { it.copy(intruderSeenAt = System.currentTimeMillis()) } } }

    fun hasCam() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Session.endExternal()
        camMsg = if (ok) null else "Sem a câmera, o Book registra só a data e a hora das tentativas."
        scope.launch { Intruders.arm(context, vault); armed = true }
    }

    if (vault.isDecoy) { SettingsPage("Configurações", nav) {}; return }

    SettingsPage("Segurança e intrusos", nav) {
        Section("Foto do intruso") {
            fun toggle(on: Boolean) {
                if (!on) { Intruders.disarm(context); armed = false }
                else if (hasCam()) scope.launch { Intruders.arm(context, vault); armed = true }
                else { Session.beginExternal(2 * 60_000L); camLauncher.launch(Manifest.permission.CAMERA) }
            }
            SettingRow(Icons.Outlined.CameraAlt, "Fotografar quem erra a senha", if (armed) "Ativo: câmera frontal, sem som e sem prévia" else "Desativado",
                onClick = { toggle(!armed) },
                trailing = { Switch(checked = armed, onCheckedChange = { toggle(it) }) })
            SettingRow(Icons.Outlined.Numbers, "Depois de", "$after tentativa(s) errada(s) seguida(s)", onClick = { dialog = true })
            SettingRow(Icons.Outlined.Delete, "Apagar fotos sozinho", AppSettings.keepLabel(keepDays), onClick = { keepDialog = true })
        }
        camMsg?.let { Spacer(Modifier.height(8.dp)); InfoBanner(it, warning = true) }
        Spacer(Modifier.height(8.dp))
        InfoBanner("As fotos são trancadas com criptografia de chave pública na hora (o cofre está fechado). Só este cofre, com a sua senha, consegue abri-las. O cofre falso não as vê.")

        Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Registros (${events.size})", style = MaterialTheme.typography.titleSmall, color = BookColors.BlueSoft, modifier = Modifier.weight(1f))
            if (events.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Apagar todos", color = BookColors.Danger) }
        }
        if (events.isEmpty()) Text("Nenhuma tentativa errada registrada.", color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        events.forEach { e ->
            val thumb = remember(e.id) { e.jpeg?.let { decodeRotated(it, e.meta.rotation, 160) } }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(BookColors.Surface).clickable { viewing = e }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(BookColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                    if (thumb != null) Image(thumb, null, Modifier.size(56.dp), contentScale = ContentScale.Crop)
                    else Icon(Icons.Outlined.NoPhotography, null, tint = BookColors.TextMuted)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(fullDate(e.meta.at), style = MaterialTheme.typography.bodyLarge)
                    Text("${e.meta.failures}ª tentativa errada seguida · ${e.meta.source}" + if (!e.meta.hasPhoto) " · sem foto" else "",
                        style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
                IconButton(onClick = { Intruders.delete(context, e.id); refresh++ }) { Icon(Icons.Outlined.Delete, "Apagar registro", tint = BookColors.TextMuted) }
            }
        }
    }

    if (keepDialog) ChoiceDialog("Apagar as fotos de intruso depois de", AppSettings.INTRUDER_KEEP_OPTIONS, keepDays, AppSettings::keepLabel,
        onPick = { keepDays = it; app.settings.intruderKeepDays = it; refresh++ }, onDismiss = { keepDialog = false },
        note = "Os registros mais antigos que isso são apagados automaticamente do aparelho.")
    if (dialog) ChoiceDialog("Fotografar depois de", AppSettings.INTRUDER_OPTIONS, after, { "$it tentativa(s) errada(s)" },
        onPick = { after = it; app.settings.intruderAfter = it }, onDismiss = { dialog = false })
    if (confirmClear) ConfirmDialog("Apagar todos os registros?", "As fotos e datas das tentativas serão apagadas.", "Apagar", danger = true,
        onConfirm = { Intruders.deleteAll(context); refresh++ }, onDismiss = { confirmClear = false })
    viewing?.let { e ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewing = null }, containerColor = BookColors.SurfaceHigh,
            title = { Text(fullDate(e.meta.at)) },
            text = {
                Column {
                    val big = remember(e.id) { e.jpeg?.let { decodeRotated(it, e.meta.rotation, 1080) } }
                    if (big != null) Image(big, null, Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
                    else Text("Sem foto (câmera sem permissão ou indisponível).", color = BookColors.TextMuted)
                    Spacer(Modifier.height(8.dp))
                    Text("${e.meta.failures}ª tentativa errada seguida · ${e.meta.source}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
            },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("Fechar") } },
        )
    }
}

private fun fullDate(ms: Long) = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy 'às' HH:mm:ss", Locale.forLanguageTag("pt-BR")).format(Date(ms))

private fun decodeRotated(jpeg: ByteArray, rotation: Int, maxSide: Int): ImageBitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
    var sample = 1
    while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val out = if (rotation != 0) android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true) else bmp
    out.asImageBitmap()
}.getOrNull()

// ============================ Disfarce do aplicativo ============================

@Composable
fun DisguiseScreen(nav: NavHostController) {
    val context = LocalContext.current
    val vault = LocalVault.current
    var current by remember { mutableStateOf(Disguise.current(context)) }
    var askCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var code2 by remember { mutableStateOf("") }
    var codeError by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    if (vault.isDecoy) { SettingsPage("Configurações", nav) {}; return }

    fun choose(o: DisguiseOption) {
        if (o == DisguiseOption.CALCULATOR && !Disguise.hasCode(context)) { askCode = true; return }
        runCatching { Disguise.apply(context, o) }
            .onSuccess { current = o; message = "Ícone trocado para \"${o.label}\". O launcher pode levar alguns segundos para atualizar (às vezes é preciso pôr o ícone na tela inicial de novo)." }
            .onFailure { message = it.message }
    }

    SettingsPage("Disfarce do aplicativo", nav) {
        Spacer(Modifier.height(12.dp))
        Text("Troque o ícone e o nome do Book na tela de apps. Sempre fica um ícone para abrir o app.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        message?.let { InfoBanner(it); Spacer(Modifier.height(12.dp)) }
        DisguiseOption.entries.forEach { o ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(CardShape).background(BookColors.Surface)
                    .border(1.dp, if (o == current) BookColors.Blue else BookColors.Outline, CardShape).clickable { choose(o) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color(o.bg)), contentAlignment = Alignment.Center) {
                    Image(painterResource(o.fg), null, Modifier.size(48.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.label, style = MaterialTheme.typography.bodyLarge)
                    Text(o.description, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                }
                RadioButton(selected = o == current, onClick = { choose(o) })
            }
        }
        if (Disguise.hasCode(context)) {
            TextButton(onClick = { askCode = true }) { Text("Trocar o código da calculadora") }
        }
        Spacer(Modifier.height(8.dp))
        InfoBanner("Na tela de apps recentes o Book aparece com o nome do disfarce e a tela fica em branco. Em Configurações do Android → Apps, o nome real continua aparecendo (o Android não permite trocar).")
    }

    if (askCode) androidx.compose.material3.AlertDialog(
        onDismissRequest = { askCode = false }, containerColor = BookColors.SurfaceHigh,
        title = { Text("Código da calculadora") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Digite este número na calculadora e toque em = para abrir o Book (a senha do cofre continua sendo pedida). Use de 4 a 12 dígitos, diferente da sua senha.",
                    style = MaterialTheme.typography.bodySmall)
                PrivateTextField(code, { code = it.filter(Char::isDigit) }, "Código", Modifier.fillMaxWidth(), password = true)
                PrivateTextField(code2, { code2 = it.filter(Char::isDigit) }, "Repita o código", Modifier.fillMaxWidth(), password = true)
                codeError?.let { Text(it, color = BookColors.Danger, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = Disguise.codeProblem(code) ?: if (code != code2) "Os códigos não conferem" else null
                if (p != null) { codeError = p; return@TextButton }
                Disguise.setCode(context, code); code = ""; code2 = ""; codeError = null; askCode = false
                choose(DisguiseOption.CALCULATOR)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = { askCode = false; code = ""; code2 = "" }) { Text("Cancelar") } },
    )
}

// ============================ Backup e restauração ============================

@Composable
fun BackupScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    val context = LocalContext.current
    val state by Backup.state.collectAsState()
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(Unit) { Backup.reset() }

    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        Session.endExternal()
        if (uri != null) {
            Backup.export(context, app.appScope, vault, password.toCharArray(), uri, app.settings)
            password = ""; password2 = ""
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        Session.endExternal()
        pendingRestore = uri
    }

    SettingsPage("Backup e restauração", nav) {
        Spacer(Modifier.height(12.dp))
        Text("Cria um arquivo único com todos os arquivos do cofre, notas, senhas, favoritos e configurações, criptografado com uma senha só do backup.",
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        InfoBanner("A senha do backup nunca é gravada (vira a chave por Argon2id). Sem ela ninguém abre o arquivo, nem você: anote em lugar seguro, separado do arquivo.")

        when (val s = state) {
            is Backup.State.Running -> {
                Spacer(Modifier.height(20.dp))
                Text(if (s.restoring) "Restaurando…" else "Criando backup…", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { (s.done.toFloat() / s.total.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text("${Fmt.bytes(s.done)} de ${Fmt.bytes(s.total)} · ${s.label}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 1)
                TextButton(onClick = { Backup.cancel() }) { Text("Cancelar") }
                return@SettingsPage
            }
            is Backup.State.Done -> { Spacer(Modifier.height(12.dp)); InfoBanner(s.message, warning = !s.ok) }
            else -> {}
        }

        Section("Criar backup") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrivateTextField(password, { password = it }, "Senha do backup (8+ caracteres)", Modifier.fillMaxWidth(), password = true)
                PrivateTextField(password2, { password2 = it }, "Repita a senha", Modifier.fillMaxWidth(), password = true)
                problem?.let { Text(it, color = BookColors.Danger, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = {
                    val p = Backup.passwordProblem(password) ?: if (password != password2) "As senhas não conferem" else null
                    problem = p
                    if (p == null) {
                        Backup.reset()
                        Session.beginExternal()
                        val name = "Book-backup-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".bookbackup"
                        runCatching { createLauncher.launch(name) }.onFailure { Session.endExternal() }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Escolher onde salvar e criar") }
            }
        }
        Section("Restaurar") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Os arquivos do backup são ADICIONADOS a este cofre (nada daqui é apagado). Se a senha estiver errada ou o arquivo tiver sido alterado, nada muda.",
                    style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                OutlinedButton(onClick = {
                    Backup.reset(); Session.beginExternal()
                    runCatching { openLauncher.launch(arrayOf("*/*")) }.onFailure { Session.endExternal() }
                }, modifier = Modifier.fillMaxWidth()) { Text("Escolher arquivo de backup") }
            }
        }
    }

    pendingRestore?.let { uri ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingRestore = null; restorePassword = "" }, containerColor = BookColors.SurfaceHigh,
            title = { Text("Senha do backup") },
            text = { PrivateTextField(restorePassword, { restorePassword = it }, "Senha", Modifier.fillMaxWidth(), password = true) },
            confirmButton = {
                TextButton(onClick = {
                    Backup.restore(context, app.appScope, vault, restorePassword.toCharArray(), uri, app.settings)
                    restorePassword = ""; pendingRestore = null
                }) { Text("Restaurar") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null; restorePassword = "" }) { Text("Cancelar") } },
        )
    }
}
