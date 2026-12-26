package com.pereiranord.book.core.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SortOrder(val label: String) {
    DATE_DESC("Mais recentes"), DATE_ASC("Mais antigos"), NAME("Nome (A-Z)"), SIZE_DESC("Maiores primeiro")
}

data class SettingsState(
    val sessionMinutes: Int = 60,
    val autoLockSeconds: Int = 0,
    val selfDestructEnabled: Boolean = false,
    val selfDestructThreshold: Int = 10,
    val trashDays: Int = 30,
    val gridColumns: Int = 3,
    val listView: Boolean = false,
    val sort: SortOrder = SortOrder.DATE_DESC,
    /** Voltar de onde parou se o cofre (que trancou sozinho) for aberto em até N minutos. 0 = desligado. */
    val resumeMinutes: Int = 5,
)

/** Preferências do app (não contêm dados do cofre). */
class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SettingsState> = _state.asStateFlow()
    val value: SettingsState get() = _state.value

    private fun read() = SettingsState(
        sessionMinutes = prefs.getInt("sessionMinutes", 60),
        autoLockSeconds = prefs.getInt("autoLockSeconds", 0),
        selfDestructEnabled = prefs.getBoolean("selfDestruct", false),
        selfDestructThreshold = prefs.getInt("selfDestructThreshold", 10),
        trashDays = prefs.getInt("trashDays", 30),
        gridColumns = prefs.getInt("gridColumns", 3),
        listView = prefs.getBoolean("listView", false),
        sort = runCatching { SortOrder.valueOf(prefs.getString("sort", null) ?: "") }.getOrDefault(SortOrder.DATE_DESC),
        resumeMinutes = prefs.getInt("resumeMinutes", 5),
    )

    fun update(block: (SettingsState) -> SettingsState) {
        val n = block(_state.value)
        prefs.edit()
            .putInt("sessionMinutes", n.sessionMinutes)
            .putInt("autoLockSeconds", n.autoLockSeconds)
            .putBoolean("selfDestruct", n.selfDestructEnabled)
            .putInt("selfDestructThreshold", n.selfDestructThreshold)
            .putInt("trashDays", n.trashDays)
            .putInt("gridColumns", n.gridColumns)
            .putBoolean("listView", n.listView)
            .putString("sort", n.sort.name)
            .putInt("resumeMinutes", n.resumeMinutes)
            .apply()
        _state.value = n
    }

    /** O usuário confirmou que anotou o código de recuperação. */
    var recoveryConfirmed: Boolean
        get() = prefs.getBoolean("recoveryConfirmed", false)
        set(v) {
            prefs.edit().putBoolean("recoveryConfirmed", v).apply()
            _recovery.value = v
        }
    private val _recovery = MutableStateFlow(prefs.getBoolean("recoveryConfirmed", false))
    val recoveryConfirmedFlow: StateFlow<Boolean> = _recovery.asStateFlow()

    /** Foto do intruso: a partir de quantos erros seguidos. */
    var intruderAfter: Int
        get() = prefs.getInt("intruderAfter", 2)
        set(v) { prefs.edit().putInt("intruderAfter", v).apply() }

    /** Fotos de intruso se apagam sozinhas depois de N dias (0 = nunca). */
    var intruderKeepDays: Int
        get() = prefs.getInt("intruderKeepDays", 15)
        set(v) { prefs.edit().putInt("intruderKeepDays", v).apply() }

    /** Última versão cujas novidades foram mostradas (-1 = nunca registrado). */
    var whatsNewSeen: Int
        get() = prefs.getInt("whatsNewSeen", -1)
        set(v) { prefs.edit().putInt("whatsNewSeen", v).apply() }

    fun reset() {
        prefs.edit().clear().commit()
        _state.value = read()
    }

    companion object {
        val SESSION_OPTIONS = listOf(15, 30, 60)
        val AUTOLOCK_OPTIONS = listOf(0, 30, 60, 300)
        val SELF_DESTRUCT_OPTIONS = listOf(5, 10, 15, 20, 30)
        val TRASH_OPTIONS = listOf(7, 15, 30, 0)
        val RESUME_OPTIONS = listOf(0, 1, 5, 15)
        fun resumeLabel(m: Int) = when (m) { 0 -> "Desligado"; 1 -> "Até 1 minuto depois de trancar"; else -> "Até $m minutos depois de trancar" }
        val INTRUDER_OPTIONS = listOf(1, 2, 3, 5)
        val INTRUDER_KEEP_OPTIONS = listOf(1, 5, 7, 15, 30, 0)
        fun keepLabel(d: Int) = if (d == 0) "Nunca apagar sozinhas" else if (d == 1) "1 dia" else "$d dias"

        fun autoLockLabel(s: Int) = when (s) {
            0 -> "Imediato"; 30 -> "30 segundos"; 60 -> "1 minuto"; 300 -> "5 minutos"; else -> "$s s"
        }

        fun sessionLabel(m: Int) = if (m >= 60) "${m / 60} hora" else "$m minutos"
        fun trashLabel(d: Int) = if (d == 0) "Nunca esvaziar sozinha" else "$d dias"
    }
}
