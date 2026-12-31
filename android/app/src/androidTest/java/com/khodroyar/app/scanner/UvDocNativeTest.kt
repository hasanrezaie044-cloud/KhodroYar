package com.khodroyar.app.scanner

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.khodroyar.app.scanner.core.Dewarp
import com.khodroyar.app.scanner.dewarp.UvDocEngine
import com.khodroyar.app.scanner.dewarp.UvDocNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 7.1.0: libkydewarp on a real device/emulator — the library loads on this ABI, a full-size model file (all weights
 * zero, only the last bias set, so the expected grid is known) is read and the whole network runs through JNI, and
 * broken files are refused with a reason instead of crashing. (The real weights' numbers are checked against the
 * reference implementation when the model file is built: tools/uvdoc.)
 */
@RunWith(AndroidJUnit4::class)
class UvDocNativeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private data class L(val name: String, val out: Int, val inp: Int, val k: Int)

    private fun layers(): List<L> {
        val s = ArrayList<L>()
        s += L("head0", 32, 3, 5); s += L("head1", 32, 32, 5)
        val widths = intArrayOf(32, 64, 128); val blocks = intArrayOf(3, 4, 6)
        var inp = 32
        for (l in 0 until 3) {
            for (b in 0 until blocks[l]) {
                val p = "l${l + 1}b$b"
                if (b == 0 && (l > 0 || inp != widths[l])) s += L(p + "ds", widths[l], inp, 5)
                s += L(p + "c1", widths[l], if (b == 0) inp else widths[l], 5)
                s += L(p + "c2", widths[l], widths[l], 5)
            }
            inp = widths[l]
        }
        intArrayOf(1, 1, 1, 3, 3, 3).forEachIndexed { i, depth -> for (j in 0 until depth) s += L("br${i + 1}_$j", 128, 128, 3) }
        s += L("concat", 128, 768, 1); s += L("out0", 32, 128, 5); s += L("out1", 2, 32, 5)
        return s
    }

    private fun le(n: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
    private fun lef(f: Float): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(f).array()

    private fun writeModel(file: File, truncateLast: Boolean = false) {
        val all = layers()
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.write("KYUVDOC1".toByteArray()); out.write(le(all.size)); out.write(lef(0.1f))
            for (layer in all) {
                out.writeByte(layer.name.length); out.write(layer.name.toByteArray())
                for (v in intArrayOf(layer.out, layer.inp, layer.k, layer.k)) out.write(le(v))
                val weights = layer.out * layer.inp * layer.k * layer.k * 2
                out.write(ByteArray(if (truncateLast && layer.name == "out1") weights / 2 else weights))
                if (truncateLast && layer.name == "out1") return
                for (o in 0 until layer.out) out.write(lef(if (layer.name == "out1") (if (o == 0) 0.5f else -0.25f) else 0f))
            }
        }
    }

    @Test fun engineLoadsAndRunsTheFullNetwork() {
        assertTrue("libkydewarp must load on 64-bit ABIs (arm64 phones, x86_64 emulator)", UvDocNative.available())
        val file = File(context.cacheDir, "uvdoc-test.kyuv")
        try {
            writeModel(file)
            UvDocEngine.open(file).use { engine ->
                val t0 = System.currentTimeMillis()
                val grid = engine.predict(FloatArray(3 * Dewarp.IN_W * Dewarp.IN_H) { 0.5f })
                Log.i("UvDocNativeTest", "UVDoc network ${System.currentTimeMillis() - t0} ms on ${UvDocEngine.THREADS} threads")
                assertNotNull(grid)
                assertEquals(Dewarp.GRID_SIZE, grid!!.size)
                val plane = Dewarp.GRID_W * Dewarp.GRID_H
                for (i in 0 until plane) {
                    assertEquals(0.5f, grid[i], 1e-6f)
                    assertEquals(-0.25f, grid[plane + i], 1e-6f)
                }
                // A wrong input size is refused, not read out of bounds.
                assertEquals(null, engine.predict(FloatArray(10)))
            }
        } finally {
            file.delete()
        }
    }

    @Test fun brokenModelFilesAreRefusedWithAReason() {
        assertTrue(UvDocNative.available())
        val file = File(context.cacheDir, "uvdoc-broken.kyuv")
        try {
            for ((label, write) in listOf<Pair<String, (File) -> Unit>>(
                "garbage" to { f -> f.writeText("not a model") },
                "truncated" to { f -> writeModel(f, truncateLast = true) },
                "missing" to { f -> f.delete() },
            )) {
                write(file)
                try {
                    UvDocEngine.open(file).close()
                    fail("$label file must be refused")
                } catch (e: UvDocEngine.LoadFailed) {
                    assertTrue("$label: ${e.message}", e.message!!.contains("خوانده نشد"))
                }
            }
        } finally {
            file.delete()
        }
    }
}
