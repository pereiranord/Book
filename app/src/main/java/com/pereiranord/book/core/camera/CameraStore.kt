package com.pereiranord.book.core.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.pereiranord.book.core.crypto.wipe
import com.pereiranord.book.core.media.ThumbnailMaker
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Salva o que a câmera interna captura direto no cofre.
 * - Foto: o JPEG fica só na memória e é criptografado (nunca toca o disco em claro).
 * - Vídeo: o Android só grava MP4 num arquivo; usamos um arquivo temporário na área
 *   privada do app, criptografamos ao terminar e apagamos o temporário na hora.
 */
object CameraStore {
    private const val THUMB = 480

    /** Arquivos temporários em uso (gravação/salvamento em andamento): não tratar como "sobra". */
    val activeFiles: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun tempVideoDir(context: Context) = File(context.noBackupFilesDir, "rec").apply { mkdirs() }

    /** Garante que a foto fique "em pé": usa a rotação do EXIF ou, se ausente, gira os pixels. */
    fun fixOrientation(jpeg: ByteArray, rotationDegrees: Int): ByteArray {
        if (rotationDegrees % 360 == 0) return jpeg
        val exifOrientation = runCatching {
            ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)
        if (exifOrientation != ExifInterface.ORIENTATION_UNDEFINED && exifOrientation != ExifInterface.ORIENTATION_NORMAL) return jpeg
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotationDegrees.toFloat()) }, true)
        return ByteArrayOutputStream().use { rotated.compress(Bitmap.CompressFormat.JPEG, 95, it); it.toByteArray() }
    }

    private fun thumbFromJpeg(jpeg: ByteArray): Triple<ByteArray?, Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= THUMB && bounds.outHeight / (sample * 2) >= THUMB) sample *= 2
        val small = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return Triple(null, bounds.outWidth, bounds.outHeight)
        val rotation = runCatching { ExifInterface(ByteArrayInputStream(jpeg)).rotationDegrees }.getOrDefault(0)
        val oriented = if (rotation != 0) Bitmap.createBitmap(small, 0, 0, small.width, small.height, Matrix().apply { postRotate(rotation.toFloat()) }, true) else small
        val scale = THUMB.toFloat() / maxOf(oriented.width, oriented.height)
        val t = if (scale < 1f) Bitmap.createScaledBitmap(oriented, (oriented.width * scale).toInt().coerceAtLeast(1), (oriented.height * scale).toInt().coerceAtLeast(1), true) else oriented
        val bytes = ByteArrayOutputStream().use { t.compress(Bitmap.CompressFormat.JPEG, 82, it); it.toByteArray() }
        val swap = rotation == 90 || rotation == 270
        return Triple(bytes, if (swap) bounds.outHeight else bounds.outWidth, if (swap) bounds.outWidth else bounds.outHeight)
    }

    suspend fun savePhoto(vault: Vault, rawJpeg: ByteArray, rotationDegrees: Int, albumId: String?): VaultItem {
        val jpeg = fixOrientation(rawJpeg, rotationDegrees)
        val now = System.currentTimeMillis()
        val (thumb, w, h) = thumbFromJpeg(jpeg)
        try {
            return VaultWriter.store(
                vault,
                build = { id, size ->
                    VaultItem(id, VaultWriter.timestampName("IMG_", "jpg", now), "image/jpeg", ItemKind.PHOTO, size, now, now, w, h, albumId = albumId)
                },
                thumb = thumb,
            ) { out -> out.write(jpeg); jpeg.size.toLong() }
        } finally {
            jpeg.wipe(); if (jpeg !== rawJpeg) rawJpeg.wipe()
        }
    }

    /** Criptografa o vídeo temporário para dentro do cofre e apaga o temporário. */
    suspend fun saveVideoFile(context: Context, vault: Vault, file: File, albumId: String?, startedAt: Long = file.lastModified()): VaultItem? {
        if (!file.exists() || file.length() == 0L) { shred(file); return null }
        return try {
            val meta = ThumbnailMaker.forVideo(context, Uri.fromFile(file))
            VaultWriter.store(
                vault,
                build = { id, size ->
                    VaultItem(id, VaultWriter.timestampName("VID_", "mp4", startedAt), "video/mp4", ItemKind.VIDEO, size, System.currentTimeMillis(), startedAt,
                        meta.width, meta.height, meta.durationMs, albumId = albumId)
                },
                thumb = meta.thumb,
            ) { out -> file.inputStream().use { it.copyTo(out, 256 * 1024) } }
        } finally {
            shred(file)
            activeFiles.remove(file.absolutePath)
        }
    }

    /** Sobrescreve com zeros antes de apagar (ajuda em alguns armazenamentos; em flash não é garantido). */
    fun shred(file: File) {
        runCatching {
            if (file.exists()) {
                RandomAccessFile(file, "rw").use { raf ->
                    val zeros = ByteArray(64 * 1024)
                    var left = raf.length()
                    raf.seek(0)
                    while (left > 0) { val n = minOf(left, zeros.size.toLong()).toInt(); raf.write(zeros, 0, n); left -= n }
                    raf.fd.sync()
                }
            }
        }
        file.delete()
    }

    /** Vídeos que ficaram para trás (app fechado no meio da gravação) entram no cofre na próxima abertura. */
    suspend fun recoverOrphans(context: Context, vault: Vault): Int {
        val files = tempVideoDir(context).listFiles()?.filter { it.isFile && it.absolutePath !in activeFiles } ?: return 0
        var n = 0
        for (f in files) {
            if (saveVideoFile(context, vault, f, null) != null) n++
        }
        return n
    }
}
