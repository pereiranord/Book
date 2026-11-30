package com.pereiranord.book.core.docs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.vault.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream

/**
 * Abre um PDF do cofre para o PdfRenderer do Android.
 * - Android 11+: o PDF descriptografado fica num arquivo ANÔNIMO EM MEMÓRIA (memfd), nunca no disco.
 * - Android 8–10: arquivo temporário na área privada, apagado do sistema de arquivos logo após
 *   ser aberto (só o próprio Book mantém acesso, e ele some ao fechar).
 */
class PdfDoc private constructor(private val pfd: ParcelFileDescriptor) : Closeable {
    private val renderer = PdfRenderer(pfd)
    private val mutex = Mutex()
    val pageCount: Int get() = renderer.pageCount
    @Volatile private var closed = false

    /** Renderiza a página com a largura [widthPx] (fundo branco). */
    suspend fun render(page: Int, widthPx: Int): Bitmap? = mutex.withLock {
        if (closed) return@withLock null
        withContext(Dispatchers.IO) {
            renderer.openPage(page).use { p ->
                val w = widthPx.coerceIn(100, 4096)
                val h = (w.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(100, 8192)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    /** Proporção altura/largura da página (para reservar espaço antes de renderizar). */
    suspend fun aspect(page: Int): Float = mutex.withLock {
        if (closed) return@withLock 1.4142f
        renderer.openPage(page).use { p -> p.height.toFloat() / p.width.coerceAtLeast(1) }
    }

    override fun close() {
        closed = true
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    companion object {
        private const val MAX_BYTES = 300L * 1024 * 1024

        suspend fun open(context: Context, vault: Vault, itemId: String): PdfDoc = withContext(Dispatchers.IO) {
            PdfDoc(decryptedDescriptor(context, vault, itemId))
        }

        private fun decryptedDescriptor(context: Context, vault: Vault, itemId: String): ParcelFileDescriptor {
            if (vault.blobFile(itemId).length() > MAX_BYTES + 64 * 1024) throw DocTooLargeException("PDF grande demais para abrir no app")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val fd = Os.memfd_create("book-doc", 0)
                try {
                    vault.openBlobStream(itemId).use { input ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            var off = 0
                            while (off < n) off += Os.write(fd, buf, off, n - off)
                        }
                        buf.fill(0)
                    }
                    Os.lseek(fd, 0, OsConstants.SEEK_SET)
                    return ParcelFileDescriptor.dup(fd)
                } finally {
                    Os.close(fd)
                }
            }
            val dir = File(context.cacheDir, "doc").apply { mkdirs() }
            val tmp = File(dir, Rand.hex(8))
            try {
                FileOutputStream(tmp).use { out -> vault.openBlobStream(itemId).use { it.copyTo(out, 256 * 1024) } }
                return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                tmp.delete() // o descritor continua válido; o arquivo some do sistema de arquivos
            }
        }

        /** Limpa sobras de versões antigas do Android (se o app foi encerrado no meio). */
        fun cleanup(context: Context) {
            File(context.cacheDir, "doc").deleteRecursively()
        }
    }
}
