package com.pereiranord.book.core.security

/**
 * Regras puras (testáveis) de tentativas erradas.
 * - 1ª a 4ª erradas: sem espera
 * - depois: 30s, 1min, 5min, 15min, 30min, 1h (máximo)
 * - autodestruição opcional ao atingir o limite configurado
 */
object AttemptPolicy {
    const val FREE_ATTEMPTS = 4

    fun lockoutMillisAfter(failures: Int): Long = when {
        failures <= FREE_ATTEMPTS -> 0L
        failures == 5 -> 30_000L
        failures == 6 -> 60_000L
        failures == 7 -> 5 * 60_000L
        failures == 8 -> 15 * 60_000L
        failures == 9 -> 30 * 60_000L
        else -> 60 * 60_000L
    }

    fun shouldSelfDestruct(failures: Int, enabled: Boolean, threshold: Int): Boolean =
        enabled && threshold > 0 && failures >= threshold

    /** Quantas tentativas restam antes da autodestruição (null = desativada). */
    fun remainingBeforeDestruct(failures: Int, enabled: Boolean, threshold: Int): Int? =
        if (!enabled) null else (threshold - failures).coerceAtLeast(0)

    /**
     * Tempo restante de bloqueio. Usa o relógio desde o boot quando é o mesmo boot (não dá para
     * burlar mudando a hora), e o relógio de parede depois de reiniciar.
     */
    fun remainingLockout(
        untilElapsed: Long,
        untilWall: Long,
        lockBoot: Int,
        nowElapsed: Long,
        nowWall: Long,
        nowBoot: Int,
    ): Long {
        if (untilWall <= 0L && untilElapsed <= 0L) return 0L
        return if (lockBoot == nowBoot && lockBoot != -1) {
            (untilElapsed - nowElapsed).coerceAtLeast(0)
        } else {
            (untilWall - nowWall).coerceAtLeast(0)
        }
    }
}

/** Regras puras da sessão (senha a cada N minutos). */
object SessionPolicy {
    /** A biometria só vale se a última senha foi digitada neste boot e dentro da janela. */
    fun biometricAllowed(
        passwordAtElapsed: Long,
        passwordBoot: Int,
        nowElapsed: Long,
        nowBoot: Int,
        windowMs: Long,
    ): Boolean {
        if (passwordAtElapsed <= 0L) return false
        if (passwordBoot != nowBoot || nowBoot == -1) return false
        val age = nowElapsed - passwordAtElapsed
        return age in 0 until windowMs
    }

    /** Fim da sessão = horário da última senha + janela. */
    fun deadline(passwordAtElapsed: Long, windowMs: Long): Long = passwordAtElapsed + windowMs

    fun shouldLockAfterBackground(backgroundAtElapsed: Long, nowElapsed: Long, autoLockMs: Long): Boolean =
        backgroundAtElapsed > 0 && nowElapsed - backgroundAtElapsed >= autoLockMs
}
