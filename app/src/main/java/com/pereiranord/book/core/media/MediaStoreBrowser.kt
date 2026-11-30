package com.pereiranord.book.core.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaEntry(
    val uri: Uri,
    val id: Long,
    val name: String,
    val mime: String,
    val size: Long,
    val dateTaken: Long?,
    val bucket: String,
    val isVideo: Boolean,
    val durationMs: Long,
)

enum class MediaAccess { FULL, PARTIAL, NONE }

/** Lê as fotos e vídeos da galeria do aparelho (somente leitura, para escolher o que importar). */
object MediaStoreBrowser {

    fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        Build.VERSION.SDK_INT >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
        Build.VERSION.SDK_INT == 29 -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    fun access(context: Context): MediaAccess {
        fun g(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 33 && (g(Manifest.permission.READ_MEDIA_IMAGES) || g(Manifest.permission.READ_MEDIA_VIDEO)) -> MediaAccess.FULL
            Build.VERSION.SDK_INT >= 34 && g(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.PARTIAL
            Build.VERSION.SDK_INT < 33 && g(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaAccess.FULL
            else -> MediaAccess.NONE
        }
    }

    suspend fun query(context: Context): List<MediaEntry> = withContext(Dispatchers.IO) {
        (queryKind(context, false) + queryKind(context, true)).sortedByDescending { it.dateTaken ?: 0 }
    }

    private fun queryKind(context: Context, video: Boolean): List<MediaEntry> {
        val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            if (video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN,
            if (video) MediaStore.Video.VideoColumns.BUCKET_DISPLAY_NAME else MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME,
        )
        if (video) cols += MediaStore.Video.VideoColumns.DURATION
        val out = ArrayList<MediaEntry>()
        runCatching {
            context.contentResolver.query(base, cols.toTypedArray(), null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val added = c.getLong(4) * 1000
                    val taken = c.getLong(5).takeIf { it > 0 } ?: added
                    out += MediaEntry(
                        uri = ContentUris.withAppendedId(base, id),
                        id = id,
                        name = c.getString(1) ?: "arquivo",
                        mime = c.getString(2) ?: if (video) "video/*" else "image/*",
                        size = c.getLong(3),
                        dateTaken = taken,
                        bucket = c.getString(6) ?: "Outros",
                        isVideo = video,
                        durationMs = if (video) c.getLong(7) else 0,
                    )
                }
            }
        }.onFailure { android.util.Log.w("Book", "Falha ao ler galeria", it) }
        return out
    }
}
