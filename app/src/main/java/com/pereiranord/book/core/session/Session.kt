package com.pereiranord.book.core.session

import android.content.Context
import com.pereiranord.book.core.security.BootInfo
import com.pereiranord.book.core.security.SessionPolicy
import com.pereiranord.book.core.settings.AppSettings
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class LockReason { STARTUP, MANUAL, BACKGROUND, SESSION_EXPIRED, WIPED }

/**
 * Sessão do cofre principal.
 * - A senha é exigida a cada N minutos (padrão 60). Dentro dessa janela a biometria reabre o cofre.
 * - Quando a janela acaba, o app volta na hora para a tela de bloqueio, mesmo em uso.
 * - Sair do app tranca após o tempo configurado (padrão: imediato).
 * - Reiniciar o celular sempre exige a senha.
 */
object Session {
    sealed interface State {
        data object Locked : State
        data class Unlocked(val vault: Vault, val deadlineElapsed: Long, val token: Long) : State
    }

    private lateinit var appContext: Context
    private lateinit var settings: AppSettings
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<State>(State.Locked)
    val state: StateFlow<State> = _state.asStateFlow()
    private val _lockReason = MutableStateFlow(LockReason.STARTUP)
    val lockReason: StateFlow<LockReason> = _lockReason.asStateFlow()

    private var timerJob: Job? = null
    private var backgroundJob: Job? = null
    private var backgroundAt = 0L
    private var externalUntil = 0L
    private var tokenCounter = 0L
    private val lockListeners = mutableListOf<() -> Unit>()

    private val prefs by lazy { appContext.getSharedPreferences("session", Context.MODE_PRIVATE) }

    fun init(context: Context, appSettings: AppSettings) {
        appContext = context.applicationContext
        settings = appSettings
    }

    fun addLockListener(l: () -> Unit) {
        lockListeners += l
    }

    private fun windowMs() = settings.value.sessionMinutes * 60_000L

    val currentVault: Vault? get() = (state.value as? State.Unlocked)?.vault

    fun biometricAllowed(): Boolean = SessionPolicy.biometricAllowed(
        passwordAtElapsed = prefs.getLong("pwAt", 0),
        passwordBoot = prefs.getInt("pwBoot", -1),
        nowElapsed = BootInfo.elapsed(),
        nowBoot = BootInfo.bootCount(appContext),
        windowMs = windowMs(),
    )

    /** Registra que a senha/PIN/padrão foi digitada agora (abre a janela de 1 hora). */
    fun markPasswordEntered() {
        prefs.edit()
            .putLong("pwAt", BootInfo.elapsed())
            .putInt("pwBoot", BootInfo.bootCount(appContext))
            .commit()
    }

    fun clearPasswordWindow() {
        prefs.edit().clear().commit()
    }

    /**
     * Abre a sessão principal. O [vault] já deve ter sido adquirido no [VaultRegistry];
     * a sessão passa a ser dona dessa referência.
     */
    fun open(vault: Vault, viaPassword: Boolean) {
        if (viaPassword) markPasswordEntered()
        val deadline = SessionPolicy.deadline(prefs.getLong("pwAt", BootInfo.elapsed()), windowMs())
        val previous = _state.value
        _state.value = State.Unlocked(vault, deadline, ++tokenCounter)
        if (previous is State.Unlocked) VaultRegistry.release(previous.vault)
        startTimer()
    }

    /** Recalcula o prazo quando o usuário muda a configuração "exigir senha a cada". */
    fun refreshDeadline() {
        val s = _state.value as? State.Unlocked ?: return
        val deadline = SessionPolicy.deadline(prefs.getLong("pwAt", BootInfo.elapsed()), windowMs())
        _state.value = s.copy(deadlineElapsed = deadline)
        startTimer()
    }

    fun lock(reason: LockReason = LockReason.MANUAL) {
        timerJob?.cancel(); backgroundJob?.cancel()
        val s = _state.value
        _lockReason.value = reason
        if (s is State.Unlocked) {
            _state.value = State.Locked
            VaultRegistry.release(s.vault)
            lockListeners.forEach { runCatching { it() } }
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                val s = _state.value as? State.Unlocked ?: break
                val remaining = s.deadlineElapsed - BootInfo.elapsed()
                if (remaining <= 0) {
                    lock(LockReason.SESSION_EXPIRED); break
                }
                delay(remaining.coerceAtMost(10_000L))
            }
        }
    }

    /** Antes de abrir um seletor do sistema (ex.: escolher documentos), para não trancar no meio. */
    fun beginExternal(maxMs: Long = 10 * 60_000L) {
        externalUntil = BootInfo.elapsed() + maxMs
    }

    fun endExternal() {
        externalUntil = 0
    }

    private fun externalActive() = externalUntil > BootInfo.elapsed()

    fun onAppBackground() {
        if (_state.value !is State.Unlocked) return
        if (externalActive()) return
        backgroundAt = BootInfo.elapsed()
        val ms = settings.value.autoLockSeconds * 1000L
        if (ms <= 0) {
            lock(LockReason.BACKGROUND)
        } else {
            backgroundJob?.cancel()
            backgroundJob = scope.launch {
                delay(ms)
                if (backgroundAt > 0) lock(LockReason.BACKGROUND)
            }
        }
    }

    fun onAppForeground() {
        backgroundJob?.cancel()
        val ms = settings.value.autoLockSeconds * 1000L
        if (_state.value is State.Unlocked && SessionPolicy.shouldLockAfterBackground(backgroundAt, BootInfo.elapsed(), ms)) {
            lock(LockReason.BACKGROUND)
        }
        backgroundAt = 0
        if (externalUntil != 0L && !externalActive()) {
            externalUntil = 0
        }
        val s = _state.value as? State.Unlocked ?: return
        if (BootInfo.elapsed() >= s.deadlineElapsed) lock(LockReason.SESSION_EXPIRED)
    }
}
