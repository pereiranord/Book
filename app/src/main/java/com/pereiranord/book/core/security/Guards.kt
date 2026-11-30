package com.pereiranord.book.core.security

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.io.File

object BootInfo {
    /** Contador de boots do sistema (muda a cada reinício). -1 se indisponível. */
    fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun elapsed(): Long = SystemClock.elapsedRealtime()
}

/** Contador persistente de tentativas erradas e bloqueio por tempo. */
class AttemptGuard(private val context: Context) {
    private val prefs = context.getSharedPreferences("guard", Context.MODE_PRIVATE)

    val failures: Int get() = prefs.getInt("failures", 0)

    fun remainingLockoutMs(): Long = AttemptPolicy.remainingLockout(
        untilElapsed = prefs.getLong("untilElapsed", 0),
        untilWall = prefs.getLong("untilWall", 0),
        lockBoot = prefs.getInt("lockBoot", -1),
        nowElapsed = BootInfo.elapsed(),
        nowWall = System.currentTimeMillis(),
        nowBoot = BootInfo.bootCount(context),
    )

    /** Registra uma falha e devolve o total. */
    fun recordFailure(): Int {
        val f = failures + 1
        val lock = AttemptPolicy.lockoutMillisAfter(f)
        prefs.edit()
            .putInt("failures", f)
            .putLong("untilElapsed", if (lock > 0) BootInfo.elapsed() + lock else 0)
            .putLong("untilWall", if (lock > 0) System.currentTimeMillis() + lock else 0)
            .putInt("lockBoot", BootInfo.bootCount(context))
            .commit()
        return f
    }

    fun reset() {
        prefs.edit().clear().commit()
    }
}

/** Verificação simples de root. Não é infalível: serve para avisar o usuário do risco. */
object RootDetector {
    fun isProbablyRooted(context: Context): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
            "/data/local/xbin/su", "/data/local/bin/su", "/system/sd/xbin/su", "/data/adb/magisk", "/system/bin/.ext/su",
        )
        if (paths.any { runCatching { File(it).exists() }.getOrDefault(false) }) return true
        val pkgs = listOf("com.topjohnwu.magisk", "eu.chainfire.supersu", "com.noshufou.android.su", "com.koushikdutta.superuser")
        val pm = context.packageManager
        return pkgs.any { p -> runCatching { pm.getPackageInfo(p, 0); true }.getOrDefault(false) }
    }
}
