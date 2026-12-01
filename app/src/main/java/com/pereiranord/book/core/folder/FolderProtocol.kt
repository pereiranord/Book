package com.pereiranord.book.core.folder

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Comandos do Book (perfil principal) para o Book da pasta segura (perfil de trabalho).
 * Todo comando que libera, abre, instala ou apaga é assinado com HMAC-SHA256 usando um
 * segredo criado na hora de montar a pasta e guardado DENTRO do cofre. Outro app que tente
 * mandar um comando falso é recusado. Congelar não precisa de assinatura (só protege).
 */
object FolderProtocol {
    const val ACTION = "com.pereiranord.book.action.FOLDER_COMMAND"
    const val EXTRA_CMD = "cmd"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_UNTIL = "until"
    const val EXTRA_TS = "ts"
    const val EXTRA_NONCE = "nonce"
    const val EXTRA_SIG = "sig"
    const val EXTRA_SPLIT = "split"
    const val EXTRA_LABEL = "label"
    const val ADMIN_SECRET = "book.folder.secret"
    /** Resultado de UNFREEZE: link do canal de controle (com permissão) e estado da pasta. */
    const val EXTRA_SEPARATE_LOCK = "separateLock"
    const val EXTRA_MANAGED = "managed"
    const val EXTRA_OPEN = "open"
    /** Da pasta para o Book de fora: "a senha da pasta foi digitada, volte para a frente". */
    const val ACTION_RETURN = "com.pereiranord.book.action.FOLDER_RETURN"
    const val MAX_SKEW_MS = 5 * 60_000L

    enum class Cmd(val needsSignature: Boolean) {
        CLONE(true), INSTALL(true), LAUNCH(true), UNFREEZE(true), UNINSTALL(true), DELETE_FOLDER(true), FREEZE(false),
        /** Abre a tela do Android para criar a senha própria da pasta (separada da do celular). */
        SET_LOCK(true),
    }

    fun payload(cmd: Cmd, pkg: String?, until: Long, ts: Long, nonce: String, parts: Int): String =
        listOf(cmd.name, pkg.orEmpty(), until.toString(), ts.toString(), nonce, parts.toString()).joinToString("|")

    fun sign(secret: ByteArray, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }

    /** Assinatura correta (comparação em tempo constante) e horário dentro de ±5 min. */
    fun verify(secret: ByteArray, payload: String, sig: String?, ts: Long, now: Long): Boolean {
        if (sig == null || abs(now - ts) > MAX_SKEW_MS) return false
        val expected = sign(secret, payload).toByteArray()
        return MessageDigest.isEqual(expected, sig.toByteArray())
    }
}
