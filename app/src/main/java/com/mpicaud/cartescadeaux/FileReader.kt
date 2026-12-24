package com.mpicaud.cartescadeaux

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.zxing.RGBLuminanceSource
import java.io.File

/** Cherche les codes dans une image ou les premières pages d'un PDF. */
object FileReader {
    private const val MAX_PAGES = 10

    fun read(c: Context, uri: Uri): List<Scanned> {
        val pdf = c.contentResolver.openInputStream(uri)!!.use { s ->
            val head = ByteArray(5)
            s.read(head) == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
        }
        return if (pdf) readPdf(c, uri) else readImage(c, uri)
    }

    private fun readImage(c: Context, uri: Uri): List<Scanned> {
        val src = ImageDecoder.createSource(c.contentResolver, uri)
        // Grande taille d'abord (petits codes), puis réduite (photo bruitée ou floue).
        for (max in intArrayOf(2400, 1000)) {
            val b = ImageDecoder.decodeBitmap(src) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val big = maxOf(info.size.width, info.size.height)
                if (big > max) d.setTargetSize(
                    maxOf(1, info.size.width * max / big), maxOf(1, info.size.height * max / big)
                )
            }
            decode(b).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    private fun readPdf(c: Context, uri: Uri): List<Scanned> {
        // Copie locale : PdfRenderer exige un fichier à accès direct, que certaines applis ne fournissent pas.
        val tmp = File.createTempFile("import", ".pdf", c.cacheDir)
        try {
            c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val fd = android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            PdfRenderer(fd).use { r ->
                val out = LinkedHashSet<Scanned>()
                for (n in 0 until minOf(r.pageCount, MAX_PAGES)) r.openPage(n).use { p ->
                    val k = 2400f / maxOf(p.width, p.height)
                    val b = Bitmap.createBitmap(
                        maxOf(1, (p.width * k).toInt()), maxOf(1, (p.height * k).toInt()), Bitmap.Config.ARGB_8888
                    )
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    out += decode(b)
                }
                return out.toList()
            }
        } finally {
            tmp.delete()
        }
    }

    private fun decode(b: Bitmap): List<Scanned> {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        // Pixels transparents (PNG) : à traiter comme du blanc, pas du noir.
        for (i in px.indices) if (px[i] ushr 24 < 128) px[i] = Color.WHITE
        Codes.decodeAll(RGBLuminanceSource(w, h, px)).takeIf { it.isNotEmpty() }?.let { return it }
        val turned = IntArray(px.size)
        for (y in 0 until h) for (x in 0 until w) turned[x * h + h - 1 - y] = px[y * w + x]
        return Codes.decodeAll(RGBLuminanceSource(h, w, turned))
    }
}
