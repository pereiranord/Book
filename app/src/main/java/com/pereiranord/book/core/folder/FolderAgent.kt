package com.pereiranord.book.core.folder

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.os.UserManager
import androidx.core.content.IntentCompat
import com.pereiranord.book.MainActivity
import com.pereiranord.book.share.ShareActivity
import java.util.Base64

/** Administrador do perfil de trabalho (a "pasta segura"). Só age dentro da pasta. */
class BookAdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        FolderAgent.configure(context, FolderAgent.secretFrom(intent))
    }

    companion object {
        fun component(context: Context) = ComponentName(context, BookAdminReceiver::class.java)
    }
}

/**
 * Lado de DENTRO da pasta segura (roda no Book instalado no perfil de trabalho).
 * Guarda a lista de apps que o Book colocou na pasta e os congela/libera.
 */
object FolderAgent {
    private const val PREFS = "folder_agent"

    /** Segredo e anti-replay: armazenamento protegido pela senha do aparelho (só após desbloquear). */
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Lista de apps da pasta e prazo de liberação: armazenamento disponível logo no boot,
     * para congelar tudo antes mesmo do primeiro desbloqueio. Não guarda nada secreto.
     */
    internal fun bootPrefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS_BOOT, Context.MODE_PRIVATE)
    private const val PREFS_BOOT = "folder_agent_boot"
    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun admin(c: Context) = BookAdminReceiver.component(c)

    fun isFolderSide(c: Context): Boolean = runCatching { dpm(c).isProfileOwnerApp(c.packageName) }.getOrDefault(false)

    fun secretFrom(intent: Intent?): String? {
        intent ?: return null
        val bundle = IntentCompat.getParcelableExtra(intent, DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, PersistableBundle::class.java)
        return bundle?.getString(FolderProtocol.ADMIN_SECRET)
    }

    fun secret(c: Context): ByteArray? = prefs(c).getString("secret", null)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    /** Configura a pasta logo depois de criada. */
    fun configure(c: Context, secretB64: String?) {
        if (!isFolderSide(c)) return
        val dpm = dpm(c); val admin = admin(c)
        secretB64?.let { prefs(c).edit().putString("secret", it).commit() }
        runCatching { dpm.setProfileName(admin, "Pasta segura") }
        applyConfig(c)
        runCatching { dpm.setProfileEnabled(admin) }
    }

    /**
     * Libera o canal de comandos e ajusta os componentes. Idempotente: roda de novo a cada
     * boot e atualização do Book, para a pasta nunca ficar com uma configuração antiga.
     */
    fun applyConfig(c: Context) {
        if (!isFolderSide(c)) return
        val dpm = dpm(c); val admin = admin(c)
        runCatching {
            dpm.clearCrossProfileIntentFilters(admin)
            // Atenção ao nome confuso: MANAGED_CAN_ACCESS_PARENT = intents enviados pelo perfil
            // principal podem ser atendidos por uma tela da pasta (é o que o Book de fora precisa).
            dpm.addCrossProfileIntentFilter(admin, IntentFilter(FolderProtocol.ACTION).apply { addCategory(Intent.CATEGORY_DEFAULT) }, DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT)
            // Sentido contrário: depois da senha da pasta, ela traz o Book de fora de volta.
            dpm.addCrossProfileIntentFilter(admin, IntentFilter(FolderProtocol.ACTION_RETURN).apply { addCategory(Intent.CATEGORY_DEFAULT) }, DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED)
        }
        val pm = c.packageManager
        fun set(cls: Class<*>, enabled: Boolean) = runCatching {
            pm.setComponentEnabledSetting(ComponentName(c, cls),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
        set(FolderCommandActivity::class.java, true)
        // Dentro da pasta o Book não aparece como app: só recebe comandos.
        set(MainActivity::class.java, false)
        set(ShareActivity::class.java, false)
        set(com.pereiranord.book.disguise.CalculatorActivity::class.java, false)
        set(FolderReturnActivity::class.java, false)
        com.pereiranord.book.core.disguise.Disguise.disableAll(c)
        allowInstalls(c, false)
    }

    /**
     * O Android cria a pasta com "instalar apps de fontes desconhecidas" bloqueado.
     * O Book libera só enquanto instala um app e bloqueia de novo no fim.
     */
    fun allowInstalls(c: Context, allow: Boolean) {
        if (!isFolderSide(c)) return
        runCatching {
            if (allow) dpm(c).clearUserRestriction(admin(c), UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
            else dpm(c).addUserRestriction(admin(c), UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
        }
    }

    fun managed(c: Context): Set<String> = bootPrefs(c).getStringSet("managed", emptySet()) ?: emptySet()

    fun addManaged(c: Context, pkg: String) {
        bootPrefs(c).edit().putStringSet("managed", managed(c) + pkg).commit()
    }

    fun removeManaged(c: Context, pkg: String) {
        bootPrefs(c).edit().putStringSet("managed", managed(c) - pkg).commit()
    }

    /** Evita repetir um comando capturado (anti-replay). */
    fun seenNonce(c: Context, nonce: String): Boolean {
        val list = prefs(c).getString("nonces", "")!!.split(',').filter { it.isNotEmpty() }
        if (nonce in list) return true
        prefs(c).edit().putString("nonces", (list + nonce).takeLast(200).joinToString(",")).apply()
        return false
    }

    fun setHidden(c: Context, pkg: String, hidden: Boolean): Boolean =
        runCatching { dpm(c).setApplicationHidden(admin(c), pkg, hidden) }.getOrDefault(false)

    /**
     * Some com todos os apps do ambiente. Todo app com ícone dentro da pasta (inclusive os que o
     * Android coloca nela) faz parte do ambiente: entra na lista e fica escondido. App escondido
     * é tratado pelo Android como não instalado: não aparece no launcher nem abre por atalho.
     */
    fun freezeAll(c: Context) {
        if (!isFolderSide(c)) return
        val launchable = launchablePackages(c)
        val current = managed(c)
        if (!current.containsAll(launchable)) bootPrefs(c).edit().putStringSet("managed", current + launchable).commit()
        // Só mexe em quem ainda está visível: esconder um app é uma operação pesada do Android.
        managed(c).forEach { pkg ->
            val hidden = runCatching { dpm(c).isApplicationHidden(admin(c), pkg) }.getOrDefault(false)
            if (!hidden) setHidden(c, pkg, true)
        }
        if (bootPrefs(c).getLong("until", 0) != 0L) bootPrefs(c).edit().putLong("until", 0).apply()
    }

    private fun launchablePackages(c: Context): Set<String> = runCatching {
        val flags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), flags)
            .map { it.activityInfo.packageName }.filter { it != c.packageName }.toSet()
    }.getOrDefault(emptySet())

    /**
     * Tranca o ambiente: esconde todos os apps (o Android encerra os processos deles) e, se a
     * pasta tem senha própria, tira da memória a chave que descriptografa os dados dela. Depois
     * disso nada da pasta roda nem abre sem a senha da pasta.
     */
    fun lockEnvironment(c: Context) {
        if (!isFolderSide(c)) return
        freezeAll(c)
        if (hasSeparateLock(c)) {
            // Tranca a pasta na hora (leve): para abrir de novo, o Android pede a senha dela.
            runCatching { dpm(c).lockNow(0) }
            // Tirar a chave da memória reinicia a pasta, o que deixa o celular lento por alguns
            // segundos. Por isso é feito com a tela apagada (ou em no máximo 10 minutos).
            scheduleEvict(c, firstAt = System.currentTimeMillis())
        }
    }

    /** Agenda (ou reagenda) a retirada da chave da pasta da memória. */
    fun scheduleEvict(c: Context, firstAt: Long) {
        bootPrefs(c).edit().putLong("evictFirstAt", firstAt).apply()
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 8, Intent(c, FolderEvictReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 45_000L, pi) }
    }

    /** Chamado pelo alarme: tira a chave se o ambiente continua trancado e a tela está apagada (ou já passou o prazo). */
    fun evictIfIdle(c: Context) {
        if (!isFolderSide(c) || isOpen(c) || !hasSeparateLock(c)) return
        val firstAt = bootPrefs(c).getLong("evictFirstAt", 0)
        val interactive = c.getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: false
        if (interactive && System.currentTimeMillis() - firstAt < 10 * 60_000L) {
            scheduleEvict(c, firstAt)
            return
        }
        evictKeys(c)
    }

    /** A pasta tem senha própria (diferente da tela de bloqueio do celular). */
    fun hasSeparateLock(c: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && runCatching {
        !dpm(c).isUsingUnifiedPassword(admin(c)) && c.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
    }.getOrDefault(false)

    private fun evictKeys(c: Context) {
        runCatching { dpm(c).lockNow(DevicePolicyManager.FLAG_EVICT_CREDENTIAL_ENCRYPTION_KEY) }
    }

    /** Estado para o Book de fora: apps do ambiente e se há senha própria. */
    fun state(c: Context): android.os.Bundle = android.os.Bundle().apply {
        putStringArrayList(FolderProtocol.EXTRA_MANAGED, ArrayList(managed(c)))
        putBoolean(FolderProtocol.EXTRA_SEPARATE_LOCK, hasSeparateLock(c))
        putBoolean(FolderProtocol.EXTRA_OPEN, isOpen(c))
    }

    /** O ambiente está aberto agora (destravado pelo Book e dentro do prazo da sessão). */
    fun isOpen(c: Context): Boolean = bootPrefs(c).getLong("until", 0) > System.currentTimeMillis()

    /** Libera os apps da pasta até [until] (horário); depois congela sozinho. */
    fun unfreezeAll(c: Context, until: Long) {
        managed(c).forEach { setHidden(c, it, false) }
        scheduleFreeze(c, until)
    }

    fun scheduleFreeze(c: Context, until: Long) {
        bootPrefs(c).edit().putLong("until", until).apply()
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 7, Intent(c, FolderFreezeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, pi) }
    }

    /**
     * Ativa na pasta um app do sistema que já vem no Android (Relógio, Agenda…).
     * installExistingPackage só funciona em perfis "afiliados" (celulares de empresa);
     * enableSystemApp funciona em qualquer pasta. Apps baixados vão pelo comando INSTALL.
     */
    fun cloneExisting(c: Context, pkg: String): Boolean {
        val dpm = dpm(c); val admin = admin(c)
        var ok = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            runCatching { dpm.installExistingPackage(admin, pkg) }.getOrDefault(false)
        if (!ok) {
            runCatching { dpm.enableSystemApp(admin, pkg) }
            setHidden(c, pkg, false) // pode ter ficado escondido de uma remoção anterior
            ok = isInstalled(c, pkg)
        }
        // Com o ambiente trancado, o app novo já nasce escondido.
        if (ok) { addManaged(c, pkg); setHidden(c, pkg, !isOpen(c)) }
        return ok
    }

    fun isSystemApp(c: Context, pkg: String): Boolean = runCatching {
        val flags = c.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).flags
        (flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
    }.getOrDefault(false)

    /** Tira da pasta um app do sistema sem mexer no celular principal: apaga os dados e esconde. */
    fun removeSystemApp(c: Context, pkg: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dpm(c).clearApplicationUserData(admin(c), pkg, c.mainExecutor) { _, _ -> } }
        }
        setHidden(c, pkg, true)
    }

    private fun isInstalled(c: Context, pkg: String): Boolean =
        runCatching { c.packageManager.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

    fun removeFolder(c: Context) {
        runCatching { dpm(c).wipeData(0) }
    }
}

/** Tira a chave da pasta da memória quando o celular não está em uso (ver [FolderAgent.evictIfIdle]). */
class FolderEvictReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FolderAgent.evictIfIdle(context)
    }
}

/** Congela os apps da pasta quando o prazo de liberação acaba. */
class FolderFreezeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val until = FolderAgent.bootPrefs(context).getLong("until", 0)
        if (until <= System.currentTimeMillis() + 5_000) FolderAgent.lockEnvironment(context)
    }
}

/** Depois de reiniciar o celular, a pasta começa congelada. */
class FolderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> FolderAgent.freezeAll(context)
            // Na pasta com senha própria, este aviso chega quando a senha é digitada: se o Book
            // acabou de abrir o ambiente, não pode esconder tudo de novo.
            Intent.ACTION_BOOT_COMPLETED -> { if (!FolderAgent.isOpen(context)) FolderAgent.freezeAll(context); FolderAgent.applyConfig(context) }
            Intent.ACTION_MY_PACKAGE_REPLACED -> FolderAgent.applyConfig(context)
        }
    }
}
