package com.opentune.desktop.mx

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathFillMode
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Draws the Mixtape cassette icon (PNG, ICO, ICNS) into -Dmixtape.icons=<folder>. Not a check: a generator. */
class IconGenTest {
    private val cassette = "M27.6,34.2 h52.8 a6.6,6.6 0 0 1 6.6,6.6 v26.4 a6.6,6.6 0 0 1 -6.6,6.6 h-52.8 a6.6,6.6 0 0 1 -6.6,-6.6 v-26.4 a6.6,6.6 0 0 1 6.6,-6.6 z M36.95,38.05 h34.1 a2.75,2.75 0 0 1 2.75,2.75 v0 a2.75,2.75 0 0 1 -2.75,2.75 h-34.1 a2.75,2.75 0 0 1 -2.75,-2.75 v-0 a2.75,2.75 0 0 1 2.75,-2.75 z M39.7,48.5 h28.6 a8.8,8.8 0 0 1 8.8,8.8 v0 a8.8,8.8 0 0 1 -8.8,8.8 h-28.6 a8.8,8.8 0 0 1 -8.8,-8.8 v0 a8.8,8.8 0 0 1 8.8,-8.8 z M35.85,57.3 a7.15,7.15 0 1 0 14.3,0 a7.15,7.15 0 1 0 -14.3,0 z M57.85,57.3 a7.15,7.15 0 1 0 14.3,0 a7.15,7.15 0 1 0 -14.3,0 z M40.36,57.3 a2.64,2.64 0 1 0 5.28,0 a2.64,2.64 0 1 0 -5.28,0 z M62.36,57.3 a2.64,2.64 0 1 0 5.28,0 a2.64,2.64 0 1 0 -5.28,0 z"

    private fun png(size: Int): ByteArray {
        val surface = Surface.makeRasterN32Premul(size, size)
        val c = surface.canvas
        val s = size.toFloat()
        val bg = Paint().apply {
            shader = Shader.makeLinearGradient(0f, 0f, s, s, org.jetbrains.skia.Gradient(org.jetbrains.skia.Gradient.Colors(arrayOf(org.jetbrains.skia.Color4f(0x3B / 255f, 0x2B / 255f, 0xD9 / 255f, 1f), org.jetbrains.skia.Color4f(0xE2 / 255f, 0x45 / 255f, 0x7B / 255f, 1f)), null, org.jetbrains.skia.FilterTileMode.CLAMP)))
            isAntiAlias = true
        }
        c.drawRRect(RRect.makeXYWH(0f, 0f, s, s, s * 0.22f), bg)
        val k = 0.64f * s / 66f
        c.save()
        c.translate(s / 2 - 54f * k, s / 2 - 57.3f * k)
        c.scale(k, k)
        val path = Path.makeFromSVGString(cassette)!!.also { it.fillMode = PathFillMode.EVEN_ODD }
        c.drawPath(path, Paint().apply { color = Color.WHITE; isAntiAlias = true })
        c.restore()
        return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    @Test fun generate() {
        val dir = System.getProperty("mixtape.icons")?.let(::File)
        assumeTrue(dir != null)
        dir!!.mkdirs()
        val sizes = listOf(16, 32, 48, 64, 128, 256, 512, 1024)
        val pngs = sizes.associateWith(::png)
        File(dir, "AppIcon.png").writeBytes(pngs.getValue(512))
        File(dir, "mixtape.png").writeBytes(pngs.getValue(256))
        // ICO with PNG images, which Windows reads from Vista on.
        val icoSizes = listOf(16, 32, 48, 64, 128, 256)
        val ico = ByteBuffer.allocate(6 + 16 * icoSizes.size + icoSizes.sumOf { pngs.getValue(it).size }).order(ByteOrder.LITTLE_ENDIAN)
        ico.putShort(0).putShort(1).putShort(icoSizes.size.toShort())
        var offset = 6 + 16 * icoSizes.size
        for (sz in icoSizes) {
            val data = pngs.getValue(sz)
            ico.put((if (sz >= 256) 0 else sz).toByte()).put((if (sz >= 256) 0 else sz).toByte()).put(0).put(0)
            ico.putShort(1).putShort(32).putInt(data.size).putInt(offset)
            offset += data.size
        }
        for (sz in icoSizes) ico.put(pngs.getValue(sz))
        File(dir, "AppIcon.ico").writeBytes(ico.array())
        // ICNS with PNG images.
        val types = mapOf(128 to "ic07", 256 to "ic08", 512 to "ic09", 1024 to "ic10")
        val body = ByteArrayOutputStream()
        for ((sz, type) in types) {
            val data = pngs.getValue(sz)
            body.write(type.toByteArray()); body.write(ByteBuffer.allocate(4).putInt(data.size + 8).array()); body.write(data)
        }
        val icns = ByteArrayOutputStream()
        icns.write("icns".toByteArray()); icns.write(ByteBuffer.allocate(4).putInt(body.size() + 8).array()); icns.write(body.toByteArray())
        File(dir, "AppIcon.icns").writeBytes(icns.toByteArray())
    }
}
