package com.pereiranord.book.ui.apps

import android.app.Activity
import android.content.Intent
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
    val snackbar = remember { SnackbarHostState() }
    var exists by remember { mutableStateOf(FolderClient.exists(context)) }
    var visible by remember { mutableStateOf(setOf<String>()) }
    var sheet by remember { mutableStateOf<AppSheet?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var explainCreate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var installHint by remember { mutableStateOf<(() -> Unit)?>(null) }
    /** Apps sendo removidos da pasta (pacote → quando): não voltam para a lista enquanto isso. */
    val removing = remember { mutableMapOf<String, Long>() }
    val icons = remember { mutableStateMapOf<String, ImageBitmap?>() }
    val supported = remember { FolderClient.supported(context) }

    val installed by produceState(emptyList<InstalledApp>()) { value = withContext(Dispatchers.IO) { InstalledApps.list(context) } }
    val apks = remember(index) { index.live.filter { ApkMime.isApk(it) }.sortedByDescending { it.addedAt } }

    fun iconOf(pkg: String): ImageBitmap? = icons.getOrPut(pkg) {
        runCatching { InstalledApps.icon(context, pkg)?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
    }

    // Acompanha a pasta: quais apps estão liberados e quais apareceram depois de instalar.
    LaunchedEffect(Unit) {
        while (isActive) {
            exists = FolderClient.exists(context)
            val now = if (exists) FolderClient.visiblePackages(context) else emptySet()
            visible = now
            // Guarda os apps que a pasta trouxe ao ser criada; dali em diante, todo app novo que
            // aparecer nela foi o Book que colocou (mesmo se o Book tiver sido fechado no meio).
            val base = folder.baseline
            if (exists && base == null) {
                vault.folder.update { d -> if (d.baseline == null) d.copy(baseline = (now - d.apps.map { it.packageName }.toSet()).toList()) else d }
            }
            val known = folder.apps.map { it.packageName }.toSet()
            val nowMs = SystemClock.elapsedRealtime()
            removing.entries.removeAll { nowMs - it.value > 120_000 }
            val newOnes = if (base != null) now - base.toSet() - known - removing.keys else emptySet()
            if (newOnes.isNotEmpty()) {
                val user = FolderClient.profile(context)
                val la = context.getSystemService(android.content.pm.LauncherApps::class.java)
                val adds = newOnes.mapNotNull { pkg ->
                    val info = runCatching { la.getActivityList(pkg, user).firstOrNull() }.getOrNull() ?: return@mapNotNull null
                    val png = runCatching { InstalledApps.iconPng(info.getIcon(0), 96)?.b64() }.getOrNull()
                    FolderApp(pkg, info.label.toString(), png, System.currentTimeMillis())
                }
                if (adds.isNotEmpty()) {
                    vault.folder.update { d -> d.copy(apps = d.apps + adds.filter { a -> d.apps.none { it.packageName == a.packageName } }) }
                    Session.endExternal() // a instalação na pasta terminou
                    launch { snackbar.showSnackbar(adds.joinToString { it.label } + " entrou na pasta segura") }
                }
            }
            delay(2500)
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
            snackbar.showSnackbar(if (r.resultCode == Activity.RESULT_OK) "Pasta segura criada. Ela aparece como \"Trabalho\" no launcher." else "A pasta segura não foi criada.")
        }
    }

    fun createFolder() {
        scope.launch {
            val secret = FolderClient.newSecret()
            vault.folder.update { FolderData(secret = secret) }
            Session.beginExternal(20 * 60_000L)
            runCatching { provisionLauncher.launch(FolderClient.provisionIntent(context, secret)) }
                .onFailure { Session.endExternal(); snackbar.showSnackbar("Este aparelho não abriu a criação da pasta.") }
        }
    }

    fun send(cmd: FolderProtocol.Cmd, pkg: String? = null, uris: List<Uri> = emptyList(), split: Boolean = false, label: String? = null): Boolean {
        val ok = FolderClient.send(context, cmd, folder.secret, pkg, sessionUntil(), uris, split, label)
        if (!ok) scope.launch { snackbar.showSnackbar("A pasta segura não respondeu.") }
        return ok
    }

    // O app só entra na lista da pasta quando aparece de verdade lá (o laço acima confere).
    // Antes da 1ª instalação na pasta: avisa da permissão que o Android vai pedir.
    fun withInstallHint(action: () -> Unit) {
        if (folder.installHintShown) action() else installHint = action
    }

    fun cloneToFolder(app: InstalledApp) {
        if (app.system) {
            // App do sistema: a pasta só precisa ativar a cópia que já vem no Android.
            if (send(FolderProtocol.Cmd.CLONE, app.packageName, label = app.label) && app.packageName in folder.baseline.orEmpty()) {
                // A pasta já tinha esse app desde a criação: passa a ser administrado pelo Book.
                scope.launch(Dispatchers.IO) {
                    val png = runCatching { InstalledApps.iconPng(InstalledApps.icon(context, app.packageName), 96)?.b64() }.getOrNull()
                    vault.folder.update { d ->
                        if (d.apps.any { it.packageName == app.packageName }) d
                        else d.copy(apps = d.apps + FolderApp(app.packageName, app.label, png, System.currentTimeMillis()))
                    }
                }
            }
        } else {
            // App baixado: a pasta instala os mesmos arquivos do app (o Android pede confirmação).
            if (app.parts.isEmpty()) { scope.launch { snackbar.showSnackbar("Não foi possível ler os arquivos deste app.") }; return }
            withInstallHint {
                val uris = app.parts.map { VaultFileProvider.uriFor(context, it) }
                Session.beginExternal(5 * 60_000L)
                if (!send(FolderProtocol.Cmd.INSTALL, uris = uris, label = app.label)) Session.endExternal()
            }
        }
    }

    fun installApkToFolder(item: VaultItem) = withInstallHint {
        val uri = VaultFileProvider.uriFor(context, vault, item) ?: return@withInstallHint
        Session.beginExternal(5 * 60_000L)
        if (!send(FolderProtocol.Cmd.INSTALL, uris = listOf(uri), split = ApkMime.isSplitBundle(item), label = item.extra["label"] ?: item.name)) Session.endExternal()
    }

    Scaffold(
        containerColor = BookColors.Background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Apps e pasta segura") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BookColors.Background),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 140.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // ===== Pasta segura =====
            item {
                Column(Modifier.fillMaxWidth().background(BookColors.Surface, CardShape).border(1.dp, BookColors.Outline, CardShape).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.FolderSpecial, null, tint = BookColors.BlueSoft)
                        Spacer(Modifier.width(10.dp))
                        Text("Pasta segura", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (exists) Text(if (visible.any { v -> folder.apps.any { it.packageName == v } }) "Liberada" else "Congelada",
                            style = MaterialTheme.typography.labelMedium, color = BookColors.TextMuted)
                    }
                    Spacer(Modifier.height(6.dp))
                    when {
                        !supported -> Text("Este aparelho não permite criar uma área separada (perfil de trabalho).", color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        !exists -> {
                            Text("Uma área separada do Android onde ficam os apps clonados, com dados próprios. O Book congela esses apps quando o cofre tranca.",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
                            Spacer(Modifier.height(10.dp))
                            if (FolderClient.canCreate(context)) Button(onClick = { explainCreate = true }) { Text("Criar pasta segura") }
                            else Text("O Android não permite criar agora (talvez já exista um perfil de trabalho, como o do emprego ou a Pasta Segura da Samsung).",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.Warning)
                        }
                        folder.secret == null -> Text(
                            "Existe uma pasta, mas ela não pertence a este cofre. Para recriar, remova o perfil de trabalho em Configurações do Android → Contas.",
                            style = MaterialTheme.typography.bodySmall, color = BookColors.Warning,
                        )
                        else -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { if (send(FolderProtocol.Cmd.UNFREEZE)) scope.launch { snackbar.showSnackbar("Apps liberados até o fim da sessão") } }) {
                                    Icon(Icons.Outlined.LockOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Liberar")
                                }
                                OutlinedButton(onClick = { if (send(FolderProtocol.Cmd.FREEZE)) scope.launch { snackbar.showSnackbar("Apps da pasta congelados") } }) {
                                    Icon(Icons.Outlined.AcUnit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Congelar")
                                }
                            }
                            Text("Liberados, os apps aparecem na aba \"Trabalho\" do launcher (com maleta). Eles congelam sozinhos no fim da sessão e na hora quando você tranca o Book.",
                                style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
            if (exists && folder.secret != null) {
                if (folder.apps.isEmpty()) item { Text("Nenhum app na pasta ainda. Clone um app abaixo ou instale um APK do cofre.", color = BookColors.TextMuted, style = MaterialTheme.typography.bodySmall) }
                items(folder.apps, key = { "f-" + it.packageName }) { a ->
                    val bmp = remember(a.icon) { a.icon?.let { runCatching { val b = it.unb64(); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
                    AppRow(bmp, a.label, if (a.packageName in visible) "Liberado" else "Congelado", Icons.Outlined.Work) { sheet = AppSheet.InFolder(a) }
                }
                item { TextButton(onClick = { confirmDelete = true }) { Text("Apagar pasta segura", color = BookColors.Danger) } }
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
                        if (exists && folder.secret != null) SheetAction(Icons.Outlined.Work, "Clonar na pasta segura", "Cria uma cópia separada, com dados próprios (começa zerada)") {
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
                        if (exists && folder.secret != null) SheetAction(Icons.Outlined.Work, "Instalar na pasta segura", "O APK sai do cofre direto para a pasta, sem cópia em claro") {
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
                        SheetAction(Icons.Outlined.OpenInNew, "Abrir", "Libera e abre o app dentro da pasta") {
                            sheet = null; send(FolderProtocol.Cmd.LAUNCH, s.app.packageName, label = s.app.label)
                        }
                        SheetAction(Icons.Outlined.Delete, "Remover da pasta", "Desinstala o clone (os dados dele são apagados)") {
                            sheet = null
                            if (send(FolderProtocol.Cmd.UNINSTALL, s.app.packageName, label = s.app.label)) {
                                removing[s.app.packageName] = SystemClock.elapsedRealtime()
                                scope.launch { vault.folder.update { d -> d.copy(apps = d.apps.filterNot { it.packageName == s.app.packageName }) } }
                            }
                        }
                    }
                }
            }
        }
    }

    if (explainCreate) ConfirmDialog(
        "Criar pasta segura?",
        "O Android vai abrir as telas de \"perfil de trabalho\" (pode levar 1–2 minutos). Os apps clonados ficam numa aba \"Trabalho\" do launcher com uma maleta e têm dados separados. " +
            "O Book só administra essa pasta: não tem acesso ao resto do celular.",
        "Criar", onConfirm = { createFolder() }, onDismiss = { explainCreate = false },
    )
    installHint?.let { pending ->
        ConfirmDialog(
            "Primeira instalação na pasta",
            "O Android vai pedir para permitir que o Book da pasta instale apps: toque em \"Configurações\" e ative \"Permitir desta fonte\". " +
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
        "Apagar a pasta segura?", "Todos os apps clonados e os dados deles serão apagados. Os APKs guardados no cofre continuam.", "Apagar pasta", danger = true,
        onConfirm = {
            if (send(FolderProtocol.Cmd.DELETE_FOLDER)) scope.launch { vault.folder.update { FolderData() }; snackbar.showSnackbar("Pasta segura apagada") }
        },
        onDismiss = { confirmDelete = false },
    )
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

