package com.pereiranord.book.core.folder

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pereiranord.book.R
import com.pereiranord.book.core.session.LockReason
import com.pereiranord.book.core.session.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * O "ambiente privado" = o Book + os apps do cofre abertos a partir dele.
 *
 * Enquanto ele está aberto, um vigia acompanha o que está na tela. Basta você sair (tela inicial,
 * outro app, tela apagada, sessão acabou, Book trancado por qualquer motivo) para o ambiente
 * inteiro trancar: os apps do cofre somem e são encerrados, e o Book pede a senha de novo.
 */
object Environment {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open.asStateFlow()

    /** Detectar a saída precisa do "Acesso ao uso" (o Android só mostra o app da frente com ele). */
    fun hasUsageAccess(c: Context): Boolean = runCatching {
        val ops = c.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Quando o Book pediu para abrir o ambiente (para saber, ao voltar, se foi ele que pediu). */
    @Volatile private var unlockRequestedAt = 0L

    fun unlockRequested(c: Context) {
        unlockRequestedAt = android.os.SystemClock.elapsedRealtime()
        FolderClient.setMaybeOpen(c, true)
    }
    fun unlockReturned() { /* o Book volta para a frente; a tela confere o estado real */ }

    /**
     * Ao voltar para a tela: a pasta está aberta mas o Book não sabe disso (o Android pediu a
     * senha da pasta no meio do caminho)? Se foi o Book que pediu há pouco e ele está destravado,
     * passa a vigiar; senão, tranca na hora.
     */
    fun reconcile(c: Context, folderOpen: Boolean) {
        if (_open.value || !folderOpen) return
        val recent = android.os.SystemClock.elapsedRealtime() - unlockRequestedAt < 5 * 60_000L
        if (recent && Session.state.value is Session.State.Unlocked) { unlockRequestedAt = 0; opened(c) }
        else FolderClient.lockEnvironment(c, force = true)
    }

    /** O cofre de apps foi destravado: começa a vigiar. Chamar com o Book na frente. */
    fun opened(c: Context) {
        _open.value = true
        FolderClient.setMaybeOpen(c, true)
        val remaining = Session.remainingMs()
        if (remaining > 0) FolderClient.confirmOpen(c, System.currentTimeMillis() + remaining)
        runCatching { ContextCompat.startForegroundService(c, Intent(c, EnvironmentGuard::class.java)) }
    }

    /** Abre um app do cofre: o Book não tranca por ter ido para segundo plano (o vigia cuida da saída). */
    fun launch(c: Context, component: ComponentName): Boolean {
        if (!_open.value) return false
        Session.beginExternal(Session.remainingMs().coerceAtLeast(60_000L), forEnvironment = true)
        val ok = FolderClient.launch(c, component)
        if (!ok) Session.endExternal()
        return ok
    }

    /**
     * Tranca o ambiente. [lockBook] também tranca o Book (quando a saída foi detectada pelo vigia;
     * quando o próprio Book trancou, ele já está trancado).
     */
    fun lockAll(c: Context, lockBook: Boolean, onDone: ((Boolean) -> Unit)? = null) {
        val app = c.applicationContext
        _open.value = false
        app.stopService(Intent(app, EnvironmentGuard::class.java))
        FolderClient.lockEnvironment(app, onDone, force = lockBook || onDone != null)
        if (lockBook) Handler(Looper.getMainLooper()).post { Session.lock(LockReason.BACKGROUND) }
    }
}

/**
 * Vigia do ambiente (serviço em primeiro plano só enquanto o cofre de apps está aberto).
 * Tranca tudo quando:
 *  - a tela apaga ou o celular bloqueia;
 *  - um app de FORA do ambiente fica na frente (tela inicial, recentes por mais de 1,5 s, outro app).
 * Trocar entre o Book e os apps do cofre não tranca.
 */
class EnvironmentGuard : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    private var foreignPkg: String? = null
    private var foreignSince = 0L
    private var left = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) leave()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (left) return
            check()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        lastQuery = System.currentTimeMillis() - 1_000
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LOCK_NOW) leave()
        // Se o Android matar o processo, não recria sozinho: ao abrir de novo, o Book tranca tudo.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        super.onDestroy()
    }

    private fun check() {
        if (!Environment.open.value) { stopSelf(); return }
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(lastQuery, now) }.getOrNull() ?: return
        lastQuery = now
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = e.packageName
                    if (pkg == packageName || pkg in IGNORED) {
                        foreignPkg = null
                    } else {
                        foreignPkg = pkg; foreignSince = e.timeStamp
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> if (e.packageName == foreignPkg) foreignPkg = null
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN -> { leave(); return }
            }
        }
        // Os apps do cofre rodam em outro perfil e não aparecem aqui. Então, se um app do perfil
        // principal ficou na frente, a pessoa saiu do ambiente.
        if (foreignPkg != null && now - foreignSince >= GRACE_MS && !Session.systemScreenActive()) leave()
    }

    private fun leave() {
        if (left) return
        left = true
        Environment.lockAll(this, lockBook = true)
        stopSelf()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sessão protegida", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_SECRET
            })
        }
        val lockPi = PendingIntent.getService(this, 1, Intent(this, EnvironmentGuard::class.java).setAction(ACTION_LOCK_NOW), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lock)
            .setContentTitle("Sessão protegida ativa")
            .setContentText("Sair dela tranca tudo automaticamente")
            .setOngoing(true).setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .addAction(0, "Trancar agora", lockPi)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    companion object {
        private const val CHANNEL = "env"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_LOCK_NOW = "com.pereiranord.book.action.ENV_LOCK"
        private const val TICK_MS = 500L
        private const val GRACE_MS = 1_500L
        /** Partes do sistema que aparecem por cima sem ser "sair" (barra de notificações). */
        private val IGNORED = setOf("com.android.systemui")
    }
}
