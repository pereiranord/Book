package com.pereiranord.book.core.disguise

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.pereiranord.book.R
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.crypto.b64
import com.pereiranord.book.core.crypto.unb64
import java.security.MessageDigest

/** Aparências possíveis do ícone. Exatamente uma fica ativa (o app nunca fica sem como abrir). */
enum class DisguiseOption(val alias: String, val label: String, val description: String, val icon: Int, val fg: Int, val bg: Long) {
    DEFAULT("launcher.Default", "Book", "Ícone e nome normais", R.mipmap.ic_launcher, R.drawable.ic_launcher_foreground, 0xFF0B0F17),
    CALCULATOR("launcher.Calculator", "Calculadora", "Abre uma calculadora que funciona. Digite o seu código e toque em = para entrar no Book.", R.mipmap.ic_disguise_calc, R.drawable.ic_disguise_calc_fg, 0xFF263238),
    NOTES("launcher.Notes", "Notas rápidas", "Ícone de bloco de notas; abre direto a tela de bloqueio do Book.", R.mipmap.ic_disguise_notes, R.drawable.ic_disguise_notes_fg, 0xFFF9A825),
    WEATHER("launcher.Weather", "Clima", "Ícone de previsão do tempo; abre direto a tela de bloqueio do Book.", R.mipmap.ic_disguise_weather, R.drawable.ic_disguise_weather_fg, 0xFF1E88E5),
    TOOLS("launcher.Tools", "Ferramentas", "Ícone de chave inglesa; abre direto a tela de bloqueio do Book.", R.mipmap.ic_disguise_tools, R.drawable.ic_disguise_tools_fg, 0xFF546E7A),
}

/**
 * Disfarce do app: troca o ícone e o nome que aparecem no launcher (via activity-alias).
 * A calculadora é a forma mais discreta: ela funciona normalmente e só abre o Book com o
 * código secreto. O código é guardado como hash com sal (nunca em texto puro); ele só leva
 * à tela de bloqueio, que continua exigindo a senha do cofre.
 */
object Disguise {
    private const val NAMESPACE = "com.pereiranord.book"
    private fun prefs(c: Context) = c.getSharedPreferences("disguise", Context.MODE_PRIVATE)

    fun current(c: Context): DisguiseOption =
        runCatching { DisguiseOption.valueOf(prefs(c).getString("option", null) ?: "") }.getOrDefault(DisguiseOption.DEFAULT)

    private fun component(c: Context, o: DisguiseOption) = ComponentName(c.packageName, "$NAMESPACE.${o.alias}")

    /** Ativa a aparência escolhida e depois desliga as outras (o launcher atualiza em alguns segundos). */
    fun apply(c: Context, option: DisguiseOption) {
        require(option != DisguiseOption.CALCULATOR || hasCode(c)) { "Defina o código da calculadora primeiro" }
        val pm = c.packageManager
        pm.setComponentEnabledSetting(component(c, option), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        DisguiseOption.entries.filter { it != option }.forEach {
            pm.setComponentEnabledSetting(component(c, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
        prefs(c).edit().putString("option", option.name).apply()
    }

    /** Dentro do cofre de apps o Book não deve ter ícone nenhum. */
    fun disableAll(c: Context) {
        val pm = c.packageManager
        DisguiseOption.entries.forEach {
            runCatching { pm.setComponentEnabledSetting(component(c, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
        }
    }

    fun hasCode(c: Context) = prefs(c).getString("codeHash", null) != null

    fun codeProblem(code: String): String? = when {
        code.length !in 4..12 -> "Use de 4 a 12 dígitos"
        !code.all { it.isDigit() } -> "Use só números"
        else -> null
    }

    fun setCode(c: Context, code: String) {
        val salt = Rand.bytes(16)
        prefs(c).edit().putString("codeSalt", salt.b64()).putString("codeHash", hash(salt, code).b64()).apply()
    }

    fun checkCode(c: Context, input: String): Boolean {
        val salt = prefs(c).getString("codeSalt", null)?.unb64() ?: return false
        val stored = prefs(c).getString("codeHash", null)?.unb64() ?: return false
        return MessageDigest.isEqual(stored, hash(salt, input))
    }

    private fun hash(salt: ByteArray, code: String): ByteArray {
        // Muitas rodadas de SHA-256: deixa o teste de códigos por força bruta bem mais lento.
        var h = MessageDigest.getInstance("SHA-256").run { update(salt); digest(code.toByteArray()) }
        repeat(20_000) { h = MessageDigest.getInstance("SHA-256").run { update(salt); digest(h) } }
        return h
    }
}
