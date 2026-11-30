package com.pereiranord.book.ui.vault

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ações globais disponíveis para as telas do cofre. */
class VaultActions(
    val openDocuments: (albumId: String?) -> Unit,
    val requestImport: (List<ImportSource>, albumId: String?) -> Unit,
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
        )
    }

    CompositionLocalProvider(LocalVault provides vault, LocalVaultActions provides actions) {
        Box(Modifier.fillMaxSize()) {
            VaultNav(nav)
            ImportProgressCard(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }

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
        composable(Routes.DOC, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
            DocumentViewerScreen(nav, e.arguments?.getString("id") ?: "")
        }
    }
}

@Suppress("unused")
private fun modeLabel(m: ImportMode) = if (m == ImportMode.MOVE) "mover" else "copiar"
