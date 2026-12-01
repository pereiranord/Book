package com.pereiranord.book

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.files.MatchKind
import com.pereiranord.book.core.files.VaultScanner
import com.pereiranord.book.core.media.ThumbnailMaker
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Analisador de parecidos de ponta a ponta no Android: miniatura real (BitmapFactory) → assinatura → grupos. */
@RunWith(AndroidJUnit4::class)
class SimilarOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    /** "Foto": céu em degradê, sol, morros e manchas coloridas (semente muda a cena). */
    private fun scene(seed: Long, w: Int = 1600, h: Int = 1200): Bitmap {
        val r = java.util.Random(seed)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w * r.nextFloat(), h.toFloat(), Color.rgb(r.nextInt(256), r.nextInt(256), 255), Color.rgb(255, r.nextInt(256), r.nextInt(120)), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        repeat(14) {
            val cx = w * r.nextFloat(); val cy = h * r.nextFloat(); val rad = 60f + 380f * r.nextFloat()
            p.shader = RadialGradient(cx, cy, rad, Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)), Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rad, p)
        }
        p.shader = null
        repeat(5) { k ->
            p.color = Color.rgb(r.nextInt(120), 80 + r.nextInt(120), r.nextInt(100))
            c.drawRect(k * w / 5f, h * (0.55f + 0.3f * r.nextFloat()), (k + 1) * w / 5f, h.toFloat(), p)
        }
        return bmp
    }

    private fun page(seed: Long): Bitmap {
        val r = java.util.Random(seed)
        val bmp = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(250, 250, 250))
        val p = Paint().apply { color = Color.rgb(40, 40, 40) }
        var y = 160f
        while (y < 1600f) { c.drawRect(120f, y, 1120f - r.nextInt(400) * (if (r.nextFloat() < .2f) 1 else 0) - r.nextInt(40), y + 18f, p); y += 38f + (if (r.nextFloat() < .1f) 60f else 0f) }
        return bmp
    }

    private fun jpeg(b: Bitmap, q: Int) = ByteArrayOutputStream().use { b.compress(Bitmap.CompressFormat.JPEG, q, it); it.toByteArray() }

    private fun letterbox(b: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(b.width, b.width * 16 / 9, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.BLACK)
        c.drawBitmap(b, 0f, (out.height - b.height) / 2f, null)
        return out
    }

    @Test fun findsCopiesAndKeepsDifferentPhotosApart() = runBlocking {
        val dir = File(ctx.cacheDir, "sim-" + Rand.hex(4)).apply { mkdirs() }
        val v = Vault("sim", dir, Rand.bytes(32)).also { it.load() }
        VaultRegistry.retain(v) // segura o cofre aberto até o fim do teste
        val original = scene(1)
        val files = linkedMapOf(
            "IMG_original.jpg" to jpeg(original, 95),
            "IMG-WA0001.jpg" to jpeg(Bitmap.createScaledBitmap(original, 1280, 960, true), 60),
            "print_tela.jpg" to jpeg(letterbox(original), 85),
            "outra_foto.jpg" to jpeg(scene(2), 95),
            "mais_uma.jpg" to jpeg(scene(3), 95),
            "pagina1.jpg" to jpeg(page(1), 90),
            "pagina2.jpg" to jpeg(page(2), 90),
        )
        val ids = HashMap<String, String>()
        for ((name, data) in files) {
            val id = Rand.hex(16)
            v.openBlobWriter(id).use { it.write(data) }; v.commitBlob(id)
            val meta = ThumbnailMaker.forImageStreams(open = { data.inputStream() })
            v.writeThumb(id, meta.thumb ?: error("sem miniatura para $name"))
            v.update { it.copy(items = it.items + VaultItem(id, name, "image/jpeg", ItemKind.PHOTO, data.size.toLong(), 1L, hasThumb = true, width = meta.width, height = meta.height)) }
            ids[name] = id
        }
        // Assinaturas reais (BitmapFactory + getPixels) das miniaturas guardadas.
        val sig = files.keys.associateWith { VaultScanner.signatureOf(v.readThumb(ids.getValue(it))!!) }
        android.util.Log.i("SimilarTest", sig.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        assertEquals(VaultScanner.NO_DETAIL, sig["pagina1.jpg"])
        assertEquals(VaultScanner.NO_DETAIL, sig["pagina2.jpg"])
        val dWa = VaultScanner.distance(sig["IMG_original.jpg"], sig["IMG-WA0001.jpg"])!!
        val dPrint = VaultScanner.distance(sig["IMG_original.jpg"], sig["print_tela.jpg"])!!
        val dOther = VaultScanner.distance(sig["IMG_original.jpg"], sig["outra_foto.jpg"])!!
        android.util.Log.i("SimilarTest", "WhatsApp=$dWa print=$dPrint outra=$dOther")
        assertTrue("cópia WhatsApp: $dWa", dWa <= VaultScanner.PHOTO_MAX_DIST)
        assertTrue("print com barras: $dPrint", dPrint <= VaultScanner.PHOTO_MAX_DIST)
        assertTrue("foto diferente: $dOther", dOther > VaultScanner.PHOTO_MAX_DIST)

        // Análise completa, como no app.
        VaultScanner.scan(CoroutineScope(Dispatchers.IO), v)
        var state: VaultScanner.State = VaultScanner.state.value
        val until = System.currentTimeMillis() + 60_000
        while (state !is VaultScanner.State.Ready && state !is VaultScanner.State.Failed && System.currentTimeMillis() < until) {
            Thread.sleep(200); state = VaultScanner.state.value
        }
        assertTrue("estado: $state", state is VaultScanner.State.Ready)
        val ready = state as VaultScanner.State.Ready
        assertEquals(7, ready.scanned)
        val similar = ready.groups.filter { it.kind == MatchKind.SIMILAR }
        assertEquals(1, similar.size)
        assertEquals(setOf("IMG_original.jpg", "IMG-WA0001.jpg", "print_tela.jpg"), similar.single().items.map { it.name }.toSet())
        // A impressão visual fica guardada no índice para a próxima análise.
        Thread.sleep(500)
        assertNotEquals(null, v.index.value.items.first { it.name == "IMG-WA0001.jpg" }.sig)
        VaultRegistry.release(v)
        dir.deleteRecursively()
        Unit
    }
}
