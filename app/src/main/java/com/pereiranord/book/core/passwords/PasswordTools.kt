package com.pereiranord.book.core.passwords

import java.security.SecureRandom
import kotlin.math.log2

data class GeneratorOptions(
    val length: Int = 20,
    val upper: Boolean = true,
    val lower: Boolean = true,
    val digits: Boolean = true,
    val symbols: Boolean = true,
    val avoidAmbiguous: Boolean = true,
)

enum class Strength(val label: String) { WEAK("Fraca"), MEDIUM("Média"), STRONG("Forte"), VERY_STRONG("Muito forte") }

/** Gerador de senhas com SecureRandom: garante pelo menos um caractere de cada tipo escolhido. */
object PasswordTools {
    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val DIGITS = "0123456789"
    private const val SYMBOLS = "!@#\$%&*-_=+?.,;:/()[]{}"
    private const val AMBIGUOUS = "Il1O0o|`'\""
    private val random = SecureRandom()

    fun pools(o: GeneratorOptions): List<String> = buildList {
        if (o.upper) add(UPPER); if (o.lower) add(LOWER); if (o.digits) add(DIGITS); if (o.symbols) add(SYMBOLS)
    }.map { p -> if (o.avoidAmbiguous) p.filterNot { it in AMBIGUOUS } else p }.filter { it.isNotEmpty() }

    fun generate(o: GeneratorOptions): String {
        val pools = pools(o).ifEmpty { listOf(LOWER) }
        val len = o.length.coerceIn(maxOf(4, pools.size), 128)
        val all = pools.joinToString("")
        val chars = CharArray(len)
        pools.forEachIndexed { i, p -> chars[i] = p[random.nextInt(p.length)] }
        for (i in pools.size until len) chars[i] = all[random.nextInt(all.length)]
        // Embaralha (Fisher–Yates) para não deixar os obrigatórios no começo.
        for (i in len - 1 downTo 1) { val j = random.nextInt(i + 1); val t = chars[i]; chars[i] = chars[j]; chars[j] = t }
        return String(chars)
    }

    /** Estimativa de força por entropia (bits), com penalidade para repetições e sequências. */
    fun entropyBits(pw: String): Double {
        if (pw.isEmpty()) return 0.0
        var pool = 0
        if (pw.any { it.isLowerCase() }) pool += 26
        if (pw.any { it.isUpperCase() }) pool += 26
        if (pw.any { it.isDigit() }) pool += 10
        if (pw.any { !it.isLetterOrDigit() }) pool += 32
        val unique = pw.toSet().size
        val effectiveLen = minOf(pw.length.toDouble(), unique * 1.5)
        var bits = effectiveLen * log2(pool.coerceAtLeast(2).toDouble())
        val seqs = listOf("0123456789", "abcdefghijklmnopqrstuvwxyz", "qwertyuiop", "asdfghjkl", "zxcvbnm")
        if (seqs.any { s -> (0..s.length - 4).any { pw.lowercase().contains(s.substring(it, it + 4)) } }) bits -= 12
        return bits.coerceAtLeast(0.0)
    }

    fun strength(pw: String): Strength {
        val b = entropyBits(pw)
        return when {
            b < 40 -> Strength.WEAK
            b < 60 -> Strength.MEDIUM
            b < 85 -> Strength.STRONG
            else -> Strength.VERY_STRONG
        }
    }
}
