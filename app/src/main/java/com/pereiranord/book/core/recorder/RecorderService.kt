package com.pereiranord.book.core.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pereiranord.book.MainActivity
import com.pereiranord.book.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * Serviço em primeiro plano exigido pelo Android para gravar com a tela apagada.
 * A notificação é neutra: não mostra nome do arquivo nem conteúdo do cofre.
 * Não é exportado: só o próprio Book pode controlá-lo.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Gravação de áudio", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> AudioRecorderEngine.pause()
            ACTION_RESUME -> AudioRecorderEngine.resume()
            ACTION_STOP -> AudioRecorderEngine.stop()
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, build(AudioRecorderEngine.state.value), type)
        if (intent?.action == ACTION_START) {
            scope.launch {
                AudioRecorderEngine.state.distinctUntilChangedBy { it.status }.collect { s ->
                    if (s.status == RecStatus.IDLE) {
                        ServiceCompat.stopForeground(this@RecorderService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(s))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun action(action: String, req: Int): PendingIntent = PendingIntent.getService(
        this, req, Intent(this, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(s: RecState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val paused = s.status == RecStatus.PAUSED
        val title = when (s.status) {
            RecStatus.PAUSED -> "Gravação pausada"
            RecStatus.SAVING -> "Salvando gravação…"
            else -> "Gravação em andamento"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(title)
            .setContentText("Toque para abrir")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_mic).setContentTitle("Gravação em andamento").build(),
            )
            .setUsesChronometer(s.status == RecStatus.RECORDING)
            .setWhen(System.currentTimeMillis() - s.elapsedMs)
            .setShowWhen(s.status == RecStatus.RECORDING)
            .apply {
                if (s.status == RecStatus.RECORDING || paused) {
                    addAction(0, if (paused) "Retomar" else "Pausar", action(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
                    addAction(0, "Parar", action(ACTION_STOP, 2))
                }
            }
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "book.recorder"
        const val NOTIF_ID = 4201
        const val ACTION_START = "book.rec.START"
        const val ACTION_PAUSE = "book.rec.PAUSE"
        const val ACTION_RESUME = "book.rec.RESUME"
        const val ACTION_STOP = "book.rec.STOP"
    }
}
