package com.pereiranord.book.ui.lock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.pereiranord.book.core.security.Intruders
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Tira a foto do intruso com a câmera frontal, sem prévia e sem som, logo depois de uma
 * tentativa errada. Só funciona com a tela do Book aberta (o Android não deixa usar a câmera
 * em segundo plano) e se a permissão de câmera já foi dada ao ligar o recurso.
 * Sem permissão ou sem câmera, registra só a data e a hora.
 */
object IntruderCam {
    private val executor = Executors.newSingleThreadExecutor()

    fun capture(context: Context, owner: LifecycleOwner, failures: Int, source: String) {
        val app = context.applicationContext
        if (!Intruders.isArmed(app)) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            thread { Intruders.record(app, null, 0, failures, source) }
            return
        }
        val future = ProcessCameraProvider.getInstance(app)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull()
            if (provider == null || !runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)) {
                thread { Intruders.record(app, null, 0, failures, source) }
                return@addListener
            }
            val shot = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(80)
                .build()
            val bound = runCatching { provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, shot) }.isSuccess
            if (!bound) { thread { Intruders.record(app, null, 0, failures, source) }; return@addListener }
            // Dá tempo para a exposição automática ajustar (a primeira imagem costuma sair escura).
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    shot.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val bytes = runCatching {
                                val buf = image.planes[0].buffer
                                ByteArray(buf.remaining()).also { buf.get(it) }
                            }.getOrNull()
                            val rotation = image.imageInfo.rotationDegrees
                            image.close()
                            Intruders.record(app, bytes, rotation, failures, source)
                            ContextCompat.getMainExecutor(app).execute { runCatching { provider.unbind(shot) } }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Intruders.record(app, null, 0, failures, source)
                            ContextCompat.getMainExecutor(app).execute { runCatching { provider.unbind(shot) } }
                        }
                    })
                }.onFailure {
                    thread { Intruders.record(app, null, 0, failures, source) }
                    runCatching { provider.unbind(shot) }
                }
            }, 700)
        }, ContextCompat.getMainExecutor(app))
    }
}
