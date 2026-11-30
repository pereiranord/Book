package com.pereiranord.book.core.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tira uma cópia descriptografada do cofre para a galeria/Downloads.
 * Depois de exportado, o arquivo fica visível para outros apps (o usuário é avisado antes).
 */
object Exporter {
    private val GPS_TAGS = listOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE, ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DIFFERENTIAL,
        ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
    )

    private fun exifWritable(mime: String) = mime.lowercase() in setOf("image/jpeg", "image/jpg", "image/png", "image/webp")

    /** Precisa de permissão de armazenamento no Android 8 e 9. */
    fun needsLegacyPermission() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    suspend fun export(context: Context, vault: Vault, item: VaultItem, stripLocation: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) exportQ(context, vault, item, stripLocation)
            else exportLegacy(context, vault, item, stripLocation)
        }.getOrDefault(false)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun exportQ(context: Context, vault: Vault, item: VaultItem, strip: Boolean): Boolean {
        val resolver = context.contentResolver
        val (collection, dir) = when (item.kind) {
            ItemKind.PHOTO -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_PICTURES}/Book"
            ItemKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_MOVIES}/Book"
            ItemKind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_MUSIC}/Book"
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_DOWNLOADS}/Book"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri = resolver.insert(collection, values) ?: return false
        try {
            resolver.openOutputStream(uri)?.use { out -> vault.openBlobStream(item.id).use { it.copyTo(out, 128 * 1024) } }
                ?: error("Sem saída")
            if (strip && exifWritable(item.mime)) {
                resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val exif = ExifInterface(pfd.fileDescriptor)
                    GPS_TAGS.forEach { exif.setAttribute(it, null) }
                    exif.saveAttributes()
                }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return true
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun exportLegacy(context: Context, vault: Vault, item: VaultItem, strip: Boolean): Boolean {
        val base = when (item.kind) {
            ItemKind.PHOTO -> Environment.DIRECTORY_PICTURES
            ItemKind.VIDEO -> Environment.DIRECTORY_MOVIES
            ItemKind.AUDIO -> Environment.DIRECTORY_MUSIC
            else -> Environment.DIRECTORY_DOWNLOADS
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(base), "Book").apply { mkdirs() }
        var target = File(dir, item.name)
        var n = 1
        while (target.exists()) {
            val stem = item.name.substringBeforeLast('.')
            val ext = item.name.substringAfterLast('.', "")
            target = File(dir, if (ext.isEmpty()) "$stem ($n)" else "$stem ($n).$ext"); n++
        }
        target.outputStream().use { out -> vault.openBlobStream(item.id).use { it.copyTo(out, 128 * 1024) } }
        if (strip && exifWritable(item.mime)) {
            runCatching {
                val exif = ExifInterface(target.absolutePath)
                GPS_TAGS.forEach { exif.setAttribute(it, null) }
                exif.saveAttributes()
            }
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(item.mime), null)
        return true
    }
}
