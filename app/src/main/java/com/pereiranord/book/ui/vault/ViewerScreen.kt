package com.pereiranord.book.ui.vault

import com.pereiranord.book.ui.components.hiddenFromA11y
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.media.VaultDataSource
import com.pereiranord.book.core.media.VaultImage
import com.pereiranord.book.core.session.Resume
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil.ZoomableAsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(nav: NavHostController, filter: String, startId: String) {
    val vault = LocalVault.current
    val app = BookApp.instance
    val scope = rememberCoroutineScope()
    val index by vault.index.collectAsState()
    val settings by app.settings.state.collectAsState()
    val items = remember(index, filter, settings.sort) { Filters.apply(index, filter, settings.sort).filter(::isViewable) }
    val snackbar = remember { SnackbarHostState() }

    if (items.isEmpty()) {
        LaunchedEffect(Unit) { nav.popBackStack() }
        return
    }
    val initial = remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = initial) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<VaultItem?>(null) }
    var export by remember { mutableStateOf<VaultItem?>(null) }
    var askFavorite by remember { mutableStateOf<VaultItem?>(null) }
    fun trash(id: String) {
        scope.launch {
            VaultOps.trash(vault, setOf(id))
            val r = snackbar.showSnackbar("Movido para a lixeira", actionLabel = "Desfazer")
            if (r == SnackbarResult.ActionPerformed) VaultOps.restore(vault, setOf(id))
        }
    }
    val current = items.getOrNull(pager.currentPage.coerceAtMost(items.lastIndex))
    // "Voltar de onde parou": qual item está na tela agora.
    LaunchedEffect(current?.id) { Resume.trackViewer(current?.id) }
    DisposableEffect(Unit) { onDispose { Resume.trackViewer(null) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, key = { items[it].id }, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            when (item.kind) {
                ItemKind.PHOTO -> ZoomableAsyncImage(
                    model = VaultImage(vault.id, item.id, thumb = false, mime = item.mime),
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { chrome = !chrome },
                )
                ItemKind.AUDIO -> AudioPlayerPage(
                    vault, item, active = pager.currentPage == page,
                    hasPrev = page > 0, hasNext = page < items.lastIndex,
                    onPrev = { scope.launch { pager.animateScrollToPage(page - 1) } },
                    onNext = { scope.launch { pager.animateScrollToPage(page + 1) } },
                )
                else -> MediaPage(vault, item, active = pager.currentPage == page, onControls = { chrome = it })
            }
        }

        if (chrome && current != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(Fmt.dateTime(current.sortDate), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { scope.launch { VaultOps.setFavorite(vault, setOf(current.id), !current.favorite) } }) {
                    Icon(if (current.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (current.favorite) "Remover dos favoritos" else "Favoritar",
                        tint = if (current.favorite) FavoriteRed else Color.White)
                }
                IconButton(onClick = { info = current }) { Icon(Icons.Outlined.Info, "Detalhes", tint = Color.White) }
                IconButton(onClick = { export = current }) { Icon(Icons.Outlined.SaveAlt, "Exportar", tint = Color.White) }
                IconButton(onClick = { if (current.favorite) askFavorite = current else trash(current.id) }) {
                    Icon(Icons.Outlined.Delete, "Lixeira", tint = Color.White)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }

    info?.let { item ->
        ModalBottomSheet(onDismissRequest = { info = null }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp).hiddenFromA11y(com.pereiranord.book.ui.components.a11ySpiesPresent())) {
                Text(item.name, style = MaterialTheme.typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 12.dp))
                DetailsTable(item)
            }
        }
    }
    askFavorite?.let { item ->
        DeleteItemsDialog(
            items = listOf(item), title = { "Mover para a lixeira?" }, explain = "Na lixeira dá para restaurar depois.",
            choices = listOf(DeleteChoice({ "Mover para a lixeira" }, danger = false) { _, _ -> trash(item.id) }),
            onDismiss = { askFavorite = null },
        )
    }
    export?.let { item ->
        ExportDialog(vault, listOf(item), onDismiss = { export = null }) { msg ->
            export = null
            scope.launch { snackbar.showSnackbar(msg) }
        }
    }
}

/** Player de vídeo/áudio lendo direto do arquivo criptografado (nada é gravado em claro). */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun MediaPage(vault: Vault, item: VaultItem, active: Boolean, onControls: (Boolean) -> Unit) {
    val context = LocalContext.current
    val app = BookApp.instance
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    if (!active) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (item.hasThumb) AsyncImage(VaultImage(vault.id, item.id, true), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        return
    }

    // Voltando de um bloqueio: mesmo ponto, tocando ou pausado como estava.
    val player = remember(item.id) {
        val resumed = Resume.takeMedia(item.id)
        vaultPlayer(context, vault, item, resumed?.positionMs).apply { playWhenReady = resumed?.playing ?: true }
    }

    fun savePosition() {
        val pos = player.currentPosition
        val ended = player.playbackState == Player.STATE_ENDED
        val toSave = if (ended) 0L else pos
        app.appScope.launch(Dispatchers.IO) { runCatching { VaultOps.savePosition(vault, item.id, toSave) } }
    }

    fun track() = Resume.trackMedia(
        Resume.Media(item.id, player.currentPosition, player.playWhenReady && player.playbackState != Player.STATE_ENDED),
    )

    LaunchedEffect(player) {
        var ticks = 0
        while (isActive) {
            delay(1_000)
            track()
            if (++ticks % 5 == 0 && player.isPlaying) savePosition()
        }
    }

    DisposableEffect(player) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) { player.pause(); savePosition(); track() } }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            track()
            savePosition()
            player.release()
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (item.kind == ItemKind.AUDIO && item.hasThumb) {
            AsyncImage(VaultImage(vault.id, item.id, true), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(48.dp))
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowSubtitleButton(false)
                    controllerShowTimeoutMs = 3000
                    if (item.kind == ItemKind.AUDIO) { controllerHideOnTouch = false; controllerShowTimeoutMs = 0 }
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> onControls(v == View.VISIBLE) })
                }
            },
        )
    }
}
