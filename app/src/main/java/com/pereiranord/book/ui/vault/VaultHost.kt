package com.pereiranord.book.ui.vault

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavBackStackEntry
import androidx.lifecycle.Lifecycle
import com.pereiranord.book.core.security.BootInfo
import com.pereiranord.book.core.session.Resume
import kotlinx.coroutines.delay
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.media.ImportJob
import com.pereiranord.book.core.media.ImportManager
import com.pereiranord.book.core.media.ImportMode
import com.pereiranord.book.core.media.ImportSource
import com.pereiranord.book.core.media.OriginalDeleter
import com.pereiranord.book.core.media.ZipNames
import com.pereiranord.book.core.media.ZipSource
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.settings.ChangeCredentialScreen
import com.pereiranord.book.ui.settings.NewRecoveryCodeScreen
import com.pereiranord.book.ui.settings.SecurityInfoScreen
import com.pereiranord.book.ui.settings.SettingsScreen
import com.pereiranord.book.ui.settings.UpdateScreen
import com.pereiranord.book.ui.camera.CameraScreen
import com.pereiranord.book.ui.docs.DocumentViewerScreen
import com.pereiranord.book.ui.recorder.RecorderScreen
import com.pereiranord.book.ui.notes.NotesScreen
import com.pereiranord.book.ui.notes.NoteEditorScreen
import com.pereiranord.book.ui.passwords.PasswordsScreen
import com.pereiranord.book.ui.passwords.PasswordEditScreen
import com.pereiranord.book.ui.browser.BrowserScreen
import com.pereiranord.book.ui.apps.AppsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ações globais disponíveis para as telas do cofre. */
class VaultActions(
    val openDocuments: (albumId: String?) -> Unit,
    val requestImport: (List<ImportSource>, albumId: String?) -> Unit,
    /** Escolher um .zip do aparelho e extrair direto para o cofre. */
    val openZip: () -> Unit,
    /** Extrair um .zip que já está guardado no cofre. */
    val extractVaultZip: (VaultItem) -> Unit,
    val openApps: () -> Unit,
)

val LocalVault = staticCompositionLocalOf<Vault> { error("Sem cofre") }
val LocalVaultActions = staticCompositionLocalOf<VaultActions> { error("Sem ações") }

private data class PendingImport(val sources: List<ImportSource>, val albumId: String?)

@Composable
fun VaultHost(vault: Vault) {
    val app = BookApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = rememberNavController()
    var pending by remember { mutableStateOf<PendingImport?>(null) }
    var docAlbum by remember { mutableStateOf<String?>(null) }
    var pendingZip by remember { mutableStateOf<ZipSource?>(null) }

    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        Session.endExternal()
        if (uri != null) {
            scope.launch {
                val src = withContext(Dispatchers.IO) { ImportJob.describe(context, uri, "application/zip") }
                pendingZip = ZipSource.Device(uri, src.name, src.size)
            }
        }
    }

    val docLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        Session.endExternal()
        if (uris.isNotEmpty()) {
            scope.launch {
                val sources = withContext(Dispatchers.IO) { uris.map { ImportJob.describe(context, it) } }
                pending = PendingImport(sources, docAlbum)
            }
        }
    }

    val actions = remember {
        VaultActions(
            openDocuments = { album ->
                docAlbum = album
                Session.beginExternal()
                docLauncher.launch(arrayOf("*/*"))
            },
            requestImport = { sources, album -> pending = PendingImport(sources, album) },
            openZip = {
                Session.beginExternal()
                zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/x-zip", "multipart/x-zip"))
            },
            extractVaultZip = { item -> pendingZip = ZipSource.InVault(item.id, item.name, item.size) },
            openApps = { nav.navigate(Routes.APPS) },
        )
    }

    ResumeWhereLeft(vault, nav)

    CompositionLocalProvider(LocalVault provides vault, LocalVaultActions provides actions) {
        Box(Modifier.fillMaxSize()) {
            VaultNav(nav)
            ImportProgressCard(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
        StartupNotices(vault, nav)

        val index by vault.index.collectAsState()
        pending?.let { p ->
            val allMovable = p.sources.all { OriginalDeleter.canDelete(context, it.uri) }
            ImportModeDialog(
                count = p.sources.size,
                albums = index.albums,
                allowMove = allMovable,
                moveUnavailableReason = "O app de origem não permite apagar o original.",
                presetAlbumId = p.albumId,
                onDismiss = { pending = null },
                onConfirm = { choice ->
                    pending = null
                    scope.launch {
                        val albumId = choice.newAlbumName?.let { VaultOps.createAlbum(vault, it).id } ?: choice.albumId
                        ImportManager.start(context, app.appScope, vault, p.sources, choice.mode, albumId)
                        if (nav.currentDestination?.route == Routes.PICKER) nav.popBackStack()
                    }
                },
            )
        }

        pendingZip?.let { z ->
            val fromVault = z is ZipSource.InVault
            ImportModeDialog(
                count = 1,
                albums = index.albums,
                allowMove = fromVault || (z is ZipSource.Device && OriginalDeleter.canDelete(context, z.uri)),
                moveUnavailableReason = "O app de origem não permite apagar o ZIP.",
                title = "Extrair \"${z.name}\"",
                copyTitle = "Manter o ZIP",
                copyDesc = if (fromVault) "O .zip continua guardado no cofre." else "O .zip continua na pasta original.",
                moveTitle = "Apagar o ZIP depois de extrair",
                moveDesc = "Cada arquivo é extraído e criptografado direto no cofre; o .zip só é apagado quando TUDO estiver seguro.",
                confirmText = "Extrair",
                initialNewAlbumName = ZipNames.albumName(z.name),
                onDismiss = { pendingZip = null },
                onConfirm = { choice ->
                    pendingZip = null
                    scope.launch {
                        val albumId = choice.newAlbumName?.let { VaultOps.createAlbum(vault, it).id } ?: choice.albumId
                        ImportManager.startZip(context, app.appScope, vault, z, choice.mode, albumId)
                    }
                },
            )
        }
    }
}

/**
 * "Voltar de onde parou" (ver [Resume]): na hora em que o cofre tranca sozinho, anota as telas
 * abertas; ao abrir o MESMO cofre dentro do prazo, reabre essas telas na mesma ordem.
 */
@Composable
private fun ResumeWhereLeft(vault: Vault, nav: NavHostController) {
    val app = BookApp.instance
    // Pilha de telas abertas, montada a partir da tela atual: tela nova entra no fim; voltar
    // para uma tela que já está na lista tira as que estavam por cima dela.
    val stack = remember { ArrayList<NavBackStackEntry>() }
    LaunchedEffect(nav) {
        nav.currentBackStackEntryFlow.collect { e ->
            val i = stack.indexOfFirst { it.id == e.id }
            if (i >= 0) while (stack.size > i + 1) stack.removeAt(stack.lastIndex) else stack += e
        }
    }
    DisposableEffect(vault.id) {
        val listener: () -> Unit = {
            val window = app.settings.value.resumeMinutes * 60_000L
            val routes = stack.filter { it.lifecycle.currentState != Lifecycle.State.DESTROYED }.mapNotNull(::concreteRoute)
            Resume.capture(vault.id, routes, Session.lockReason.value, window, BootInfo.elapsed())
            if (Resume.hasPending()) {
                app.appScope.launch { delay(window + 1_000); Resume.expire(BootInfo.elapsed()) }
            }
        }
        Session.addLockListener(listener)
        onDispose { Session.removeLockListener(listener) }
    }
    LaunchedEffect(vault.id) {
        val routes = Resume.onOpen(vault.id, BootInfo.elapsed()) ?: return@LaunchedEffect
        if (routes.firstOrNull() != Routes.HOME) return@LaunchedEffect
        for (r in routes.drop(1)) {
            try { nav.navigate(r) } catch (_: IllegalArgumentException) { break }
        }
    }
}

/** "viewer/{filter}/{id}" + argumentos -> "viewer/kind-VIDEO/ab12". */
private fun concreteRoute(e: NavBackStackEntry): String? {
    val pattern = e.destination.route ?: return null
    val args = e.arguments
    var ok = true
    val out = Regex("\\{([^}]+)\\}").replace(pattern) { m ->
        val v = args?.getString(m.groupValues[1])
        if (v == null) { ok = false; "" } else Uri.encode(v)
    }
    return out.takeIf { ok }
}

/**
 * Avisos ao abrir o cofre VERDADEIRO (nunca no cofre falso):
 * 1. houve tentativa de acesso com foto do intruso ainda não vista;
 * 2. novidades da versão (uma única vez depois de cada atualização).
 */
@Composable
private fun StartupNotices(vault: Vault, nav: NavHostController) {
    val app = BookApp.instance
    val context = LocalContext.current
    var intruders by remember { mutableStateOf(0) }
    var whatsNew by remember { mutableStateOf(false) }
    LaunchedEffect(vault.id) {
        if (vault.isDecoy) return@LaunchedEffect
        val seen = vault.security.value.value.intruderSeenAt
        intruders = withContext(Dispatchers.IO) {
            runCatching { com.pereiranord.book.core.security.Intruders.purge(context, app.settings.intruderKeepDays) }
            com.pereiranord.book.core.security.Intruders.newSince(context, seen)
        }
        whatsNew = app.settings.whatsNewSeen < com.pereiranord.book.BuildConfig.VERSION_CODE
    }
    if (intruders > 0) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { intruders = 0 },
            containerColor = com.pereiranord.book.ui.theme.BookColors.SurfaceHigh,
            icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.PhotoCamera, null, tint = com.pereiranord.book.ui.theme.BookColors.Danger) },
            title = { androidx.compose.material3.Text("Houve tentativa de acesso") },
            text = {
                androidx.compose.material3.Text(
                    if (intruders == 1) "Alguém errou a senha do Book e tiramos foto." else "Alguém errou a senha do Book $intruders vezes e tiramos foto.",
                )
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { intruders = 0; nav.navigate(Routes.INTRUDERS) }) { androidx.compose.material3.Text("Ver fotos") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { intruders = 0 }) { androidx.compose.material3.Text("Depois") } },
        )
    } else if (whatsNew) {
        fun seen() { whatsNew = false; app.settings.whatsNewSeen = com.pereiranord.book.BuildConfig.VERSION_CODE }
        com.pereiranord.book.ui.settings.WhatsNewDialog(onDismiss = { seen() }, onHistory = { seen(); nav.navigate(Routes.RELEASES) })
    }
}

@Composable
private fun VaultNav(nav: NavHostController) {
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { HomeScreen(nav) }
        composable(Routes.ITEMS, arguments = listOf(navArgument("filter") { type = NavType.StringType })) { e ->
            ItemsScreen(nav, Uri.decode(e.arguments?.getString("filter") ?: "all"))
        }
        composable(Routes.ALBUMS) { AlbumsScreen(nav) }
        composable(
            Routes.VIEWER,
            arguments = listOf(navArgument("filter") { type = NavType.StringType }, navArgument("id") { type = NavType.StringType }),
        ) { e ->
            ViewerScreen(nav, Uri.decode(e.arguments?.getString("filter") ?: "all"), e.arguments?.getString("id") ?: "")
        }
        composable(Routes.PICKER) { MediaPickerScreen(nav) }
        composable(Routes.SEARCH) { SearchScreen(nav) }
        composable(Routes.SETTINGS) { SettingsScreen(nav) }
        composable(Routes.SECURITY_INFO) { SecurityInfoScreen(nav) }
        composable(Routes.UPDATE) { UpdateScreen(nav) }
        composable(Routes.CHANGE_CREDENTIAL) { ChangeCredentialScreen(nav) }
        composable(Routes.NEW_RECOVERY) { NewRecoveryCodeScreen(nav) }
        composable(Routes.CAMERA) { CameraScreen(nav) }
        composable(Routes.RECORDER) { RecorderScreen(nav) }
        composable(Routes.NOTES) { NotesScreen(nav) }
        composable(Routes.NOTE, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e -> NoteEditorScreen(nav, e.arguments?.getString("id") ?: "") }
        composable(Routes.PASSWORDS) { PasswordsScreen(nav) }
        composable(Routes.BROWSER) { BrowserScreen(nav) }
        composable(Routes.APPS) { AppsScreen(nav) }
        composable(Routes.DECOY) { com.pereiranord.book.ui.settings.DecoyScreen(nav) }
        composable(Routes.INTRUDERS) { com.pereiranord.book.ui.settings.IntrudersScreen(nav) }
        composable(Routes.DISGUISE) { com.pereiranord.book.ui.settings.DisguiseScreen(nav) }
        composable(Routes.BACKUP) { com.pereiranord.book.ui.settings.BackupScreen(nav) }
        composable(Routes.RELEASES) { com.pereiranord.book.ui.settings.ReleasesScreen(nav) }
        composable(Routes.FILES) { com.pereiranord.book.ui.files.VaultFilesScreen(nav) }
        composable(Routes.FILES_PHONE) { com.pereiranord.book.ui.files.PhoneFilesScreen(nav) }
        composable(Routes.PASSWORD_EDIT, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e -> PasswordEditScreen(nav, e.arguments?.getString("id") ?: "new") }
        composable(Routes.DOC, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
            DocumentViewerScreen(nav, e.arguments?.getString("id") ?: "")
        }
    }
}

@Suppress("unused")
private fun modeLabel(m: ImportMode) = if (m == ImportMode.MOVE) "mover" else "copiar"
