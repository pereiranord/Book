package com.pereiranord.book.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.memory.MemoryCache
import coil.request.Options
import com.pereiranord.book.core.vault.VaultRegistry
import okio.Buffer
import okio.buffer
import okio.source
import java.io.IOException

/** Pedido de imagem do cofre: descriptografado somente em memória. */
data class VaultImage(val vaultId: String, val itemId: String, val thumb: Boolean, val mime: String = "image/jpeg")

/** Miniatura de uma foto/vídeo da galeria do aparelho (tela de importação). */
data class DeviceThumb(val uri: Uri, val id: Long, val isVideo: Boolean)

class VaultImageFetcher(private val data: VaultImage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val vault = VaultRegistry.get(data.vaultId) ?: throw IOException("Cofre trancado")
        return if (data.thumb) {
            val bytes = vault.readThumb(data.itemId) ?: throw IOException("Sem miniatura")
            SourceResult(ImageSource(Buffer().write(bytes), options.context), "image/jpeg", DataSource.MEMORY)
        } else {
            val stream = vault.openBlobStream(data.itemId)
            SourceResult(ImageSource(stream.source().buffer(), options.context), data.mime, DataSource.DISK)
        }
    }

    class Factory : Fetcher.Factory<VaultImage> {
        override fun create(data: VaultImage, options: Options, imageLoader: ImageLoader) = VaultImageFetcher(data, options)
    }
}

class VaultImageKeyer : Keyer<VaultImage> {
    override fun key(data: VaultImage, options: Options) = "vault:${data.vaultId}:${data.itemId}:${data.thumb}"
}

class DeviceThumbFetcher(private val data: DeviceThumb, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val ctx = options.context
        val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { ctx.contentResolver.loadThumbnail(data.uri, Size(320, 320), null) }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                if (data.isVideo) MediaStore.Video.Thumbnails.getThumbnail(ctx.contentResolver, data.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                else MediaStore.Images.Thumbnails.getThumbnail(ctx.contentResolver, data.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
            }.getOrNull()
        }
        bmp ?: throw IOException("Sem miniatura")
        return DrawableResult(BitmapDrawable(ctx.resources, bmp), isSampled = true, dataSource = DataSource.DISK)
    }

    class Factory : Fetcher.Factory<DeviceThumb> {
        override fun create(data: DeviceThumb, options: Options, imageLoader: ImageLoader) = DeviceThumbFetcher(data, options)
    }
}

class DeviceThumbKeyer : Keyer<DeviceThumb> {
    override fun key(data: DeviceThumb, options: Options) = "device:${data.uri}"
}

object BookImageLoader {
    /** Sem cache em disco: nada descriptografado é gravado fora do cofre. */
    fun create(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(VaultImageFetcher.Factory())
            add(VaultImageKeyer())
            add(DeviceThumbFetcher.Factory())
            add(DeviceThumbKeyer())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .diskCache(null)
        .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.20).build() }
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()
}
