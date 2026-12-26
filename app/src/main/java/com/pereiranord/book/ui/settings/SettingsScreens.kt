package com.pereiranord.book.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Masks
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pereiranord.book.BookApp
import com.pereiranord.book.BuildConfig
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.core.update.UpdateManager
import com.pereiranord.book.core.update.UpdateState
import com.pereiranord.book.ui.Biometrics
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.ui.components.findActivity
import com.pereiranord.book.ui.components.lockTypeLabel
import com.pereiranord.book.ui.lock.CredentialSetupFlow
import com.pereiranord.book.ui.lock.RecoveryCodeDisplay
import com.pereiranord.book.ui.lock.UnlockPanel
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(title: String, nav: NavHostController, content: @Composable () -> Unit) {
    Scaffold(
        containerColor = BookColors.Background,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 48.dp)) {
            content()
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = BookColors.BlueSoft, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp, start = 4.dp))
    Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape)) { content() }
}

@Composable
internal fun SettingRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = BookColors.BlueSoft)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        }
        if (trailing != null) trailing()
    }
}

@Composable
internal fun <T> ChoiceDialog(title: String, options: List<T>, current: T, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit, note: String? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text(title) },
        text = {
            Column {
                if (note != null) { Text(note, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted); Spacer(Modifier.height(8.dp)) }
                options.forEach { o ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(o); onDismiss() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = o == current, onClick = { onPick(o); onDismiss() })
                        Text(label(o))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

@Composable
fun SettingsScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    val context = LocalContext.current
    val s by app.settings.state.collectAsState()
    val vaultIndex by vault.index.collectAsState()
    var bioOn by remember { mutableStateOf(app.auth.biometricEnabled()) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var bioMsg by remember { mutableStateOf<String?>(null) }
    val bioAvailable = remember { Biometrics.available(context) }

    SettingsPage("Configurações", nav) {
        if (!vault.isDecoy) Section("Privacidade") {
            SettingRow(Icons.Outlined.Security, "Cofre de aplicativos", "Ambiente privado com apps, contas e dados próprios", onClick = { nav.navigate(Routes.APPS) })
            SettingRow(Icons.Outlined.TheaterComedy, "Cofre falso", if (vaultIndex.slots?.decoy != null) "Ativo: outra senha abre um cofre de fachada" else "Desativado", onClick = { nav.navigate(Routes.DECOY) })
            SettingRow(Icons.Outlined.PhotoCamera, "Segurança e intrusos", if (com.pereiranord.book.core.security.Intruders.isArmed(context)) "Foto do intruso ativa" else "Foto do intruso desativada", onClick = { nav.navigate(Routes.INTRUDERS) })
            SettingRow(Icons.Outlined.Masks, "Disfarce do aplicativo", com.pereiranord.book.core.disguise.Disguise.current(context).label, onClick = { nav.navigate(Routes.DISGUISE) })
            SettingRow(Icons.Outlined.Backup, "Backup e restauração", "Arquivo criptografado com senha própria", onClick = { nav.navigate(Routes.BACKUP) })
        }
        if (vault.isDecoy) Section("Backup") {
            SettingRow(Icons.Outlined.Backup, "Backup e restauração", "Arquivo criptografado com senha própria", onClick = { nav.navigate(Routes.BACKUP) })
        }
        if (!vault.isDecoy) Section("Segurança") {
            SettingRow(Icons.Outlined.Password, "Alterar ${lockTypeLabel(app.auth.lockType()).lowercase()}", "Trocar o PIN/padrão/senha ou o tipo de bloqueio",
                onClick = { nav.navigate(Routes.CHANGE_CREDENTIAL) })
            SettingRow(
                Icons.Outlined.Fingerprint, "Biometria",
                if (!bioAvailable) "Indisponível neste aparelho" else "Reabre o Book dentro da janela da senha",
                trailing = {
                    Switch(checked = bioOn, enabled = bioAvailable, onCheckedChange = { on ->
                        if (!on) { app.auth.disableBiometric(); bioOn = false }
                        else {
                            val activity = context.findActivity() ?: return@Switch
                            val cipher = runCatching { app.auth.biometricEnrollCipher() }.getOrNull() ?: run { bioMsg = "Não foi possível criar a chave"; return@Switch }
                            Biometrics.prompt(activity, "Ativar biometria", "Confirme sua biometria", cipher,
                                onSuccess = { c -> bioOn = app.auth.completeBiometricEnroll(c, vault); if (!bioOn) bioMsg = "Falhou" },
                                onFail = { e -> bioMsg = e })
                        }
                    })
                },
            )
            SettingRow(Icons.Outlined.LockClock, "Exigir senha a cada", AppSettings.sessionLabel(s.sessionMinutes) + " · depois disso volta para a tela de bloqueio",
                onClick = { dialog = "session" })
            SettingRow(Icons.Outlined.Timer, "Trancar ao sair do app", AppSettings.autoLockLabel(s.autoLockSeconds), onClick = { dialog = "autolock" })
            SettingRow(Icons.Outlined.History, "Voltar de onde parou", AppSettings.resumeLabel(s.resumeMinutes) + " · volta ao vídeo, foto ou música", onClick = { dialog = "resume" })
            SettingRow(
                Icons.Outlined.LocalFireDepartment, "Autodestruição",
                if (s.selfDestructEnabled) "Ativa: apaga tudo após ${s.selfDestructThreshold} tentativas erradas" else "Desativada",
                onClick = { dialog = "destruct" },
            )
            SettingRow(Icons.Outlined.Key, "Novo código de recuperação", "Gera outro código; o antigo deixa de funcionar", onClick = { nav.navigate(Routes.NEW_RECOVERY) })
        }
        bioMsg?.let { Spacer(Modifier.height(8.dp)); InfoBanner(it, warning = true) }

        Section("Lixeira") {
            SettingRow(Icons.Outlined.AutoDelete, "Esvaziar automaticamente", AppSettings.trashLabel(s.trashDays), onClick = { dialog = "trash" })
        }
        Section("Atualizações") {
            SettingRow(Icons.Outlined.SystemUpdate, "Procurar atualização", "Versão instalada: ${UpdateManager.currentVersion}", onClick = { nav.navigate(Routes.UPDATE) })
        }
        Section("Sobre") {
            SettingRow(Icons.Outlined.Security, "Como o Book protege seus dados", "Criptografia usada e limitações", onClick = { nav.navigate(Routes.SECURITY_INFO) })
            if (!vault.isDecoy) SettingRow(Icons.Outlined.NewReleases, "Novidades e versões", "Histórico de tudo o que mudou em cada versão", onClick = { nav.navigate(Routes.RELEASES) })
            SettingRow(Icons.Outlined.Info, "Book ${BuildConfig.VERSION_NAME}", "100% offline · nenhum dado sai do aparelho")
        }
    }

    when (dialog) {
        "session" -> ChoiceDialog(
            "Exigir senha a cada", AppSettings.SESSION_OPTIONS, s.sessionMinutes, AppSettings::sessionLabel,
            onPick = { m -> app.settings.update { it.copy(sessionMinutes = m) }; Session.refreshDeadline() },
            onDismiss = { dialog = null },
            note = "Quando o tempo acaba, o Book volta na hora para a tela de bloqueio e pede a senha (a biometria só vale dentro desse tempo).",
        )
        "autolock" -> ChoiceDialog(
            "Trancar ao sair do app", AppSettings.AUTOLOCK_OPTIONS, s.autoLockSeconds, AppSettings::autoLockLabel,
            onPick = { v -> app.settings.update { it.copy(autoLockSeconds = v) } }, onDismiss = { dialog = null },
        )
        "resume" -> ChoiceDialog(
            "Voltar de onde parou", AppSettings.RESUME_OPTIONS, s.resumeMinutes, AppSettings::resumeLabel,
            onPick = { v -> app.settings.update { it.copy(resumeMinutes = v) } }, onDismiss = { dialog = null },
            note = "Se o Book trancar sozinho (saiu do app, a tela apagou ou acabou o tempo da senha) e você abrir de novo dentro desse prazo, ele volta para a mesma tela, no mesmo vídeo, foto ou música, no ponto em que parou. Fica só na memória do aparelho; o cofre falso nunca vê. Trancar pelo cadeado sempre começa do início.",
        )
        "trash" -> ChoiceDialog(
            "Esvaziar lixeira após", AppSettings.TRASH_OPTIONS, s.trashDays, AppSettings::trashLabel,
            onPick = { v -> app.settings.update { it.copy(trashDays = v) } }, onDismiss = { dialog = null },
        )
        "destruct" -> SelfDestructDialog(s.selfDestructEnabled, s.selfDestructThreshold, onDismiss = { dialog = null }) { on, n ->
            app.settings.update { it.copy(selfDestructEnabled = on, selfDestructThreshold = n) }
        }
    }
}

@Composable
private fun SelfDestructDialog(enabled: Boolean, threshold: Int, onDismiss: () -> Unit, onSave: (Boolean, Int) -> Unit) {
    var on by remember { mutableStateOf(enabled) }
    var n by remember { mutableStateOf(threshold) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Autodestruição em cadeia") },
        text = {
            Column {
                Text("Depois de X tentativas erradas seguidas:\n1. as chaves são destruídas na hora (tudo vira dado ilegível);\n2. em seguida os arquivos são apagados, do mais rápido ao mais demorado.\n\nNão há como desfazer.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ativar", Modifier.weight(1f)); Switch(checked = on, onCheckedChange = { on = it })
                }
                if (on) {
                    Text("Apagar após:", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    AppSettings.SELF_DESTRUCT_OPTIONS.forEach { v ->
                        Row(Modifier.fillMaxWidth().clickable { n = v }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = n == v, onClick = { n = v }); Text("$v tentativas erradas")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(on, n); onDismiss() }) { Text("Salvar", color = if (on) BookColors.Danger else BookColors.Blue) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Pede o acesso atual antes de ações sensíveis (trocar senha, novo código). */
@Composable
internal fun ConfirmIdentity(title: String, onVerified: () -> Unit) {
    val vault = LocalVault.current
    var wrongVault by remember { mutableStateOf(false) }
    UnlockPanel(
        title = title,
        subtitle = if (wrongVault) "Esse acesso não pertence a este cofre" else "Digite seu acesso atual para continuar",
        autoBiometric = false,
        onSuccess = { payload, _ -> if (vault.matchesMasterKey(payload.mk)) onVerified() else wrongVault = true },
        onWiped = {},
    )
}

@Composable
fun ChangeCredentialScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    var done by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    if (!verified) {
        ConfirmIdentity("Confirme que é você") { verified = true }
        return
    }
    problem?.let { msg ->
        AlertDialog(onDismissRequest = { problem = null }, containerColor = BookColors.SurfaceHigh, title = { Text("Não foi possível") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } })
    }
    if (done) {
        SettingsPage("Acesso alterado", nav) {
            Spacer(Modifier.height(24.dp))
            InfoBanner("Pronto! Use o novo acesso na próxima vez. A biometria e o código de recuperação continuam valendo.")
            Spacer(Modifier.height(16.dp))
            Button(onClick = { nav.popBackStack() }, modifier = Modifier.fillMaxWidth()) { Text("Voltar") }
        }
        return
    }
    androidx.compose.runtime.key(attempt) {
        CredentialSetupFlow(
            title = "Novo acesso",
            onDone = { type, secret ->
                scope.launch {
                    runCatching { app.auth.changeCredential(vault, type, secret) }
                        .onSuccess { Session.markPasswordEntered(); done = true }
                        .onFailure { problem = it.message ?: "Erro ao salvar"; attempt++ }
                }
            },
            onCancel = { nav.popBackStack() },
        )
    }
}

@Composable
fun NewRecoveryCodeScreen(nav: NavHostController) {
    val app = BookApp.instance
    val vault = LocalVault.current
    var code by remember { mutableStateOf<String?>(null) }
    var verified by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    if (!verified) {
        ConfirmIdentity("Confirme que é você") { verified = true }
        return
    }
    val c = code
    if (c != null) {
        // O código novo aparece ANTES de valer. Só depois de você confirmar que anotou ele
        // substitui o antigo; se sair antes, o código antigo continua funcionando.
        Box(Modifier.fillMaxSize()) {
            RecoveryCodeDisplay(c, title = "Novo código de recuperação", onConfirmed = {
                if (saving) return@RecoveryCodeDisplay
                saving = true
                app.appScope.launch {
                    val r = runCatching { app.auth.commitRecovery(vault, c) }
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        saving = false
                        if (r.isSuccess) { app.settings.recoveryConfirmed = true; nav.popBackStack() }
                        else problem = "Não foi possível salvar o código novo. O código antigo continua valendo."
                    }
                }
            })
            if (saving) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        problem?.let { msg ->
            AlertDialog(onDismissRequest = { problem = null }, containerColor = BookColors.SurfaceHigh, text = { Text(msg) },
                confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } })
        }
        return
    }
    AlertDialog(
        onDismissRequest = { nav.popBackStack() },
        containerColor = BookColors.SurfaceHigh,
        title = { Text("Gerar novo código?") },
        text = { Text("Vamos mostrar um código novo. Ele só passa a valer (e o antigo deixa de funcionar) depois que você confirmar que anotou.") },
        confirmButton = { TextButton(onClick = { code = com.pereiranord.book.core.vault.RecoveryCode.generate() }) { Text("Gerar") } },
        dismissButton = { TextButton(onClick = { nav.popBackStack() }) { Text("Cancelar") } },
    )
}

@Composable
fun UpdateScreen(nav: NavHostController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by UpdateManager.state.collectAsState()
    LaunchedEffect(Unit) { UpdateManager.reset() }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { com.pereiranord.book.core.session.Session.endExternal() }

    SettingsPage("Atualização", nav) {
        Spacer(Modifier.height(16.dp))
        Text("Versão instalada: ${UpdateManager.currentVersion}", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "O Book só se conecta à internet quando você toca no botão abaixo, e apenas ao GitHub (repositório ${BuildConfig.UPDATE_REPO}). " +
                "O APK baixado precisa ter o mesmo SHA-256 publicado e a mesma assinatura digital do app instalado; " +
                "a instalação é feita pelo instalador oficial do Android. Nada do seu cofre é acessado nem enviado.",
            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted,
        )
        Spacer(Modifier.height(20.dp))
        when (val s = state) {
            UpdateState.Idle, is UpdateState.Error, is UpdateState.UpToDate -> {
                if (s is UpdateState.UpToDate) InfoBanner("Você já tem a versão mais recente (${s.current}).")
                if (s is UpdateState.Error) InfoBanner(s.message, warning = true)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { scope.launch { UpdateManager.check() } }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Outlined.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text("Procurar atualização")
                }
            }
            UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(12.dp)); Text("Consultando o GitHub…")
            }
            is UpdateState.Available -> {
                InfoBanner("Nova versão disponível: ${s.version}")
                if (s.notes.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(s.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).padding(12.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text("SHA-256 esperado: ${s.sha256.take(16)}…", style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { scope.launch { UpdateManager.downloadAndInstall(context) } }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Baixar e instalar")
                }
            }
            is UpdateState.Downloading -> {
                Text("Baixando ${s.version}…")
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
            }
            UpdateState.Verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(12.dp)); Text("Verificando SHA-256 e assinatura…")
            }
            UpdateState.Installing -> Text("Abrindo o instalador do Android… confirme a atualização.")
            UpdateState.NeedsPermission -> {
                InfoBanner("Permita que o Book instale atualizações (só ele, só deste repositório).", warning = true)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        com.pereiranord.book.core.session.Session.beginExternal(5 * 60_000L)
                        runCatching {
                            permissionLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                        }.onFailure { com.pereiranord.book.core.session.Session.endExternal() }
                    }
                    UpdateManager.reset()
                }, modifier = Modifier.fillMaxWidth()) { Text("Abrir permissão") }
            }
        }
    }
}

@Composable
fun SecurityInfoScreen(nav: NavHostController) {
    SettingsPage("Segurança do Book", nav) {
        InfoBlock(
            Icons.Outlined.Lock, "Arquivos: AES-256-GCM",
            "Cada arquivo é criptografado em blocos de 256 KB com AES-256-GCM (Tink, do Google), com uma chave própria derivada por HKDF. " +
                "Os blocos são autenticados: qualquer alteração ou corte no arquivo é detectado. Nomes, miniaturas, álbuns e datas também ficam criptografados.",
        )
        InfoBlock(
            Icons.Outlined.Key, "Senha: Argon2id + chip de segurança",
            "Sua senha/PIN/padrão passa pelo Argon2id (64 MB de memória, 4 iterações), que torna ataques de força bruta muito caros. " +
                "A chave resultante só abre um bloco que, por sua vez, está trancado por uma chave do Android Keystore (TEE/StrongBox), " +
                "que não pode ser extraída do aparelho. Copiar os arquivos para um PC não permite testar senhas.",
        )
        InfoBlock(
            Icons.Outlined.Fingerprint, "Biometria e sessão",
            "A biometria usa uma chave que só funciona com biometria forte e é invalidada se uma nova digital for cadastrada. " +
                "A senha é exigida a cada 1 hora (configurável) e sempre depois de reiniciar o celular.",
        )
        InfoBlock(
            Icons.Outlined.Security, "Isolamento",
            "Os arquivos ficam na área privada do app. Print e gravação de tela são bloqueados, o app aparece em branco na tela de recentes, " +
                "campos de texto usam teclado em modo incógnito e não há backup automático na nuvem. Compartilhar para o Book sempre exige senha.",
        )
        InfoBlock(
            Icons.Outlined.Security, "Notas, senhas e navegador",
            "Notas, senhas, favoritos e (se você escolher) histórico e logins do navegador ficam em documentos AES-256-GCM dentro do cofre, cada um com sua própria chave. " +
                "O navegador só abre HTTPS, recusa certificado inválido, bloqueia rastreadores e manda downloads direto para o cofre, criptografados enquanto baixam.",
        )
        InfoBlock(
            Icons.Outlined.Lock, "Cofre de aplicativos",
            "Um perfil de trabalho do Android administrado pelo Book (a mesma base da Pasta Segura da Samsung). Os comandos do Book são assinados (HMAC-SHA256) e não podem ser repetidos. " +
                "Ao sair do ambiente, por qualquer motivo, os apps são escondidos e encerrados e, com a senha própria do cofre de apps, a chave que descriptografa os dados dele sai da memória.",
        )
        InfoBlock(
            Icons.Outlined.Key, "Cofre falso, intrusos, disfarce e backup",
            "O cofre falso fica num espaço reservado entre outros preenchidos com dados aleatórios. As fotos de intrusos são trancadas com chave pública (só o cofre verdadeiro abre). " +
                "O código da calculadora é guardado como hash. O backup usa Argon2id + AES-256-GCM com uma senha só dele, que nunca é gravada.",
        )
        Text("Limitações (riscos que ainda existem)", style = MaterialTheme.typography.titleSmall, color = BookColors.Warning, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        listOf(
            "Celular com root ou vírus com acesso de acessibilidade pode capturar a tela ou o que você digita.",
            "Com o cofre aberto, os dados descriptografados estão na memória RAM.",
            "PIN curto ou padrão simples são mais fáceis de adivinhar ou de ver por cima do ombro.",
            "Arquivos exportados saem da proteção do Book.",
            "Ao \"mover\", o original apagado pode ser recuperável por perícia até ser sobrescrito.",
            "Vídeo da câmera interna: enquanto grava, existe um arquivo temporário em claro na área privada do app (apagado ao terminar).",
            "Gravação de áudio em segundo plano mantém a chave do cofre na memória até a gravação terminar.",
            "Navegador: enquanto está aberto, o motor do Android (WebView) guarda cookies e cache em claro na área privada do app. O Book apaga tudo ao fechar.",
            "Navegador com \"guardar logins\": alguns sites podem pedir login de novo, porque os cookies voltam sem todos os detalhes originais.",
            "Cofre de apps: os dados dos apps são protegidos pela criptografia do Android (a do perfil). Sem a senha própria dele, a chave do perfil continua carregada enquanto o celular está ligado.",
            "Cofre de apps: com ele aberto, os apps aparecem na aba \"Trabalho\" do launcher; trancado, somem. Trancado, os apps não recebem notificações.",
            "Foto do intruso: só funciona com a tela do Book aberta e com permissão de câmera.",
            "Esquecendo senha e código de recuperação, não há como recuperar nada.",
        ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
    }
}

@Composable
private fun InfoBlock(icon: ImageVector, title: String, text: String) {
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().background(BookColors.Surface, CardShape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = BookColors.BlueSoft); Spacer(Modifier.width(10.dp)); Text(title, style = MaterialTheme.typography.titleSmall)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
    }
}
