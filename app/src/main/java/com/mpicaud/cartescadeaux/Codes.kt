package com.mpicaud.cartescadeaux

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.google.zxing.multi.GenericMultipleBarcodeReader

data class Scanned(val text: String, val format: BarcodeFormat)

/** Lecture et dessin des codes. Aucune dépendance à Android : testable sur PC. */
object Codes {
    val LABELS: Map<BarcodeFormat, String> = linkedMapOf(
        BarcodeFormat.CODE_128 to "Code-barres (Code 128)",
        BarcodeFormat.EAN_13 to "Code-barres EAN-13",
        BarcodeFormat.QR_CODE to "QR code",
        BarcodeFormat.EAN_8 to "Code-barres EAN-8",
        BarcodeFormat.UPC_A to "Code-barres UPC-A",
        BarcodeFormat.CODE_39 to "Code-barres Code 39",
        BarcodeFormat.CODE_93 to "Code-barres Code 93",
        BarcodeFormat.ITF to "Code-barres ITF (2 parmi 5)",
        BarcodeFormat.CODABAR to "Code-barres Codabar",
        BarcodeFormat.DATA_MATRIX to "Data Matrix",
        BarcodeFormat.AZTEC to "Aztec",
        BarcodeFormat.PDF_417 to "PDF417",
    )
    val FORMATS = LABELS.keys.toList()
    private val TWO_D = setOf(
        BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417
    )

    fun is2D(f: BarcodeFormat) = f in TWO_D

    /** Un module = un pixel ; l'agrandissement est fait à l'affichage, toujours par un facteur entier. */
    fun encode(text: String, format: BarcodeFormat): BitMatrix {
        require(text.isNotEmpty()) { "Code vide" }
        val hints = HashMap<EncodeHintType, Any>()
        when (format) {
            BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC ->
                if (text.any { it.code > 127 }) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            BarcodeFormat.PDF_417 -> hints[EncodeHintType.MARGIN] = 2
            BarcodeFormat.DATA_MATRIX -> hints[EncodeHintType.DATA_MATRIX_SHAPE] = SymbolShapeHint.FORCE_SQUARE
            else -> {}
        }
        return MultiFormatWriter().encode(text, format, 0, if (is2D(format)) 0 else 1, hints)
    }

    /** Message d'erreur si le texte ne peut pas être représenté dans ce format, sinon null. */
    fun problem(text: String, format: BarcodeFormat): String? {
        val digits = text.all { it in '0'..'9' }
        val lengths = when (format) {
            BarcodeFormat.EAN_13 -> 12..13
            BarcodeFormat.EAN_8 -> 7..8
            BarcodeFormat.UPC_A -> 11..12
            else -> null
        }
        if (lengths != null && (!digits || text.length !in lengths))
            return "Ce format demande ${lengths.last} chiffres."
        if (format == BarcodeFormat.ITF && (!digits || text.length % 2 != 0))
            return "Ce format demande un nombre pair de chiffres."
        return try {
            encode(text, format); null
        } catch (e: Exception) {
            if (lengths != null) "Le dernier chiffre (clé de contrôle) ne correspond pas."
            else "Ce code ne peut pas être représenté dans ce format."
        }
    }

    /** Format proposé pour un numéro saisi à la main. */
    fun guess(text: String): BarcodeFormat = when {
        text.length == 13 && problem(text, BarcodeFormat.EAN_13) == null -> BarcodeFormat.EAN_13
        text.startsWith("http", true) -> BarcodeFormat.QR_CODE
        else -> BarcodeFormat.CODE_128
    }

    private fun hints() = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to FORMATS,
    )

    fun decodeFrame(y: ByteArray, w: Int, h: Int, reader: MultiFormatReader): Scanned? = try {
        val r = reader.decode(
            BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false))), hints()
        )
        toScanned(r)
    } catch (e: ReaderException) {
        null
    } finally {
        reader.reset()
    }

    /** Tous les codes trouvés dans une image fixe. */
    fun decodeAll(source: LuminanceSource): List<Scanned> = try {
        GenericMultipleBarcodeReader(MultiFormatReader())
            .decodeMultiple(BinaryBitmap(HybridBinarizer(source)), hints())
            .map { toScanned(it) }.distinct()
    } catch (e: ReaderException) {
        emptyList()
    }

    private fun toScanned(r: Result) = Scanned(r.text, r.barcodeFormat)

    /** Rotation de 90° dans le sens horaire du plan de luminance. */
    fun rotate90(src: ByteArray, w: Int, h: Int, dst: ByteArray) {
        for (y in 0 until h) {
            var o = h - 1 - y
            val row = y * w
            for (x in 0 until w) {
                dst[o] = src[row + x]
                o += h
            }
        }
    }
}
