package com.pereiranord.book.core.media

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore

/**
 * Apaga os originais depois de "mover" para o cofre.
 * - Android 11+: itens da galeria usam a confirmação oficial do sistema (uma só para todos).
 * - Android 8–10: apaga direto (permissão de armazenamento).
 * - Documentos (seletor de arquivos): DocumentsContract.deleteDocument quando o app de origem permite.
 * Aviso: em memória flash, um arquivo apagado ainda pode ser recuperável por perícia até ser sobrescrito.
 */
object OriginalDeleter {
    data class Plan(val systemRequest: IntentSender?, val deletedDirectly: Int, val failed: List<Uri>)

    fun isMediaStore(uri: Uri) = uri.authority == MediaStore.AUTHORITY

    /** O Book só oferece "mover" quando sabe apagar o original: galeria (MediaStore) ou seletor de arquivos (SAF). */
    fun canDelete(context: Context, uri: Uri): Boolean =
        isMediaStore(uri) || runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)

    /**
     * Apaga já, sem pedir confirmação, quando o Android permite: arquivos do seletor (SAF) e,
     * no Android 8–10, itens da galeria. No Android 11+ a galeria exige a confirmação do
     * sistema, então esses ficam para o fim. Devolve true se apagou.
     */
    fun deleteNow(context: Context, uri: Uri): Boolean = runCatching {
        if (isMediaStore(uri)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) false
            else context.contentResolver.delete(uri, null, null) > 0
        } else {
            DocumentsContract.isDocumentUri(context, uri) && DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }.getOrDefault(false) && !stillExists(context, uri)

    /** Confere se o original sumiu mesmo (alguns provedores dizem que apagaram e não apagam). */
    fun stillExists(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    fun prepare(context: Context, uris: List<Uri>): Plan {
        val resolver = context.contentResolver
        val media = uris.filter { isMediaStore(it) }
        val others = uris - media.toSet()
        var direct = 0
        val failed = mutableListOf<Uri>()

        var request: IntentSender? = null
        if (media.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                request = runCatching { MediaStore.createDeleteRequest(resolver, media).intentSender }.getOrNull()
                if (request == null) failed += media
            } else {
                media.forEach { u ->
                    val ok = runCatching { resolver.delete(u, null, null) > 0 }.getOrDefault(false)
                    if (ok) direct++ else failed += u
                }
            }
        }
        others.forEach { u ->
            val ok = runCatching { DocumentsContract.deleteDocument(resolver, u) }.getOrDefault(false)
            if (ok) direct++ else failed += u
        }
        return Plan(request, direct, failed)
    }
}
