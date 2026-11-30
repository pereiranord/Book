package com.pereiranord.book.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.pereiranord.book.core.vault.ExifInfo
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

data class MediaMeta(
    val thumb: ByteArray?,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val takenAt: Long? = null,
    val exif: ExifInfo? = null,
)

/** Gera miniaturas e lê metadados a partir do arquivo original (antes de entrar no cofre). */
object ThumbnailMaker {
    private const val MAX = 480

    fun forImage(context: Context, uri: Uri): MediaMeta {
        val resolver = context.contentResolver
        return forImageStreams(open = { resolver.openInputStream(uri) }, openExif = { resolver.openInputStream(originalUri(context, uri)) })
    }

    /** Mesma lógica de [forImage], lendo de qualquer fonte (ex.: conteúdo já criptografado no cofre). */
    fun forImageStreams(open: () -> java.io.InputStream?, openExif: () -> java.io.InputStream? = open): MediaMeta {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { open()?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        val w = bounds.outWidth; val h = bounds.outHeight

        var exifInfo: ExifInfo? = null
        var takenAt: Long? = null
        var rotation = 0
        runCatching {
            openExif()?.use { s ->
                val exif = ExifInterface(s)
                rotation = exif.rotationDegrees
                val latLng = exif.latLong
                exifInfo = ExifInfo(
                    make = exif.getAttribute(ExifInterface.TAG_MAKE),
                    model = exif.getAttribute(ExifInterface.TAG_MODEL),
                    lat = latLng?.getOrNull(0),
                    lng = latLng?.getOrNull(1),
                    iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY),
                    exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME),
                    aperture = exif.getAttribute(ExifInterface.TAG_F_NUMBER),
                    focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH),
                ).takeIf { it != ExifInfo() }
                takenAt = parseExifDate(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME))
            }
        }

        val thumb = runCatching {
            var sample = 1
            while (w / (sample * 2) >= MAX && h / (sample * 2) >= MAX) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = open()?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
            encode(rotate(scale(bmp), rotation))
        }.getOrNull()

        val rotated = rotation == 90 || rotation == 270
        return MediaMeta(
            thumb = thumb,
            width = if (rotated) h else w,
            height = if (rotated) w else h,
            takenAt = takenAt,
            exif = exifInfo,
        )
    }

    fun forVideo(context: Context, uri: Uri): MediaMeta = forVideoRetriever { it.setDataSource(context, uri) }

    fun forVideoRetriever(setup: (MediaMetadataRetriever) -> Unit): MediaMeta {
        val r = MediaMetadataRetriever()
        return try {
            setup(r)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val at = (dur / 10).coerceAtMost(1_000L) * 1000
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MAX, MAX)
            } else {
                r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            val rotated = rot == 90 || rot == 270
            MediaMeta(
                thumb = frame?.let { encode(scale(it)) },
                width = if (rotated) h else w,
                height = if (rotated) w else h,
                durationMs = dur,
            )
        } catch (_: Exception) {
            MediaMeta(null)
        } finally {
            runCatching { r.release() }
        }
    }

    fun forAudio(context: Context, uri: Uri): MediaMeta = forAudioRetriever { it.setDataSource(context, uri) }

    fun forAudioRetriever(setup: (MediaMetadataRetriever) -> Unit): MediaMeta {
        val r = MediaMetadataRetriever()
        return try {
            setup(r)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val art = r.embeddedPicture?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { encode(scale(it)) } }
            MediaMeta(thumb = art, durationMs = dur)
        } catch (_: Exception) {
            MediaMeta(null)
        } finally {
            runCatching { r.release() }
        }
    }

    /** Miniatura da primeira página de um PDF. */
    fun forPdf(context: Context, uri: Uri): MediaMeta = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            android.graphics.pdf.PdfRenderer(pfd).use { r ->
                if (r.pageCount == 0) return@use MediaMeta(null)
                r.openPage(0).use { p ->
                    val w = MAX
                    val h = (w.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(50, MAX * 2)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    p.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    MediaMeta(encode(bmp))
                }
            }
        } ?: MediaMeta(null)
    } catch (_: Exception) {
        MediaMeta(null)
    }

    /** Com ACCESS_MEDIA_LOCATION, lê o arquivo original (com GPS) em vez da versão sem localização. */
    fun originalUri(context: Context, uri: Uri): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || uri.authority != MediaStore.AUTHORITY) return uri
        val granted = context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        return if (granted) runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri) else uri
    }

    private fun parseExifDate(s: String?): Long? = s?.let {
        runCatching { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)?.time }.getOrNull()
    }

    private fun scale(b: Bitmap): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= MAX) return b
        val f = MAX.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    private fun rotate(b: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return b
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun encode(b: Bitmap): ByteArray = ByteArrayOutputStream().use {
        b.compress(Bitmap.CompressFormat.JPEG, 82, it)
        it.toByteArray()
    }
}
