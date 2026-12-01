package com.pereiranord.book.core.folder

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * Canal de controle DENTRO da pasta (cofre de apps).
 *
 * Por que existe: com o Book em segundo plano (você está usando um app do cofre ou saiu para
 * a tela inicial), o Android não deixa abrir telas — e o canal antigo de comandos era uma tela.
 * Por isso os apps só sumiam no cadeado (com o Book na frente). Este canal é um provedor:
 * o Book de fora chama "trancar" a qualquer momento, inclusive em segundo plano.
 *
 * Segurança: não é exportado. O Book de fora só alcança com a permissão de URI que a própria
 * pasta entrega ao destravar, e cada chamada confere que quem chama é o mesmo app (Book).
 */
class FolderControlProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        // Mesmo app (mesmo "app id"), em qualquer perfil: uid = perfil × 100000 + app id.
        if (Binder.getCallingUid() % 100_000 != Process.myUid() % 100_000) {
            throw SecurityException("Somente o Book pode controlar a pasta")
        }
        if (!FolderAgent.isFolderSide(c)) return null
        val id = Binder.clearCallingIdentity()
        try {
            return when (method) {
                METHOD_LOCK -> { FolderAgent.lockEnvironment(c); Bundle().apply { putBoolean("ok", true) } }
                METHOD_STATE -> FolderAgent.state(c)
                // O Book voltou e está vigiando: o ambiente pode ficar aberto até o fim da sessão.
                METHOD_CONFIRM -> {
                    val until = arg?.toLongOrNull() ?: 0L
                    if (FolderAgent.isOpen(c) && until > System.currentTimeMillis()) FolderAgent.scheduleFreeze(c, until)
                    Bundle().apply { putBoolean("ok", true) }
                }
                else -> null
            }
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val METHOD_LOCK = "lock"
        const val METHOD_STATE = "state"
        const val METHOD_CONFIRM = "confirm"

        /** Endereço do canal com o número do perfil (para o Book de fora alcançar esta pasta). */
        fun uri(c: Context): Uri = Uri.parse("content://${Process.myUid() / 100_000}@${c.packageName}.folderctl/ctl")
    }
}
