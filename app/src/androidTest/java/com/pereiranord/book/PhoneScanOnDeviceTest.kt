package com.pereiranord.book

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.files.FileScanner
import com.pereiranord.book.core.files.FoundFile
import com.pereiranord.book.core.files.MatchKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Analisador do armazenamento do celular: idênticos, parecidos (com a cópia principal) e mesmo nome. */
@RunWith(AndroidJUnit4::class)
class PhoneScanOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun scene(seed: Long): Bitmap {
        val r = java.util.Random(seed)
        val bmp = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(16) {
            val cx = 1600 * r.nextFloat(); val cy = 1200 * r.nextFloat(); val rad = 60f + 380f * r.nextFloat()
            p.shader = RadialGradient(cx, cy, rad, Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)), Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rad, p)
        }
        return bmp
    }

    private fun write(dir: File, name: String, data: ByteArray, modified: Long): FoundFile {
        val f = File(dir, name).apply { writeBytes(data); setLastModified(modified) }
        return FoundFile(f.path, f.name, f.length(), f.lastModified(), FileScanner.categoryOf(f.name), f.extension.lowercase())
    }

    private fun jpeg(b: Bitmap, q: Int) = java.io.ByteArrayOutputStream().use { b.compress(Bitmap.CompressFormat.JPEG, q, it); it.toByteArray() }

    @Test fun findsAllThreeKinds() = runBlocking {
        val dir = File(ctx.cacheDir, "phone-" + Rand.hex(4)).apply { mkdirs() }
        val original = scene(1)
        val photo = jpeg(original, 95)
        val t = System.currentTimeMillis() - 86_400_000L
        val files = listOf(
            write(dir, "foto.jpg", photo, t),
            write(dir, "foto_copia.jpg", photo, t + 60_000),
            write(dir, "IMG-WA0001.jpg", jpeg(Bitmap.createScaledBitmap(original, 1280, 960, true), 60), t + 120_000),
            write(dir, "outra.jpg", jpeg(scene(2), 95), t),
            write(dir, "contrato.pdf", Rand.bytes(50_000), t),
            write(dir, "contrato (1).pdf", Rand.bytes(52_000), t),
            write(dir, "notas.txt", Rand.bytes(3_000), t),
        )
        val found = FileScanner.findAll(files) {}
        val byKind = found.groups.groupBy { it.kind }
        android.util.Log.i("PhoneScanTest", found.groups.joinToString("\n") { "${it.kind}: ${it.files.map { f -> f.name }}" })
        assertEquals(setOf("foto.jpg", "foto_copia.jpg"), byKind.getValue(MatchKind.EXACT).single().files.map { it.name }.toSet())
        // A cópia do WhatsApp é agrupada com a cópia principal dos idênticos (a mais antiga).
        assertEquals(setOf("foto.jpg", "IMG-WA0001.jpg"), byKind.getValue(MatchKind.SIMILAR).single().files.map { it.name }.toSet())
        assertEquals(setOf("contrato.pdf", "contrato (1).pdf"), byKind.getValue(MatchKind.NAME).single().files.map { it.name }.toSet())
        assertEquals(3, found.groups.size)
        assertEquals(photo.size.toLong() * 2, found.readFully)
        dir.deleteRecursively()
        Unit
    }
}
