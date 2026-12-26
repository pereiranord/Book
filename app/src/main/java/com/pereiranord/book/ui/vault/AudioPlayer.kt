package com.pereiranord.book.ui.vault

import android.content.Context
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import coil.compose.AsyncImage
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.media.VaultDataSource
import com.pereiranord.book.core.media.VaultImage
import com.pereiranord.book.core.session.Resume
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultOps
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.theme.BookColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Player que lê do cofre. Busca por bitrate constante permite avançar em gravações .aac (ADTS). */
@androidx.annotation.OptIn(UnstableApi::class)
fun vaultPlayer(context: Context, vault: Vault, item: VaultItem, startAtMs: Long? = null): ExoPlayer {
    val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true)
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(VaultDataSource.Factory(vault), extractors))
        // Nenhum outro app (gravador de tela com "som interno") pode gravar o áudio do cofre.
        .setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                .setAllowedCapturePolicy(androidx.media3.common.C.ALLOW_CAPTURE_BY_NONE)
                .build(),
            /* handleAudioFocus = */ false,
        )
        .build()
        .apply {
            setMediaItem(MediaItem.fromUri(VaultDataSource.uriFor(item.id)))
            if (startAtMs != null) {
                seekTo(startAtMs)
            } else {
                val resume = item.lastPositionMs
                if (resume > 3_000 && (item.durationMs == 0L || resume < item.durationMs - 3_000)) seekTo(resume)
            }
            prepare()
        }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
fun AudioPlayerPage(
    vault: Vault,
    item: VaultItem,
    active: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val context = LocalContext.current
    val app = BookApp.instance
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    Column(
        Modifier.fillMaxSize().background(BookColors.Background).navigationBarsPadding().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.widthIn(max = 300.dp).fillMaxWidth().height(260.dp).clip(RoundedCornerShape(24.dp)).background(BookColors.Surface),
            contentAlignment = Alignment.Center,
        ) {
            if (item.hasThumb) AsyncImage(VaultImage(vault.id, item.id, true), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Outlined.GraphicEq, null, tint = BookColors.KindAudio, modifier = Modifier.size(96.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(Fmt.dateTime(item.sortDate), style = MaterialTheme.typography.bodySmall, color = BookColors.TextMuted)
        Spacer(Modifier.height(20.dp))
        if (active) {
            AudioControls(vault, item, hasPrev, hasNext, onPrev, onNext, context, app, lifecycle)
        } else {
            Text(Fmt.duration(item.durationMs), color = BookColors.TextMuted)
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun AudioControls(
    vault: Vault, item: VaultItem, hasPrev: Boolean, hasNext: Boolean, onPrev: () -> Unit, onNext: () -> Unit,
    context: Context, app: BookApp, lifecycle: Lifecycle,
) {
    // Voltando de um bloqueio: mesmo ponto, mesma velocidade, tocando ou pausado como estava.
    val resumed = remember(item.id) { Resume.takeMedia(item.id) }
    val player = remember(item.id) {
        vaultPlayer(context, vault, item, resumed?.positionMs).apply {
            playWhenReady = resumed?.playing ?: true
            resumed?.let { playbackParameters = PlaybackParameters(it.speed) }
        }
    }
    var playing by remember { mutableStateOf(resumed?.playing ?: true) }
    var position by remember { mutableLongStateOf(resumed?.positionMs ?: 0L) }
    var duration by remember { mutableLongStateOf(item.durationMs) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var speed by remember { mutableFloatStateOf(resumed?.speed ?: 1f) }
    var speedMenu by remember { mutableStateOf(false) }
    var repeatOne by remember { mutableStateOf(false) }
    val next by rememberUpdatedState(onNext)
    val canNext by rememberUpdatedState(hasNext)

    fun savePosition() {
        val toSave = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition
        app.appScope.launch(Dispatchers.IO) { runCatching { VaultOps.savePosition(vault, item.id, toSave) } }
    }

    fun track() = Resume.trackMedia(
        Resume.Media(item.id, player.currentPosition, player.playWhenReady && player.playbackState != Player.STATE_ENDED, player.playbackParameters.speed),
    )

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                if (player.duration > 0) duration = player.duration
                if (state == Player.STATE_ENDED && !repeatOne && canNext) next()
            }
        }
        player.addListener(listener)
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) { player.pause(); savePosition(); track() } }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            player.removeListener(listener)
            track()
            savePosition()
            player.release()
        }
    }
    LaunchedEffect(player) {
        var ticks = 0
        while (isActive) {
            position = player.currentPosition
            if (player.duration > 0) duration = player.duration
            delay(200)
            ticks++
            if (ticks % 5 == 0) track()
            if (ticks % 25 == 0 && player.isPlaying) savePosition()
        }
    }

    val dur = duration.coerceAtLeast(1L)
    Slider(
        value = dragging ?: (position.toFloat() / dur).coerceIn(0f, 1f),
        onValueChange = { dragging = it },
        onValueChangeFinished = { dragging?.let { player.seekTo((it * dur).toLong()) }; dragging = null },
        colors = SliderDefaults.colors(thumbColor = BookColors.Blue, activeTrackColor = BookColors.Blue, inactiveTrackColor = BookColors.Outline),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth()) {
        Text(Fmt.duration(dragging?.let { (it * dur).toLong() } ?: position), style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
        Spacer(Modifier.weight(1f))
        Text(Fmt.duration(duration), style = MaterialTheme.typography.labelSmall, color = BookColors.TextMuted)
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = onPrev, enabled = hasPrev) { Icon(Icons.Outlined.SkipPrevious, "Anterior", Modifier.size(32.dp)) }
        IconButton(onClick = { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }) { Icon(Icons.Outlined.Replay10, "Voltar 10 segundos", Modifier.size(30.dp)) }
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(BookColors.Blue).clickable {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                if (player.isPlaying) player.pause() else player.play()
            },
            contentAlignment = Alignment.Center,
        ) { Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pausar" else "Tocar", tint = Color.White, modifier = Modifier.size(40.dp)) }
        IconButton(onClick = { player.seekTo(player.currentPosition + 10_000) }) { Icon(Icons.Outlined.Forward10, "Avançar 10 segundos", Modifier.size(30.dp)) }
        IconButton(onClick = onNext, enabled = hasNext) { Icon(Icons.Outlined.SkipNext, "Próxima", Modifier.size(32.dp)) }
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box {
            Text(
                "${if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().replace('.', ',')}×",
                color = BookColors.BlueSoft, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(BookColors.Surface).clickable { speedMenu = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            DropdownMenu(speedMenu, onDismissRequest = { speedMenu = false }) {
                SPEEDS.forEach { sp ->
                    DropdownMenuItem(
                        text = { Text((if (sp == speed) "✓ " else "    ") + "${sp.toString().replace('.', ',')}×") },
                        onClick = { speed = sp; player.playbackParameters = PlaybackParameters(sp); speedMenu = false },
                    )
                }
            }
        }
        IconButton(onClick = {
            repeatOne = !repeatOne
            player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }) {
            Icon(if (repeatOne) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat, if (repeatOne) "Repetir esta" else "Repetir desligado",
                tint = if (repeatOne) BookColors.Blue else BookColors.TextMuted)
        }
    }
}
