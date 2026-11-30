package com.pereiranord.book.ui.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.pereiranord.book.BookApp
import com.pereiranord.book.core.camera.CameraStore
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.media.VaultImage
import com.pereiranord.book.core.session.Session
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import com.pereiranord.book.ui.components.Fmt
import com.pereiranord.book.ui.theme.BookColors
import com.pereiranord.book.ui.vault.LocalVault
import com.pereiranord.book.ui.vault.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private enum class CamMode { PHOTO, VIDEO }

private suspend fun cameraProvider(context: Context): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
    val f = ProcessCameraProvider.getInstance(context)
    f.addListener({ runCatching { f.get() }.onSuccess { cont.resume(it) }.onFailure { cont.resumeWithException(it) } }, ContextCompat.getMainExecutor(context))
}

/**
 * Câmera interna: o que é capturado aqui vai direto para o cofre e nunca aparece na galeria.
 * Não toca som de obturador (o Book não reproduz som; em alguns países o sistema pode exigir).
 */
@SuppressLint("MissingPermission")
@Composable
fun CameraScreen(nav: NavHostController, albumId: String? = null) {
    val context = LocalContext.current
    val vault = LocalVault.current
    val app = BookApp.instance
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var camOk by remember { mutableStateOf(granted(Manifest.permission.CAMERA)) }
    var micOk by remember { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Session.endExternal()
        camOk = granted(Manifest.permission.CAMERA); micOk = granted(Manifest.permission.RECORD_AUDIO)
    }
    fun askPermissions() {
        Session.beginExternal()
        permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    LaunchedEffect(Unit) { if (!camOk) askPermissions() }

    if (!camOk) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("O Book precisa da câmera para fotografar direto no cofre.", color = Color.White)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { askPermissions() }) { Text("Permitir câmera") }
            TextButton(onClick = { nav.popBackStack() }) { Text("Voltar") }
        }
        return
    }

    var mode by rememberSaveable { mutableStateOf(CamMode.PHOTO) }
    var lensFront by rememberSaveable { mutableStateOf(false) }
    var flashMode by rememberSaveable { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var lastItem by remember { mutableStateOf<VaultItem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var recPaused by remember { mutableStateOf(false) }
    var recMs by remember { mutableLongStateOf(0L) }
    val flash = remember { Animatable(0f) }
    var rotation by remember { mutableIntStateOf(Surface.ROTATION_0) }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setJpegQuality(95)
            .build()
    }
    val videoCapture = remember {
        VideoCapture.withOutput(
            Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                .build(),
        )
    }

    // Orientação do aparelho → rotação correta da foto/vídeo.
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                rotation = when (o) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                imageCapture.targetRotation = rotation
                if (recording == null) videoCapture.targetRotation = rotation
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    LaunchedEffect(mode, lensFront) {
        val provider = cameraProvider(context)
        provider.unbindAll()
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val selector = if (lensFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        camera = runCatching {
            provider.bindToLifecycle(lifecycleOwner, selector, preview, if (mode == CamMode.PHOTO) imageCapture else videoCapture)
        }.onFailure { message = "Não foi possível abrir esta câmera" }.getOrNull()
        zoom = 1f
        if (mode == CamMode.VIDEO) camera?.cameraControl?.enableTorch(flashMode == ImageCapture.FLASH_MODE_ON)
    }

    fun stopRecording() {
        recording?.stop()
        recording = null
        recPaused = false
    }

    DisposableEffect(Unit) {
        onDispose {
            // Saiu da tela ou o cofre trancou: encerra a gravação (o vídeo é salvo no cofre).
            recording?.stop()
            recording = null
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
        }
    }

    fun takePhoto() {
        if (busy) return
        busy = true
        imageCapture.flashMode = flashMode
        imageCapture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val buf = image.planes[0].buffer
                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                val rot = image.imageInfo.rotationDegrees
                image.close()
                scope.launch { flash.snapTo(0.8f); flash.animateTo(0f, tween(250)) }
                if (!VaultRegistry.retain(vault)) { busy = false; return }
                app.appScope.launch(Dispatchers.IO) {
                    try {
                        val item = CameraStore.savePhoto(vault, bytes, rot, albumId)
                        withContext(Dispatchers.Main) { lastItem = item }
                    } catch (_: Exception) {
                        withContext(Dispatchers.Main) { message = "Falha ao salvar a foto" }
                    } finally {
                        VaultRegistry.release(vault)
                        withContext(Dispatchers.Main) { busy = false }
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                busy = false
                message = "Falha ao fotografar"
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun startRecording() {
        if (!VaultRegistry.retain(vault)) return
        val file = File(CameraStore.tempVideoDir(context), Rand.hex(8) + ".mp4")
        CameraStore.activeFiles += file.absolutePath
        val startedAt = System.currentTimeMillis()
        videoCapture.targetRotation = rotation
        val pending = videoCapture.output.prepareRecording(context, FileOutputOptions.Builder(file).build())
            .let { if (micOk) it.withAudioEnabled() else it }
        recMs = 0
        recording = pending.start(ContextCompat.getMainExecutor(context)) { ev ->
            when (ev) {
                is VideoRecordEvent.Status -> recMs = ev.recordingStats.recordedDurationNanos / 1_000_000
                is VideoRecordEvent.Finalize -> {
                    app.appScope.launch(Dispatchers.IO) {
                        try {
                            val item = CameraStore.saveVideoFile(context.applicationContext, vault, file, albumId, startedAt)
                            withContext(Dispatchers.Main) { if (item != null) lastItem = item }
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) { message = "Falha ao salvar o vídeo" }
                        } finally {
                            CameraStore.activeFiles.remove(file.absolutePath)
                            VaultRegistry.release(vault)
                        }
                    }
                }
                else -> {}
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(camera) {
                    detectTapGestures { off ->
                        val cam = camera ?: return@detectTapGestures
                        val point = previewView.meteringPointFactory.createPoint(off.x, off.y)
                        cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                        focusPoint = off
                    }
                }
                .pointerInput(camera) {
                    detectTransformGestures { _, _, z, _ ->
                        val cam = camera ?: return@detectTransformGestures
                        val state = cam.cameraInfo.zoomState.value
                        val min = state?.minZoomRatio ?: 1f
                        val max = state?.maxZoomRatio ?: 1f
                        zoom = (zoom * z).coerceIn(min, max)
                        cam.cameraControl.setZoomRatio(zoom)
                    }
                },
        )
        // Anel de foco
        focusPoint?.let { p ->
            LaunchedEffect(p) { delay(900); focusPoint = null }
            val d = LocalDensity.current
            Box(
                Modifier
                    .offset(x = with(d) { (p.x).toDp() } - 32.dp, y = with(d) { (p.y).toDp() } - 32.dp)
                    .size(64.dp)
                    .border(2.dp, Color.White, CircleShape),
            )
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash.value }.background(Color.White))

        // Barra superior
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.Outlined.Close, "Fechar", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            if (recording != null) {
                Row(
                    Modifier.background(Color(0xCCB3261E), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).background(Color.White, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(Fmt.duration(recMs), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
            }
            IconButton(enabled = recording == null || mode == CamMode.VIDEO, onClick = {
                flashMode = when (flashMode) {
                    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
                    ImageCapture.FLASH_MODE_ON -> if (mode == CamMode.PHOTO) ImageCapture.FLASH_MODE_AUTO else ImageCapture.FLASH_MODE_OFF
                    else -> ImageCapture.FLASH_MODE_OFF
                }
                if (mode == CamMode.VIDEO) camera?.cameraControl?.enableTorch(flashMode == ImageCapture.FLASH_MODE_ON)
            }) {
                Icon(
                    when (flashMode) { ImageCapture.FLASH_MODE_ON -> Icons.Outlined.FlashOn; ImageCapture.FLASH_MODE_AUTO -> Icons.Outlined.FlashAuto; else -> Icons.Outlined.FlashOff },
                    "Flash", tint = Color.White,
                )
            }
        }

        // Controles inferiores
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).navigationBarsPadding().padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            message?.let {
                LaunchedEffect(it) { delay(2500); message = null }
                Text(it, color = BookColors.Warning, modifier = Modifier.padding(8.dp))
            }
            if (zoom > 1.01f) Text("%.1f×".format(zoom), color = Color.White, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                listOf(CamMode.PHOTO to "FOTO", CamMode.VIDEO to "VÍDEO").forEach { (m, label) ->
                    Text(
                        label,
                        color = if (mode == m) BookColors.BlueSoft else Color.White.copy(alpha = 0.7f),
                        fontWeight = if (mode == m) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clickable(enabled = recording == null) { mode = m },
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                // Última captura
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Color.DarkGray).clickable(enabled = lastItem != null && recording == null) {
                    lastItem?.let { nav.navigate(Routes.viewer(if (it.kind == ItemKind.VIDEO) "kind-VIDEO" else "kind-PHOTO", it.id)) }
                }) {
                    lastItem?.takeIf { it.hasThumb }?.let { AsyncImage(VaultImage(vault.id, it.id, true), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Spacer(Modifier.weight(1f))
                // Disparador
                val isVideo = mode == CamMode.VIDEO
                Box(
                    Modifier.size(78.dp).border(4.dp, Color.White, CircleShape).padding(8.dp).clip(CircleShape)
                        .background(if (isVideo) Color(0xFFE53935) else Color.White)
                        .clickable {
                            if (!isVideo) takePhoto()
                            else if (recording == null) startRecording() else stopRecording()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isVideo && recording != null) Box(Modifier.size(26.dp).background(Color.White, RoundedCornerShape(4.dp)))
                }
                Spacer(Modifier.weight(1f))
                if (recording != null) {
                    IconButton(onClick = {
                        if (recPaused) recording?.resume() else recording?.pause()
                        recPaused = !recPaused
                    }, modifier = Modifier.size(56.dp)) {
                        Icon(if (recPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (recPaused) "Retomar" else "Pausar", tint = Color.White)
                    }
                } else {
                    IconButton(onClick = { lensFront = !lensFront }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Outlined.Cameraswitch, "Trocar câmera", tint = Color.White)
                    }
                }
            }
            Text(
                if (mode == CamMode.VIDEO && !micOk) "Vídeo sem áudio (permissão do microfone negada)" else "Vai direto para o cofre · não aparece na galeria",
                color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}
