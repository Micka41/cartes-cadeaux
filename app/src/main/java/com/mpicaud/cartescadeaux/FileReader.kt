package com.mpicaud.cartescadeaux

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.provider.OpenableColumns
import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import java.io.File

/** Contenu d'un fichier importé. pages est vide pour une image, ou si ce téléphone ne sait pas lire le texte. */
class ImportedFile(val name: String, val pdf: Boolean, val codes: List<PageCode>, val pages: List<String>) {
    class PageCode(val page: Int, val scan: Scanned)

    val hasText get() = pages.any { it.isNotBlank() }

    /** Carte proposée quand le fichier contient plusieurs codes. format est null si le numéro vient du texte. */
    class Proposal(val page: Int, val code: String, val format: BarcodeFormat?, val voucher: Voucher, val scan: PageCode?)

    /** Un QR code qui n'est qu'un lien web passe après un vrai code. */
    val useful = codes.filterNot { it.scan.text.startsWith("http", true) }.ifEmpty { codes }.distinctBy { it.scan.text }

    fun proposals(knownShops: List<String>): List<Proposal> {
        // Dans l'ordre du document : page, puis position du numéro dans le texte s'il y est écrit.
        val texts = pages.map { it.replace(Regex("[ -]"), "") }
        val sorted = useful.sortedWith(compareBy({ it.page }, {
            texts.getOrElse(it.page) { "" }.indexOf(it.scan.text).let { i -> if (i < 0) Int.MAX_VALUE else i }
        }))
        val items = if (sorted.isNotEmpty()) sorted.map { VoucherText.Item(it.page, it.scan.text) }
        else VoucherText.codesInText(pages)
        if (items.size < 2) return emptyList()
        val found = VoucherText.several(items, pages, name, knownShops)
        return items.mapIndexed { i, it ->
            Proposal(it.page, it.code, sorted.getOrNull(i)?.scan?.format, found[i], sorted.getOrNull(i))
        }
    }

    /** code : celui retenu par l'utilisateur, ou null si aucun code-barres n'a été lu. */
    fun voucher(code: PageCode?, knownShops: List<String>): Voucher {
        if (!hasText) return Voucher()
        val all = pages.joinToString("\n")
        val several = codes.map { it.page }.distinct().size > 1
        val page = pages.getOrNull(code?.page ?: 0) ?: all
        // Un bon par page : ne pas compléter avec le montant ou la clé du voisin.
        return VoucherText.analyse(page, if (several) page else all, name, code?.scan?.text, knownShops)
    }
}

/** Lit les codes et le texte d'une image ou des premières pages d'un PDF, sans quitter le téléphone. */
object FileReader {
    private const val MAX_PAGES = 10

    fun read(c: Context, uri: Uri): ImportedFile {
        val name = displayName(c, uri)
        val pdf = c.contentResolver.openInputStream(uri)!!.use { s ->
            val head = ByteArray(5)
            s.read(head) == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
        }
        if (!pdf) return ImportedFile(name, false, readImage(c, uri).map { ImportedFile.PageCode(0, it) }, emptyList())
        // Copie locale : PdfRenderer exige un fichier à accès direct, que certaines applis ne fournissent pas.
        val tmp = File.createTempFile("import", ".pdf", c.cacheDir)
        try {
            c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            return ImportedFile(name, true, pdfCodes(tmp), pdfText(tmp))
        } finally {
            tmp.delete()
        }
    }

    private fun displayName(c: Context, uri: Uri): String = try {
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: ""
    } catch (e: Exception) {
        ""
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

    private fun open(f: File) = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)

    private fun pdfCodes(f: File): List<ImportedFile.PageCode> = PdfRenderer(open(f)).use { r ->
        val pages = 0 until minOf(r.pageCount, MAX_PAGES)
        fun scan(read: (PdfRenderer.Page) -> List<Scanned>) = pages.flatMap { n ->
            r.openPage(n).use { p -> read(p).map { ImportedFile.PageCode(n, it) } }
        }.distinctBy { it.scan }

        val found = scan { p ->
            val k = 2400f / maxOf(p.width, p.height)
            decode(render(p, k, 0f, maxOf(1, (p.width * k).toInt()), maxOf(1, (p.height * k).toInt())))
        }
        // Un seul code : c'est le cas courant, inutile d'insister.
        // Aucun ou plusieurs : relecture par bandes en haute définition, pour n'en manquer aucun.
        if (found.size == 1) found else {
            (found + scan { p ->
                val w = 3300
                val k = w.toFloat() / p.width
                val out = LinkedHashSet<Scanned>()
                var top = 0
                while (top < p.height * k && top < 12000) {
                    out += decode(render(p, k, top.toFloat(), w, 1400))
                    top += 1000
                }
                out.toList()
            }).distinctBy { it.scan }
        }
    }

    private fun render(p: PdfRenderer.Page, scale: Float, top: Float, w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        val m = Matrix().apply { setScale(scale, scale); postTranslate(0f, -top) }
        p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        return b
    }

    /** Extraction intégrée à Android 15 ; sur 11 à 14, présente si les mises à jour système Google sont récentes. */
    private fun pdfText(f: File): List<String> = try {
        if (Build.VERSION.SDK_INT >= 35) PdfRenderer(open(f)).use { r ->
            (0 until minOf(r.pageCount, MAX_PAGES)).map { n ->
                r.openPage(n).use { p -> p.textContents.joinToString("\n") { it.text } }
            }
        } else if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13) PdfRendererPreV(open(f)).use { r ->
            (0 until minOf(r.pageCount, MAX_PAGES)).map { n ->
                r.openPage(n).use { p -> p.textContents.joinToString("\n") { it.text } }
            }
        } else emptyList()
    } catch (e: Exception) {
        emptyList() // le code-barres reste utilisable sans le texte
    }

    private fun decode(b: Bitmap): List<Scanned> {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        b.recycle()
        // Pixels transparents (PNG) : à traiter comme du blanc, pas du noir.
        for (i in px.indices) if (px[i] ushr 24 < 128) px[i] = Color.WHITE
        Codes.decodeAll(RGBLuminanceSource(w, h, px)).takeIf { it.isNotEmpty() }?.let { return it }
        val turned = IntArray(px.size)
        for (y in 0 until h) for (x in 0 until w) turned[x * h + h - 1 - y] = px[y * w + x]
        return Codes.decodeAll(RGBLuminanceSource(h, w, turned))
    }
}
