package com.pereiranord.book.ui.apps

import android.app.Activity
import android.content.Intent
import androidx.lifecycle.withResumed
import androidx.lifecycle.repeatOnLifecycle
import com.pereiranord.book.ui.components.findActivity
import com.pereiranord.book.ui.components.InfoBanner
import com.pereiranord.book.core.folder.Environment
import androidx.compose.foundation.combinedClickable
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavHostController
import com.pereiranord.book.core.apps.ApkMime
import com.pereiranord.book.core.apps.ApkVault
import com.pereiranord.book.core.apps.AppInstallState
import com.pereiranord.book.core.apps.InstalledApp
import com.pereiranord.book.core.apps.InstalledApps
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import com.pereiranord.book.core.folder.FolderClient
import com.pereiranord.book.core.folder.FolderProtocol
import com.pereiranord.book.core.folder.VaultFileProvider
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.FolderApp
import com.pereiranord.book.core.vault.FolderData
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.CardShape
import com.pereiranord.book.ui.components.ConfirmDialog
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.ItemThumb
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.LocalVaultActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Até quando os apps da pasta podem ficar liberados: o fim da sessão do cofre (relógio de parede). */
private fun sessionUntil(): Long {
    val s = Session.state.value as? Session.State.Unlocked ?: return System.currentTimeMillis()
    return System.currentTimeMillis() + (s.deadlineElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(60_000)
}

private sealed interface AppSheet {
    data class Installed(val app: InstalledApp) : AppSheet
    data class Apk(val item: VaultItem) : AppSheet
    data class InFolder(val app: FolderApp) : AppSheet
}

/** Um app do ambiente aberto (ícone vivo, vindo do Android). */
private data class EnvApp(val packageName: String, val label: String, val component: ComponentName, val icon: ImageBitmap?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(nav: NavHostController) {
    val vault = LocalVault.current
    val actions = LocalVaultActions.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val folder by vault.folder.value.collectAsState()
    val index by vault.index.collectAsState()
    val installState by ApkVault.state.collectAsState()
    val envOpen by Environment.open.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var exists by remember { mutableStateOf(FolderClient.exists(context)) }
    var envApps by remember { mutableStateOf(emptyList<EnvApp>()) }
    var usageOk by remember { mutableStateOf(Environment.hasUsageAccess(context)) }
    var sheet by remember { mutableStateOf<AppSheet?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var explainCreate by remember { mutableStateOf(false) }
    var explainUsage by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var installHint by remember { mutableStateOf<(() -> Unit)?>(null) }
    val icons = remember { mutableStateMapOf<String, ImageBitmap?>() }
    val supported = remember { FolderClient.supported(context) }
    val owned = exists && folder.secret != null && !vault.isDecoy

    val installed by produceState(emptyList<InstalledApp>()) { value = withContext(Dispatchers.IO) { InstalledApps.list(context) } }
    val apks = remember(index) { index.live.filter { ApkMime.isApk(it) }.sortedByDescending { it.addedAt } }

    fun iconOf(pkg: String): ImageBitmap? = icons.getOrPut(pkg) {
        runCatching { InstalledApps.icon(context, pkg)?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
    }

    // Ao voltar para a tela: confere permissão de detecção e o estado da pasta.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            usageOk = Environment.hasUsageAccess(context)
            exists = FolderClient.exists(context)
            if (owned) withContext(Dispatchers.IO) { FolderClient.state(context) }?.let { st ->
                if (folder.separateLock != st.separateLock) vault.folder.update { it.copy(separateLock = st.separateLock) }
                busy = null
                Environment.reconcile(context, st.open)
            }
        }
    }

    // Com o ambiente aberto: lista os apps vivos dele e guarda nomes/ícones para mostrar quando trancado.
    LaunchedEffect(envOpen, owned) {
        if (!envOpen || !owned) { envApps = emptyList(); return@LaunchedEffect }
        while (isActive) {
            val list = withContext(Dispatchers.IO) {
                FolderClient.visibleActivities(context).distinctBy { it.applicationInfo.packageName }.map { a ->
                    EnvApp(a.applicationInfo.packageName, a.label.toString(), a.componentName,
                        runCatching { a.getBadgedIcon(0).toBitmap(112, 112).asImageBitmap() }.getOrNull())
                }.sortedBy { it.label.lowercase() }
            }
            envApps = list
            val known = folder.apps.associateBy { it.packageName }
            if (list.map { it.packageName }.toSet() != known.keys) {
                val snapshot = withContext(Dispatchers.IO) {
                    FolderClient.visibleActivities(context).distinctBy { it.applicationInfo.packageName }.map { a ->
                        val pkg = a.applicationInfo.packageName
                        known[pkg] ?: FolderApp(pkg, a.label.toString(),
                            runCatching { InstalledApps.iconPng(a.getIcon(0), 96)?.b64() }.getOrNull(), System.currentTimeMillis())
                    }
                }
                val added = snapshot.map { it.packageName } - known.keys
                vault.folder.update { it.copy(apps = snapshot) }
                if (added.isNotEmpty()) {
                    Session.endExternal() // a instalação/clonagem terminou
                    launch { snackbar.showSnackbar(snapshot.filter { it.packageName in added }.joinToString { it.label } + " entrou no cofre de apps") }
                }
            }
            delay(1500)
        }
    }

    // APK que esperava a permissão "instalar apps desconhecidos": instala sozinho ao voltar.
    var pendingInstall by remember { mutableStateOf<VaultItem?>(null) }
    val unknownSourcesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        Session.endExternal()
        val item = pendingInstall
        pendingInstall = null
        if (item != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && context.packageManager.canRequestPackageInstalls()) {
            scope.launch { ApkVault.installFromVault(context, vault, item) }
        }
    }

    LaunchedEffect(installState) {
        when (val s = installState) {
            is AppInstallState.Done -> { snackbar.showSnackbar(s.message); ApkVault.reset() }
            is AppInstallState.NeedsPermission -> {
                ApkVault.reset()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    pendingInstall = s.item
                    Session.beginExternal(5 * 60_000L)
                    runCatching {
                        unknownSourcesLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    }.onFailure { Session.endExternal(); pendingInstall = null }
                    snackbar.showSnackbar("Permita que o Book instale apps; a instalação continua ao voltar")
                }
            }
            else -> {}
        }
    }

    val provisionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        Session.endExternal()
        scope.launch {
            snackbar.showSnackbar(if (r.resultCode == Activity.RESULT_OK) "Cofre de apps criado. Agora defina a senha própria dele." else "O cofre de apps não foi criado.")
        }
    }

    fun createFolder() {
        scope.launch {
            val secret = FolderClient.newSecret()
            vault.folder.update { FolderData(secret = secret) }
            FolderClient.forgetControl(context)
            Session.beginExternal(20 * 60_000L)
            runCatching { provisionLauncher.launch(FolderClient.provisionIntent(context, secret)) }
                .onFailure { Session.endExternal(); snackbar.showSnackbar("Este aparelho não abriu a criação do cofre de apps.") }
        }
    }

    // Destravar: o Android pede a senha própria da pasta (se houver) e a pasta devolve o canal de controle.
    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        Session.endExternal()
        busy = null
        if (r.resultCode == Activity.RESULT_OK) {
            FolderClient.saveControl(context, r.data?.data)
            val sep = r.data?.getBooleanExtra(FolderProtocol.EXTRA_SEPARATE_LOCK, false) ?: false
            scope.launch {
                if (folder.separateLock != sep) vault.folder.update { it.copy(separateLock = sep) }
                // Só começa a vigiar com o Book de volta na tela (o Android exige).
                context.findActivity()?.let { (it as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.withResumed { } }
                Environment.opened(context)
            }
        }
        // Sem resposta: ou a pessoa cancelou, ou o Android pediu a senha da pasta no meio do
        // caminho. Nesse caso, ao digitar a senha, a pasta traz o Book de volta e a tela confere.
    }

    val usageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        Session.endExternal()
        usageOk = Environment.hasUsageAccess(context)
    }

    fun askUsageAccess() {
        Session.beginExternal(5 * 60_000L)
        runCatching { usageLauncher.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            .onFailure { Session.endExternal(); scope.launch { snackbar.showSnackbar("Abra Configurações → Apps → Acesso especial → Acesso ao uso e permita o Book.") } }
    }

    fun openEnvironment() {
        if (!usageOk) { explainUsage = true; return }
        val intent = FolderClient.commandIntent(context, FolderProtocol.Cmd.UNFREEZE, folder.secret, until = sessionUntil())
        if (intent == null) { scope.launch { snackbar.showSnackbar("Este cofre não tem a chave da pasta.") }; return }
        busy = "unlock"
        Environment.unlockRequested(context)
        // A tela de senha da pasta é do Android: o Book não tranca enquanto ela está aberta (até 3 min).
        Session.beginExternal(3 * 60_000L)
        runCatching { unlockLauncher.launch(intent) }
            .onFailure { busy = null; Session.endExternal(); scope.launch { snackbar.showSnackbar("O cofre de apps não respondeu.") } }
    }

    fun lockEnvironmentNow() {
        Environment.lockAll(context, lockBook = false) { ok ->
            scope.launch { snackbar.showSnackbar(if (ok) "Cofre de apps trancado" else "Não foi possível falar com o cofre de apps") }
        }
    }

    fun send(cmd: FolderProtocol.Cmd, pkg: String? = null, uris: List<Uri> = emptyList(), split: Boolean = false, label: String? = null): Boolean {
        val ok = FolderClient.send(context, cmd, folder.secret, pkg, sessionUntil(), uris, split, label)
        if (!ok) scope.launch { snackbar.showSnackbar("O cofre de apps não respondeu.") }
        return ok
    }

    // Antes da 1ª instalação na pasta: avisa da permissão que o Android vai pedir.
    fun withInstallHint(action: () -> Unit) {
        if (folder.installHintShown) action() else installHint = action
    }

    fun requireOpen(action: () -> Unit) {
        if (envOpen) action() else scope.launch { snackbar.showSnackbar("Abra o cofre de apps primeiro") }
    }

    fun cloneToFolder(app: InstalledApp) = requireOpen {
        if (app.system) {
            // App do sistema: a pasta só precisa ativar a cópia que já vem no Android.
            send(FolderProtocol.Cmd.CLONE, app.packageName, label = app.label)
        } else {
            // App baixado: a pasta instala os mesmos arquivos do app (o Android pede confirmação).
            if (app.parts.isEmpty()) { scope.launch { snackbar.showSnackbar("Não foi possível ler os arquivos deste app.") }; return@requireOpen }
            withInstallHint {
                val uris = app.parts.map { VaultFileProvider.uriFor(context, it) }
                Session.beginExternal(5 * 60_000L)
                if (!send(FolderProtocol.Cmd.INSTALL, uris = uris, label = app.label)) Session.endExternal()
            }
        }
    }

    fun installApkToFolder(item: VaultItem) = requireOpen {
        withInstallHint {
            val uri = VaultFileProvider.uriFor(context, vault, item) ?: return@withInstallHint
            Session.beginExternal(5 * 60_000L)
            if (!send(FolderProtocol.Cmd.INSTALL, uris = listOf(uri), split = ApkMime.isSplitBundle(item), label = item.extra["label"] ?: item.name)) Session.endExternal()
        }
    }

    fun launchEnvApp(app: EnvApp) {
        if (!Environment.launch(context, app.component)) scope.launch { snackbar.showSnackbar("Não foi possível abrir ${app.label}") }
    }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(if (vault.isDecoy) "Apps" else "Cofre de aplicativos") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 140.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ===== Ambiente privado (cofre de apps) =====
            if (!vault.isDecoy) item {
                Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).border(1.dp, if (envOpen) BookColors.Blue else BookColors.Outline, CardShape).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (envOpen) Icons.Outlined.LockOpen else Icons.Outlined.Lock, null, tint = BookColors.BlueSoft)
                        Spacer(Modifier.width(10.dp))
                        Text("Ambiente privado", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (owned) Text(if (envOpen) "Aberto" else "Trancado", style = MaterialTheme.typography.labelMedium, color = if (envOpen) BookColors.BlueSoft else BookColors.TextMuted)
                    }
                    Spacer(Modifier.height(6.dp))
                    when {
                        !supported -> Text("Este aparelho não permite criar uma área separada (perfil de trabalho).", color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        !exists -> {
                            Text("Um segundo espaço do Android, só seu: apps instalados aqui têm dados, contas e arquivos próprios, separados do celular. " +
                                "Eles só abrem por dentro do Book e somem assim que você sai.",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            Spacer(Modifier.height(10.dp))
                            if (FolderClient.canCreate(context)) Button(onClick = { explainCreate = true }) { Text("Criar cofre de apps") }
                            else Text("O Android não permite criar agora (talvez já exista um perfil de trabalho, como o do emprego).",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.Warning)
                        }
                        folder.secret == null -> Text(
                            "Existe um perfil de trabalho, mas ele não pertence a este cofre. Para recriar, remova o perfil em Configurações do Android → Contas.",
                            style = MaterialTheme.typography.bodySmall, color = BookColors.Warning,
                        )
                        else -> {
                            if (envOpen) {
                                Text("Use os apps abaixo. Ao sair do Book ou dos apps (tela inicial, outro app, tela apagada, fim da sessão), tudo tranca sozinho.",
                                    style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(onClick = { lockEnvironmentNow() }) {
                                    Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Trancar agora")
                                }
                            } else {
                                Text("Trancado: os apps estão escondidos e encerrados. Não aparecem no launcher nem abrem por atalho.",
                                    style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                                Spacer(Modifier.height(10.dp))
                                Button(onClick = { openEnvironment() }, enabled = busy == null) {
                                    Icon(Icons.Outlined.LockOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Abrir cofre de apps")
                                }
                            }
                        }
                    }
                }
            }
            // Avisos de proteção (detecção de saída e senha própria).
            if (owned) {
                if (!usageOk) item {
                    InfoBanner("Para trancar sozinho quando você sai, o Book precisa do \"Acesso ao uso\" (ele só vê qual app está na frente; nada é guardado).", warning = true) {
                        TextButton(onClick = { explainUsage = true }) { Text("Permitir") }
                    }
                }
                item {
                    if (folder.separateLock == true) {
                        InfoBanner("Senha própria ativa: ao trancar, o Android tira da memória a chave que descriptografa os dados dos apps do cofre.")
                    } else {
                        InfoBanner("Sem senha própria: ao trancar, os apps somem e são encerrados, mas os dados deles ficam protegidos só pela criptografia normal do celular. " +
                            "Crie a senha do cofre de apps para a proteção completa (você pode usar biometria nela, se o aparelho permitir).", warning = true) {
                            TextButton(onClick = {
                                requireOpen {
                                    Session.beginExternal(5 * 60_000L)
                                    if (!send(FolderProtocol.Cmd.SET_LOCK)) Session.endExternal()
                                }
                            }) { Text("Criar senha") }
                        }
                    }
                }
            }

            // ===== Tela inicial do ambiente (launcher interno) =====
            if (owned) {
                item { SectionTitle(if (envOpen) "Apps do cofre" else "Apps do cofre (trancados)") }
                val cells: List<Any> = if (envOpen) envApps else folder.apps
                if (cells.isEmpty()) item {
                    Text(if (envOpen) "Nenhum app ainda. Clone um app do celular abaixo, instale um APK do cofre ou use a Play Store de dentro do cofre (com outra conta)." else "Nenhum app no cofre ainda.",
                        color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
                items(cells.chunked(4), key = { row -> "row-" + row.joinToString { (it as? EnvApp)?.packageName ?: (it as FolderApp).packageName } }) { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { cell ->
                            when (cell) {
                                is EnvApp -> LauncherCell(cell.icon, cell.label, dim = false, modifier = Modifier.weight(1f),
                                    onClick = { launchEnvApp(cell) },
                                    onLongClick = { folder.apps.firstOrNull { it.packageName == cell.packageName }?.let { sheet = AppSheet.InFolder(it) } })
                                is FolderApp -> {
                                    val bmp = remember(cell.icon) { cell.icon?.let { runCatching { val b = it.unb64(); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
                                    LauncherCell(bmp, cell.label, dim = true, modifier = Modifier.weight(1f), onClick = { openEnvironment() }, onLongClick = null)
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                item { TextButton(onClick = { confirmDelete = true }) { Text("Apagar cofre de apps", color = BookColors.Danger) } }
            }

            // ===== APKs no cofre =====
            item { SectionTitle("APKs guardados no cofre") }
            if (apks.isEmpty()) item {
                Text("Copie um app instalado abaixo, baixe um APK pelo navegador do Book ou importe um APK.", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
            }
            items(apks, key = { "a-" + it.id }) { item ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { sheet = AppSheet.Apk(item) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ItemThumb(vault.id, item, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)), iconSize = 22)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.extra["label"] ?: item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(item.extra["version"]?.let { "v$it" }, Fmt.bytes(item.size), if (ApkMime.isSplitBundle(item)) "dividido" else null).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                    }
                }
            }
            item {
                OutlinedButton(onClick = { actions.openDocuments(null) }) {
                    Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Importar APK baixado")
                }
            }

            // ===== Apps instalados =====
            item { SectionTitle("Apps instalados no celular") }
            if (installed.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            items(installed, key = { "i-" + it.packageName }) { a ->
                AppRow(iconOf(a.packageName), a.label, "v${a.versionName} · ${Fmt.bytes(a.sizeBytes)}${if (a.parts.size > 1) " · dividido" else ""}", Icons.Outlined.Android) {
                    sheet = AppSheet.Installed(a)
                }
            }
        }
        busy?.let { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
    }

    sheet?.let { s ->
        ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = BookColors.SurfaceHigh) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
                when (s) {
                    is AppSheet.Installed -> {
                        Text(s.app.label, style = MaterialTheme.typography.titleLarge)
                        Text("${s.app.packageName} · v${s.app.versionName}", style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        Spacer(Modifier.height(12.dp))
                        if (owned) SheetAction(Icons.Outlined.Work, "Clonar no cofre de apps", "Cópia separada, com dados e contas próprios (começa zerada)") {
                            sheet = null; cloneToFolder(s.app)
                        }
                        SheetAction(Icons.Outlined.ContentCopy, "Guardar APK no cofre", "Cópia criptografada do instalador do app") {
                            sheet = null; busy = "backup"
                            scope.launch {
                                val r = runCatching { ApkVault.backup(context, vault, s.app.packageName) }
                                busy = null
                                snackbar.showSnackbar(r.fold({ "APK de \"${s.app.label}\" guardado no cofre" }, { "Não foi possível copiar: ${it.message}" }))
                            }
                        }
                    }
                    is AppSheet.Apk -> {
                        Text(s.item.extra["label"] ?: s.item.name, style = MaterialTheme.typography.titleLarge)
                        Text(listOfNotNull(s.item.extra["package"], s.item.extra["version"]?.let { "v$it" }, Fmt.bytes(s.item.size)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        Spacer(Modifier.height(12.dp))
                        if (owned) SheetAction(Icons.Outlined.Work, "Instalar no cofre de apps", "O APK sai do cofre direto para o ambiente, sem cópia em claro") {
                            sheet = null; installApkToFolder(s.item)
                        }
                        SheetAction(Icons.Outlined.InstallMobile, "Instalar no celular", "Instala normalmente (fica visível como qualquer app)") {
                            sheet = null; scope.launch { ApkVault.installFromVault(context, vault, s.item) }
                        }
                        SheetAction(Icons.Outlined.Delete, "Mover para a lixeira", null) {
                            sheet = null; scope.launch { VaultOps.trash(vault, setOf(s.item.id)) }
                        }
                    }
                    is AppSheet.InFolder -> {
                        Text(s.app.label, style = MaterialTheme.typography.titleLarge)
                        Text(s.app.packageName, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                        Spacer(Modifier.height(12.dp))
                        envApps.firstOrNull { it.packageName == s.app.packageName }?.let { live ->
                            SheetAction(Icons.Outlined.OpenInNew, "Abrir", "Dentro do ambiente privado") { sheet = null; launchEnvApp(live) }
                        }
                        SheetAction(Icons.Outlined.Delete, "Remover do cofre de apps", "Apaga o app do ambiente e os dados dele (o app do celular não é afetado)") {
                            sheet = null
                            requireOpen { send(FolderProtocol.Cmd.UNINSTALL, s.app.packageName, label = s.app.label) }
                        }
                    }
                }
            }
        }
    }

    if (explainCreate) ConfirmDialog(
        "Criar cofre de apps?",
        "O Android vai criar um segundo espaço (tecnicamente, um \"perfil de trabalho\" administrado pelo Book) e mostrar as telas dele — pode levar 1–2 minutos. " +
            "Os apps dele têm dados, contas e arquivos próprios. Trancado, nenhum app aparece fora do Book. O Book só administra esse espaço: não tem acesso ao resto do celular.",
        "Criar", onConfirm = { createFolder() }, onDismiss = { explainCreate = false },
    )
    if (explainUsage) ConfirmDialog(
        "Detectar quando você sai",
        "Para trancar o ambiente assim que você vai para a tela inicial ou outro app, o Book precisa ver qual app está na frente. " +
            "Na próxima tela, ache o Book e ative \"Permitir acesso ao uso\". O Book só olha o app da frente enquanto o cofre de apps está aberto e não guarda nada.",
        "Abrir configuração", onConfirm = { askUsageAccess() }, onDismiss = { explainUsage = false },
    )
    installHint?.let { pending ->
        ConfirmDialog(
            "Primeira instalação no cofre de apps",
            "O Android vai pedir para permitir que o Book do ambiente instale apps: toque em \"Configurações\" e ative \"Permitir desta fonte\". " +
                "Ao ativar, o Android fecha o Book (é normal). A instalação continua sozinha; depois é só abrir o Book de novo. Isso só acontece uma vez.",
            "Continuar",
            onConfirm = {
                scope.launch { vault.folder.update { it.copy(installHintShown = true) } }
                pending()
            },
            onDismiss = { installHint = null },
        )
    }
    if (confirmDelete) ConfirmDialog(
        "Apagar o cofre de apps?", "Todos os apps do ambiente e os dados deles serão apagados. Os APKs guardados no cofre continuam.", "Apagar", danger = true,
        onConfirm = {
            if (send(FolderProtocol.Cmd.DELETE_FOLDER)) scope.launch {
                Environment.lockAll(context, lockBook = false)
                FolderClient.forgetControl(context)
                vault.folder.update { FolderData() }
                snackbar.showSnackbar("Cofre de apps apagado")
            }
        },
        onDismiss = { confirmDelete = false },
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LauncherCell(icon: ImageBitmap?, label: String, dim: Boolean, modifier: Modifier, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(BookColors.SurfaceHigh), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.size(48.dp), alpha = if (dim) 0.35f else 1f)
            else Icon(Icons.Outlined.Android, null, tint = BookColors.TextMuted)
            if (dim) Icon(Icons.Outlined.Lock, null, tint = BookColors.Text, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (dim) BookColors.TextMuted else BookColors.Text)
    }
}

@Composable
private fun SectionTitle(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = BookColors.BlueSoft, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
private fun AppRow(icon: ImageBitmap?, title: String, subtitle: String, fallback: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(BookColors.SurfaceHigh), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.size(40.dp)) else Icon(fallback, null, tint = BookColors.TextMuted)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, maxLines = 1)
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, desc: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = BookColors.BlueSoft)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        }
    }
}

